package in.devos.browser.extensions.api;

import in.devos.browser.agent.RiskLevel;

/**
 * Deny-by-default permission catalog for browserOS extensions.
 */
public enum ExtensionPermission {
    ACTIVE_TAB("activeTab", RiskLevel.LOW,
        "Access the current tab when you invoke the extension",
        "उपयोग करने पर वर्तमान टैब की जानकारी पढ़ें"),
    STORAGE("storage", RiskLevel.LOW,
        "Store isolated extension settings locally",
        "एक्सटेंशन की सेटिंग्स स्थानीय रूप से सहेजें"),
    DECLARATIVE_NET_REQUEST("declarativeNetRequest", RiskLevel.LOW,
        "Add domain blocking rules to the privacy filter",
        "गोपनीयता फ़िल्टर में डोमेन नियम जोड़ें"),
    BOOKMARKS("bookmarks", RiskLevel.MEDIUM,
        "Read or add bookmarks with your approval",
        "बुकमार्क पढ़ें या जोड़ें"),
    HISTORY("history", RiskLevel.MEDIUM,
        "Read browsing history (never private sessions)",
        "ब्राउज़िंग इतिहास पढ़ें (निजी सत्र नहीं)"),
    DOWNLOADS("downloads", RiskLevel.MEDIUM,
        "View download status or request approved downloads",
        "डाउनलोड स्थिति देखें या अनुमति लेकर डाउनलोड करें"),
    NOTIFICATIONS("notifications", RiskLevel.LOW,
        "Show in-app status notices",
        "ऐप सूचनाएँ दिखाएँ"),
    CLIPBOARD_WRITE("clipboardWrite", RiskLevel.MEDIUM,
        "Copy text to clipboard when you tap an action",
        "आपकी क्रिया पर टेक्स्ट क्लिपबोर्ड में कॉपी करें"),
    SITE_ACCESS("siteAccess", RiskLevel.MEDIUM,
        "Apply styles or rules on selected HTTPS sites",
        "चयनित HTTPS साइटों पर स्टाइल या नियम लागू करें"),
    ALL_SITES("allSites", RiskLevel.HIGH,
        "Apply styles or rules on all HTTPS websites",
        "सभी HTTPS वेबसाइटों पर स्टाइल लागू करें"),
    AI_TOOLS("aiTools", RiskLevel.MEDIUM,
        "Register structured tools for browserOS Agent",
        "browserOS एजेंट के लिए सुरक्षित टूल पंजीकृत करें"),
    MCP_TOOLS("mcpTools", RiskLevel.HIGH,
        "Request access to configured external MCP tools",
        "बाहरी MCP टूल्स का अनुरोध करें");

    public final String id;
    public final RiskLevel riskLevel;
    public final String descriptionEn;
    public final String descriptionHi;

    ExtensionPermission(String id, RiskLevel riskLevel, String descriptionEn, String descriptionHi) {
        this.id = id;
        this.riskLevel = riskLevel;
        this.descriptionEn = descriptionEn;
        this.descriptionHi = descriptionHi;
    }

    public String description(boolean hindi) {
        return hindi ? descriptionHi : descriptionEn;
    }

    public boolean isHighRisk() {
        return riskLevel == RiskLevel.HIGH;
    }

    public static ExtensionPermission fromId(String id) {
        if (id == null) return null;
        for (ExtensionPermission p : values()) {
            if (p.id.equals(id)) return p;
        }
        return null;
    }
}
