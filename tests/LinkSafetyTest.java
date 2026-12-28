package in.devos.browser;

import in.devos.browser.privacy.LinkSafetyChecker;

public final class LinkSafetyTest {
    public static void main(String[] args) {
        // Normal safe HTTPS sites
        LinkSafetyChecker.Report wiki = LinkSafetyChecker.check("https://en.wikipedia.org/wiki/India");
        assertEq(LinkSafetyChecker.Level.GREEN, wiki.level, "wikipedia should be GREEN");
        assertTrue(wiki.reasons(false).isEmpty(), "wikipedia should have no warnings");

        // Blocked HaGeZi domain
        LinkSafetyChecker.Report blocked = LinkSafetyChecker.check("https://ads.example.com/", true);
        assertEq(LinkSafetyChecker.Level.RED, blocked.level, "blocked domain should be RED");

        // Non-HTTPS link
        LinkSafetyChecker.Report http = LinkSafetyChecker.check("http://example.org/login");
        assertEq(LinkSafetyChecker.Level.RED, http.level, "http should be RED");

        // Raw IP address
        LinkSafetyChecker.Report ip = LinkSafetyChecker.check("https://192.168.1.50/verify");
        assertEq(LinkSafetyChecker.Level.RED, ip.level, "raw IP should be RED");

        // Userinfo '@' trick
        LinkSafetyChecker.Report atTrick = LinkSafetyChecker.check("https://sbi.co.in@evil.example/login");
        assertEq(LinkSafetyChecker.Level.RED, atTrick.level, "@ userinfo trick should be RED");

        // Punycode lookalike
        LinkSafetyChecker.Report puny = LinkSafetyChecker.check("https://xn--sbi-9fa.com/");
        assertEq(LinkSafetyChecker.Level.RED, puny.level, "punycode should be RED");

        // URL shortener
        LinkSafetyChecker.Report shortUrl = LinkSafetyChecker.check("https://bit.ly/3xyzABC");
        assertEq(LinkSafetyChecker.Level.AMBER, shortUrl.level, "shortener should be AMBER");

        // Bank + risky TLD + KYC scam
        LinkSafetyChecker.Report scam = LinkSafetyChecker.check("https://sbi-kyc-update.xyz/verify-otp");
        assertEq(LinkSafetyChecker.Level.RED, scam.level, "sbi-kyc-update.xyz should be RED");

        // Direct APK download on HTTPS
        LinkSafetyChecker.Report apk = LinkSafetyChecker.check("https://example.org/app/update.apk");
        assertEq(LinkSafetyChecker.Level.AMBER, apk.level, "apk download should be AMBER");

        // Localized Hindi & English headlines exist
        assertTrue(!scam.headline(false).isEmpty(), "EN headline");
        assertTrue(!scam.headline(true).isEmpty(), "HI headline");
        assertTrue(!scam.advice(true).isEmpty(), "HI advice");
        assertTrue(!scam.reasons(true).isEmpty(), "HI reasons");

        // Extract URL & check full WhatsApp/SMS scam message
        String wa = "URGENT KYC! Your power will be cut tonight. Click https://bit.ly/power-kyc. Thank you!";
        assertEq("https://bit.ly/power-kyc", LinkSafetyChecker.extractFirstUrl(wa), "extract URL from SMS");
        LinkSafetyChecker.Report waReport = LinkSafetyChecker.checkMessage(wa, false);
        assertEq(LinkSafetyChecker.Level.RED, waReport.level, "shortener + urgent KYC message should escalate to RED");

        System.out.println("LinkSafety checks passed");
    }

    private static void assertEq(Object expected, Object actual, String msg) {
        if (!expected.equals(actual)) {
            throw new AssertionError(msg + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }
}
