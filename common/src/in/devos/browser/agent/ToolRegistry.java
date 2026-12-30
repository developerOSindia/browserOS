package in.devos.browser.agent;

import java.util.*;

/**
 * Registry of schema-validated native browser agent tools.
 * Arbitrary JavaScript execution, password/cookie access, and shell commands are intentionally absent.
 */
public final class ToolRegistry {
    private final LinkedHashMap<String, AgentTool> tools = new LinkedHashMap<>();

    public ToolRegistry() {
        register(new AgentTool("search_web", "Search the web using the configured privacy search engine", RiskLevel.LOW, "query"));
        register(new AgentTool("open_url", "Open a public HTTPS URL in the browser", RiskLevel.LOW, "url"));
        register(new AgentTool("list_tabs", "List open tab titles and URLs", RiskLevel.LOW));
        register(new AgentTool("read_page", "Read visible text excerpt from the current page", RiskLevel.LOW));
        register(new AgentTool("observe_dom", "Inspect visible interactive elements with numeric IDs (skips passwords/hidden)", RiskLevel.LOW));
        register(new AgentTool("scroll_page", "Scroll the current page up or down", RiskLevel.LOW, "direction"));
        register(new AgentTool("go_back", "Go back to the previous page in the active tab", RiskLevel.LOW));
        register(new AgentTool("switch_tab", "Switch to an open tab by 1-based index", RiskLevel.LOW, "index"));
        register(new AgentTool("open_new_tab", "Open a public HTTPS URL in a new tab", RiskLevel.LOW, "url"));
        register(new AgentTool("click_element", "Click a visible element by numeric ID from observe_dom (always requires approval)", RiskLevel.HIGH, "id"));
        register(new AgentTool("extract_links", "Extract public HTTPS links from the current page", RiskLevel.LOW));
        register(new AgentTool("extract_table", "Extract structured table rows from the current page", RiskLevel.LOW));
        register(new AgentTool("compare_pages", "Compare collected evidence across visited pages", RiskLevel.LOW));
        register(new AgentTool("summarize_content", "Summarize collected evidence for the user goal", RiskLevel.LOW));
        register(new AgentTool("create_note", "Save a note into the local Knowledge Library", RiskLevel.MEDIUM, "title", "body"));
        register(new AgentTool("save_article", "Save the current page into the Knowledge Library", RiskLevel.MEDIUM));
        register(new AgentTool("search_local_files", "Search saved offline files by name or folder", RiskLevel.LOW, "query"));
        register(new AgentTool("get_download_status", "Inspect active and completed downloads", RiskLevel.LOW));
        register(new AgentTool("request_download", "Request downloading a public HTTPS video/file (always requires approval)", RiskLevel.HIGH, "url"));
        register(new AgentTool("fill_form_field", "Fill a visible form field (always requires approval)", RiskLevel.HIGH, "field", "value"));
        register(new AgentTool("submit_form", "Submit a form on a webpage (always requires approval)", RiskLevel.HIGH));
        register(new AgentTool("delete_file", "Delete a saved offline file (always requires approval)", RiskLevel.HIGH, "name"));
        register(new AgentTool("export_report", "Export the final research report into Knowledge Library", RiskLevel.MEDIUM, "title"));
    }

    public void register(AgentTool tool) {
        tools.put(tool.name, tool);
    }

    public AgentTool get(String name) {
        return name == null ? null : tools.get(name);
    }

    public Collection<AgentTool> all() {
        return Collections.unmodifiableCollection(tools.values());
    }

    public String describeForPlanner() {
        StringBuilder sb = new StringBuilder();
        for (AgentTool t : tools.values()) {
            sb.append("- ").append(t.name)
                .append(" [").append(t.riskLevel).append("]: ").append(t.description);
            if (!t.requiredParams.isEmpty()) {
                sb.append(" (required: ").append(String.join(", ", t.requiredParams)).append(")");
            }
            sb.append('\n');
        }
        return sb.toString();
    }
}
