package in.devos.browser.engine;

import java.util.*;

/**
 * Manages named tab workspaces, research collections, workspace notes, and Markdown export.
 */
public final class WorkspaceManager {

    public static final class Workspace {
        public final String id;
        public String name;
        public final String profileId;
        public final List<String> tabUrls = new ArrayList<>();
        public String notes = "";

        public Workspace(String id, String name, String profileId) {
            this.id = id;
            this.name = name;
            this.profileId = profileId == null ? "personal" : profileId;
        }
    }

    private final Map<String, Workspace> workspaces = new LinkedHashMap<>();

    public synchronized Workspace create(String id, String name, String profileId) {
        Workspace ws = new Workspace(id, name, profileId);
        workspaces.put(id, ws);
        return ws;
    }

    public synchronized void addTab(String workspaceId, String url) {
        Workspace ws = workspaces.get(workspaceId);
        if (ws != null && url != null && !url.trim().isEmpty()) {
            ws.tabUrls.add(url.trim());
        }
    }

    public synchronized void setNotes(String workspaceId, String notes) {
        Workspace ws = workspaces.get(workspaceId);
        if (ws != null) ws.notes = notes == null ? "" : notes;
    }

    public synchronized List<Workspace> list() {
        return Collections.unmodifiableList(new ArrayList<>(workspaces.values()));
    }

    public synchronized String exportMarkdown(String workspaceId) {
        Workspace ws = workspaces.get(workspaceId);
        if (ws == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(ws.name).append("\n\n");
        sb.append("Profile: `").append(ws.profileId).append("`\n\n");
        if (!ws.tabUrls.isEmpty()) {
            sb.append("## Saved Tabs\n");
            for (String u : ws.tabUrls) sb.append("- ").append(u).append('\n');
            sb.append('\n');
        }
        if (!ws.notes.trim().isEmpty()) {
            sb.append("## Notes\n").append(ws.notes.trim()).append('\n');
        }
        return sb.toString();
    }
}
