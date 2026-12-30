package in.devos.browser.privacy;

import java.net.URI;
import java.util.*;

/**
 * Pure-Java origin-specific website permission policy.
 * Maps supported WebView permission resources individually, rejects unsupported
 * or stale requests, and prevents persistence when private mode is active.
 */
public final class SitePermissionPolicy {
    public static final String WV_VIDEO_CAPTURE = "android.webkit.resource.VIDEO_CAPTURE";
    public static final String WV_AUDIO_CAPTURE = "android.webkit.resource.AUDIO_CAPTURE";

    public enum PermissionType {
        CAMERA("Camera", "कैमरा"),
        MICROPHONE("Microphone", "माइक्रोफ़ोन"),
        LOCATION("Location", "लोकेशन");

        public final String labelEn;
        public final String labelHi;

        PermissionType(String labelEn, String labelHi) {
            this.labelEn = labelEn;
            this.labelHi = labelHi;
        }

        public String label(boolean hindi) {
            return hindi ? labelHi : labelEn;
        }
    }

    public enum Decision {
        ASK,
        ALLOW,
        BLOCK;

        public static Decision parse(String raw) {
            if (raw == null) return ASK;
            switch (raw.trim().toUpperCase(Locale.ROOT)) {
                case "ALLOW": return ALLOW;
                case "BLOCK": return BLOCK;
                default: return ASK;
            }
        }
    }

    public static final class ResourceMapping {
        public final Map<String, PermissionType> supported;
        public final List<String> unsupported;

        ResourceMapping(Map<String, PermissionType> supported, List<String> unsupported) {
            this.supported = Collections.unmodifiableMap(supported);
            this.unsupported = Collections.unmodifiableList(unsupported);
        }

        public boolean hasSupported() {
            return !supported.isEmpty();
        }
    }

    public static final class GrantEntry {
        public final String origin;
        public final PermissionType type;
        public final Decision decision;

        public GrantEntry(String origin, PermissionType type, Decision decision) {
            this.origin = origin;
            this.type = type;
            this.decision = decision;
        }
    }

    private final Map<String, Map<PermissionType, Decision>> persistent = new LinkedHashMap<>();
    private final Map<String, Map<PermissionType, Decision>> session = new LinkedHashMap<>();

    public static String normalizeOrigin(String rawUrl) {
        if (rawUrl == null) return "";
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) return "";
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch <= 0x20 || ch == 0x7f) return "";
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            return "";
        }
        String scheme = uri.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) return "";
        if (uri.getRawUserInfo() != null) return "";
        String authority = uri.getRawAuthority();
        if (authority == null || authority.isEmpty() || authority.endsWith(":")) return "";
        String host = uri.getHost();
        if (host == null || host.isEmpty()) return "";
        if (host.endsWith("..")) return "";
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        host = host.toLowerCase(Locale.ROOT);
        if (host.isEmpty() || host.contains("..")) return "";
        int port = uri.getPort();
        if (port == -1) {
            return "https://" + host;
        }
        if (port < 1 || port > 65535) return "";
        return port == 443 ? "https://" + host : "https://" + host + ":" + port;
    }

    public static PermissionType mapWebViewResource(String resource) {
        if (resource == null) return null;
        if (WV_VIDEO_CAPTURE.equals(resource)) return PermissionType.CAMERA;
        if (WV_AUDIO_CAPTURE.equals(resource)) return PermissionType.MICROPHONE;
        return null;
    }

    public static ResourceMapping mapWebViewResources(String[] resources) {
        Map<String, PermissionType> supported = new LinkedHashMap<>();
        List<String> unsupported = new ArrayList<>();
        if (resources != null) {
            for (String res : resources) {
                if (res == null || res.trim().isEmpty()) continue;
                PermissionType type = mapWebViewResource(res);
                if (type != null) supported.put(res, type);
                else unsupported.add(res);
            }
        }
        return new ResourceMapping(supported, unsupported);
    }

    public synchronized Decision getDecision(String rawOrigin, PermissionType type, boolean privateMode) {
        String origin = normalizeOrigin(rawOrigin);
        if (origin.isEmpty() || type == null) return Decision.BLOCK;
        Map<String, Map<PermissionType, Decision>> store = privateMode ? session : persistent;
        Map<PermissionType, Decision> rules = store.get(origin);
        if (rules != null) {
            Decision d = rules.get(type);
            if (d != null) return d;
        }
        return Decision.ASK;
    }

    public synchronized boolean setDecision(String rawOrigin, PermissionType type, Decision decision, boolean privateMode) {
        String origin = normalizeOrigin(rawOrigin);
        if (origin.isEmpty() || type == null) return false;
        Decision safe = decision == null ? Decision.ASK : decision;
        if (privateMode) {
            // Private sessions never mutate persistent storage; only session memory is updated.
            updateMap(session, origin, type, safe);
            return false;
        }
        updateMap(persistent, origin, type, safe);
        return true;
    }

    public synchronized void revokeOrigin(String rawOrigin, boolean privateMode) {
        String origin = normalizeOrigin(rawOrigin);
        if (origin.isEmpty()) return;
        (privateMode ? session : persistent).remove(origin);
    }

    public synchronized void revokePermission(String rawOrigin, PermissionType type, boolean privateMode) {
        String origin = normalizeOrigin(rawOrigin);
        if (origin.isEmpty() || type == null) return;
        removeFromMap(privateMode ? session : persistent, origin, type);
    }

    public synchronized void clearSession() {
        session.clear();
    }

    public synchronized void clearPersistent() {
        persistent.clear();
    }

    public synchronized List<GrantEntry> listGrants(boolean privateMode) {
        Map<String, Map<PermissionType, Decision>> source = privateMode ? session : persistent;
        List<GrantEntry> out = new ArrayList<>();
        for (Map.Entry<String, Map<PermissionType, Decision>> e : source.entrySet()) {
            for (Map.Entry<PermissionType, Decision> inner : e.getValue().entrySet()) {
                if (inner.getValue() != Decision.ASK) {
                    out.add(new GrantEntry(e.getKey(), inner.getKey(), inner.getValue()));
                }
            }
        }
        out.sort(Comparator.comparing((GrantEntry g) -> g.origin).thenComparing(g -> g.type.name()));
        return out;
    }

    public synchronized List<GrantEntry> listGrantsForOrigin(String rawOrigin, boolean privateMode) {
        String origin = normalizeOrigin(rawOrigin);
        if (origin.isEmpty()) return Collections.emptyList();
        Map<PermissionType, Decision> map = (privateMode ? session : persistent).get(origin);
        if (map == null || map.isEmpty()) return Collections.emptyList();
        List<GrantEntry> out = new ArrayList<>();
        for (Map.Entry<PermissionType, Decision> inner : map.entrySet()) {
            if (inner.getValue() != Decision.ASK) {
                out.add(new GrantEntry(origin, inner.getKey(), inner.getValue()));
            }
        }
        out.sort(Comparator.comparing(g -> g.type.name()));
        return out;
    }

    public synchronized String serializePersistent() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Map<PermissionType, Decision>> e : persistent.entrySet()) {
            for (Map.Entry<PermissionType, Decision> inner : e.getValue().entrySet()) {
                if (inner.getValue() == Decision.ASK) continue;
                sb.append(e.getKey()).append('\t')
                    .append(inner.getKey().name()).append('\t')
                    .append(inner.getValue().name()).append('\n');
            }
        }
        return sb.toString();
    }

    public synchronized void loadPersistent(String serialized) {
        persistent.clear();
        if (serialized == null || serialized.isEmpty()) return;
        for (String line : serialized.split("\\r?\\n")) {
            if (line.trim().isEmpty()) continue;
            String[] parts = line.split("\\t");
            if (parts.length != 3) continue;
            String origin = normalizeOrigin(parts[0]);
            if (origin.isEmpty()) continue;
            PermissionType type;
            try {
                type = PermissionType.valueOf(parts[1].trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                continue;
            }
            Decision decision = Decision.parse(parts[2]);
            if (decision != Decision.ASK) {
                updateMap(persistent, origin, type, decision);
            }
        }
    }

    public static boolean isStaleRequest(long requestGen, long currentPageGen, boolean activeTab, boolean finishing) {
        return finishing || !activeTab || requestGen != currentPageGen;
    }

    private static void updateMap(Map<String, Map<PermissionType, Decision>> target,
                                  String origin, PermissionType type, Decision decision) {
        if (decision == Decision.ASK) {
            removeFromMap(target, origin, type);
            return;
        }
        target.computeIfAbsent(origin, k -> new EnumMap<>(PermissionType.class)).put(type, decision);
    }

    private static void removeFromMap(Map<String, Map<PermissionType, Decision>> target,
                                      String origin, PermissionType type) {
        Map<PermissionType, Decision> inner = target.get(origin);
        if (inner == null) return;
        inner.remove(type);
        if (inner.isEmpty()) target.remove(origin);
    }
}
