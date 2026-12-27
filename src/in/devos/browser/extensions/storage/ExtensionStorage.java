package in.devos.browser.extensions.storage;

import in.devos.browser.extensions.api.SimpleJson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Strictly isolated per-extension key/value storage.
 * Enforces key count (<= 100) and serialized size (<= 256 KB) per extension.
 */
public final class ExtensionStorage {
    public static final int MAX_KEYS = 100;
    public static final int MAX_BYTES = 256 * 1024;

    private final File baseDir;
    private final Map<String, Map<String, Object>> memory = new HashMap<>();

    public ExtensionStorage(File baseDir) {
        this.baseDir = baseDir;
        if (baseDir != null) baseDir.mkdirs();
    }

    public synchronized void put(String extensionId, String key, Object value) throws IOException {
        validateId(extensionId);
        if (key == null || key.isEmpty() || key.length() > 80) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        Map<String, Object> store = load(extensionId);
        if (!store.containsKey(key) && store.size() >= MAX_KEYS) {
            throw new IOException("Extension storage key limit reached (" + MAX_KEYS + ")");
        }
        Object previous = store.put(key, value);
        String serialized = SimpleJson.stringify(store);
        if (serialized.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            if (previous == null) store.remove(key);
            else store.put(key, previous);
            throw new IOException("Extension storage quota exceeded (" + MAX_BYTES + " bytes)");
        }
        persist(extensionId, serialized);
    }

    public synchronized Object get(String extensionId, String key) {
        validateId(extensionId);
        return load(extensionId).get(key);
    }

    public synchronized String getString(String extensionId, String key, String fallback) {
        Object v = get(extensionId, key);
        return v instanceof String ? (String) v : fallback;
    }

    public synchronized void remove(String extensionId, String key) throws IOException {
        validateId(extensionId);
        Map<String, Object> store = load(extensionId);
        if (store.remove(key) != null) {
            persist(extensionId, SimpleJson.stringify(store));
        }
    }

    public synchronized void clear(String extensionId) {
        validateId(extensionId);
        memory.remove(extensionId);
        if (baseDir != null) {
            File f = storageFile(extensionId);
            if (f.exists()) f.delete();
        }
    }

    private Map<String, Object> load(String extensionId) {
        Map<String, Object> existing = memory.get(extensionId);
        if (existing != null) return existing;
        Map<String, Object> loaded = new LinkedHashMap<>();
        if (baseDir != null) {
            File f = storageFile(extensionId);
            if (f.isFile() && f.length() <= MAX_BYTES) {
                try (FileInputStream in = new FileInputStream(f)) {
                    byte[] data = new byte[(int) f.length()];
                    int read = 0;
                    while (read < data.length) {
                        int n = in.read(data, read, data.length - read);
                        if (n < 0) break;
                        read += n;
                    }
                    loaded.putAll(SimpleJson.parseObject(new String(data, 0, read, StandardCharsets.UTF_8)));
                } catch (Exception ignored) {}
            }
        }
        memory.put(extensionId, loaded);
        return loaded;
    }

    private void persist(String extensionId, String json) throws IOException {
        if (baseDir == null) return;
        File target = storageFile(extensionId);
        File tmp = new File(baseDir, target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (target.exists()) target.delete();
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IOException("Failed to persist extension storage");
        }
    }

    private File storageFile(String extensionId) {
        return new File(baseDir, extensionId + ".json");
    }

    private static void validateId(String extensionId) {
        if (extensionId == null || !extensionId.matches("^[a-z0-9][a-z0-9._-]{2,63}$")) {
            throw new IllegalArgumentException("Invalid extension id: " + extensionId);
        }
    }
}
