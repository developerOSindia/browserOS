package in.devos.browser.extensions.api;

import in.devos.browser.extensions.sandbox.ExtensionSandbox;
import in.devos.browser.privacy.PrivacyEngine;
import java.util.*;

/**
 * Native browserOS extension manifest specification (manifest_version = 1).
 * Enforces strict schema validation with zero Android dependencies.
 */
public final class ExtensionManifest {
    public static final int CURRENT_MANIFEST_VERSION = 1;
    public static final String CURRENT_BROWSER_VERSION = "0.9.0";

    public static final class ContentStyle {
        public final List<String> matches;
        public final List<String> cssFiles;

        public ContentStyle(List<String> matches, List<String> cssFiles) {
            this.matches = Collections.unmodifiableList(new ArrayList<>(matches));
            this.cssFiles = Collections.unmodifiableList(new ArrayList<>(cssFiles));
        }
    }

    public static final class NativeToolDecl {
        public final String id;
        public final String description;
        public final String riskLevel; // LOW, MEDIUM, HIGH
        public final List<String> requiredParams;
        public final boolean networkAccess;

        public NativeToolDecl(String id, String description, String riskLevel,
                              List<String> requiredParams, boolean networkAccess) {
            this.id = id;
            this.description = description;
            this.riskLevel = riskLevel;
            this.requiredParams = Collections.unmodifiableList(new ArrayList<>(requiredParams));
            this.networkAccess = networkAccess;
        }
    }

    public final int manifestVersion;
    public final String id;
    public final String name;
    public final String version;
    public final String description;
    public final String author;
    public final String license;
    public final String icon;
    public final String minBrowserVersion;
    public final Set<String> permissions;
    public final Set<String> optionalPermissions;
    public final List<ContentStyle> contentStyles;
    public final List<String> filterDomains;
    public final List<NativeToolDecl> nativeTools;
    public final String toolbarTitle;
    public final String updateUrl;
    public final String sha256;
    public final boolean privateBrowsing;
    public final boolean hasUnsupportedScripts;

    private ExtensionManifest(int manifestVersion, String id, String name, String version,
                              String description, String author, String license, String icon,
                              String minBrowserVersion, Set<String> permissions,
                              Set<String> optionalPermissions, List<ContentStyle> contentStyles,
                              List<String> filterDomains, List<NativeToolDecl> nativeTools,
                              String toolbarTitle, String updateUrl, String sha256,
                              boolean privateBrowsing, boolean hasUnsupportedScripts) {
        this.manifestVersion = manifestVersion;
        this.id = id;
        this.name = name;
        this.version = version;
        this.description = description;
        this.author = author;
        this.license = license;
        this.icon = icon;
        this.minBrowserVersion = minBrowserVersion;
        this.permissions = Collections.unmodifiableSet(new LinkedHashSet<>(permissions));
        this.optionalPermissions = Collections.unmodifiableSet(new LinkedHashSet<>(optionalPermissions));
        this.contentStyles = Collections.unmodifiableList(new ArrayList<>(contentStyles));
        this.filterDomains = Collections.unmodifiableList(new ArrayList<>(filterDomains));
        this.nativeTools = Collections.unmodifiableList(new ArrayList<>(nativeTools));
        this.toolbarTitle = toolbarTitle;
        this.updateUrl = updateUrl;
        this.sha256 = sha256;
        this.privateBrowsing = privateBrowsing;
        this.hasUnsupportedScripts = hasUnsupportedScripts;
    }

    public static ExtensionManifest parseAndValidate(String json) {
        Map<String, Object> obj = SimpleJson.parseObject(json);
        int mv = requireInt(obj, "manifest_version");
        if (mv != 1 && mv != 2 && mv != 3) {
            throw new IllegalArgumentException("Unsupported manifest_version: " + mv);
        }
        boolean hasUnsupportedScripts = obj.containsKey("background") || obj.containsKey("content_scripts");
        String id = optionalString(obj, "id", "");
        if (mv == 1) {
            if (!id.matches("^[a-z0-9][a-z0-9._-]{2,63}$")) {
                throw new IllegalArgumentException("Invalid extension id: " + id);
            }
        } else if (id.isEmpty()) {
            // MV2/MV3 manifests may omit id; synthesize a safe read-only validation id
            id = "webext.unpacked";
        }
        String name = requireString(obj, "name", 80);
        String version = requireString(obj, "version", 32);
        if (!version.matches("^\\d+\\.\\d+(\\.\\d+)?([+-][A-Za-z0-9._-]+)?$")) {
            throw new IllegalArgumentException("Invalid version: " + version);
        }
        String description = optionalString(obj, "description", "");
        if (description.length() > 500) {
            throw new IllegalArgumentException("Description exceeds 500 chars");
        }
        String author = optionalString(obj, "author", "Community");
        String license = optionalString(obj, "license", "Unspecified");
        String icon = optionalString(obj, "icon", "");
        if (!icon.isEmpty() && !ExtensionSandbox.isSafeRelativePath(icon)) {
            throw new IllegalArgumentException("Unsafe icon path: " + icon);
        }
        String minVer = optionalString(obj, "min_browser_version", "0.9.0");
        if (mv == 1 && compareVersions(CURRENT_BROWSER_VERSION, minVer) < 0) {
            throw new IllegalArgumentException("Requires browserOS >= " + minVer);
        }

        Set<String> perms = readPermissions(obj, "permissions", mv == 1);
        Set<String> optPerms = readPermissions(obj, "optional_permissions", mv == 1);

        List<ContentStyle> styles = new ArrayList<>();
        if (obj.containsKey("content_styles")) {
            for (Object entryObj : asList(obj.get("content_styles"), "content_styles")) {
                Map<String, Object> entry = asMap(entryObj, "content_styles[]");
                List<String> matches = asStringList(entry.get("matches"), "matches");
                if (matches.isEmpty()) throw new IllegalArgumentException("content_styles requires non-empty matches");
                for (String m : matches) {
                    if (!ExtensionSandbox.isValidMatchPattern(m)) {
                        throw new IllegalArgumentException("Invalid match pattern: " + m);
                    }
                }
                List<String> cssFiles = asStringList(entry.get("css"), "css");
                if (cssFiles.isEmpty()) throw new IllegalArgumentException("content_styles requires non-empty css");
                for (String css : cssFiles) {
                    if (!ExtensionSandbox.isSafeRelativePath(css) || !css.toLowerCase(Locale.ROOT).endsWith(".css")) {
                        throw new IllegalArgumentException("Invalid CSS path: " + css);
                    }
                }
                styles.add(new ContentStyle(matches, cssFiles));
            }
        }

        List<String> filterDomains = new ArrayList<>();
        if (obj.containsKey("filter_rules")) {
            for (String d : asStringList(obj.get("filter_rules"), "filter_rules")) {
                String clean = d.trim().toLowerCase(Locale.ROOT);
                if (!clean.matches("^[a-z0-9][a-z0-9.-]{1,120}\\.[a-z]{2,}$")) {
                    throw new IllegalArgumentException("Invalid filter domain: " + d);
                }
                filterDomains.add(clean);
            }
            if (filterDomains.size() > 500) {
                throw new IllegalArgumentException("Too many declarative filter rules (max 500)");
            }
        }

        List<NativeToolDecl> tools = new ArrayList<>();
        if (obj.containsKey("native_tools")) {
            for (Object tObj : asList(obj.get("native_tools"), "native_tools")) {
                Map<String, Object> t = asMap(tObj, "native_tools[]");
                String tid = requireString(t, "id", 64);
                if (!tid.matches("^[a-z0-9_.-]{3,64}$")) {
                    throw new IllegalArgumentException("Invalid tool id: " + tid);
                }
                String tdesc = requireString(t, "description", 240);
                String risk = optionalString(t, "risk_level", "HIGH").toUpperCase(Locale.ROOT);
                if (!risk.equals("LOW") && !risk.equals("MEDIUM") && !risk.equals("HIGH")) {
                    throw new IllegalArgumentException("Invalid tool risk_level: " + risk);
                }
                List<String> req = t.containsKey("required_params")
                    ? asStringList(t.get("required_params"), "required_params") : Collections.emptyList();
                boolean net = Boolean.TRUE.equals(t.get("network_access"));
                tools.add(new NativeToolDecl(tid, tdesc, risk, req, net));
            }
        }

        String toolbarTitle = optionalString(obj, "toolbar_title", "");
        String updateUrl = optionalString(obj, "update_url", "");
        if (!updateUrl.isEmpty() && !PrivacyEngine.isPublicHttpsUrl(updateUrl)) {
            throw new IllegalArgumentException("update_url must be a public HTTPS URL");
        }
        String sha256 = optionalString(obj, "sha256", "");
        if (!sha256.isEmpty() && !sha256.matches("^[a-fA-F0-9]{64}$")) {
            throw new IllegalArgumentException("Invalid sha256 digest");
        }
        boolean privateBrowsing = Boolean.TRUE.equals(obj.get("private_browsing"));

        return new ExtensionManifest(mv, id, name, version, description, author, license, icon,
            minVer, perms, optPerms, styles, filterDomains, tools, toolbarTitle, updateUrl,
            sha256.toLowerCase(Locale.ROOT), privateBrowsing, hasUnsupportedScripts);
    }

    public static int compareVersions(String a, String b) {
        String[] pa = a.split("[+-]", 2)[0].split("\\.");
        String[] pb = b.split("[+-]", 2)[0].split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? Integer.parseInt(pa[i]) : 0;
            int vb = i < pb.length ? Integer.parseInt(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static Set<String> readPermissions(Map<String, Object> obj, String key, boolean strict) {
        Set<String> out = new LinkedHashSet<>();
        if (!obj.containsKey(key)) return out;
        for (String raw : asStringList(obj.get(key), key)) {
            if (strict && ExtensionPermission.fromId(raw) == null) {
                throw new IllegalArgumentException("Unknown permission: " + raw);
            }
            out.add(raw);
        }
        return out;
    }

    private static int requireInt(Map<String, Object> obj, String key) {
        Object v = obj.get(key);
        if (!(v instanceof Number)) throw new IllegalArgumentException("Missing or invalid integer: " + key);
        return ((Number) v).intValue();
    }

    private static String requireString(Map<String, Object> obj, String key, int maxLen) {
        Object v = obj.get(key);
        if (!(v instanceof String)) throw new IllegalArgumentException("Missing string: " + key);
        String s = ((String) v).trim();
        if (s.isEmpty() || s.length() > maxLen) throw new IllegalArgumentException("Invalid length for " + key);
        return s;
    }

    private static String optionalString(Map<String, Object> obj, String key, String def) {
        Object v = obj.get(key);
        if (v == null) return def;
        if (!(v instanceof String)) throw new IllegalArgumentException("Expected string for " + key);
        return ((String) v).trim();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object v, String key) {
        if (!(v instanceof List)) throw new IllegalArgumentException("Expected array for " + key);
        return (List<Object>) v;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object v, String key) {
        if (!(v instanceof Map)) throw new IllegalArgumentException("Expected object for " + key);
        return (Map<String, Object>) v;
    }

    private static List<String> asStringList(Object v, String key) {
        List<String> out = new ArrayList<>();
        for (Object item : asList(v, key)) {
            if (!(item instanceof String)) throw new IllegalArgumentException("Expected string in " + key);
            out.add((String) item);
        }
        return out;
    }
}
