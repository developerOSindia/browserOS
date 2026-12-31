package in.devos.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.webkit.CookieManager;
import android.webkit.WebView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import in.devos.browser.extensions.registry.ExtensionRegistry;
import in.devos.browser.extensions.runtime.ExtensionManager;
import in.devos.browser.ui.Theme;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Instrumentation regression tests covering Wave 2 Space helpers, WCAG contrast
 * sanity for adaptive Space text colors, origin-scoped JS-visible cookie
 * expiration guards, and guest-mode Space isolation across {@link Browser#select}.
 */
@RunWith(AndroidJUnit4.class)
public final class BrowserSpacesAndCookiesTest {

    private static final String UI_PREFS = "devos_ui_prefs";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String BROWSER_PREFS = "devos_browser_prefs";
    private static final String KEY_TAB_GROUP_COLORS = "tab_group_colors";

    private static final String PUBLIC_TARGET_ORIGIN = "https://space-cookie-target.example.org";
    private static final String PUBLIC_UNRELATED_ORIGIN = "https://space-cookie-other.example.org";
    private static final String PUBLIC_EMPTY_ORIGIN = "https://space-cookie-empty.example.org";
    private static final String PUBLIC_GUEST_ORIGIN = "https://space-cookie-guest.example.org";

    private boolean hadThemeMode;
    private int savedThemeMode;
    private boolean hadTabGroupColors;
    private String savedTabGroupColors;

    @Before
    public void snapshotPrefs() {
        Context ctx = ApplicationProvider.getApplicationContext();
        SharedPreferences ui = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE);
        hadThemeMode = ui.contains(KEY_THEME_MODE);
        savedThemeMode = ui.getInt(KEY_THEME_MODE, Theme.MODE_AMOLED);

        SharedPreferences bp = ctx.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE);
        hadTabGroupColors = bp.contains(KEY_TAB_GROUP_COLORS);
        savedTabGroupColors = bp.getString(KEY_TAB_GROUP_COLORS, null);
    }

    @After
    public void restorePrefsAndCleanCookies() {
        Context ctx = ApplicationProvider.getApplicationContext();
        SharedPreferences ui = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE);
        if (hadThemeMode) ui.edit().putInt(KEY_THEME_MODE, savedThemeMode).commit();
        else ui.edit().remove(KEY_THEME_MODE).commit();

        SharedPreferences bp = ctx.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE);
        if (hadTabGroupColors) bp.edit().putString(KEY_TAB_GROUP_COLORS, savedTabGroupColors).commit();
        else bp.edit().remove(KEY_TAB_GROUP_COLORS).commit();

        CookieManager cm = CookieManager.getInstance();
        if (cm != null) {
            clearTestCookie(cm, PUBLIC_TARGET_ORIGIN, "alpha");
            clearTestCookie(cm, PUBLIC_TARGET_ORIGIN, "beta");
            clearTestCookie(cm, PUBLIC_UNRELATED_ORIGIN, "keep");
            clearTestCookie(cm, PUBLIC_GUEST_ORIGIN, "guestck");
            cm.flush();
        }
    }

    @Test
    public void spaceLabelReturnsLocalizedEnAndHiLabels() {
        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            scenario.onActivity(b -> {
                boolean origHindi = b.hindi;
                try {
                    b.hindi = false;
                    Assert.assertEquals("Personal", b.spaceLabel("Personal"));
                    Assert.assertEquals("Personal", b.spaceLabel("personal"));
                    Assert.assertEquals("Personal", b.spaceLabel("PERSONAL"));
                    Assert.assertEquals("Work", b.spaceLabel("Work"));
                    Assert.assertEquals("Work", b.spaceLabel("work"));
                    Assert.assertEquals("Research", b.spaceLabel("Research"));
                    Assert.assertEquals("Research", b.spaceLabel("RESEARCH"));
                    Assert.assertEquals("All", b.spaceLabel("All"));
                    Assert.assertEquals("All", b.spaceLabel("all"));
                    Assert.assertEquals("All", b.spaceLabel(""));
                    Assert.assertEquals("All", b.spaceLabel(null));
                    Assert.assertEquals("All", b.spaceLabel("Unknown"));

                    b.hindi = true;
                    Assert.assertEquals("व्यक्तिगत", b.spaceLabel("Personal"));
                    Assert.assertEquals("व्यक्तिगत", b.spaceLabel("personal"));
                    Assert.assertEquals("कार्य", b.spaceLabel("Work"));
                    Assert.assertEquals("कार्य", b.spaceLabel("WORK"));
                    Assert.assertEquals("शोध", b.spaceLabel("Research"));
                    Assert.assertEquals("शोध", b.spaceLabel("research"));
                    Assert.assertEquals("सभी", b.spaceLabel("All"));
                    Assert.assertEquals("सभी", b.spaceLabel(""));
                    Assert.assertEquals("सभी", b.spaceLabel(null));
                    Assert.assertEquals("सभी", b.spaceLabel("Unknown"));
                } finally {
                    b.hindi = origHindi;
                }
            });
        }
    }

    @Test
    public void spaceColorForIsDeterministicAndTabGroupColorMatchesCaseInsensitively() {
        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            scenario.onActivity(b -> {
                Map<String, Integer> origColors = new LinkedHashMap<>(b.tabGroupColors);
                try {
                    // Deterministic spaceColorFor mapping & fallback
                    int personal = b.spaceColorFor("Personal");
                    int work = b.spaceColorFor("Work");
                    int research = b.spaceColorFor("Research");
                    Assert.assertEquals(Browser.SPACE_COLORS[1], personal);
                    Assert.assertEquals(Browser.SPACE_COLORS[2], work);
                    Assert.assertEquals(Browser.SPACE_COLORS[3], research);
                    Assert.assertEquals(personal, b.spaceColorFor("Personal"));
                    Assert.assertEquals(personal, b.spaceColorFor("personal"));
                    Assert.assertEquals(work, b.spaceColorFor("WORK"));
                    Assert.assertEquals(research, b.spaceColorFor("research"));
                    Assert.assertEquals(Theme.BRAND_ORANGE, b.spaceColorFor("All"));
                    Assert.assertEquals(Theme.BRAND_ORANGE, b.spaceColorFor(""));
                    Assert.assertEquals(Theme.BRAND_ORANGE, b.spaceColorFor(null));
                    Assert.assertEquals(Theme.BRAND_ORANGE, b.spaceColorFor("Other"));

                    // Case-insensitive tabGroupColorFor defaults when no custom colors exist
                    b.tabGroupColors.clear();
                    Assert.assertEquals(Theme.BRAND_CYAN, b.tabGroupColorFor(null));
                    Assert.assertEquals(Theme.BRAND_CYAN, b.tabGroupColorFor(""));
                    Assert.assertEquals(personal, b.tabGroupColorFor("Personal"));
                    Assert.assertEquals(personal, b.tabGroupColorFor("personal"));
                    Assert.assertEquals(personal, b.tabGroupColorFor("PERSONAL"));
                    Assert.assertEquals(work, b.tabGroupColorFor("Work"));
                    Assert.assertEquals(work, b.tabGroupColorFor("wOrK"));
                    Assert.assertEquals(research, b.tabGroupColorFor("Research"));
                    Assert.assertEquals(research, b.tabGroupColorFor("RESEARCH"));
                    Assert.assertEquals(Theme.BRAND_CYAN, b.tabGroupColorFor("All"));
                    Assert.assertEquals(Theme.BRAND_CYAN, b.tabGroupColorFor("Unassigned"));

                    // Custom colors resolve case-insensitively and override defaults
                    int customTravel = 0xff9333ea;
                    int customWorkLower = 0xffef4444;
                    int customWorkExact = 0xff0ea5e9;
                    b.tabGroupColors.put("Travel", customTravel);
                    b.tabGroupColors.put("work", customWorkLower);
                    Assert.assertEquals(customTravel, b.tabGroupColorFor("Travel"));
                    Assert.assertEquals(customTravel, b.tabGroupColorFor("travel"));
                    Assert.assertEquals(customTravel, b.tabGroupColorFor("TRAVEL"));
                    Assert.assertEquals(customWorkLower, b.tabGroupColorFor("Work"));
                    Assert.assertEquals(customWorkLower, b.tabGroupColorFor("WORK"));

                    b.tabGroupColors.put("Work", customWorkExact);
                    Assert.assertEquals("exact match takes precedence", customWorkExact, b.tabGroupColorFor("Work"));
                    Assert.assertEquals(customWorkLower, b.tabGroupColorFor("work"));
                } finally {
                    b.tabGroupColors.clear();
                    b.tabGroupColors.putAll(origColors);
                }
            });
        }
    }

    @Test
    public void adaptiveSpaceTextColorMaintainsReadableContrastInLightAndDarkModes() {
        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            scenario.onActivity(b -> {
                Theme origTheme = b.theme;
                SharedPreferences ui = b.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE);
                int[] testColors = {
                    Browser.SPACE_COLORS[0],
                    Browser.SPACE_COLORS[1],
                    Browser.SPACE_COLORS[2],
                    Browser.SPACE_COLORS[3],
                    Theme.BRAND_ORANGE,
                    Theme.BRAND_CYAN
                };
                try {
                    // Light mode: darkened ink with >= 4.5:1 WCAG contrast on white, bg, and tinted chip fill
                    ui.edit().putInt(KEY_THEME_MODE, Theme.MODE_LIGHT).commit();
                    b.theme = Theme.load(b);
                    Assert.assertFalse("expected light theme", b.theme.isDark());
                    for (int spaceColor : testColors) {
                        int fg = b.adaptiveSpaceTextColor(spaceColor);
                        int chipFill = blendOver((spaceColor & 0x00ffffff) | 0x22000000, Color.WHITE);
                        Assert.assertTrue(
                            "light adaptive ink should darken " + hex(spaceColor) + " -> " + hex(fg),
                            relativeLuminance(fg) < relativeLuminance(spaceColor));
                        assertContrastAtLeast("light fg vs white for " + hex(spaceColor), fg, Color.WHITE, 4.5);
                        assertContrastAtLeast("light fg vs theme.bg for " + hex(spaceColor), fg, b.theme.bg, 4.5);
                        assertContrastAtLeast("light fg vs chip fill for " + hex(spaceColor), fg, chipFill, 4.5);
                    }

                    // Dark and AMOLED modes: white ink with >= 4.5:1 contrast on bg and tinted chip fill
                    for (int mode : new int[]{Theme.MODE_DARK, Theme.MODE_AMOLED}) {
                        ui.edit().putInt(KEY_THEME_MODE, mode).commit();
                        b.theme = Theme.load(b);
                        Assert.assertTrue("expected dark theme for mode " + mode, b.theme.isDark());
                        for (int spaceColor : testColors) {
                            int fg = b.adaptiveSpaceTextColor(spaceColor);
                            int chipFill = blendOver((spaceColor & 0x00ffffff) | 0x38000000, b.theme.bg);
                            Assert.assertEquals(Color.WHITE, fg);
                            assertContrastAtLeast("dark fg vs theme.bg for mode " + mode, fg, b.theme.bg, 4.5);
                            assertContrastAtLeast("dark fg vs chip fill for mode " + mode, fg, chipFill, 4.5);
                        }
                    }
                } finally {
                    b.theme = origTheme;
                }
            });
        }
    }

    @Test
    public void expireVisibleCookiesForOriginGuardsGuestAndUnsafeOriginsAndExpiresOnlyTarget() {
        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            scenario.onActivity(b -> {
                boolean origGuest = b.guest;
                CookieManager cm = CookieManager.getInstance();
                Assert.assertNotNull("CookieManager available", cm);
                try {
                    // Empty valid public HTTPS origin returns 0 cleanly
                    clearTestCookie(cm, PUBLIC_EMPTY_ORIGIN, "none");
                    cm.flush();
                    b.guest = false;
                    Assert.assertEquals(0, b.expireVisibleCookiesForOrigin(PUBLIC_EMPTY_ORIGIN));

                    // Disallowed / http / malformed / private / loopback origins return 0
                    List<String> rejectedOrigins = Arrays.asList(
                        null,
                        "",
                        "   ",
                        "http://example.org",
                        "http://space-cookie-target.example.org",
                        "not a url",
                        "https://",
                        "https://user:pass@example.org",
                        "javascript:alert(1)",
                        "file:///etc/passwd",
                        "https://localhost",
                        "https://127.0.0.1",
                        "https://127.0.0.1:8443",
                        "https://192.168.1.1",
                        "https://10.0.0.1",
                        "https://172.16.0.1",
                        "https://[::1]",
                        "https://dev.local",
                        "https://metadata.google.internal"
                    );
                    for (String bad : rejectedOrigins) {
                        Assert.assertEquals("expected 0 for rejected origin: " + bad,
                            0, b.expireVisibleCookiesForOrigin(bad));
                    }

                    // Guest mode returns 0 and leaves cookies untouched even for a public HTTPS origin
                    cm.setCookie(PUBLIC_GUEST_ORIGIN, "guestck=stay; Path=/; Secure");
                    cm.flush();
                    b.guest = true;
                    Assert.assertEquals(0, b.expireVisibleCookiesForOrigin(PUBLIC_GUEST_ORIGIN));
                    String guestCookies = cm.getCookie(PUBLIC_GUEST_ORIGIN);
                    Assert.assertTrue("guest call must not expire cookies: " + guestCookies,
                        guestCookies != null && guestCookies.contains("guestck=stay"));

                    // Regular mode expires target public HTTPS origin cookies without touching unrelated origins
                    b.guest = false;
                    cm.setCookie(PUBLIC_TARGET_ORIGIN, "alpha=1; Path=/; Secure");
                    cm.setCookie(PUBLIC_TARGET_ORIGIN, "beta=2; Path=/; Secure");
                    cm.setCookie(PUBLIC_UNRELATED_ORIGIN, "keep=ok; Path=/; Secure");
                    cm.flush();

                    String beforeTarget = cm.getCookie(PUBLIC_TARGET_ORIGIN);
                    String beforeOther = cm.getCookie(PUBLIC_UNRELATED_ORIGIN);
                    Assert.assertTrue("seeded target cookies: " + beforeTarget,
                        beforeTarget != null && beforeTarget.contains("alpha=1") && beforeTarget.contains("beta=2"));
                    Assert.assertTrue("seeded unrelated cookie: " + beforeOther,
                        beforeOther != null && beforeOther.contains("keep=ok"));

                    // HTTP version of the same host must still be rejected without touching HTTPS cookies
                    Assert.assertEquals(0, b.expireVisibleCookiesForOrigin("http://space-cookie-target.example.org"));
                    Assert.assertTrue(cm.getCookie(PUBLIC_TARGET_ORIGIN).contains("alpha=1"));

                    int expired = b.expireVisibleCookiesForOrigin(PUBLIC_TARGET_ORIGIN);
                    Assert.assertEquals("expected both visible target cookies expired", 2, expired);

                    String afterTarget = cm.getCookie(PUBLIC_TARGET_ORIGIN);
                    Assert.assertTrue("target cookies expired: " + afterTarget,
                        afterTarget == null || (!afterTarget.contains("alpha=") && !afterTarget.contains("beta=")));
                    String afterOther = cm.getCookie(PUBLIC_UNRELATED_ORIGIN);
                    Assert.assertTrue("unrelated origin cookie untouched: " + afterOther,
                        afterOther != null && afterOther.contains("keep=ok"));
                } finally {
                    b.guest = origGuest;
                    clearTestCookie(cm, PUBLIC_TARGET_ORIGIN, "alpha");
                    clearTestCookie(cm, PUBLIC_TARGET_ORIGIN, "beta");
                    clearTestCookie(cm, PUBLIC_UNRELATED_ORIGIN, "keep");
                    clearTestCookie(cm, PUBLIC_GUEST_ORIGIN, "guestck");
                    cm.flush();
                }
            });
        }
    }

    @Test
    public void guestModeSpacesStateStaysIsolatedAcrossSelect() {
        final String sentinelPrefs = "{\"Sentinel\":-12877062}";
        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            scenario.onActivity(b -> {
                SharedPreferences bp = b.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE);
                boolean origGuest = b.guest;
                String origPending = b.pendingNewTabSpace;
                String origFilter = b.activeSpaceFilter;
                Map<WebView, String> origGroups = new WeakHashMap<>(b.tabGroups);
                Map<String, Integer> origColors = new LinkedHashMap<>(b.tabGroupColors);
                try {
                    bp.edit().putString(KEY_TAB_GROUP_COLORS, sentinelPrefs).commit();
                    b.tabGroupColors.clear();
                    b.guest = true;

                    // Opening a tab in guest mode with pendingNewTabSpace set must not assign or persist a Space
                    b.pendingNewTabSpace = "Work";
                    b.home();
                    Assert.assertEquals(Browser.OPEN_STARTED,
                        b.openInternal("https://example.org/guest-space-a", true, null));
                    WebView guestTabA = b.current;
                    Assert.assertNotNull(guestTabA);
                    Assert.assertNull("guest open must not assign pending Space", b.tabGroups.get(guestTabA));
                    Assert.assertNull("pendingNewTabSpace cleared", b.pendingNewTabSpace);
                    Assert.assertTrue("guest open must not populate tabGroupColors", b.tabGroupColors.isEmpty());
                    Assert.assertEquals(sentinelPrefs, bp.getString(KEY_TAB_GROUP_COLORS, null));

                    // Selecting a tab clears pendingNewTabSpace and does not leak a Space assignment
                    b.pendingNewTabSpace = "Research";
                    b.select(guestTabA);
                    Assert.assertNull("select must clear pendingNewTabSpace", b.pendingNewTabSpace);
                    Assert.assertNull("selected guest tab must stay unassigned", b.tabGroups.get(guestTabA));

                    // Subsequent tab opened in guest mode also has no Space assignment
                    b.home();
                    Assert.assertEquals(Browser.OPEN_STARTED,
                        b.openInternal("https://example.org/guest-space-b", true, null));
                    WebView guestTabB = b.current;
                    Assert.assertNotNull(guestTabB);
                    Assert.assertNotSame(guestTabA, guestTabB);
                    Assert.assertNull("second guest tab must stay unassigned", b.tabGroups.get(guestTabB));

                    // Even switching back to regular mode after select() must not inherit the cleared pending Space
                    b.pendingNewTabSpace = "Personal";
                    b.select(guestTabA);
                    Assert.assertNull(b.pendingNewTabSpace);
                    b.guest = false;
                    b.home();
                    Assert.assertEquals(Browser.OPEN_STARTED,
                        b.openInternal("https://example.org/after-select", true, null));
                    Assert.assertNull("no Space leakage across select into subsequent tab",
                        b.tabGroups.get(b.current));

                    // persistTabGroupColors() is a no-op while guest == true
                    b.guest = true;
                    b.tabGroupColors.put("Personal", Browser.SPACE_COLORS[1]);
                    b.persistTabGroupColors();
                    Assert.assertEquals("guest persist must not overwrite prefs",
                        sentinelPrefs, bp.getString(KEY_TAB_GROUP_COLORS, null));
                } finally {
                    b.guest = origGuest;
                    b.pendingNewTabSpace = origPending;
                    b.activeSpaceFilter = origFilter;
                    b.tabGroups.clear();
                    b.tabGroups.putAll(origGroups);
                    b.tabGroupColors.clear();
                    b.tabGroupColors.putAll(origColors);
                }
            });
        }
    }

    @Test
    public void recentlyClosedTabEligibilityExcludesGuestAndZeroHistoryAndNeverPersistsPrivateTabs() {
        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            scenario.onActivity(b -> {
                boolean origGuest = b.guest;
                boolean origNoHistory = b.noHistoryTracking;
                boolean origHindi = b.hindi;
                ArrayDeque<String> origRecentlyClosed = new ArrayDeque<>(b.recentlyClosed);
                HashSet<WebView> origDesktopTabs = new HashSet<>(b.desktopTabs);
                ExtensionManager em = ExtensionManager.get(b);
                ExtensionRegistry.Record darkRec = em.registry.get("browseros.dark-mode");
                boolean origDarkEnabled = darkRec != null && darkRec.enabled;
                try {
                    b.recentlyClosed.clear();

                    // 1) Regular mode with history tracking enabled: accepts public HTTPS, rejects unsafe URLs
                    b.guest = false;
                    b.noHistoryTracking = false;
                    Assert.assertTrue(b.isRecentlyClosedAllowed());
                    Assert.assertFalse(b.canReopenClosedTab());
                    Assert.assertEquals("", b.reopenClosedTabLabel());

                    Assert.assertFalse(b.recordRecentlyClosedUrl(null, 10));
                    Assert.assertFalse(b.recordRecentlyClosedUrl("", 10));
                    Assert.assertFalse(b.recordRecentlyClosedUrl("http://example.org/insecure", 10));
                    Assert.assertFalse(b.recordRecentlyClosedUrl("javascript:alert(1)", 10));
                    Assert.assertFalse(b.recordRecentlyClosedUrl("file:///etc/passwd", 10));
                    Assert.assertFalse(b.recordRecentlyClosedUrl("https://user:pass@example.org/auth", 10));
                    Assert.assertTrue(b.recentlyClosed.isEmpty());

                    Assert.assertTrue(b.recordRecentlyClosedUrl("https://example.org/alpha", 10));
                    Assert.assertTrue(b.recordRecentlyClosedUrl("https://example.org/beta", 10));
                    Assert.assertTrue(b.canReopenClosedTab());
                    b.hindi = false;
                    Assert.assertEquals("Reopen (2)", b.reopenClosedTabLabel());
                    b.hindi = true;
                    Assert.assertEquals("फिर खोलें (2)", b.reopenClosedTabLabel());
                    b.hindi = false;

                    int tabsBeforeReopen = b.tabs.size();
                    Assert.assertEquals(Browser.OPEN_STARTED, b.reopenClosedTab());
                    Assert.assertEquals(tabsBeforeReopen + 1, b.tabs.size());
                    Assert.assertEquals(1, b.recentlyClosed.size());
                    Assert.assertEquals("https://example.org/alpha", b.recentlyClosed.peekFirst());
                    Assert.assertEquals("Reopen (1)", b.reopenClosedTabLabel());

                    // Closing a real non-guest tab records its URL, and reopening drains the stack cleanly
                    b.closeTab();
                    Assert.assertEquals(2, b.recentlyClosed.size());
                    Assert.assertEquals("https://example.org/beta", b.recentlyClosed.peekFirst());
                    Assert.assertEquals(Browser.OPEN_STARTED, b.reopenClosedTab());
                    Assert.assertEquals(Browser.OPEN_STARTED, b.reopenClosedTab());
                    Assert.assertTrue(b.recentlyClosed.isEmpty());
                    Assert.assertFalse(b.canReopenClosedTab());
                    Assert.assertEquals("", b.reopenClosedTabLabel());
                    Assert.assertEquals(-1, b.reopenClosedTab());

                    // 2) Zero History Tracking excludes recording & reopening even in regular mode
                    b.noHistoryTracking = true;
                    Assert.assertFalse(b.isRecentlyClosedAllowed());
                    Assert.assertFalse(b.recordRecentlyClosedUrl("https://example.org/zero-hist", 10));
                    Assert.assertTrue(b.recentlyClosed.isEmpty());
                    b.recentlyClosed.addFirst("https://example.org/stale-entry");
                    Assert.assertFalse(b.canReopenClosedTab());
                    Assert.assertEquals("", b.reopenClosedTabLabel());
                    Assert.assertEquals(-1, b.reopenClosedTab());
                    Assert.assertEquals("stale entry must not be consumed while disabled", 1, b.recentlyClosed.size());
                    b.recentlyClosed.clear();

                    // 3) Guest / Private mode NEVER records private tabs even if noHistoryTracking were false
                    b.guest = true;
                    b.noHistoryTracking = false;
                    Assert.assertFalse(b.isRecentlyClosedAllowed());
                    Assert.assertFalse(b.recordRecentlyClosedUrl("https://example.org/private-direct", 10));
                    Assert.assertTrue(b.recentlyClosed.isEmpty());

                    b.home();
                    Assert.assertEquals(Browser.OPEN_STARTED,
                        b.openInternal("https://example.org/private-close-tab", true, null));
                    b.closeTab();
                    Assert.assertTrue("closeTab in guest mode must never persist into recentlyClosed",
                        b.recentlyClosed.isEmpty());

                    b.home();
                    Assert.assertEquals(Browser.OPEN_STARTED,
                        b.openInternal("https://example.org/private-unpinned", true, null));
                    WebView privTab = b.current;
                    b.pinnedTabs.remove(privTab);
                    b.closeUnpinnedTabs();
                    Assert.assertTrue("closeUnpinnedTabs in guest mode must never persist into recentlyClosed",
                        b.recentlyClosed.isEmpty());

                    b.recentlyClosed.addFirst("https://example.org/should-stay-hidden");
                    Assert.assertFalse("guest mode hides reopen eligibility", b.canReopenClosedTab());
                    Assert.assertEquals("", b.reopenClosedTabLabel());
                    Assert.assertEquals(-1, b.reopenClosedTab());
                    b.recentlyClosed.clear();

                    // 4) Guest Dark Pages stays off and never mutates persistent extension state;
                    //    per-tab Desktop Mode stays isolated to the active tab.
                    em.setEnabled("browseros.dark-mode", true);
                    Assert.assertFalse("Dark Pages must report disabled in guest mode", b.isDarkPagesEnabled());
                    b.toggleDarkWeb();
                    Assert.assertTrue("guest toggleDarkWeb must not alter extension registry state",
                        em.registry.get("browseros.dark-mode").enabled);

                    b.guest = false;
                    b.home();
                    Assert.assertEquals(Browser.OPEN_STARTED,
                        b.openInternal("https://example.org/desktop-tab-a", true, null));
                    WebView tabA = b.current;
                    b.home();
                    Assert.assertEquals(Browser.OPEN_STARTED,
                        b.openInternal("https://example.org/desktop-tab-b", true, null));
                    WebView tabB = b.current;
                    Assert.assertFalse(b.desktopTabs.contains(tabA));
                    Assert.assertFalse(b.desktopTabs.contains(tabB));
                    b.toggleDesktopMode();
                    Assert.assertTrue("Desktop Mode enabled for active tabB", b.desktopTabs.contains(tabB));
                    Assert.assertFalse("Desktop Mode must not leak to tabA", b.desktopTabs.contains(tabA));
                    b.toggleDesktopMode();
                    Assert.assertFalse(b.desktopTabs.contains(tabB));
                } finally {
                    b.guest = origGuest;
                    b.noHistoryTracking = origNoHistory;
                    b.hindi = origHindi;
                    b.recentlyClosed.clear();
                    b.recentlyClosed.addAll(origRecentlyClosed);
                    b.desktopTabs.clear();
                    b.desktopTabs.addAll(origDesktopTabs);
                    em.setEnabled("browseros.dark-mode", origDarkEnabled);
                }
            });
        }
    }

    private static void clearTestCookie(CookieManager cm, String origin, String name) {
        cm.setCookie(origin, name + "=; Max-Age=0; Path=/; Secure");
    }

    private static void assertContrastAtLeast(String msg, int fg, int bg, double minRatio) {
        double ratio = contrastRatio(fg, bg);
        Assert.assertTrue(msg + " (fg=" + hex(fg) + ", bg=" + hex(bg) + ", ratio=" + ratio + ")",
            ratio >= minRatio);
    }

    private static double contrastRatio(int c1, int c2) {
        double l1 = relativeLuminance(c1);
        double l2 = relativeLuminance(c2);
        double lighter = Math.max(l1, l2);
        double darker = Math.min(l1, l2);
        return (lighter + 0.05) / (darker + 0.05);
    }

    private static double relativeLuminance(int color) {
        double r = linearize(Color.red(color) / 255.0);
        double g = linearize(Color.green(color) / 255.0);
        double b = linearize(Color.blue(color) / 255.0);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double linearize(double channel) {
        return channel <= 0.04045 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
    }

    private static int blendOver(int fg, int opaqueBg) {
        double a = Color.alpha(fg) / 255.0;
        int r = (int) Math.round(Color.red(fg) * a + Color.red(opaqueBg) * (1.0 - a));
        int g = (int) Math.round(Color.green(fg) * a + Color.green(opaqueBg) * (1.0 - a));
        int b = (int) Math.round(Color.blue(fg) * a + Color.blue(opaqueBg) * (1.0 - a));
        return Color.rgb(r, g, b);
    }

    private static String hex(int color) {
        return String.format("#%08X", color);
    }
}
