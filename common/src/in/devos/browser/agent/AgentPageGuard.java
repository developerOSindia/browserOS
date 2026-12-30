package in.devos.browser.agent;

import java.util.*;

/**
 * Post-action verifier and blocker detector for autonomous browsing.
 * Never bypasses CAPTCHAs or login walls — instead pauses cleanly so the user
 * can tap "Take Over" and handle authentication or verification manually.
 * Pure JVM (zero Android dependencies).
 */
public final class AgentPageGuard {
    public enum Blocker { NONE, CAPTCHA, LOGIN, ERROR }

    public static final class CheckResult {
        public final Blocker blocker;
        public final String messageEn;
        public final String messageHi;

        public CheckResult(Blocker blocker, String messageEn, String messageHi) {
            this.blocker = blocker;
            this.messageEn = messageEn;
            this.messageHi = messageHi;
        }

        public boolean shouldAutoPause() {
            return blocker == Blocker.CAPTCHA || blocker == Blocker.LOGIN;
        }

        public String message(boolean hindi) {
            return hindi ? messageHi : messageEn;
        }
    }

    private static final List<String> CAPTCHA_PHRASES = Arrays.asList(
        "verify you are human",
        "are you a robot",
        "i'm not a robot",
        "captcha",
        "recaptcha",
        "hcaptcha",
        "cloudflare turnstile",
        "checking your browser before accessing",
        "please complete the security check"
    );

    private static final List<String> LOGIN_PHRASES = Arrays.asList(
        "sign in to continue",
        "log in to continue",
        "please sign in",
        "please log in",
        "enter your password",
        "forgot password",
        "two-factor authentication",
        "enter verification code"
    );

    private static final List<String> ERROR_PHRASES = Arrays.asList(
        "404 not found",
        "page not found",
        "403 forbidden",
        "access denied",
        "500 internal server error",
        "502 bad gateway",
        "503 service unavailable"
    );

    private AgentPageGuard() {}

    public static CheckResult detectBlocker(String url, String title, String pageText) {
        String u = (url == null ? "" : url).toLowerCase(Locale.ROOT);
        String t = (title == null ? "" : title).toLowerCase(Locale.ROOT);
        String sample = pageText == null ? "" : pageText.substring(0, Math.min(pageText.length(), 2500)).toLowerCase(Locale.ROOT);
        String combined = t + " " + sample;

        for (String p : CAPTCHA_PHRASES) {
            if (combined.contains(p)) {
                return new CheckResult(
                    Blocker.CAPTCHA,
                    "Human verification (CAPTCHA) detected. Agent paused — tap Take Over to complete it yourself.",
                    "CAPTCHA जाँच मिली। एजेंट रोक दिया गया है — पेज खोलकर स्वयं पूरा करें।"
                );
            }
        }

        boolean loginPath = u.contains("/login") || u.contains("/signin") || u.contains("/auth");
        for (String p : LOGIN_PHRASES) {
            if (combined.contains(p) || (loginPath && combined.contains("password"))) {
                return new CheckResult(
                    Blocker.LOGIN,
                    "Sign-in required on this page. Agent paused — tap Take Over to log in safely yourself.",
                    "इस पेज पर लॉग-इन ज़रूरी है। एजेंट रोक दिया गया है — स्वयं सुरक्षित लॉग-इन करें।"
                );
            }
        }

        for (String p : ERROR_PHRASES) {
            if (t.contains(p) || (sample.length() < 400 && sample.contains(p))) {
                return new CheckResult(
                    Blocker.ERROR,
                    "Page returned an error or was not found (" + p + ").",
                    "यह पेज खुल नहीं सका या त्रुटि मिली (" + p + ")।"
                );
            }
        }

        return new CheckResult(Blocker.NONE, "", "");
    }

    /**
     * Produces a compact stable fingerprint of page content to detect no-op repeated clicks.
     */
    public static String fingerprint(String url, String content) {
        String normUrl = url == null ? "" : url.trim();
        String normBody = content == null ? "" : content.replaceAll("\\s+", " ").trim();
        if (normBody.length() > 600) normBody = normBody.substring(0, 600);
        int hash = (normUrl + "|" + normBody).hashCode();
        return normUrl + "#" + Integer.toHexString(hash);
    }
}
