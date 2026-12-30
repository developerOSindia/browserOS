package in.devos.browser.extensions.permissions;

import in.devos.browser.extensions.api.ExtensionManifest;
import in.devos.browser.privacy.PrivacyEngine;
import java.util.*;

/**
 * Deny-by-default extension permission store.
 * Handles explicit grants, revocations, per-site access, private browsing isolation,
 * and permission-escalation detection during updates.
 */
public final class ExtensionPermissionManager {
    private final Map<String, Set<String>> granted = new HashMap<>();
    private final Map<String, Set<String>> allowedHosts = new HashMap<>();
    private final Set<String> privateAllowed = new HashSet<>();

    public synchronized void grant(String extensionId, String permissionId) {
        granted.computeIfAbsent(extensionId, k -> new LinkedHashSet<>()).add(permissionId);
    }

    public synchronized void revoke(String extensionId, String permissionId) {
        Set<String> set = granted.get(extensionId);
        if (set != null) set.remove(permissionId);
    }

    public synchronized void revokeAll(String extensionId) {
        granted.remove(extensionId);
        allowedHosts.remove(extensionId);
        privateAllowed.remove(extensionId);
    }

    public synchronized boolean hasPermission(String extensionId, String permissionId) {
        Set<String> set = granted.get(extensionId);
        return set != null && set.contains(permissionId);
    }

    public synchronized Set<String> grantedFor(String extensionId) {
        Set<String> set = granted.get(extensionId);
        return set == null ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(set));
    }

    public synchronized void allowHost(String extensionId, String host) {
        String h = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        if (!h.isEmpty()) allowedHosts.computeIfAbsent(extensionId, k -> new LinkedHashSet<>()).add(h);
    }

    public synchronized void disallowHost(String extensionId, String host) {
        Set<String> set = allowedHosts.get(extensionId);
        if (set != null && host != null) set.remove(host.trim().toLowerCase(Locale.ROOT));
    }

    public synchronized boolean isAllowedOnUrl(ExtensionManifest manifest, String url, boolean isPrivate) {
        if (manifest == null || url == null || !PrivacyEngine.isPublicHttpsUrl(url)) return false;
        if (isPrivate && (!manifest.privateBrowsing || !privateAllowed.contains(manifest.id))) {
            return false;
        }
        String host = PrivacyEngine.hostOf(url);
        if (hasPermission(manifest.id, "allSites") || hasPermission(manifest.id, "activeTab")) {
            return true;
        }
        Set<String> hosts = allowedHosts.get(manifest.id);
        return hosts != null && hosts.contains(host);
    }

    public synchronized void setPrivateBrowsingAllowed(String extensionId, boolean allowed) {
        if (allowed) privateAllowed.add(extensionId);
        else privateAllowed.remove(extensionId);
    }

    public synchronized boolean isPrivateBrowsingAllowed(String extensionId) {
        return privateAllowed.contains(extensionId);
    }

    public static Set<String> addedPermissions(ExtensionManifest current, ExtensionManifest candidate) {
        Set<String> added = new LinkedHashSet<>(candidate.permissions);
        if (current != null) added.removeAll(current.permissions);
        return added;
    }

    public synchronized Map<String, Object> toJsonMap() {
        Map<String, Object> root = new LinkedHashMap<>();
        Map<String, Object> g = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> e : granted.entrySet()) g.put(e.getKey(), new ArrayList<>(e.getValue()));
        Map<String, Object> h = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> e : allowedHosts.entrySet()) h.put(e.getKey(), new ArrayList<>(e.getValue()));
        root.put("granted", g);
        root.put("hosts", h);
        root.put("private", new ArrayList<>(privateAllowed));
        return root;
    }

    @SuppressWarnings("unchecked")
    public synchronized void loadJsonMap(Map<String, Object> root) {
        if (root == null) return;
        granted.clear();
        allowedHosts.clear();
        privateAllowed.clear();
        Object g = root.get("granted");
        if (g instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) g).entrySet()) {
                if (e.getValue() instanceof List) {
                    for (Object p : (List<?>) e.getValue()) grant(String.valueOf(e.getKey()), String.valueOf(p));
                }
            }
        }
        Object h = root.get("hosts");
        if (h instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) h).entrySet()) {
                if (e.getValue() instanceof List) {
                    for (Object host : (List<?>) e.getValue()) allowHost(String.valueOf(e.getKey()), String.valueOf(host));
                }
            }
        }
        Object p = root.get("private");
        if (p instanceof List) {
            for (Object id : (List<?>) p) privateAllowed.add(String.valueOf(id));
        }
    }
}
