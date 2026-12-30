package in.devos.browser.ui;

import java.util.*;

/**
 * Centralized Feature Registry driving menus, search discovery, and honest
 * maturity badges (LIVE / BETA / ALPHA) across browserOS.
 */
public final class FeatureRegistry {
    public enum Stage {
        LIVE("LIVE", 0xff10b981),
        BETA("BETA", Theme.BRAND_ORANGE),
        ALPHA("ALPHA", Theme.BRAND_CYAN);

        public final String label;
        public final int color;
        Stage(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    public static final class Feature {
        public final String id;
        public final String categoryEn, categoryHi;
        public final String nameEn, nameHi;
        public final String descEn, descHi;
        public final String icon;
        public final int color;
        public final String keywords;
        public final boolean requiresPage;
        public final boolean regularOnly;
        public final Stage stage;

        public Feature(String id, String catEn, String catHi, String nameEn, String nameHi,
                       String descEn, String descHi, String icon, int color, String keywords,
                       boolean requiresPage, boolean regularOnly, Stage stage) {
            this.id = id;
            this.categoryEn = catEn;
            this.categoryHi = catHi;
            this.nameEn = nameEn;
            this.nameHi = nameHi;
            this.descEn = descEn;
            this.descHi = descHi;
            this.icon = icon;
            this.color = color;
            this.keywords = keywords.toLowerCase(Locale.ROOT);
            this.requiresPage = requiresPage;
            this.regularOnly = regularOnly;
            this.stage = stage;
        }

        public String category(boolean hindi) { return hindi ? categoryHi : categoryEn; }
        public String name(boolean hindi) { return hindi ? nameHi : nameEn; }
        public String desc(boolean hindi) { return hindi ? descHi : descEn; }

        public boolean matches(String query) {
            if (query == null || query.trim().isEmpty()) return true;
            String q = query.trim().toLowerCase(Locale.ROOT);
            return nameEn.toLowerCase(Locale.ROOT).contains(q)
                || nameHi.toLowerCase(Locale.ROOT).contains(q)
                || descEn.toLowerCase(Locale.ROOT).contains(q)
                || stage.label.toLowerCase(Locale.ROOT).contains(q)
                || keywords.contains(q);
        }
    }

    public static final List<Feature> FEATURES = Collections.unmodifiableList(Arrays.asList(
        // This Page
        new Feature("page_summarize", "This Page", "यह पेज", "Page Actions & AI Helper", "पेज क्रियाएँ व AI सहायक",
            "Summarize, explain simply, translate, read aloud, key details, study quiz & explain form", "सारांश, सरल भाषा, सुनें, अनुवाद, विवरण व फ़ॉर्म सहायता",
            "assistant", Theme.BRAND_ORANGE, "summarize ask ai page explain quick sheet translate read aloud listen tts key dates fees form quiz learning study video captions", true, false, Stage.BETA),
        new Feature("page_player", "This Page", "यह पेज", "Video Player", "वीडियो प्लेयर",
            "Multi-source HLS/MP4 sniffer with gestures, PiP, subtitles & save", "ऑटो-रोटेट, जेस्चर व डाउनलोड प्लेयर",
            "play", Theme.BRAND_ORANGE, "video watch stream hls mp4 webm pip captions rotate sniff", true, false, Stage.LIVE),
        new Feature("page_dark", "This Page", "यह पेज", "Dark Pages", "डार्क पेज",
            "1-tap dark reading CSS for HTTPS websites", "वेबसाइट के लिए 1-टैप डार्क पेज मोड",
            "shield", Theme.BRAND_CYAN, "dark pages website dark mode night reading css eye comfort", false, false, Stage.LIVE),
        new Feature("page_datasaver", "This Page", "यह पेज", "Data Saver (No Images)", "डेटा सेवर (बिना इमेज)",
            "Browse faster by blocking webpage images", "तेज़ ब्राउज़िंग व डेटा बचत",
            "download", 0xff10b981, "data saver no image fast mode uc lite", false, false, Stage.LIVE),
        new Feature("page_zoom", "This Page", "यह पेज", "Text Size / Zoom", "फ़ॉन्ट आकार / ज़ूम",
            "Adjust webpage text zoom (85%–150%) for comfort", "वेबपेज टेक्स्ट ज़ूम बदलें",
            "search", Theme.BRAND_CYAN, "zoom text font size accessibility read", true, false, Stage.LIVE),
        new Feature("page_share_clean", "This Page", "यह पेज", "Share Clean Link", "साफ़ लिंक शेयर करें",
            "Brave-style share with tracking params stripped", "ट्रैकिंग पैरामीटर हटाकर शेयर करें",
            "globe", 0xff10b981, "share clean url copy strip utm fbclid brave", true, false, Stage.LIVE),
        new Feature("page_find", "This Page", "यह पेज", "Find in Page", "पेज पर खोजें",
            "Highlight matching text on the current webpage", "वर्तमान पेज पर शब्द खोजें",
            "search", Theme.BRAND_CYAN, "find search text ctrl+f", true, false, Stage.LIVE),
        new Feature("page_reader", "This Page", "यह पेज", "Reader Mode", "रीडर मोड",
            "Paper/Sepia/Dark/Obsidian themes, reading time, A-/A+ & AI summary", "बिना विज्ञापन व झंझट के साफ़ लेख पढ़ें",
            "book", 0xff10b981, "reader mode article clean text read focus safari firefox sepia obsidian", true, false, Stage.LIVE),
        new Feature("page_duplicate", "This Page", "यह पेज", "Duplicate Tab", "टैब डुप्लिकेट करें",
            "Open a copy of the current tab in a new tab", "वर्तमान टैब की एक और कॉपी खोलें",
            "plus", Theme.BRAND_ORANGE, "duplicate clone copy tab", true, false, Stage.LIVE),
        new Feature("page_pin", "This Page", "यह पेज", "Pin / Unpin Tab", "टैब पिन / अनपिन करें",
            "Keep important tabs pinned at the top of your tab switcher", "ज़रूरी टैब को पिन करके सुरक्षित रखें",
            "lock", Theme.BRAND_CYAN, "pin unpin protect tab", true, false, Stage.LIVE),
        new Feature("page_desktop", "This Page", "यह पेज", "Desktop / Mobile Site", "डेस्कटॉप / मोबाइल साइट",
            "Switch desktop user-agent layout for this tab", "इस टैब का लेआउट बदलें",
            "globe", 0xff708090, "desktop mobile ua user agent", true, false, Stage.LIVE),
        new Feature("page_clip", "This Page", "यह पेज", "Save Article Offline", "लेख ऑफ़लाइन सहेजें",
            "Save page text into your searchable Knowledge Library", "नॉलेज लाइब्रेरी में सहेजें",
            "book", 0xff10b981, "offline save clip read article", true, true, Stage.LIVE),
        new Feature("page_pdf", "This Page", "यह पेज", "Print / Save PDF", "प्रिंट / PDF सहेजें",
            "Export this webpage using Android Print to PDF", "PDF के रूप में सहेजें",
            "download", 0xff708090, "print pdf export save", true, true, Stage.LIVE),
        new Feature("page_bookmark", "This Page", "यह पेज", "Save / Remove Bookmark", "बुकमार्क जोड़ें / हटाएँ",
            "Bookmark or unbookmark the current HTTPS URL", "बुकमार्क सहेजें या हटाएँ",
            "bookmark", Theme.BRAND_RED, "bookmark star favorite save url", true, true, Stage.LIVE),
        new Feature("page_reload", "This Page", "यह पेज", "Reload Page", "पेज फिर लोड करें",
            "Refresh the active browser tab", "टैब रीफ़्रेश करें",
            "reload", 0xff708090, "reload refresh", true, false, Stage.LIVE),
        new Feature("page_close", "This Page", "यह पेज", "Close Tab", "टैब बंद करें",
            "Close tab and save URL to recently closed list", "टैब बंद करें",
            "close", Theme.BRAND_RED, "close tab exit", true, false, Stage.LIVE),

        // AI & Local Models
        new Feature("local_models", "AI & Local Models", "AI और लोकल मॉडल", "Local AI Models", "लोकल AI मॉडल",
            "Download GGUF models in background & run directly in-app", "बैकग्राउंड डाउनलोड करें और सीधे ऐप में चलाएँ",
            "assistant", Theme.BRAND_RED, "qwen llama smollm gguf offline local model ai download plug play", false, false, Stage.BETA),
        new Feature("chat_tabs", "AI & Local Models", "AI और लोकल मॉडल", "Chat With Open Tabs", "खुले टैब से चैट करें",
            "AI assistance across all open browser tabs", "सभी खुले टैब की तुलना व प्रश्नोत्तर",
            "assistant", Theme.BRAND_CYAN, "tabs compare synthesis multi-tab chat", false, false, Stage.BETA),
        new Feature("classic_ai", "AI & Local Models", "AI और लोकल मॉडल", "Ask browserOS", "browserOS से पूछें",
            "Chat with built-in local AI, offline search, or BYOK keys", "लोकल AI या अपनी API कुंजी से चैट करें",
            "assistant", 0xff10b981, "chat ask grok gemini openai claude byok api key local", false, false, Stage.BETA),
        new Feature("ai_hub", "AI & Local Models", "AI और लोकल मॉडल", "AI Workspace", "AI कार्यक्षेत्र",
            "Pulse, Studio (8 agents), Skills (11), Dev Tools & Lab", "पल्स, स्टूडियो, कौशल और लैब",
            "assistant", Theme.BRAND_ORANGE, "ai workspace pulse studio skills lab", false, false, Stage.BETA),
        new Feature("agent", "AI & Local Models", "AI और लोकल मॉडल", "browserOS Agent", "browserOS एजेंट",
            "Autonomous browser research tasks with @bot routing & approvals", "अनुमति-आधारित स्वायत्त शोध एजेंट व @बॉट रूटिंग",
            "globe", Theme.BRAND_CYAN, "agent autonomous research task bot mention handoff", false, false, Stage.BETA),
        new Feature("bot_team", "AI & Local Models", "AI और लोकल मॉडल", "Bot Team & Mission Board", "बॉट टीम व मिशन बोर्ड",
            "Named AI coworkers, custom bots, scoped memory, handoffs & missions", "नाम वाले AI सहयोगी, कस्टम बॉट, मेमोरी व मिशन बोर्ड",
            "assistant", Theme.BRAND_RED, "bot team coworkers grok alternative studio custom memory handoff mission @research @study", false, false, Stage.BETA),
        new Feature("workflow_studio", "AI & Local Models", "AI और लोकल मॉडल", "Automation Studio", "ऑटोमेशन स्टूडियो",
            "Declarative workflows with dry-run, live runner & approval checkpoints", "ड्राई-रन, लाइव रन और अनुमति चेकपॉइंट वर्कफ़्लो",
            "plus", Theme.BRAND_ORANGE, "automation workflow flow schedule trigger template live checkpoint", false, true, Stage.BETA),
        new Feature("agent_inbox", "AI & Local Models", "AI और लोकल मॉडल", "Agent Inbox", "एजेंट इनबॉक्स",
            "Reports, simulations, alerts & pending approvals", "रिपोर्ट, सिमुलेशन व अलर्ट",
            "news", Theme.BRAND_RED, "inbox alerts reports approvals notifications", false, true, Stage.BETA),
        new Feature("mcp", "AI & Local Models", "AI और लोकल मॉडल", "External Tools (MCP)", "बाहरी टूल्स (MCP)",
            "Opt-in HTTPS MCP servers with DNS pinning & Keystore auth", "ऑप्ट-इन HTTPS MCP सर्वर जोड़ें",
            "plus", Theme.BRAND_CYAN, "mcp model context protocol external tools server", false, true, Stage.BETA),
        new Feature("knowledge", "AI & Local Models", "AI और लोकल मॉडल", "Collections, Compare & Checklists", "कलेक्शन, तुलना व चेकलिस्ट",
            "Saved pages, collections, side-by-side compare, goal checklists & page watches", "सहेजे लेख, तुलना, चेकलिस्ट और पेज वॉच",
            "book", Theme.BRAND_CYAN, "knowledge notes articles fts search rag collections projects compare checklist goals watch monitor", false, true, Stage.LIVE),

        // Extensions & Hub
        new Feature("extensions", "Extensions & Hub", "एक्सटेंशन व हब", "Extensions", "एक्सटेंशन",
            "6 built-in declarative extensions, ZIP import & API matrix", "6 बिल्ट-इन एक्सटेंशन और ZIP इंस्टॉल",
            "plus", Theme.BRAND_RED, "extension addon dark mode reader clipper zip crx plugin", false, false, Stage.LIVE),
        new Feature("hub", "Extensions & Hub", "एक्सटेंशन व हब", "browserOS Hub", "browserOS हब",
            "Unified local catalog for extensions, models, skills & themes", "एक्सटेंशन, मॉडल, कौशल और थीम",
            "globe", Theme.BRAND_CYAN, "hub marketplace catalog store discover", false, false, Stage.BETA),
        new Feature("devtools", "Extensions & Hub", "एक्सटेंशन व हब", "Developer Tools", "डेवलपर टूल्स",
            "Offline JSON formatter, SHA-256, Base64 & Regex tester", "ऑफ़लाइन डेवलपर उपयोगिताएँ",
            "plus", 0xff708090, "dev tools json base64 sha256 hash regex", false, false, Stage.LIVE),

        // Browse & Files
        new Feature("search", "Browse & Files", "ब्राउज़ और फ़ाइलें", "browserOS Search", "browserOS खोज",
            "Unified search across tabs, history, notes & web", "टैब, इतिहास, नोट्स और वेब खोजें",
            "search", Theme.BRAND_ORANGE, "search unified tabs history notes", false, false, Stage.BETA),
        new Feature("spaces", "Browse & Files", "ब्राउज़ और फ़ाइलें", "browserOS Spaces", "browserOS स्पेसेज़",
            "Logical Personal, Work, Study, or Research context", "लॉजिकल कार्यक्षेत्र चुनें",
            "globe", Theme.BRAND_CYAN, "spaces workspace personal work study research", false, false, Stage.ALPHA),
        new Feature("connectivity", "Browse & Files", "ब्राउज़ और फ़ाइलें", "Devices, Sync & Profiles", "डिवाइस, सिंक व प्रोफ़ाइल",
            "Drop/WebDAV rules & profile isolation details (live LAN/WebDAV sockets pending)", "ड्रॉप, सिंक नीति व प्रोफ़ाइल अलगाव (लाइव सिंक लंबित)",
            "globe", Theme.BRAND_CYAN, "drop localsend webdav sync backup mesh profiles isolation", false, false, Stage.ALPHA),
        new Feature("history", "Browse & Files", "ब्राउज़ और फ़ाइलें", "History", "इतिहास",
            "Search or clear previously visited HTTPS pages", "देखे गए पेज देखें या साफ़ करें",
            "reload", 0xff708090, "history recent visited", false, true, Stage.LIVE),
        new Feature("bookmarks", "Browse & Files", "ब्राउज़ और फ़ाइलें", "Bookmarks", "बुकमार्क",
            "Folders, favorites, edit, HTML import/export & JSON backup", "फ़ोल्डर, पसंदीदा, HTML आयात/निर्यात व JSON बैकअप",
            "bookmark", Theme.BRAND_RED, "bookmarks saved favorites folders import export html json", false, true, Stage.LIVE),
        new Feature("downloads", "Browse & Files", "ब्राउज़ और फ़ाइलें", "Downloads", "डाउनलोड",
            "Concurrent queue with pause/resume & HLS checkpointing", "सक्रिय और पूरे डाउनलोड",
            "download", Theme.BRAND_ORANGE, "downloads queue hls resume offline", false, true, Stage.LIVE),
        new Feature("files", "Browse & Files", "ब्राउज़ और फ़ाइलें", "My Files", "मेरी फ़ाइलें",
            "Folders, rename, search & share saved offline videos", "फ़ोल्डर, नाम बदलें व शेयर करें",
            "book", 0xff10b981, "files library folder rename share offline", false, true, Stage.LIVE),
        new Feature("play_link", "Browse & Files", "ब्राउज़ और फ़ाइलें", "Play Video Link", "वीडियो लिंक चलाएँ",
            "Open a public MP4 or HLS .m3u8 URL directly", "सीधा वीडियो लिंक चलाएँ",
            "play", Theme.BRAND_CYAN, "video link mp4 m3u8 hls stream", false, false, Stage.LIVE),

        // Privacy & Settings
        new Feature("check_link", "Privacy & App", "गोपनीयता व सेटिंग्स", "Check a Link (Scam Guard)", "लिंक जाँचें (धोखाधड़ी सुरक्षा)",
            "Check any WhatsApp/SMS link offline before opening it", "खोलने से पहले कोई भी संदिग्ध लिंक जाँचें",
            "shield", 0xff10b981, "check link scam phishing fishy otp kyc whatsapp sms gate parent family safe", false, false, Stage.LIVE),
        new Feature("privacy", "Privacy & App", "गोपनीयता व सेटिंग्स", "Privacy Shield", "प्राइवेसी शील्ड",
            "Block ads, trackers, popups, overlays & custom domains", "विज्ञापन, ट्रैकर व पॉपअप ब्लॉकर",
            "shield", 0xff10b981, "privacy ad blocker popup redirect filter hagezi shield brave uc overlay", false, false, Stage.LIVE),
        new Feature("private", "Privacy & App", "गोपनीयता व सेटिंग्स", "Private Browsing", "निजी ब्राउज़िंग",
            "Isolated :private process, disk wipe & screenshot lock", "अलग प्रक्रिया व स्क्रीनशॉट लॉक",
            "private_mode", Theme.BRAND_CYAN, "private incognito secret anonymous", false, false, Stage.LIVE),
        new Feature("settings", "Privacy & App", "गोपनीयता व सेटिंग्स", "Settings & Themes", "सेटिंग्स और थीम",
            "Obsidian AMOLED / Dark / Light themes & AI keys", "थीम, सर्च इंजन और API कुंजियाँ",
            "settings", Theme.BRAND_ORANGE, "settings theme amoled dark light accent search engine keys", false, false, Stage.LIVE),
        new Feature("language", "Privacy & App", "गोपनीयता व सेटिंग्स", "Language (EN / हिं)", "भाषा (EN / हिन्दी)",
            "Switch browserOS display language anytime", "ऐप की भाषा बदलें",
            "globe", 0xff708090, "language hindi english locale translate", false, false, Stage.LIVE),
        new Feature("help", "Privacy & App", "गोपनीयता व सेटिंग्स", "Help & Getting Started", "सहायता व गाइड",
            "Plain-language guides & replay welcome tour", "कैसे उपयोग करें — गाइड",
            "book", Theme.BRAND_CYAN, "help guide tutorial onboarding docs faq", false, false, Stage.LIVE)
    ));

    public static Feature find(String id) {
        if (id == null) return null;
        for (Feature f : FEATURES) {
            if (id.equals(f.id)) return f;
        }
        return null;
    }
}
