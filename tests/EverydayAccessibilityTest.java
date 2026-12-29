package in.devos.browser;

import in.devos.browser.engine.*;
import java.util.*;

/**
 * Pure-JVM tests for contextual page actions, provider consent disclosures,
 * key-detail & uncertainty extraction, form-field safety, Read Aloud sentence splitting,
 * accessibility preferences, everyday checklists, item comparisons, and page watches.
 */
public final class EverydayAccessibilityTest {
    public static void main(String[] args) {
        testActionAvailabilityHonesty();
        testKeyDetailsAndUncertainty();
        testSentenceSplittingEnHi();
        testFormFieldGuideExcludesSensitive();
        testExternalConsentNotice();
        testTaskChecklistLifecycleAndSerialization();
        testItemComparisonFlagsMissingFields();
        testAccessibilityPrefsClampingAndDisclosure();
        testPageWatchConsentAndLimits();
        System.out.println("Everyday assistance, accessibility, consent, checklist, comparison, and watch checks passed");
    }

    private static PageActionHelper.ActionAvailability findAction(
            List<PageActionHelper.ActionAvailability> list, PageActionHelper.ActionId id) {
        for (PageActionHelper.ActionAvailability a : list) if (a.id == id) return a;
        return null;
    }

    private static void testActionAvailabilityHonesty() {
        // Empty page offline
        PageActionHelper.PageContext empty = new PageActionHelper.PageContext(
            "https://example.org", "Empty", "", "", 0, false, "", 1, 0, false, false, false);
        List<PageActionHelper.ActionAvailability> emptyActs = PageActionHelper.computeAvailableActions(empty);
        assertTrue(!findAction(emptyActs, PageActionHelper.ActionId.SUMMARIZE_CONCISE).available, "Empty page cannot summarize");
        assertTrue(!findAction(emptyActs, PageActionHelper.ActionId.READ_ALOUD).available, "Empty page cannot read aloud");
        assertTrue(!findAction(emptyActs, PageActionHelper.ActionId.TRANSLATE).available, "Empty/offline cannot translate");

        // Long page, no AI, with video WITHOUT transcript, private/zero-history mode
        PageActionHelper.PageContext vidNoCap = new PageActionHelper.PageContext(
            "https://example.org/watch", "Video",
            "This is a sample article explaining solar energy panels and installation steps.",
            "", 2, true, "", 1, 1, false, false, true);
        List<PageActionHelper.ActionAvailability> vidActs = PageActionHelper.computeAvailableActions(vidNoCap);
        assertTrue(!findAction(vidActs, PageActionHelper.ActionId.TRANSLATE).available, "Translate unavailable without AI");
        assertTrue(!findAction(vidActs, PageActionHelper.ActionId.LEARNING_MODE).available, "Quiz unavailable without AI");
        assertTrue(!findAction(vidActs, PageActionHelper.ActionId.SAVE_COLLECTION).available, "Save disabled in private/zero-history");
        assertTrue(findAction(vidActs, PageActionHelper.ActionId.EXPLAIN_FORM).available, "Form guide available when fields exist");
        PageActionHelper.ActionAvailability vs = findAction(vidActs, PageActionHelper.ActionId.VIDEO_SUMMARY);
        assertTrue(vs != null && !vs.available && vs.unavailableReason.toLowerCase(Locale.ROOT).contains("caption"),
            "Video summary must explain missing captions honestly");

        // Video WITH transcript + cloud provider only -> available & flags usesExternalProvider
        PageActionHelper.PageContext vidCap = new PageActionHelper.PageContext(
            "https://example.org/watch", "Video",
            "Long enough page body explaining the video lecture and its topics in full.",
            "solar cells", 0, true, "00:01 Today we discuss solar efficiency.", 2, 2, false, true, false);
        List<PageActionHelper.ActionAvailability> capActs = PageActionHelper.computeAvailableActions(vidCap);
        assertTrue(findAction(capActs, PageActionHelper.ActionId.VIDEO_SUMMARY).available, "Video summary enabled with captions");
        assertTrue(findAction(capActs, PageActionHelper.ActionId.TRANSLATE).usesExternalProvider, "Cloud-only flags external consent");
        assertTrue(findAction(capActs, PageActionHelper.ActionId.COMPARE_PAGES).available, "Compare enabled with >=2 tabs");
    }

    private static void testKeyDetailsAndUncertainty() {
        String sample = "Applications must be submitted by 2027-01-15. Application fee is ₹500 (fees may vary). "
            + "Questions? Email help@example.org or call +91 98765 43210.";
        PageActionHelper.KeyDetails kd = PageActionHelper.extractKeyDetails(sample);
        assertTrue(kd.dates.contains("2027-01-15"), "Date extracted");
        assertTrue(kd.fees.stream().anyMatch(f -> f.contains("500")), "Fee extracted");
        assertTrue(kd.emails.contains("help@example.org"), "Email extracted");
        assertTrue(!kd.phones.isEmpty(), "Phone extracted");
        assertTrue(!kd.requirements.isEmpty(), "Requirement extracted");
        assertTrue(!kd.uncertainties.isEmpty(), "Hedging flagged as uncertainty");
        assertTrue(kd.formatMarkdown("https://example.org/apply").contains("verify"), "Includes verification reminder");

        PageActionHelper.KeyDetails none = PageActionHelper.extractKeyDetails("A short peaceful poem about mountains.");
        assertTrue(none.isEmpty(), "No false positives on plain prose");
    }

    private static void testSentenceSplittingEnHi() {
        List<String> en = PageActionHelper.splitIntoSentences("First sentence. Second one! Third question?");
        assertEq(3, en.size(), "English sentences split");
        List<String> hi = PageActionHelper.splitIntoSentences("यह पहला वाक्य है। यह दूसरा वाक्य है!");
        assertEq(2, hi.size(), "Hindi sentences split on danda");
    }

    private static void testFormFieldGuideExcludesSensitive() {
        List<PageActionHelper.FormFieldInfo> fields = Arrays.asList(
            new PageActionHelper.FormFieldInfo("input", "email", "Contact Email", "email", true),
            new PageActionHelper.FormFieldInfo("input", "password", "Password", "pwd", true),
            new PageActionHelper.FormFieldInfo("input", "text", "Enter OTP code", "otp", true),
            new PageActionHelper.FormFieldInfo("input", "hidden", "CSRF", "token", false),
            new PageActionHelper.FormFieldInfo("input", "text", "Full Name", "full_name", false),
            new PageActionHelper.FormFieldInfo("input", "text", "Aadhaar Number", "aadhaar", false)
        );
        String guide = PageActionHelper.describeVisibleFormFields(fields);
        assertTrue(guide.contains("Contact Email"), "Safe email field explained");
        assertTrue(guide.contains("Full Name"), "Safe name field explained");
        assertTrue(!guide.toLowerCase(Locale.ROOT).contains("**password**"), "Password excluded");
        assertTrue(!guide.toLowerCase(Locale.ROOT).contains("**enter otp"), "OTP excluded");
        assertTrue(!guide.toLowerCase(Locale.ROOT).contains("aadhaar"), "Aadhaar excluded");
    }

    private static void testExternalConsentNotice() {
        String local = PageActionHelper.buildExternalConsentNotice("On-Device Llama", "https://example.org", 1200, true);
        assertTrue(local.contains("locally"), "Local notice states local processing");
        String ext = PageActionHelper.buildExternalConsentNotice("Gemini", "https://docs.example.org/page", 2400, false);
        assertTrue(ext.contains("2400") && ext.contains("docs.example.org") && ext.contains("Gemini"),
            "External notice names provider, host, and size");
    }

    private static void testTaskChecklistLifecycleAndSerialization() {
        TaskChecklist.Checklist list = TaskChecklist.breakDownGoal("Renew passport", 1000L);
        assertTrue(list.items.size() >= 4, "Checklist has steps");
        for (TaskChecklist.Item it : list.items) {
            assertTrue(it.suggested && !it.completed, "Generated steps must be suggested=true and completed=false");
        }
        TaskChecklist.Checklist toggled = TaskChecklist.toggleItem(list, list.items.get(0).id);
        assertEq(1, toggled.completedCount(), "One item completed after toggle");
        assertTrue(toggled.progressPercent() > 0, "Progress updated");

        String raw = TaskChecklist.serialize(toggled);
        TaskChecklist.Checklist round = TaskChecklist.deserialize(raw);
        assertTrue(round != null, "Deserialized checklist");
        assertEq(toggled.title, round.title, "Title preserved");
        assertEq(1, round.completedCount(), "Completion state preserved");
        assertTrue(round.items.get(0).suggested, "Suggested flag preserved");
    }

    private static void testItemComparisonFlagsMissingFields() {
        ItemComparison.Summary tooFew = ItemComparison.compare(
            Collections.singletonList(new ItemComparison.Entry("Only one", "", "text", "", 1000L)));
        assertTrue(tooFew.hasMissingFields && tooFew.markdown.contains("at least 2"), "Needs 2 items");

        ItemComparison.Summary cmp = ItemComparison.compare(Arrays.asList(
            new ItemComparison.Entry("Plan A", "https://a.example.org", "Fee ₹200 due 2027-02-01. May vary.", "bills", 1000L),
            new ItemComparison.Entry("Plan B", "", "Basic overview without pricing or dates.", "bills", 2000L)
        ));
        assertTrue(cmp.hasMissingFields, "Missing link/fee/date flagged");
        assertTrue(cmp.markdown.contains("https://a.example.org"), "Source link preserved");
        assertTrue(cmp.markdown.contains("Not recorded"), "Missing link called out explicitly");
        assertTrue(cmp.markdown.contains("None detected"), "Missing fee/date called out explicitly");
    }

    private static void testAccessibilityPrefsClampingAndDisclosure() {
        AccessibilityPrefs p = new AccessibilityPrefs(400, true, true, true, 9, Float.NaN, "hi", true, true, "unknown");
        assertEq(180, p.textZoomPct, "Zoom clamped to 180");
        assertEq(1.0f, p.ttsRate, "NaN rate falls back to 1.0");
        assertEq("personal", p.activeProfileId, "Unknown profile normalized");
        String export = p.exportSummaryText();
        assertTrue(export.contains("no passwords, keys, or private history"), "Honest export header");
        assertTrue(AccessibilityPrefs.profileDisclosure("work").contains("shares cookies"), "Discloses shared cookies");
    }

    private static void testPageWatchConsentAndLimits() {
        assertTrue(PageWatchStore.validateNewWatch("http://example.org", true) != null, "HTTP rejected");
        assertTrue(PageWatchStore.validateNewWatch("https://127.0.0.1/a", true) != null, "Local IP rejected");
        assertTrue(PageWatchStore.validateNewWatch("https://example.org", false) != null, "Consent required");
        assertTrue(PageWatchStore.validateNewWatch("https://example.org", true) == null, "Valid public HTTPS + consent passes");

        PageWatchStore.Watch zhWatch = new PageWatchStore.Watch(
            "w1", 1, "Docs", "https://example.org", 5, true, true,
            PageWatchStore.ScheduleState.UNSCHEDULED_ZERO_HISTORY, "Old", 0L, "", 0, "");
        assertEq(60, zhWatch.intervalMinutes, "Interval clamped to >=60m matching 24/day cap");
        assertEq(24, zhWatch.maxChecksPerDay(), "Daily checks capped at 24");
        assertTrue(zhWatch.statusLabel().contains("NOT SCHEDULED") && !zhWatch.statusLabel().contains("REMINDER_ONLY"),
            "Zero History honestly marked NOT SCHEDULED without false REMINDER_ONLY");
        assertTrue(PageWatchStore.detectTitleChange("v1", "v2"), "Title change detected");
        assertTrue(!PageWatchStore.detectTitleChange("", "v2"), "Empty previous ignored");
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void assertEq(Object expected, Object actual, String msg) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> got <" + actual + ">");
        }
    }
}
