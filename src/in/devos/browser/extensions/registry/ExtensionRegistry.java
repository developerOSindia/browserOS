package in.devos.browser.extensions.registry;

import in.devos.browser.agent.AgentTool;
import in.devos.browser.agent.RiskLevel;
import in.devos.browser.agent.ToolRegistry;
import in.devos.browser.extensions.api.ExtensionManifest;
import in.devos.browser.extensions.permissions.ExtensionPermissionManager;
import java.util.*;

/**
 * Tracks installed & built-in browserOS extensions, enabled state, pinned toolbar IDs,
 * CSS payloads, and safe registration of approved extension tools into ToolRegistry.
 */
public final class ExtensionRegistry {
    public static final class Record {
        public final ExtensionManifest manifest;
        public final boolean builtIn;
        public final Map<String, String> cssByPath;
        public final String sha256;
        public boolean enabled;
        public boolean pinned;

        public Record(ExtensionManifest manifest, boolean builtIn, boolean enabled,
                      Map<String, String> cssByPath, String sha256) {
            this.manifest = manifest;
            this.builtIn = builtIn;
            this.enabled = enabled;
            this.cssByPath = new LinkedHashMap<>(cssByPath == null ? Collections.emptyMap() : cssByPath);
            this.sha256 = sha256 == null ? "" : sha256;
        }
    }

    private final LinkedHashMap<String, Record> records = new LinkedHashMap<>();

    public synchronized void put(Record record) {
        records.put(record.manifest.id, record);
    }

    public synchronized Record get(String id) {
        return records.get(id);
    }

    public synchronized List<Record> all() {
        return Collections.unmodifiableList(new ArrayList<>(records.values()));
    }

    public synchronized void remove(String id) {
        Record r = records.get(id);
        if (r != null && !r.builtIn) records.remove(id);
    }

    public synchronized Set<String> collectFilterDomains() {
        Set<String> out = new LinkedHashSet<>();
        for (Record r : records.values()) {
            if (r.enabled) out.addAll(r.manifest.filterDomains);
        }
        return out;
    }

    /**
     * Registers tools declared by enabled extensions that hold the 'aiTools' permission.
     * All calls still pass through PermissionGateway with explicit risk enforcement.
     */
    public synchronized int registerAgentTools(ToolRegistry target, ExtensionPermissionManager perms) {
        int count = 0;
        for (Record r : records.values()) {
            if (!r.enabled || !perms.hasPermission(r.manifest.id, "aiTools")) continue;
            for (ExtensionManifest.NativeToolDecl decl : r.manifest.nativeTools) {
                RiskLevel risk = RiskLevel.valueOf(decl.riskLevel);
                String[] req = decl.requiredParams.toArray(new String[0]);
                target.register(new AgentTool(decl.id, "[" + r.manifest.name + "] " + decl.description, risk, req));
                count++;
            }
        }
        return count;
    }
}
