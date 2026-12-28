package in.devos.browser.privacy;

import java.net.URI;
import java.util.*;

/**
 * Fast, 100% on-device fishy-link & scam risk checker for everyday/family users.
 * Zero network calls, zero Android dependencies (pure JVM testable).
 *
 * Returns a traffic-light verdict:
 * - GREEN: standard HTTPS URL with no suspicious patterns detected
 * - AMBER: pause & check (shortener, unusual TLD, deep subdomains, or KYC/OTP/prize words)
 * - RED: high risk (HTTP-only, raw IP, punycode lookalike, userinfo trick, blocked domain, or bank+suspicious TLD)
 */
public final class LinkSafetyChecker {
    public enum Level { GREEN, AMBER, RED }

    public static final class Report {
        public final String url;
        public final String host;
        public final Level level;
        public final int score;
        public final List<String> reasonsEn;
        public final List<String> reasonsHi;

        public Report(String url, String host, Level level, int score,
                      List<String> reasonsEn, List<String> reasonsHi) {
            this.url = url == null ? "" : url;
            this.host = host == null ? "" : host;
            this.level = level;
            this.score = score;
            this.reasonsEn = Collections.unmodifiableList(reasonsEn);
            this.reasonsHi = Collections.unmodifiableList(reasonsHi);
        }

        public String headline(boolean hindi) {
            if (level == Level.RED) {
                return hindi ? "रुकें — यह लिंक खतरनाक हो सकता है" : "Stop — this link looks risky";
            }
            if (level == Level.AMBER) {
                return hindi ? "खोलने से पहले जाँचें" : "Pause and check before opening";
            }
            return hindi ? "कोई स्पष्ट ख़तरा नहीं मिला" : "No obvious warning signs found";
        }

        public String advice(boolean hindi) {
            if (level == Level.RED) {
                return hindi
                    ? "अगर किसी अनजान व्यक्ति ने यह भेजा है तो वापस जाएँ। असली बैंक कभी लिंक पर OTP या PIN नहीं माँगते।"
                    : "If a stranger sent this, go back safely. Real banks never ask for OTP or PIN over a link.";
            }
            if (level == Level.AMBER) {
                return hindi
                    ? "तभी आगे बढ़ें जब आप भेजने वाले को जानते हों और पैसे, OTP या पासवर्ड न डालें।"
                    : "Continue only if you trust who sent this, and avoid entering OTP, PIN, or card details.";
            }
            return hindi
                ? "यह HTTPS लिंक सुरक्षित लगता है, फिर भी अनजान जगह पर OTP साझा न करें।"
                : "This uses HTTPS and looks normal. Still, never share OTPs on unfamiliar pages.";
        }

        public List<String> reasons(boolean hindi) {
            return hindi ? reasonsHi : reasonsEn;
        }
    }

    private static final Set<String> SHORTENERS = new HashSet<>(Arrays.asList(
        "bit.ly", "tinyurl.com", "t.co", "is.gd", "rb.gy", "cutt.ly",
        "ow.ly", "goo.gl", "shorturl.at", "tiny.cc", "rebrand.ly", "lnkd.in"
    ));

    private static final Set<String> RISKY_TLDS = new HashSet<>(Arrays.asList(
        "xyz", "top", "click", "loan", "zip", "mov", "tk", "ml", "ga", "cf",
        "gq", "work", "vip", "monster", "buzz", "rest", "cyou", "sbs"
    ));

    private static final List<String> SCAM_WORDS = Arrays.asList(
        "kyc", "otp", "verify", "verification", "urgent", "suspended",
        "refund", "prize", "winner", "lottery", "claim", "reward",
        "cashback", "unlock", "reactivate", "pan-update", "electricity-bill"
    );

    private static final List<String> BANK_BRAND_WORDS = Arrays.asList(
        "sbi", "hdfc", "icici", "axis", "kotak", "pnb", "paytm", "phonepe",
        "gpay", "upi", "bank", "paypal", "amazon", "flipkart", "irctc",
        "incometax", "aadhaar", "epfo"
    );

    private LinkSafetyChecker() {}

    /**
     * Extracts the first http/https URL from pasted text or a shared WhatsApp/SMS message.
     */
    public static String extractFirstUrl(String rawMessage) {
        if (rawMessage == null || rawMessage.trim().isEmpty()) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(https?://[^\\s<>\"'\\)]+)", java.util.regex.Pattern.CASE_INSENSITIVE)
            .matcher(rawMessage);
        if (m.find()) {
            String candidate = m.group(1).replaceAll("[.,;:!?]+$", "");
            return candidate;
        }
        return "";
    }

    /**
     * Checks a pasted URL or an entire WhatsApp/SMS message for fishy links and urgent scam words.
     */
    public static Report checkMessage(String rawMessage, boolean isDomainBlocked) {
        String extracted = extractFirstUrl(rawMessage);
        String target = extracted.isEmpty() ? (rawMessage == null ? "" : rawMessage.trim()) : extracted;
        Report base = check(target, isDomainBlocked);
        if (rawMessage == null || extracted.isEmpty()) return base;
        String lowerMsg = rawMessage.toLowerCase(Locale.ROOT);
        int msgHits = 0;
        for (String sw : SCAM_WORDS) {
            if (lowerMsg.contains(sw)) {
                msgHits++;
                if (msgHits >= 2) break;
            }
        }
        if (msgHits > 0 && base.level != Level.RED) {
            List<String> en = new ArrayList<>(base.reasonsEn);
            List<String> hi = new ArrayList<>(base.reasonsHi);
            String msgWarnEn = "The message text contains urgent/KYC/OTP/prize wording common in scams";
            String msgWarnHi = "संदेश में KYC, OTP, इनाम या तुरंत कार्रवाई जैसे संदिग्ध शब्द हैं";
            if (!en.contains(msgWarnEn)) en.add(msgWarnEn);
            if (!hi.contains(msgWarnHi)) hi.add(msgWarnHi);
            int newScore = Math.min(100, base.score + 20 * msgHits);
            Level newLevel = newScore >= 60 ? Level.RED : (newScore >= 25 ? Level.AMBER : Level.GREEN);
            return new Report(base.url, base.host, newLevel, newScore, en, hi);
        }
        return base;
    }

    public static Report check(String rawUrl) {
        return check(rawUrl, false);
    }

    public static Report check(String rawUrl, boolean isDomainBlocked) {
        String url = rawUrl == null ? "" : rawUrl.trim();
        List<String> en = new ArrayList<>();
        List<String> hi = new ArrayList<>();
        int score = 0;

        if (url.isEmpty()) {
            return new Report(url, "", Level.GREEN, 0, en, hi);
        }

        if (isDomainBlocked) {
            score += 90;
            en.add("Matched known blocked ad/tracking/scam domain list");
            hi.add("यह वेबसाइट ब्लॉकलिस्ट (विज्ञापन/संदिग्ध सूची) में है");
        }

        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception e) {
            score += 80;
            en.add("Malformed or confusing web address");
            hi.add("वेब पता अधूरा या अजीब है");
            return new Report(url, "", Level.RED, score, en, hi);
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme)) {
            score += 65;
            en.add("Not a secure HTTPS link (" + (scheme.isEmpty() ? "missing scheme" : scheme) + ")");
            hi.add("यह सुरक्षित HTTPS लिंक नहीं है");
        }

        if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isEmpty()) {
            score += 75;
            en.add("Contains hidden '@' login trick used to disguise the real site");
            hi.add("इसमें '@' चिह्न से असली वेबसाइट छिपाने की कोशिश है");
        }

        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        while (host.endsWith(".")) host = host.substring(0, host.length() - 1);

        if (host.startsWith("[") && host.endsWith("]")) {
            score += 65;
            en.add("Uses a raw IPv6 address instead of a website name");
            hi.add("वेबसाइट के नाम के बजाय सीधे IP पते का उपयोग है");
        } else if (host.matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) {
            score += 65;
            en.add("Uses a raw IP address instead of a website name");
            hi.add("वेबसाइट के नाम के बजाय सीधे IP पते का उपयोग है");
        }

        if (host.contains("xn--")) {
            score += 70;
            en.add("Uses lookalike international characters (punycode)");
            hi.add("इसमें नक़ली मिलते-जुलते अक्षरों (punycode) का उपयोग है");
        }

        if (SHORTENERS.contains(host)) {
            score += 35;
            en.add("Shortened link hides the real destination website");
            hi.add("यह छोटा लिंक असली वेबसाइट को छिपाता है");
        }

        String[] labels = host.isEmpty() ? new String[0] : host.split("\\.");
        if (labels.length >= 4) {
            score += 30;
            en.add("Unusually many dots/subdomains in the address");
            hi.add("वेब पते में असामान्य रूप से ज़्यादा उप-डोमेन हैं");
        }

        String tld = labels.length >= 2 ? labels[labels.length - 1] : "";
        boolean hasRiskyTld = RISKY_TLDS.contains(tld);
        if (hasRiskyTld) {
            score += 30;
            en.add("Uses an unusual domain ending (." + tld + ")");
            hi.add("यह एक असामान्य डोमेन (." + tld + ") है");
        }

        String lowerAll = (host + " " + (uri.getPath() == null ? "" : uri.getPath())
            + " " + (uri.getQuery() == null ? "" : uri.getQuery())).toLowerCase(Locale.ROOT);

        boolean hasBankWord = false;
        for (String bw : BANK_BRAND_WORDS) {
            if (host.contains(bw)) {
                hasBankWord = true;
                break;
            }
        }
        if (hasBankWord && hasRiskyTld) {
            score += 45;
            en.add("Mentions a known bank/brand on a risky domain ending");
            hi.add("असामान्य डोमेन पर किसी बैंक या बड़े ब्रांड का नाम है");
        }

        int scamHits = 0;
        for (String sw : SCAM_WORDS) {
            if (lowerAll.contains(sw)) {
                scamHits++;
                if (scamHits >= 2) break;
            }
        }
        if (scamHits > 0) {
            score += 25 * scamHits;
            en.add("Contains urgent/KYC/OTP/prize style words common in scams");
            hi.add("इसमें KYC, OTP, इनाम या तुरंत कार्रवाई जैसे शब्द हैं");
        }

        String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
        if (path.endsWith(".apk")) {
            score += 45;
            en.add("Direct Android app (.apk) download link — be very careful");
            hi.add("यह सीधे ऐप (.apk) डाउनलोड करने का लिंक है — सावधान रहें");
        }

        Level level;
        if (score >= 60) level = Level.RED;
        else if (score >= 25) level = Level.AMBER;
        else level = Level.GREEN;

        return new Report(url, host, level, Math.min(100, score), en, hi);
    }
}
