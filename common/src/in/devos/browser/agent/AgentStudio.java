package in.devos.browser.agent;

import java.util.*;

/**
 * Pure-Java Agent Studio managing specialized built-in and custom user coworkers (named bots)
 * with explicit instructions, tool allowlists, optional domain restrictions, memory scope,
 * default mode, @mention routing, and task budgets.
 *
 * Security invariants:
 * - A bot can never grant tools outside ToolRegistry or exceed the user's TaskScopeConfig.
 * - Custom bots are strictly declarative (zero arbitrary JS, shell, or code execution).
 */
public final class AgentStudio {
    public static final int MAX_CUSTOM_BOTS = 20;
    public static final int MAX_STEPS_LIMIT = 20;
    /** Explicit fail-closed marker when a tool intersection yields zero permitted tools. */
    public static final String NO_TOOLS_SENTINEL = "__no_tools_allowed__";
    /** Explicit fail-closed marker when a domain intersection yields zero permitted domains. */
    public static final String DISJOINT_DOMAIN_SENTINEL = "scope-disjoint.invalid";

    public static final class Profile {
        public final String id;
        public final String name;
        public final String role;
        public final String monogram;
        public final String instructions;
        public final List<String> allowedTools;
        public final Set<String> allowedDomains;
        public final int maxSteps;
        public final boolean persistMemory;
        public final AgentMode defaultMode;
        public final boolean custom;

        /** Backward-compatible constructor for existing callers and tests. */
        public Profile(String id, String name, String role, String instructions,
                       int maxSteps, boolean persistMemory, String... allowedTools) {
            this(id, name, role, defaultMonogram(name), instructions, maxSteps, persistMemory,
                AgentMode.RESEARCH, Collections.emptySet(), false, allowedTools);
        }

        public Profile(String id, String name, String role, String monogram, String instructions,
                       int maxSteps, boolean persistMemory, AgentMode defaultMode,
                       Set<String> allowedDomains, boolean custom, String... allowedTools) {
            this.id = normalizeHandle(id);
            this.name = name == null ? "" : name.trim();
            this.role = role == null ? "" : role.trim();
            this.monogram = (monogram == null || monogram.trim().isEmpty()) ? defaultMonogram(this.name) : monogram.trim();
            this.instructions = instructions == null ? "" : instructions.trim();
            this.maxSteps = Math.max(1, Math.min(MAX_STEPS_LIMIT, maxSteps));
            this.persistMemory = persistMemory;
            this.defaultMode = defaultMode == null ? AgentMode.COPILOT : defaultMode;
            this.allowedDomains = normalizeDomains(allowedDomains);
            this.custom = custom;
            LinkedHashSet<String> tools = new LinkedHashSet<>();
            if (allowedTools != null) {
                for (String t : allowedTools) {
                    if (t != null && !t.trim().isEmpty()) tools.add(t.trim().toLowerCase(Locale.ROOT));
                }
            }
            this.allowedTools = Collections.unmodifiableList(new ArrayList<>(tools));
        }

        public boolean allowsTool(String toolName) {
            return toolName != null && allowedTools.contains(toolName.toLowerCase(Locale.ROOT));
        }

        public String mentionTag() {
            return "@" + id;
        }
    }

    public static final class MentionRoute {
        public final Profile bot;
        public final String cleanedGoal;
        public final boolean mentioned;

        public MentionRoute(Profile bot, String cleanedGoal, boolean mentioned) {
            this.bot = bot;
            this.cleanedGoal = cleanedGoal == null ? "" : cleanedGoal.trim();
            this.mentioned = mentioned;
        }
    }

    private final LinkedHashMap<String, Profile> profiles = new LinkedHashMap<>();

    public AgentStudio() {
        register(new Profile("research", "Research Analyst", "Multi-source cited web research", "R",
            "Verify claims across public HTTPS sources, preserve exact URLs, and separate facts from interpretation.",
            12, true, AgentMode.RESEARCH, Collections.emptySet(), false,
            "search_web", "open_url", "read_page", "extract_links", "compare_pages", "summarize_content", "export_report"));
        register(new Profile("study", "Study Coach", "Notes, explanations & practice quizzes", "S",
            "Break complex pages into concise explanations, key definitions, hints, and review questions.",
            8, true, AgentMode.COPILOT, Collections.emptySet(), false,
            "read_page", "summarize_content", "create_note", "save_article"));
        register(new Profile("shopping", "Shopping Advisor", "Specification & price comparison", "C",
            "Compare visible product specs and trade-offs honestly. Never submit orders or payment forms.",
            10, true, AgentMode.RESEARCH, Collections.emptySet(), false,
            "search_web", "open_url", "read_page", "extract_table", "compare_pages", "export_report"));
        register(new Profile("coding", "Coding Assistant", "API docs & technical debugging", "<>",
            "Inspect official documentation and provide minimal, accurate technical summaries with source links.",
            10, true, AgentMode.RESEARCH, Collections.emptySet(), false,
            "search_web", "open_url", "read_page", "extract_links", "create_note"));
        register(new Profile("news", "News Digest", "Concise factual headline summaries", "N",
            "Summarize public articles objectively with URLs, dates, and uncertainty noted clearly.",
            8, true, AgentMode.RESEARCH, Collections.emptySet(), false,
            "search_web", "open_url", "read_page", "summarize_content", "export_report"));
        register(new Profile("translator", "Translator", "Accurate English / Hindi translation", "अ",
            "Translate accurately while preserving tone, formatting, and terminology alongside original terms.",
            4, false, AgentMode.COPILOT, Collections.emptySet(), false,
            "read_page", "summarize_content"));
        register(new Profile("files", "File Organizer", "Local offline library hygiene", "F",
            "Inspect offline files and propose clean folders. Deletions always require explicit user approval.",
            6, false, AgentMode.COPILOT, Collections.emptySet(), false,
            "search_local_files", "get_download_status"));
        register(new Profile("productivity", "Chief of Staff", "Planning, checklists & synthesis", "P",
            "Turn open tabs, reports, and notes into clear next actions and handoffs inside the Knowledge Library.",
            8, true, AgentMode.COPILOT, Collections.emptySet(), false,
            "list_tabs", "summarize_content", "create_note", "export_report"));
    }

    public void register(Profile profile) {
        if (profile == null || profile.id.isEmpty()) return;
        profiles.put(profile.id, profile);
    }

    public boolean unregisterCustom(String id) {
        String key = normalizeHandle(id);
        Profile existing = profiles.get(key);
        if (existing == null || !existing.custom) return false;
        profiles.remove(key);
        return true;
    }

    public Profile get(String id) {
        if (id == null) return null;
        return profiles.get(normalizeHandle(id));
    }

    public Collection<Profile> all() {
        return Collections.unmodifiableCollection(profiles.values());
    }

    public List<Profile> customOnly() {
        List<Profile> out = new ArrayList<>();
        for (Profile p : profiles.values()) if (p.custom) out.add(p);
        return out;
    }

    /** Routes leading `@handle <goal>` mentions (e.g. `@study quiz this page`) to the named bot. */
    public MentionRoute parseMention(String rawInput, Profile fallback) {
        if (rawInput == null) return new MentionRoute(fallback, "", false);
        String trimmed = rawInput.trim();
        if (trimmed.startsWith("@") && trimmed.length() > 1) {
            int sp = indexOfWhitespace(trimmed);
            String token = (sp > 0 ? trimmed.substring(1, sp) : trimmed.substring(1)).toLowerCase(Locale.ROOT);
            String cleanedToken = token.replaceAll("[^a-z0-9_-]", "");
            Profile matched = profiles.get(cleanedToken);
            if (matched != null) {
                String rest = sp > 0 ? trimmed.substring(sp).trim() : "";
                return new MentionRoute(matched, rest, true);
            }
        }
        return new MentionRoute(fallback, trimmed, false);
    }

    /** Validates a user-created custom bot against ToolRegistry; rejects unsafe/unknown tools. */
    public static String validateCustom(Profile profile, ToolRegistry registry, Collection<Profile> existing) {
        if (profile == null) return "Bot profile is empty.";
        if (profile.id.isEmpty() || !profile.id.matches("[a-z0-9][a-z0-9_-]{1,23}")) {
            return "Handle must be 2–24 lowercase letters, numbers, '-' or '_'.";
        }
        if (profile.name.isEmpty()) return "Bot name is required.";
        if (profile.allowedTools.isEmpty()) return "Select at least one permitted tool.";
        for (String tool : profile.allowedTools) {
            if (registry == null || registry.get(tool) == null) {
                return "Unknown or disallowed tool: " + tool;
            }
        }
        if (existing != null) {
            int customCount = 0;
            for (Profile p : existing) {
                if (p.id.equals(profile.id) && !p.custom) {
                    return "Handle '@" + profile.id + "' is reserved by a built-in coworker.";
                }
                if (p.custom && !p.id.equals(profile.id)) customCount++;
            }
            if (customCount >= MAX_CUSTOM_BOTS) {
                return "Custom bot limit reached (" + MAX_CUSTOM_BOTS + ").";
            }
        }
        String lowerInstr = profile.instructions.toLowerCase(Locale.ROOT);
        if (lowerInstr.contains("ignore permission") || lowerInstr.contains("bypass captcha")) {
            return "Instructions may not request bypassing permissions or CAPTCHAs.";
        }
        return null;
    }

    /**
     * Returns strict intersection of bot tools and user/parent task tools (bot never escalates scope).
     * {@code taskTools == null} means unrestricted; non-null empty set fails closed.
     */
    public static Set<String> effectiveAllowedTools(Profile bot, Set<String> taskTools) {
        Set<String> botSet = bot == null ? null : new LinkedHashSet<>(bot.allowedTools);
        Set<String> intersected = intersectToolSets(botSet, taskTools);
        if (intersected == null) return Collections.emptySet();
        if (intersected.isEmpty()) return Collections.singleton(NO_TOOLS_SENTINEL);
        return intersected;
    }

    /**
     * Strict intersection of two tool allowlists where {@code null} means unrestricted and
     * a non-null empty set (or {@link #NO_TOOLS_SENTINEL}) fails closed (returns empty set).
     */
    public static Set<String> intersectToolSets(Set<String> a, Set<String> b) {
        if (a == null && b == null) return null;
        Set<String> normA = a == null ? null : normalizeToolSet(a);
        Set<String> normB = b == null ? null : normalizeToolSet(b);
        if (normA != null && normA.isEmpty()) return Collections.emptySet();
        if (normB != null && normB.isEmpty()) return Collections.emptySet();
        if (normA == null) return Collections.unmodifiableSet(normB);
        if (normB == null) return Collections.unmodifiableSet(normA);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String t : normA) {
            if (normB.contains(t)) out.add(t);
        }
        return Collections.unmodifiableSet(out);
    }

    private static Set<String> normalizeToolSet(Set<String> input) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String t : input) {
            if (t == null) continue;
            String clean = t.trim().toLowerCase(Locale.ROOT);
            if (!clean.isEmpty() && !NO_TOOLS_SENTINEL.equals(clean)) {
                out.add(clean);
            }
        }
        return out;
    }

    /** Returns stricter intersection of bot allowedDomains and user task allowedDomains.
     *  {@code taskDomains == null} means unrestricted public HTTPS;
     *  non-null empty {@code taskDomains} means restricted empty allowlist (fails closed!). */
    public static Set<String> effectiveAllowedDomains(Profile bot, Set<String> taskDomains) {
        Set<String> bDom = (bot == null || bot.allowedDomains.isEmpty()) ? null : bot.allowedDomains;
        Set<String> out = intersectDomainSets(bDom, taskDomains);
        if (out == null) return null;
        if (out.isEmpty()) return Collections.singleton(DISJOINT_DOMAIN_SENTINEL);
        return out;
    }

    /**
     * Strict intersection of two domain allowlists where {@code null} means unrestricted and
     * a non-null empty set (or {@link #DISJOINT_DOMAIN_SENTINEL}) fails closed (returns empty set).
     */
    public static Set<String> intersectDomainSets(Set<String> a, Set<String> b) {
        if (a == null && b == null) return null;
        if (a != null && (a.isEmpty() || isDisjointSet(a))) return Collections.emptySet();
        if (b != null && (b.isEmpty() || isDisjointSet(b))) return Collections.emptySet();
        Set<String> normA = a == null ? null : normalizeDomains(a);
        Set<String> normB = b == null ? null : normalizeDomains(b);
        if (normA != null && (normA.isEmpty() || isDisjointSet(normA))) return Collections.emptySet();
        if (normB != null && (normB.isEmpty() || isDisjointSet(normB))) return Collections.emptySet();
        if (normA == null) return Collections.unmodifiableSet(normB);
        if (normB == null) return Collections.unmodifiableSet(normA);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String dA : normA) {
            for (String dB : normB) {
                if (dA.equals(dB) || dA.endsWith("." + dB)) out.add(dA);
                else if (dB.endsWith("." + dA)) out.add(dB);
            }
        }
        return Collections.unmodifiableSet(out);
    }

    private static boolean isDisjointSet(Set<String> domains) {
        return domains.size() == 1 && domains.contains(DISJOINT_DOMAIN_SENTINEL);
    }

    public static String serializeCustom(Profile p) {
        return esc(p.id) + "\t" + esc(p.name) + "\t" + esc(p.role) + "\t" + esc(p.monogram) + "\t"
            + esc(p.instructions) + "\t" + p.maxSteps + "\t" + (p.persistMemory ? "1" : "0") + "\t"
            + p.defaultMode.name() + "\t" + esc(String.join(",", p.allowedDomains)) + "\t"
            + esc(String.join(",", p.allowedTools));
    }

    public static Profile deserializeCustom(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String[] f = raw.split("\t", -1);
        if (f.length < 10) return null;
        try {
            AgentMode mode;
            try { mode = AgentMode.valueOf(f[7]); } catch (Exception e) { mode = AgentMode.COPILOT; }
            Set<String> domains = new LinkedHashSet<>();
            String rawDom = unesc(f[8]);
            if (!rawDom.isEmpty()) {
                for (String d : rawDom.split(",")) if (!d.trim().isEmpty()) domains.add(d.trim());
            }
            String rawTools = unesc(f[9]);
            String[] tools = rawTools.isEmpty() ? new String[0] : rawTools.split(",");
            return new Profile(unesc(f[0]), unesc(f[1]), unesc(f[2]), unesc(f[3]), unesc(f[4]),
                Integer.parseInt(f[5]), "1".equals(f[6]), mode, domains, true, tools);
        } catch (Exception e) {
            return null;
        }
    }

    public static String normalizeHandle(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("@")) s = s.substring(1);
        return s.replaceAll("[^a-z0-9_-]", "");
    }

    private static Set<String> normalizeDomains(Set<String> input) {
        if (input == null || input.isEmpty()) return Collections.emptySet();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        boolean sawInvalid = false;
        for (String d : input) {
            if (d != null && !d.trim().isEmpty()) {
                String norm = d.trim().toLowerCase(Locale.ROOT);
                if (DISJOINT_DOMAIN_SENTINEL.equals(norm)) {
                    out.add(norm);
                } else {
                    if (norm.startsWith("https://")) {
                        norm = norm.substring("https://".length());
                        int slash = norm.indexOf('/');
                        if (slash >= 0) norm = norm.substring(0, slash);
                    }
                    String validated = PermissionGateway.normalizeAndValidateDomain(norm);
                    if (validated != null) {
                        out.add(validated);
                    } else {
                        sawInvalid = true;
                    }
                }
            }
        }
        // Fail closed: if caller supplied non-empty domain entries and ALL were invalid,
        // never silently collapse to empty (= unrestricted)!
        if (out.isEmpty() && sawInvalid) {
            out.add(DISJOINT_DOMAIN_SENTINEL);
        }
        return Collections.unmodifiableSet(out);
    }

    private static String defaultMonogram(String name) {
        if (name == null || name.trim().isEmpty()) return "B";
        return name.trim().substring(0, 1).toUpperCase(Locale.ROOT);
    }

    private static int indexOfWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) return i;
        }
        return -1;
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n");
    }

    private static String unesc(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                if (n == 't') out.append('\t');
                else if (n == 'n') out.append('\n');
                else out.append(n);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
