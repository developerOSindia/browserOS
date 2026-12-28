package in.devos.browser.extensions.runtime;

import in.devos.browser.privacy.PrivacyEngine;
import java.util.*;

/**
 * Origin- and extension-ID-scoped message bus.
 * Blocks cross-extension spoofing and never delivers secret/key fields.
 */
public final class ExtensionMessageBus {
    public interface Handler {
        String onMessage(String sourceOrigin, String type, Map<String, String> payload);
    }

    private final Map<String, Handler> handlers = new HashMap<>();
    private final Set<String> blockedKeys = new HashSet<>(Arrays.asList(
        "apikey", "api_key", "x-api-key", "access_token", "bearer", "token",
        "password", "cookie", "authorization", "secret", "otp"
    ));

    private boolean isSensitiveKey(String key) {
        if (key == null) return false;
        String k = key.toLowerCase(Locale.ROOT);
        for (String b : blockedKeys) {
            if (k.equals(b) || k.contains(b)) return true;
        }
        return false;
    }

    public synchronized void register(String extensionId, Handler handler) {
        handlers.put(extensionId, handler);
    }

    public synchronized void unregister(String extensionId) {
        handlers.remove(extensionId);
    }

    public synchronized String dispatch(String targetExtensionId, String sourceOrigin,
                                        String type, Map<String, String> payload) {
        if (targetExtensionId == null || !handlers.containsKey(targetExtensionId)) {
            throw new IllegalArgumentException("Extension listener not active: " + targetExtensionId);
        }
        if (sourceOrigin != null && !sourceOrigin.isEmpty() && !PrivacyEngine.isPublicHttpsUrl(sourceOrigin)) {
            throw new SecurityException("Disallowed message origin: " + sourceOrigin);
        }
        Map<String, String> safe = new LinkedHashMap<>();
        if (payload != null) {
            for (Map.Entry<String, String> e : payload.entrySet()) {
                String k = e.getKey() == null ? "" : e.getKey();
                if (isSensitiveKey(k)) {
                    throw new SecurityException("Blocked sensitive field in extension message: " + e.getKey());
                }
                safe.put(e.getKey(), e.getValue());
            }
        }
        return handlers.get(targetExtensionId).onMessage(sourceOrigin, type, Collections.unmodifiableMap(safe));
    }
}
