package in.devos.browser.agent;

import java.util.*;

/**
 * Pure-Java Agent Studio managing specialized built-in and custom user agents
 * with explicit instructions, tool permissions, memory scope, and task budgets.
 */
public final class AgentStudio {
    public static final class Profile {
        public final String id;
        public final String name;
        public final String role;
        public final String instructions;
        public final List<String> allowedTools;
        public final int maxSteps;
        public final boolean persistMemory;

        public Profile(String id, String name, String role, String instructions,
                       int maxSteps, boolean persistMemory, String... allowedTools) {
            this.id = id;
            this.name = name;
            this.role = role;
            this.instructions = instructions;
            this.maxSteps = Math.max(1, Math.min(20, maxSteps));
            this.persistMemory = persistMemory;
            this.allowedTools = Collections.unmodifiableList(Arrays.asList(allowedTools));
        }

        public boolean allowsTool(String toolName) {
            return allowedTools.contains(toolName);
        }
    }

    private final LinkedHashMap<String, Profile> profiles = new LinkedHashMap<>();

    public AgentStudio() {
        register(new Profile("research", "Research Analyst", "Multi-source cited web research",
            "Verify claims across public HTTPS sources and separate facts from interpretation.", 12, true,
            "search_web", "open_url", "read_page", "extract_links", "compare_pages", "summarize_content", "export_report"));
        register(new Profile("study", "Study Coach", "Notes, explanations, and quiz generation",
            "Break complex pages into concise explanations, key terms, and review questions.", 8, true,
            "read_page", "summarize_content", "create_note", "save_article"));
        register(new Profile("shopping", "Shopping Advisor", "Specification and price comparison",
            "Compare product specs and trade-offs. Never submit orders or payment forms.", 10, true,
            "search_web", "open_url", "read_page", "extract_table", "compare_pages", "export_report"));
        register(new Profile("coding", "Coding Assistant", "API docs and technical debugging",
            "Inspect official documentation and provide minimal, accurate technical summaries.", 10, true,
            "search_web", "open_url", "read_page", "extract_links", "create_note"));
        register(new Profile("news", "News Digest", "Concise factual headline summaries",
            "Summarize public articles objectively with URLs and retrieval dates.", 8, true,
            "search_web", "open_url", "read_page", "summarize_content", "export_report"));
        register(new Profile("translator", "Translator", "Accurate bilingual English/Hindi translation",
            "Translate accurately while preserving tone, formatting, and terminology.", 4, false,
            "read_page", "summarize_content"));
        register(new Profile("files", "File Organizer", "Local offline library hygiene",
            "Inspect offline files and propose clean folders. Deletions always require approval.", 6, false,
            "search_local_files", "get_download_status"));
        register(new Profile("productivity", "Personal Assistant", "Planning, checklists, and synthesis",
            "Turn open tabs and notes into clear next actions inside the Knowledge Library.", 8, true,
            "list_tabs", "summarize_content", "create_note"));
    }

    public void register(Profile profile) {
        profiles.put(profile.id, profile);
    }

    public Profile get(String id) {
        return profiles.get(id);
    }

    public Collection<Profile> all() {
        return Collections.unmodifiableCollection(profiles.values());
    }
}
