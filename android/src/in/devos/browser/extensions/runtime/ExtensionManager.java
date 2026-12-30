package in.devos.browser.extensions.runtime;

import android.content.Context;
import in.devos.browser.extensions.api.*;
import in.devos.browser.extensions.installer.*;
import in.devos.browser.extensions.permissions.ExtensionPermissionManager;
import in.devos.browser.extensions.registry.ExtensionRegistry;
import in.devos.browser.extensions.sandbox.ExtensionSandbox;
import in.devos.browser.extensions.storage.ExtensionStorage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Android coordinator for browserOS declarative extensions.
 * Loads built-in extensions and user-installed validated ZIP extensions,
 * persists state & permissions atomically, enforces private-mode isolation,
 * and builds safe <style>-injection JS for matching HTTPS pages.
 */
public final class ExtensionManager {
    private static ExtensionManager instance;

    public static synchronized ExtensionManager get(Context context) {
        if (instance == null) {
            instance = new ExtensionManager(context.getApplicationContext());
        }
        return instance;
    }

    public static final String DARK_MODE_CSS =
        "html{filter:invert(0.92) hue-rotate(180deg)!important;background:#fff!important;color:#000!important;}" +
        "body{background:#fff!important;color:#000!important;}" +
        "img,video,picture,canvas,svg,iframe{filter:invert(1) hue-rotate(180deg)!important;}";

    public static final String READER_FOCUS_CSS =
        "aside,nav[role=\"navigation\"],[role=\"complementary\"],footer,.sidebar,.newsletter,.cookie-banner,.share-buttons{display:none!important;}" +
        "body{max-width:760px!important;margin:0 auto!important;padding:18px!important;line-height:1.68!important;font-size:17px!important;}";

    private final Context appContext;
    private final File stateFile;
    private final File installedDir;
    public final ExtensionRegistry registry = new ExtensionRegistry();
    public final ExtensionPermissionManager permissions = new ExtensionPermissionManager();
    public final ExtensionStorage storage;
    public final ExtensionInstaller installer;
    public final ExtensionRuntime runtime;
    public final ExtensionToolbarManager toolbar;
    public final ExtensionMessageBus messageBus = new ExtensionMessageBus();
    public final ExtensionAuditLog audit = new ExtensionAuditLog();

    private ExtensionManager(Context context) {
        this.appContext = context;
        this.stateFile = new File(context.getFilesDir(), "extensions-state.json");
        this.installedDir = new File(context.getFilesDir(), "extensions");
        this.storage = new ExtensionStorage(new File(context.getFilesDir(), "extension-storage"));
        this.installer = new ExtensionInstaller(installedDir);
        this.runtime = new ExtensionRuntime(registry, permissions);
        this.toolbar = new ExtensionToolbarManager(registry, runtime);
        registerBuiltIns();
        loadInstalledFromDisk();
        loadState();
    }

    private void registerBuiltIns() {
        registerBuiltIn(
            "{\"manifest_version\":1,\"id\":\"browseros.dark-mode\",\"name\":\"Dark Mode\"," +
            "\"version\":\"1.0.0\",\"author\":\"developerOS\",\"license\":\"MIT\"," +
            "\"description\":\"Enable dark mode on HTTPS websites using safe CSS.\"," +
            "\"permissions\":[\"activeTab\",\"storage\",\"allSites\"]," +
            "\"content_styles\":[{\"matches\":[\"https://*/*\"],\"css\":[\"content.css\"]}]," +
            "\"toolbar_title\":\"Dark\",\"private_browsing\":false}",
            false, Collections.singletonMap("content.css", DARK_MODE_CSS));

        registerBuiltIn(
            "{\"manifest_version\":1,\"id\":\"browseros.reader-focus\",\"name\":\"Reader Focus\"," +
            "\"version\":\"1.0.0\",\"author\":\"developerOS\",\"license\":\"MIT\"," +
            "\"description\":\"Hide sidebars and distractions for comfortable article reading.\"," +
            "\"permissions\":[\"activeTab\",\"allSites\"]," +
            "\"content_styles\":[{\"matches\":[\"https://*/*\"],\"css\":[\"reader.css\"]}]," +
            "\"toolbar_title\":\"Reader\",\"private_browsing\":true}",
            false, Collections.singletonMap("reader.css", READER_FOCUS_CSS));

        registerBuiltIn(
            "{\"manifest_version\":1,\"id\":\"browseros.privacy-shield\",\"name\":\"Privacy Shield\"," +
            "\"version\":\"1.0.0\",\"author\":\"developerOS\",\"license\":\"MIT\"," +
            "\"description\":\"Core ad, tracker, popup, and redirect protection dashboard.\"," +
            "\"permissions\":[\"declarativeNetRequest\",\"notifications\"]," +
            "\"toolbar_title\":\"Shield\",\"private_browsing\":true}",
            true, Collections.emptyMap());

        registerBuiltIn(
            "{\"manifest_version\":1,\"id\":\"browseros.url-cleaner\",\"name\":\"URL Cleaner\"," +
            "\"version\":\"1.0.0\",\"author\":\"developerOS\",\"license\":\"MIT\"," +
            "\"description\":\"Strips utm_*, fbclid, gclid, and tracking query parameters.\"," +
            "\"permissions\":[\"declarativeNetRequest\"]," +
            "\"toolbar_title\":\"Clean\",\"private_browsing\":true}",
            true, Collections.emptyMap());

        registerBuiltIn(
            "{\"manifest_version\":1,\"id\":\"browseros.web-clipper\",\"name\":\"Web Clipper\"," +
            "\"version\":\"1.0.0\",\"author\":\"developerOS\",\"license\":\"MIT\"," +
            "\"description\":\"Clip the current webpage into your offline Knowledge Library.\"," +
            "\"permissions\":[\"activeTab\",\"storage\",\"aiTools\"]," +
            "\"native_tools\":[{\"id\":\"web_clipper_save\",\"description\":\"Save active page text to Knowledge Library\",\"risk_level\":\"MEDIUM\",\"network_access\":false}]," +
            "\"toolbar_title\":\"Clip\",\"private_browsing\":false}",
            true, Collections.emptyMap());

        registerBuiltIn(
            "{\"manifest_version\":1,\"id\":\"browseros.developer-tools\",\"name\":\"Developer Tools\"," +
            "\"version\":\"1.0.0\",\"author\":\"developerOS\",\"license\":\"MIT\"," +
            "\"description\":\"Offline JSON formatter, SHA-256, Base64, and Regex tester.\"," +
            "\"permissions\":[\"clipboardWrite\"]," +
            "\"toolbar_title\":\"Dev\",\"private_browsing\":true}",
            true, Collections.emptyMap());
    }

    private void registerBuiltIn(String manifestJson, boolean defaultEnabled, Map<String, String> cssMap) {
        ExtensionManifest m = ExtensionManifest.parseAndValidate(manifestJson);
        registry.put(new ExtensionRegistry.Record(m, true, defaultEnabled, cssMap, ""));
        for (String perm : m.permissions) permissions.grant(m.id, perm);
    }

    private void loadInstalledFromDisk() {
        File[] extDirs = installedDir.listFiles();
        if (extDirs == null) return;
        for (File extDir : extDirs) {
            if (!extDir.isDirectory()) continue;
            File latest = installer.findPreviousVersion(extDir.getName(), "");
            if (latest == null) continue;
            try {
                loadRecordFromDir(latest, false);
            } catch (Exception e) {
                audit.record(extDir.getName(), "LOAD_FAILED", e.getMessage());
            }
        }
    }

    private ExtensionRegistry.Record loadRecordFromDir(File dir, boolean enabled) throws IOException {
        ExtensionManifest m = ExtensionManifest.parseAndValidate(readUtf8(new File(dir, "manifest.json")));
        Map<String, String> cssMap = new LinkedHashMap<>();
        for (ExtensionManifest.ContentStyle style : m.contentStyles) {
            for (String cssPath : style.cssFiles) {
                File cssFile = new File(dir, cssPath);
                if (cssFile.isFile()) {
                    cssMap.put(cssPath, ExtensionSandbox.sanitizeCss(readUtf8(cssFile)));
                }
            }
        }
        ExtensionRegistry.Record rec = new ExtensionRegistry.Record(m, false, enabled, cssMap, m.sha256);
        registry.put(rec);
        return rec;
    }

    public synchronized ExtensionInstaller.InstallResult installFromZip(
            InputStream stream, boolean approvePermissions) throws IOException {
        ExtensionValidator.ValidatedPackage pkg = ExtensionValidator.validateZip(stream);
        ExtensionRegistry.Record existing = registry.get(pkg.manifest.id);
        if (existing != null && existing.builtIn) {
            throw new SecurityException("Cannot overwrite built-in extension: " + pkg.manifest.id);
        }
        ExtensionInstaller.InstallResult result = installer.install(
            pkg, existing == null ? null : existing.manifest, approvePermissions);
        Map<String, String> cssMap = new LinkedHashMap<>();
        for (ExtensionManifest.ContentStyle style : pkg.manifest.contentStyles) {
            for (String path : style.cssFiles) {
                byte[] b = pkg.files.get(path);
                if (b != null) cssMap.put(path, ExtensionSandbox.sanitizeCss(new String(b, StandardCharsets.UTF_8)));
            }
        }
        ExtensionRegistry.Record rec = new ExtensionRegistry.Record(
            pkg.manifest, false, true, cssMap, pkg.sha256);
        registry.put(rec);
        for (String perm : pkg.manifest.permissions) permissions.grant(pkg.manifest.id, perm);
        audit.record(pkg.manifest.id, result.isUpdate ? "UPDATED" : "INSTALLED",
            "v" + pkg.manifest.version + " sha256=" + pkg.sha256.substring(0, Math.min(12, pkg.sha256.length())));
        saveState();
        return result;
    }

    public synchronized boolean rollback(String extensionId) {
        ExtensionRegistry.Record rec = registry.get(extensionId);
        if (rec == null || rec.builtIn) return false;
        File prev = installer.findPreviousVersion(extensionId, rec.manifest.version);
        if (prev == null) return false;
        try {
            String failedVersion = rec.manifest.version;
            loadRecordFromDir(prev, rec.enabled);
            ExtensionInstaller.erase(new File(new File(installedDir, extensionId), failedVersion));
            audit.record(extensionId, "ROLLBACK", "Rolled back from " + failedVersion + " to " + prev.getName());
            saveState();
            return true;
        } catch (IOException e) {
            audit.record(extensionId, "ROLLBACK_FAILED", e.getMessage());
            return false;
        }
    }

    public synchronized void setEnabled(String id, boolean enabled) {
        ExtensionRegistry.Record rec = registry.get(id);
        if (rec == null) return;
        rec.enabled = enabled;
        audit.record(id, enabled ? "ENABLED" : "DISABLED", rec.manifest.name);
        saveState();
    }

    public synchronized void setPinned(String id, boolean pinned) {
        ExtensionRegistry.Record rec = registry.get(id);
        if (rec == null) return;
        rec.pinned = pinned;
        saveState();
    }

    public synchronized boolean uninstall(String id) {
        ExtensionRegistry.Record rec = registry.get(id);
        if (rec == null || rec.builtIn) return false;
        registry.remove(id);
        permissions.revokeAll(id);
        storage.clear(id);
        messageBus.unregister(id);
        installer.uninstall(id);
        audit.record(id, "UNINSTALLED", rec.manifest.name);
        saveState();
        return true;
    }

    public String buildInjectionJs(String url, boolean isPrivate) {
        List<ExtensionRuntime.StyleInjection> styles = runtime.stylesForPage(url, isPrivate);
        if (styles.isEmpty()) return "";
        StringBuilder js = new StringBuilder("(function(){");
        for (ExtensionRuntime.StyleInjection s : styles) {
            String idLit = SimpleJson.quoteJs(s.extensionId);
            String cssLit = SimpleJson.quoteJs(s.css);
            js.append("var old=document.querySelector('style[data-browseros-ext=\"'+")
              .append(idLit).append("+'\"]');if(old)old.remove();")
              .append("var el=document.createElement('style');")
              .append("el.setAttribute('data-browseros-ext',").append(idLit).append(");")
              .append("el.textContent=").append(cssLit).append(';')
              .append("(document.head||document.documentElement).appendChild(el);");
        }
        js.append("})()");
        return js.toString();
    }

    private void saveState() {
        Map<String, Object> root = new LinkedHashMap<>();
        Map<String, Object> states = new LinkedHashMap<>();
        for (ExtensionRegistry.Record rec : registry.all()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("enabled", rec.enabled);
            entry.put("pinned", rec.pinned);
            states.put(rec.manifest.id, entry);
        }
        root.put("states", states);
        root.put("permissions", permissions.toJsonMap());
        try {
            File tmp = new File(appContext.getFilesDir(), "extensions-state.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(SimpleJson.stringify(root).getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (stateFile.exists()) stateFile.delete();
            tmp.renameTo(stateFile);
        } catch (IOException ignored) {}
    }

    @SuppressWarnings("unchecked")
    private void loadState() {
        if (!stateFile.isFile()) return;
        try {
            Map<String, Object> root = SimpleJson.parseObject(readUtf8(stateFile));
            Object p = root.get("permissions");
            if (p instanceof Map) permissions.loadJsonMap((Map<String, Object>) p);
            Object s = root.get("states");
            if (s instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) s).entrySet()) {
                    ExtensionRegistry.Record rec = registry.get(String.valueOf(e.getKey()));
                    if (rec != null && e.getValue() instanceof Map) {
                        Map<String, Object> st = (Map<String, Object>) e.getValue();
                        if (st.get("enabled") instanceof Boolean) rec.enabled = (Boolean) st.get("enabled");
                        if (st.get("pinned") instanceof Boolean) rec.pinned = (Boolean) st.get("pinned");
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private static String readUtf8(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) != -1;) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }
}
