package in.devos.browser.agent;

import java.util.*;

/**
 * Pure-Java declarative skill registry.
 * Skills contain instructions and an explicit allowlist of approved native tools.
 * Imported skills are never treated as trusted executable code.
 */
public final class SkillRegistry {
    public static final class Skill {
        public final String id;
        public final String name;
        public final String description;
        public final String instruction;
        public final List<String> allowedTools;

        public Skill(String id, String name, String description, String instruction, String... allowedTools) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.instruction = instruction;
            this.allowedTools = Collections.unmodifiableList(Arrays.asList(allowedTools));
        }
    }

    private final LinkedHashMap<String, Skill> skills = new LinkedHashMap<>();

    public SkillRegistry() {
        register(new Skill("web_research", "Web Research", "Search, inspect sources, and build a cited report",
            "Search the web, verify claims across multiple public HTTPS sources, and export a cited markdown report.",
            "search_web", "open_url", "read_page", "extract_links", "compare_pages", "summarize_content", "export_report"));
        register(new Skill("shopping_compare", "Shopping Comparison", "Compare specs, prices, and trade-offs across pages",
            "Compare product pages using visible specifications and prices. Never place orders or submit forms without approval.",
            "search_web", "open_url", "read_page", "extract_table", "compare_pages", "export_report"));
        register(new Skill("study_assistant", "Study Assistant", "Turn webpages into concise study notes and flashcards",
            "Extract key concepts, definitions, and Q&A flashcards from the active page and save to Knowledge Library.",
            "read_page", "summarize_content", "create_note", "save_article"));
        register(new Skill("news_research", "News Research", "Digest public news articles with source timestamps",
            "Read headlines and summaries from public HTTPS news sources, distinguishing facts from commentary.",
            "search_web", "open_url", "read_page", "summarize_content", "export_report"));
        register(new Skill("coding_research", "Coding Research", "Inspect docs and technical references",
            "Read technical documentation, extract code signatures, and summarize solutions with citations.",
            "search_web", "open_url", "read_page", "extract_links", "create_note"));
        register(new Skill("doc_analysis", "Document Analysis", "Analyze saved articles and notes locally",
            "Summarize, cross-reference, and extract key entities from user-approved local documents.",
            "search_local_files", "read_page", "summarize_content", "create_note"));
        register(new Skill("file_org", "File Organization", "Inspect saved offline files and suggest folders",
            "Search offline files and suggest clean folder names. Always ask approval before deleting any file.",
            "search_local_files", "get_download_status"));
        register(new Skill("travel_research", "Travel Research", "Compare routes, attractions, and itineraries",
            "Compile public travel information with source links. Never make bookings or payments.",
            "search_web", "open_url", "read_page", "compare_pages", "export_report"));
        register(new Skill("site_monitor", "Website Monitoring", "Check a public HTTPS page for key changes",
            "Read a public page and summarize notable content or release updates.",
            "open_url", "read_page", "summarize_content", "create_note"));
        register(new Skill("download_mgr", "Download Management", "Inspect download status and suggest retries",
            "Check active and completed downloads. Any new download requires explicit user approval.",
            "get_download_status", "request_download"));
        register(new Skill("productivity", "Personal Productivity", "Draft structured plans, checklists, and summaries",
            "Create clear, actionable notes and checklists inside the local Knowledge Library.",
            "list_tabs", "summarize_content", "create_note"));
    }

    public void register(Skill skill) {
        skills.put(skill.id, skill);
    }

    public Skill get(String id) {
        return skills.get(id);
    }

    public Collection<Skill> all() {
        return Collections.unmodifiableCollection(skills.values());
    }
}
