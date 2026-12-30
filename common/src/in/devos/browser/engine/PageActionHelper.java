package in.devos.browser.engine;

import in.devos.browser.agent.AgentActionParser;
import in.devos.browser.privacy.PrivacyEngine;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java contextual page helper supporting accessible explanations,
 * key-detail extraction (dates, fees, contacts, requirements), uncertainty flagging,
 * sentence splitting for Read Aloud, form-field explanations, and honest action availability.
 */
public final class PageActionHelper {
    public enum ActionId {
        SUMMARIZE_CONCISE,
        SUMMARIZE_DETAILED,
        SIMPLER_LANGUAGE,
        EXPLAIN_TERM,
        READ_ALOUD,
        TRANSLATE,
        SAVE_COLLECTION,
        ASK_QUESTION,
        EXTRACT_KEY_DETAILS,
        COMPARE_PAGES,
        LEARNING_MODE,
        EXPLAIN_FORM,
        VIDEO_SUMMARY
    }

    public enum DetailLevel { CONCISE, DETAILED, SIMPLER }

    public static final class PageContext {
        public final String url;
        public final String title;
        public final String text;
        public final String selectedText;
        public final int visibleFormFields;
        public final boolean hasVideo;
        public final String videoTranscript;
        public final int openTabCount;
        public final int savedItemCount;
        public final boolean hasLocalModel;
        public final boolean hasCloudProvider;
        public final boolean isPrivateOrZeroHistory;

        public PageContext(String url, String title, String text, String selectedText,
                           int visibleFormFields, boolean hasVideo, String videoTranscript,
                           int openTabCount, int savedItemCount,
                           boolean hasLocalModel, boolean hasCloudProvider,
                           boolean isPrivateOrZeroHistory) {
            this.url = url == null ? "" : url.trim();
            this.title = title == null ? "" : title.trim();
            this.text = text == null ? "" : text;
            this.selectedText = selectedText == null ? "" : selectedText.trim();
            this.visibleFormFields = Math.max(0, visibleFormFields);
            this.hasVideo = hasVideo;
            this.videoTranscript = videoTranscript == null ? "" : videoTranscript.trim();
            this.openTabCount = Math.max(0, openTabCount);
            this.savedItemCount = Math.max(0, savedItemCount);
            this.hasLocalModel = hasLocalModel;
            this.hasCloudProvider = hasCloudProvider;
            this.isPrivateOrZeroHistory = isPrivateOrZeroHistory;
        }
    }

    public static final class ActionAvailability {
        public final ActionId id;
        public final String labelEn;
        public final String labelHi;
        public final boolean available;
        public final String unavailableReason;
        public final boolean usesExternalProvider;

        public ActionAvailability(ActionId id, String labelEn, String labelHi,
                                  boolean available, String unavailableReason, boolean usesExternalProvider) {
            this.id = id;
            this.labelEn = labelEn;
            this.labelHi = labelHi;
            this.available = available;
            this.unavailableReason = unavailableReason == null ? "" : unavailableReason;
            this.usesExternalProvider = usesExternalProvider;
        }
    }

    public static final class FormFieldInfo {
        public final String tag;
        public final String type;
        public final String label;
        public final String name;
        public final boolean required;

        public FormFieldInfo(String tag, String type, String label, String name, boolean required) {
            this.tag = tag == null ? "" : tag;
            this.type = type == null ? "" : type;
            this.label = label == null ? "" : label;
            this.name = name == null ? "" : name;
            this.required = required;
        }
    }

    public static final class KeyDetails {
        public final List<String> dates;
        public final List<String> fees;
        public final List<String> emails;
        public final List<String> phones;
        public final List<String> requirements;
        public final List<String> uncertainties;

        public KeyDetails(List<String> dates, List<String> fees, List<String> emails,
                          List<String> phones, List<String> requirements, List<String> uncertainties) {
            this.dates = Collections.unmodifiableList(dates);
            this.fees = Collections.unmodifiableList(fees);
            this.emails = Collections.unmodifiableList(emails);
            this.phones = Collections.unmodifiableList(phones);
            this.requirements = Collections.unmodifiableList(requirements);
            this.uncertainties = Collections.unmodifiableList(uncertainties);
        }

        public boolean isEmpty() {
            return dates.isEmpty() && fees.isEmpty() && emails.isEmpty()
                && phones.isEmpty() && requirements.isEmpty();
        }

        public String formatMarkdown(String sourceUrl) {
            StringBuilder sb = new StringBuilder();
            if (isEmpty()) {
                sb.append("No dates, fees, requirements, or contact details were detected automatically on this page.\n");
            } else {
                appendSection(sb, "Dates & Deadlines", dates);
                appendSection(sb, "Fees & Amounts", fees);
                appendSection(sb, "Requirements", requirements);
                appendSection(sb, "Contact Emails", emails);
                appendSection(sb, "Phone Numbers", phones);
            }
            if (!uncertainties.isEmpty()) {
                appendSection(sb, "Uncertainty & Missing Details", uncertainties);
            }
            sb.append("\n> Automatically extracted — verify important details on the original page");
            if (sourceUrl != null && !sourceUrl.isEmpty()) {
                sb.append(" (").append(sourceUrl).append(")");
            }
            sb.append(".\n");
            return sb.toString().trim();
        }

        private static void appendSection(StringBuilder sb, String title, List<String> items) {
            if (items.isEmpty()) return;
            sb.append("### ").append(title).append('\n');
            for (String it : items) sb.append("- ").append(it).append('\n');
            sb.append('\n');
        }
    }

    private static final Pattern DATE_PATTERN = Pattern.compile(
        "\\b(?:\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}|"
        + "(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\.?\\s+\\d{1,2}(?:,?\\s+\\d{4})?|"
        + "\\d{1,2}\\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\.?\\s+\\d{4})\\b",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern FEE_PATTERN = Pattern.compile(
        "(?:[₹$€£]\\s?\\d[\\d,]*(?:\\.\\d{1,2})?|\\b(?:USD|INR|EUR|GBP|Rs\\.?|fee)\\s*:?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
        "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PATTERN = Pattern.compile(
        "(?:\\+\\d{1,3}[\\s-]?)?(?:\\(?\\d{3,4}\\)?[\\s-]?)?\\d{3,4}[\\s-]\\d{3,4}");
    private static final List<String> REQ_KEYWORDS = Arrays.asList(
        "required", "must ", "eligible", "eligibility", "prerequisite", "bring ", "submit ", "minimum ", "need to"
    );
    private static final List<String> UNCERTAINTY_WORDS = Arrays.asList(
        "subject to change", "may vary", "approximately", "estimated", "tbd", "to be announced",
        "not specified", "depends on", "possibly", "unclear", "rumor", "unverified"
    );

    private PageActionHelper() {}

    public static List<ActionAvailability> computeAvailableActions(PageContext ctx) {
        boolean hasText = ctx.text != null && ctx.text.trim().length() >= 20;
        boolean hasAi = ctx.hasLocalModel || ctx.hasCloudProvider;
        boolean usesExternal = !ctx.hasLocalModel && ctx.hasCloudProvider;
        List<ActionAvailability> out = new ArrayList<>();

        out.add(new ActionAvailability(ActionId.SUMMARIZE_CONCISE, "Summarize", "सारांश",
            hasText, hasText ? "" : "Open a page with readable text first.", usesExternal));
        out.add(new ActionAvailability(ActionId.SIMPLER_LANGUAGE, "Explain Simply", "सरल भाषा में",
            hasText, hasText ? "" : "No readable text found on this page.", usesExternal));
        out.add(new ActionAvailability(ActionId.EXPLAIN_TERM,
            ctx.selectedText.isEmpty() ? "Explain Term" : "Explain Selection",
            ctx.selectedText.isEmpty() ? "शब्द समझाएँ" : "चयन समझाएँ",
            hasText || !ctx.selectedText.isEmpty(),
            (hasText || !ctx.selectedText.isEmpty()) ? "" : "Select text or open a page first.", usesExternal));
        out.add(new ActionAvailability(ActionId.READ_ALOUD, "Read Aloud", "सुनें",
            hasText, hasText ? "" : "No readable text to read aloud.", false));
        out.add(new ActionAvailability(ActionId.TRANSLATE, "Translate", "अनुवाद करें",
            hasText && hasAi,
            !hasText ? "No readable text to translate." : (!hasAi ? "Translation requires a downloaded local AI model or configured AI API key." : ""),
            usesExternal));
        out.add(new ActionAvailability(ActionId.EXTRACT_KEY_DETAILS, "Key Details", "ज़रूरी विवरण",
            hasText, hasText ? "" : "No readable text to extract details from.", false));
        out.add(new ActionAvailability(ActionId.LEARNING_MODE, "Study / Quiz", "अध्ययन / प्रश्नोत्तरी",
            hasText && hasAi,
            !hasText ? "Open an article or document first." : (!hasAi ? "Load a local model or configure an AI provider for practice questions." : ""),
            usesExternal));
        out.add(new ActionAvailability(ActionId.ASK_QUESTION, "Ask Page", "प्रश्न पूछें",
            hasText, hasText ? "" : "No readable text on this page.", usesExternal));
        out.add(new ActionAvailability(ActionId.SAVE_COLLECTION, "Save", "सहेजें",
            hasText && !ctx.isPrivateOrZeroHistory,
            ctx.isPrivateOrZeroHistory ? "Saving is disabled in Private Mode / Zero History." : (!hasText ? "No text to save." : ""),
            false));
        if (ctx.visibleFormFields > 0) {
            out.add(new ActionAvailability(ActionId.EXPLAIN_FORM, "Explain Form", "फ़ॉर्म समझाएँ",
                true, "", false));
        }
        if (ctx.hasVideo) {
            boolean hasTranscript = !ctx.videoTranscript.isEmpty();
            out.add(new ActionAvailability(ActionId.VIDEO_SUMMARY, "Video Summary", "वीडियो सारांश",
                hasTranscript,
                hasTranscript ? "" : "Unavailable: no captions or transcript found on this page.",
                usesExternal));
        }
        out.add(new ActionAvailability(ActionId.COMPARE_PAGES, "Compare", "तुलना करें",
            ctx.openTabCount >= 2 || ctx.savedItemCount >= 2,
            (ctx.openTabCount >= 2 || ctx.savedItemCount >= 2) ? "" : "Save at least 2 items or open 2 tabs to compare.",
            false));
        return out;
    }

    public static KeyDetails extractKeyDetails(String rawText) {
        String text = rawText == null ? "" : rawText;
        List<String> dates = collectUnique(DATE_PATTERN, text, 8);
        List<String> fees = collectUnique(FEE_PATTERN, text, 8);
        List<String> emails = collectUnique(EMAIL_PATTERN, text, 6);
        List<String> phones = collectUnique(PHONE_PATTERN, text, 6);
        List<String> reqs = new ArrayList<>();
        List<String> uncertainties = new ArrayList<>();

        for (String sentence : splitIntoSentences(text)) {
            String low = sentence.toLowerCase(Locale.ROOT);
            if (reqs.size() < 6) {
                for (String kw : REQ_KEYWORDS) {
                    if (low.contains(kw) && sentence.length() <= 220) {
                        reqs.add(sentence);
                        break;
                    }
                }
            }
            if (uncertainties.size() < 4) {
                for (String uw : UNCERTAINTY_WORDS) {
                    if (low.contains(uw)) {
                        uncertainties.add("Page contains hedging ('" + uw + "'): " + truncate(sentence, 140));
                        break;
                    }
                }
            }
        }
        if (dates.size() > 1 && fees.size() > 1) {
            uncertainties.add("Multiple dates and amounts appear — confirm which apply to your case.");
        }
        return new KeyDetails(dates, fees, emails, phones, reqs, uncertainties);
    }

    public static List<String> splitIntoSentences(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) return Collections.emptyList();
        String norm = rawText.replaceAll("[ \\t]+", " ").trim();
        String[] parts = norm.split("(?<=[.!?।])\\s+|\\n+");
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            String s = p.trim();
            if (!s.isEmpty()) out.add(s);
            if (out.size() >= 300) break;
        }
        return out;
    }

    public static String describeVisibleFormFields(List<FormFieldInfo> fields) {
        if (fields == null || fields.isEmpty()) {
            return "No visible non-sensitive form fields were found on this page.";
        }
        StringBuilder sb = new StringBuilder("### Visible Form Fields Guide\n\n");
        int shown = 0;
        for (FormFieldInfo f : fields) {
            String meta = (f.label + " " + f.name).trim();
            if (f.type.equalsIgnoreCase("password") || f.type.equalsIgnoreCase("hidden")
                    || f.type.equalsIgnoreCase("file") || AgentActionParser.isSensitiveFormField(meta)) {
                continue; // Never read or infer protected credentials or sensitive hidden data
            }
            String display = f.label.isEmpty() ? (f.name.isEmpty() ? f.tag : f.name) : f.label;
            sb.append("- **").append(display).append("**");
            if (f.required) sb.append(" *(required)*");
            sb.append(": ").append(plainFieldExplanation(f.type, meta)).append('\n');
            if (++shown >= 25) break;
        }
        if (shown == 0) {
            return "Only protected or non-text controls were detected. browserOS does not read passwords, OTPs, payment details, or hidden fields.";
        }
        sb.append("\n> Always verify who runs the site before entering personal information. You decide what to enter.");
        return sb.toString().trim();
    }

    private static String plainFieldExplanation(String type, String meta) {
        String low = (type + " " + meta).toLowerCase(Locale.ROOT);
        if (low.contains("email")) return "asks for an email address (used for replies or account messages).";
        if (low.contains("tel") || low.contains("phone") || low.contains("mobile")) return "asks for a phone number.";
        if (low.contains("search") || low.contains("query")) return "search box for finding content on this site.";
        if (low.contains("date") || low.contains("birth")) return "asks for a date.";
        if (low.contains("address") || low.contains("street") || low.contains("city") || low.contains("zip") || low.contains("pin code"))
            return "asks for a postal/location address.";
        if (low.contains("name")) return "asks for a person or organization name.";
        if (low.contains("url") || low.contains("website")) return "asks for a web address (https://...).";
        if (low.contains("number") || low.contains("qty") || low.contains("amount")) return "asks for a numeric value.";
        if (low.contains("checkbox")) return "optional yes/no choice box — read its label carefully.";
        if (low.contains("select")) return "dropdown menu with preset choices.";
        return "general text field — check the label directly above or beside it before typing.";
    }

    public static String buildPrompt(ActionId action, DetailLevel level, String targetLang, String termOrQuestion) {
        String levelNote = level == DetailLevel.SIMPLER
            ? "Use plain, everyday language suitable for beginners. Avoid jargon."
            : (level == DetailLevel.DETAILED ? "Provide a structured, thorough explanation with supporting quotes."
            : "Keep it concise (4-6 crisp bullet points).");
        String grounding = " Base every claim strictly on the supplied text. Quote short passages when possible, preserve any source links, and explicitly call out missing evidence, conflicts, or uncertainty.";
        switch (action) {
            case SUMMARIZE_CONCISE:
                return "Summarize the supplied page. " + levelNote + grounding;
            case SUMMARIZE_DETAILED:
                return "Give a detailed structured summary of the supplied page with key takeaways and source passages." + grounding;
            case SIMPLER_LANGUAGE:
                return "Rewrite the main ideas in very simple, calm, plain language. Define any technical words briefly." + grounding;
            case EXPLAIN_TERM:
                return "Explain this phrase or passage clearly using context from the page: \""
                    + (termOrQuestion == null ? "" : termOrQuestion.trim()) + "\". " + levelNote + grounding;
            case TRANSLATE:
                String lang = (targetLang == null || targetLang.trim().isEmpty()) ? "English" : targetLang.trim();
                return "Translate the key content faithfully into " + lang
                    + ". Preserve numbers, dates, names, and links accurately. Note any unclear wording instead of guessing.";
            case EXTRACT_KEY_DETAILS:
                return "List exact dates, deadlines, requirements, fees/prices, and contact details stated in the text. Write 'Not stated on page' for missing items." + grounding;
            case LEARNING_MODE:
                return "Act as a patient tutor using ONLY the supplied text. (1) Explain the core concept simply, (2) give 2 helpful hints, and (3) create 3 short practice questions with brief answers citing the passage." + grounding;
            case VIDEO_SUMMARY:
                return "Summarize this video strictly from the provided captions/transcript. Cite timestamps if present and state what is not covered." + grounding;
            default:
                return (termOrQuestion == null || termOrQuestion.trim().isEmpty()
                    ? "Summarize the main points." : termOrQuestion.trim()) + " " + levelNote + grounding;
        }
    }

    public static String buildExternalConsentNotice(String providerLabel, String sourceUrl, int charCount, boolean localOrOffline) {
        if (localOrOffline) {
            return "Processed locally on this device (" + providerLabel + "). No webpage text leaves your phone.";
        }
        String host = PrivacyEngine.hostOf(sourceUrl);
        return "Sending up to " + charCount + " characters"
            + (host.isEmpty() ? "" : " from " + host)
            + " to external provider " + providerLabel + ". Do not send private or sensitive pages unless you trust this provider.";
    }

    private static List<String> collectUnique(Pattern p, String text, int limit) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        Matcher m = p.matcher(text);
        while (m.find() && set.size() < limit) {
            String v = m.group().trim();
            if (!v.isEmpty()) set.add(v);
        }
        return new ArrayList<>(set);
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) return s == null ? "" : s;
        return s.substring(0, max) + "…";
    }
}
