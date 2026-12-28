package in.devos.browser.connectivity;

import java.util.*;

/**
 * Selective WebDAV backup/sync manifest planner with conflict detection.
 * Explicitly forbids syncing API keys, session cookies, passwords, or private browsing data.
 */
public final class WebDavSyncPlan {

    public enum Scope {
        BOOKMARKS, SETTINGS, NOTES, KNOWLEDGE, THEMES,
        SKILLS, AGENT_TEMPLATES, WORKFLOW_TEMPLATES, EXTENSION_METADATA,
        API_KEYS, PRIVATE_HISTORY, SESSION_COOKIES, PASSWORDS
    }

    public enum ConflictState { IN_SYNC, LOCAL_NEWER, REMOTE_NEWER, CONFLICT }

    public static final class SyncItem {
        public final Scope scope;
        public final String path;
        public final long localModifiedMs;
        public final long remoteModifiedMs;
        public final String localHash;
        public final String remoteHash;

        public SyncItem(Scope scope, String path, long localModifiedMs, long remoteModifiedMs,
                        String localHash, String remoteHash) {
            this.scope = scope;
            this.path = path;
            this.localModifiedMs = localModifiedMs;
            this.remoteModifiedMs = remoteModifiedMs;
            this.localHash = localHash == null ? "" : localHash;
            this.remoteHash = remoteHash == null ? "" : remoteHash;
        }
    }

    private static final Set<Scope> FORBIDDEN_BY_DEFAULT = new HashSet<>(Arrays.asList(
            Scope.API_KEYS, Scope.PRIVATE_HISTORY, Scope.SESSION_COOKIES, Scope.PASSWORDS
    ));

    private WebDavSyncPlan() {}

    public static boolean isSyncAllowed(Scope scope) {
        return scope != null && !FORBIDDEN_BY_DEFAULT.contains(scope);
    }

    public static ConflictState evaluate(SyncItem item, long lastSyncMs) {
        if (item == null) return ConflictState.IN_SYNC;
        if (item.localHash.equals(item.remoteHash) && !item.localHash.isEmpty()) {
            return ConflictState.IN_SYNC;
        }
        boolean localChanged = item.localModifiedMs > lastSyncMs;
        boolean remoteChanged = item.remoteModifiedMs > lastSyncMs;
        if (localChanged && remoteChanged) return ConflictState.CONFLICT;
        if (localChanged) return ConflictState.LOCAL_NEWER;
        if (remoteChanged) return ConflictState.REMOTE_NEWER;
        return ConflictState.IN_SYNC;
    }

    public static List<SyncItem> filterAllowed(List<SyncItem> candidates) {
        if (candidates == null) return Collections.emptyList();
        List<SyncItem> safe = new ArrayList<>();
        for (SyncItem it : candidates) {
            if (it != null && isSyncAllowed(it.scope)) safe.add(it);
        }
        return safe;
    }
}
