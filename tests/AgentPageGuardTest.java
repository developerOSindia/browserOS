package in.devos.browser;

import in.devos.browser.agent.AgentPageGuard;

public final class AgentPageGuardTest {
    public static void main(String[] args) {
        AgentPageGuard.CheckResult captcha = AgentPageGuard.detectBlocker(
            "https://example.org/check", "Security Check", "Please verify you are human to continue.");
        assertEq(AgentPageGuard.Blocker.CAPTCHA, captcha.blocker, "CAPTCHA detected");
        assertTrue(captcha.shouldAutoPause(), "CAPTCHA auto-pauses");

        AgentPageGuard.CheckResult login = AgentPageGuard.detectBlocker(
            "https://example.org/login", "Account", "Please enter your password to access your dashboard.");
        assertEq(AgentPageGuard.Blocker.LOGIN, login.blocker, "LOGIN detected");
        assertTrue(login.shouldAutoPause(), "LOGIN auto-pauses");

        AgentPageGuard.CheckResult err = AgentPageGuard.detectBlocker(
            "https://example.org/missing", "404 Not Found", "Nothing here.");
        assertEq(AgentPageGuard.Blocker.ERROR, err.blocker, "404 error detected");
        assertTrue(!err.shouldAutoPause(), "404 does not auto-pause");

        AgentPageGuard.CheckResult ok = AgentPageGuard.detectBlocker(
            "https://en.wikipedia.org/wiki/India", "India - Wikipedia", "India is a country in South Asia.");
        assertEq(AgentPageGuard.Blocker.NONE, ok.blocker, "Normal page is NONE");
        assertTrue(!ok.shouldAutoPause(), "Normal page does not pause");

        String f1 = AgentPageGuard.fingerprint("https://example.org", "Hello   world");
        String f2 = AgentPageGuard.fingerprint("https://example.org", "Hello world");
        String f3 = AgentPageGuard.fingerprint("https://example.org", "Updated content");
        assertEq(f1, f2, "Whitespace normalized fingerprint matches");
        assertTrue(!f1.equals(f3), "Different content changes fingerprint");

        System.out.println("AgentPageGuard checks passed");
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
