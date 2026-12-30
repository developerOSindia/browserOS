package in.devos.browser;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.WindowManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import in.devos.browser.agent.CronBotScheduler;
import in.devos.browser.engine.PageWatchStore;
import in.devos.browser.privacy.FilterSubscriptionManager;
import in.devos.browser.storage.DevOsDb;
import in.devos.browser.storage.ZeroHistoryPolicy;
import in.devos.browser.ui.compose.ComposeHostActivity;
import in.devos.browser.ui.compose.PrivateModeSettingsGuard;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Integration tests separating private-mode (guest) Settings and Privacy Shield
 * actions from regular browsing privacy settings, history, watches, and blocklists.
 */
@RunWith(AndroidJUnit4.class)
public class PrivateModeSettingsTest {
    private static final String TEST_VISIT_URL = "https://example.org/pms-regular-visit";
    private static final String TEST_TAB_URL = "https://example.org/pms-regular-tab";
    private static final String TEST_BLOCKED_URL = "https://example.org/pms-blocked-visit";
    private static final String TEST_BOOKMARK_URL = "https://example.org/pms-bookmark";
    private static final String TEST_VIDEO_URL = "https://example.org/pms-video.mp4";
    private static final String TEST_HOST = "pms-site.example.org";
    private static final String TEST_EXISTING_DOMAIN = "pms-existing.example.org";
    private static final String TEST_GUEST_DOMAIN = "pms-guest-blocked.example.org";
    private static final String TEST_REGULAR_DOMAIN = "pms-regular-blocked.example.org";
    private static final String TEST_WATCH_ID = "w-pms-guard";

    private Context ctx;
    private DevOsDb db;
    private SharedPreferences browserPrefs;
    private SharedPreferences playerPrefs;
    private SharedPreferences customBlockPrefs;

    private boolean prevZeroHistory;
    private Set<String> prevCustomPrefDomains;
    private Set<String> prevPolicyDomains;
    private FilterSubscriptionManager.ProtectionLevel prevSiteLevel;
    private long prevPlayerPos;
    private boolean hadPlayerPos;

    @Before
    public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        db = DevOsDb.get(ctx);
        browserPrefs = ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE);
        playerPrefs = ctx.getSharedPreferences("player_positions", Context.MODE_PRIVATE);
        customBlockPrefs = ctx.getSharedPreferences("devos_custom_blocklist", Context.MODE_PRIVATE);

        prevZeroHistory = ZeroHistoryPolicy.isZeroHistory(ctx);
        Set<String> savedCustom = customBlockPrefs.getStringSet("domains", Collections.emptySet());
        prevCustomPrefDomains = savedCustom == null ? new HashSet<>() : new HashSet<>(savedCustom);
        prevPolicyDomains = new HashSet<>(Policy.userBlockDomains());
        prevSiteLevel = Policy.subscriptions().getSiteProtection(TEST_HOST);
        hadPlayerPos = playerPrefs.contains(TEST_VIDEO_URL);
        prevPlayerPos = playerPrefs.getLong(TEST_VIDEO_URL, 0L);

        cleanTestRows();
    }

    @After
    public void tearDown() {
        cleanTestRows();
        CronBotScheduler.removeWatch(ctx, TEST_WATCH_ID);
        db.removeBookmark(TEST_BOOKMARK_URL);
        Policy.subscriptions().setSiteProtection(TEST_HOST, prevSiteLevel);

        Policy.clearUserBlockDomains();
        for (String d : prevPolicyDomains) {
            Policy.addUserBlockDomain(d);
        }
        customBlockPrefs.edit().putStringSet("domains", new HashSet<>(prevCustomPrefDomains)).commit();

        SharedPreferences.Editor playerEditor = playerPrefs.edit();
        if (hadPlayerPos) {
            playerEditor.putLong(TEST_VIDEO_URL, prevPlayerPos);
        } else {
            playerEditor.remove(TEST_VIDEO_URL);
        }
        playerEditor.commit();

        browserPrefs.edit().putBoolean("no_history_tracking", prevZeroHistory).commit();
    }

    private void cleanTestRows() {
        SQLiteDatabase writable = db.getWritableDatabase();
        writable.delete("history", "url IN (?, ?)", new String[]{TEST_VISIT_URL, TEST_BLOCKED_URL});
        writable.delete("tabs", "url=?", new String[]{TEST_TAB_URL});
    }

    @Test
    public void privateModeRoutingIntentsAlwaysPassGuestFlagAndSecureWindow() {
        Intent guestSettings = ComposeHostActivity.settingsIntent(ctx, false, true);
        Assert.assertEquals(ComposeHostActivity.ROUTE_SETTINGS,
            guestSettings.getStringExtra(ComposeHostActivity.EXTRA_ROUTE));
        Assert.assertTrue(guestSettings.getBooleanExtra(ComposeHostActivity.EXTRA_GUEST, false));

        Intent guestPrivacy = ComposeHostActivity.privacyIntent(
            ctx, false, true, TEST_HOST, 3, 1, true, true, false, false);
        Assert.assertEquals(ComposeHostActivity.ROUTE_PRIVACY,
            guestPrivacy.getStringExtra(ComposeHostActivity.EXTRA_ROUTE));
        Assert.assertTrue(guestPrivacy.getBooleanExtra(ComposeHostActivity.EXTRA_GUEST, false));

        Intent guestHub = ComposeHostActivity.hubIntent(ctx, false, true);
        Assert.assertEquals(ComposeHostActivity.ROUTE_HUB,
            guestHub.getStringExtra(ComposeHostActivity.EXTRA_ROUTE));
        Assert.assertTrue(guestHub.getBooleanExtra(ComposeHostActivity.EXTRA_GUEST, false));

        Intent defaultHub = ComposeHostActivity.hubIntent(ctx, false);
        Assert.assertFalse(defaultHub.getBooleanExtra(ComposeHostActivity.EXTRA_GUEST, true));

        Intent regularSettings = ComposeHostActivity.settingsIntent(ctx, false, false);
        Assert.assertFalse(regularSettings.getBooleanExtra(ComposeHostActivity.EXTRA_GUEST, true));

        Intent regularPrivacy = ComposeHostActivity.privacyIntent(
            ctx, false, false, TEST_HOST, 0, 0, true, true, false, false);
        Assert.assertFalse(regularPrivacy.getBooleanExtra(ComposeHostActivity.EXTRA_GUEST, true));

        try (ActivityScenario<ComposeHostActivity> settingsScenario = ActivityScenario.launch(guestSettings)) {
            settingsScenario.onActivity(activity -> {
                int flags = activity.getWindow().getAttributes().flags;
                Assert.assertTrue("Private Settings host must set FLAG_SECURE",
                    (flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
            });
        }

        try (ActivityScenario<ComposeHostActivity> privacyScenario = ActivityScenario.launch(guestPrivacy)) {
            privacyScenario.onActivity(activity -> {
                int flags = activity.getWindow().getAttributes().flags;
                Assert.assertTrue("Private Privacy Shield host must set FLAG_SECURE",
                    (flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
            });
        }
    }

    @Test
    public void privateModeSettingsAndPrivacyShieldCannotAlterZeroHistoryOrWipeRegularData() {
        ZeroHistoryPolicy.setZeroHistory(ctx, false);
        Assert.assertTrue(db.recordVisitIfAllowed(TEST_VISIT_URL, "Regular Visit"));
        Assert.assertTrue(db.replaceTabsIfAllowed(Collections.singletonList(
            new DevOsDb.SavedTab(TEST_TAB_URL, "Regular Tab", false, false))));
        db.saveBookmark(TEST_BOOKMARK_URL, "Keep Bookmark", "Docs");
        playerPrefs.edit().putLong(TEST_VIDEO_URL, 12_345L).commit();
        Policy.subscriptions().setSiteProtection(TEST_HOST, FilterSubscriptionManager.ProtectionLevel.BALANCED);
        Assert.assertTrue(PrivateModeSettingsGuard.addCustomBlockDomainIfRegular(ctx, false, TEST_EXISTING_DOMAIN));

        PageWatchStore.Watch watch = CronBotScheduler.addWatch(ctx, new PageWatchStore.Watch(
            TEST_WATCH_ID, 1, "PMS Watch", "https://example.org/pms-watch", 60,
            true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""));
        Assert.assertEquals(PageWatchStore.ScheduleState.ACTIVE, watch.scheduleState);

        // Capability guards report read-only for guest mode.
        Assert.assertFalse(PrivateModeSettingsGuard.canModifyGlobalPreferences(true));
        Assert.assertFalse(PrivateModeSettingsGuard.canClearBrowsingData(true));
        Assert.assertFalse(PrivateModeSettingsGuard.effectiveAllowSite(true, true));

        // Settings toggle entry point in private mode must not flip global Zero History.
        Assert.assertFalse(PrivateModeSettingsGuard.setZeroHistoryIfRegular(ctx, true, true));

        // Privacy Shield apply entry point in private mode must not flip Zero History,
        // mutate main-process site protection, or forward allowSite = true.
        AtomicBoolean callbackInvoked = new AtomicBoolean(false);
        AtomicBoolean callbackAllowSite = new AtomicBoolean(true);
        Assert.assertFalse(PrivateModeSettingsGuard.applyPrivacyShieldChanges(
            ctx, true, true, TEST_HOST, false, false, false, true,
            (shield, popup, strict, allowSite) -> {
                callbackInvoked.set(true);
                callbackAllowSite.set(allowSite);
            }));
        Assert.assertTrue("Private Privacy Shield still returns local session apply args",
            callbackInvoked.get());
        Assert.assertFalse("Private Privacy Shield must never allow global site override",
            callbackAllowSite.get());

        // Destructive actions and global blocklist edits must all be rejected in private mode.
        AtomicBoolean clearCallbackInvoked = new AtomicBoolean(false);
        Assert.assertFalse(PrivateModeSettingsGuard.wipeAllHistoryIfRegular(ctx, true));
        Assert.assertFalse(PrivateModeSettingsGuard.clearBrowsingDataIfRegular(
            ctx, true, () -> clearCallbackInvoked.set(true)));
        Assert.assertFalse(clearCallbackInvoked.get());
        Assert.assertFalse(PrivateModeSettingsGuard.clearAiKeysIfRegular(ctx, true));
        Assert.assertFalse(PrivateModeSettingsGuard.updateSiteProtectionIfRegular(
            true, TEST_HOST, FilterSubscriptionManager.ProtectionLevel.OFF));
        Assert.assertFalse(PrivateModeSettingsGuard.addCustomBlockDomainIfRegular(ctx, true, TEST_GUEST_DOMAIN));
        Assert.assertFalse(PrivateModeSettingsGuard.removeCustomBlockDomainIfRegular(ctx, true, TEST_EXISTING_DOMAIN));

        // Verify in-memory and persisted regular browsing state survives untouched (simulated restart).
        Assert.assertFalse(ZeroHistoryPolicy.isZeroHistory(ctx));
        Assert.assertFalse(browserPrefs.getBoolean("no_history_tracking", true));
        Assert.assertEquals(FilterSubscriptionManager.ProtectionLevel.BALANCED,
            Policy.subscriptions().getSiteProtection(TEST_HOST));
        Assert.assertTrue(Policy.userBlockDomains().contains(TEST_EXISTING_DOMAIN));
        Assert.assertFalse(Policy.userBlockDomains().contains(TEST_GUEST_DOMAIN));
        Set<String> storedDomains = customBlockPrefs.getStringSet("domains", Collections.emptySet());
        Assert.assertNotNull(storedDomains);
        Assert.assertTrue(storedDomains.contains(TEST_EXISTING_DOMAIN));
        Assert.assertFalse(storedDomains.contains(TEST_GUEST_DOMAIN));
        Assert.assertEquals(12_345L, playerPrefs.getLong(TEST_VIDEO_URL, 0L));
        Assert.assertTrue(db.isBookmarked(TEST_BOOKMARK_URL));

        List<PageWatchStore.Watch> watches = CronBotScheduler.loadWatches(ctx);
        boolean foundActiveWatch = false;
        for (PageWatchStore.Watch w : watches) {
            if (TEST_WATCH_ID.equals(w.id)) {
                foundActiveWatch = w.scheduleState == PageWatchStore.ScheduleState.ACTIVE;
            }
        }
        Assert.assertTrue("Regular watch must remain ACTIVE", foundActiveWatch);

        String dbPath = ctx.getDatabasePath("devos.db").getAbsolutePath();
        try (SQLiteDatabase reopened = SQLiteDatabase.openDatabase(dbPath, null, SQLiteDatabase.OPEN_READONLY)) {
            Assert.assertEquals(1, countMatching(reopened, "history", "url=?", TEST_VISIT_URL));
            Assert.assertEquals(1, countMatching(reopened, "tabs", "url=?", TEST_TAB_URL));
            Assert.assertEquals(1, countMatching(reopened, "bookmarks", "url=?", TEST_BOOKMARK_URL));
        }
    }

    @Test
    public void privateModeCannotDisableGlobalZeroHistoryWhenAlreadyEnabled() {
        ZeroHistoryPolicy.setZeroHistory(ctx, true);
        Assert.assertTrue(ZeroHistoryPolicy.isZeroHistory(ctx));

        Assert.assertFalse(PrivateModeSettingsGuard.setZeroHistoryIfRegular(ctx, true, false));
        Assert.assertFalse(PrivateModeSettingsGuard.applyPrivacyShieldChanges(
            ctx, true, false, TEST_HOST, true, true, false, true,
            (shield, popup, strict, allowSite) -> {}));

        Assert.assertTrue(ZeroHistoryPolicy.isZeroHistory(ctx));
        Assert.assertTrue(browserPrefs.getBoolean("no_history_tracking", false));
        Assert.assertFalse("Blocked visit must stay blocked while global Zero History remains ON",
            db.recordVisitIfAllowed(TEST_BLOCKED_URL, "Should Stay Blocked"));
    }

    @Test
    public void regularModeSettingsAndPrivacyShieldStillToggleViaZeroHistoryPolicy() {
        Assert.assertTrue(PrivateModeSettingsGuard.canModifyGlobalPreferences(false));
        Assert.assertTrue(PrivateModeSettingsGuard.canClearBrowsingData(false));

        ZeroHistoryPolicy.setZeroHistory(ctx, false);
        Assert.assertTrue(db.recordVisitIfAllowed(TEST_VISIT_URL, "Regular Visit"));
        db.saveBookmark(TEST_BOOKMARK_URL, "Keep Bookmark", "Docs");

        // Regular Settings toggle ON wipes history and enables Zero History.
        Assert.assertTrue(PrivateModeSettingsGuard.setZeroHistoryIfRegular(ctx, false, true));
        Assert.assertTrue(ZeroHistoryPolicy.isZeroHistory(ctx));
        Assert.assertTrue(db.searchHistory("", 50).isEmpty());
        Assert.assertTrue(db.isBookmarked(TEST_BOOKMARK_URL));

        // Regular Privacy Shield apply turns Zero History OFF and updates site protection to STRICT.
        AtomicBoolean appliedAllowSite = new AtomicBoolean(true);
        Assert.assertTrue(PrivateModeSettingsGuard.applyPrivacyShieldChanges(
            ctx, false, false, TEST_HOST, true, true, true, false,
            (shield, popup, strict, allowSite) -> appliedAllowSite.set(allowSite)));
        Assert.assertFalse(ZeroHistoryPolicy.isZeroHistory(ctx));
        Assert.assertFalse(appliedAllowSite.get());
        Assert.assertEquals(FilterSubscriptionManager.ProtectionLevel.STRICT,
            Policy.subscriptions().getSiteProtection(TEST_HOST));

        // Regular Privacy Shield allowSite = true sets site protection OFF.
        Assert.assertTrue(PrivateModeSettingsGuard.applyPrivacyShieldChanges(
            ctx, false, false, TEST_HOST, true, true, false, true,
            (shield, popup, strict, allowSite) -> appliedAllowSite.set(allowSite)));
        Assert.assertTrue(appliedAllowSite.get());
        Assert.assertEquals(FilterSubscriptionManager.ProtectionLevel.OFF,
            Policy.subscriptions().getSiteProtection(TEST_HOST));

        // Regular custom blocklist add & remove work cleanly.
        Assert.assertTrue(PrivateModeSettingsGuard.addCustomBlockDomainIfRegular(ctx, false, TEST_REGULAR_DOMAIN));
        Assert.assertTrue(Policy.userBlockDomains().contains(TEST_REGULAR_DOMAIN));
        Assert.assertTrue(PrivateModeSettingsGuard.removeCustomBlockDomainIfRegular(ctx, false, TEST_REGULAR_DOMAIN));
        Assert.assertFalse(Policy.userBlockDomains().contains(TEST_REGULAR_DOMAIN));

        // Regular Clear Browsing Data runs callback and wipes history while preserving bookmarks.
        Assert.assertTrue(db.recordVisitIfAllowed(TEST_VISIT_URL, "Visit Before Clear"));
        AtomicBoolean clearedCallback = new AtomicBoolean(false);
        Assert.assertTrue(PrivateModeSettingsGuard.clearBrowsingDataIfRegular(
            ctx, false, () -> clearedCallback.set(true)));
        Assert.assertTrue(clearedCallback.get());
        Assert.assertTrue(db.searchHistory("", 50).isEmpty());
        Assert.assertTrue(db.isBookmarked(TEST_BOOKMARK_URL));
    }

    @Test
    public void privateModeBlocksRegularOnlyInboxWorkflowsAndKnowledgeRoutes() {
        Assert.assertTrue(in.devos.browser.ui.FeatureRegistry.find("workflow_studio").regularOnly);
        Assert.assertTrue(in.devos.browser.ui.FeatureRegistry.find("agent_inbox").regularOnly);
        Assert.assertTrue(in.devos.browser.ui.FeatureRegistry.find("knowledge").regularOnly);
        Assert.assertTrue(ComposeHostActivity.isRegularOnlyRoute(ComposeHostActivity.ROUTE_INBOX));
        Assert.assertTrue(ComposeHostActivity.isRegularOnlyRoute(ComposeHostActivity.ROUTE_WORKFLOWS));
        Assert.assertTrue(ComposeHostActivity.isRegularOnlyRoute(ComposeHostActivity.ROUTE_KNOWLEDGE));
        Assert.assertTrue(ComposeHostActivity.isRegularOnlyRoute(ComposeHostActivity.ROUTE_HISTORY));

        Intent wfGuest = ComposeHostActivity.workflowsIntent(ctx, false, true);
        Assert.assertTrue(wfGuest.getBooleanExtra(ComposeHostActivity.EXTRA_GUEST, false));
        try (ActivityScenario<ComposeHostActivity> sc = ActivityScenario.launch(wfGuest)) {
            sc.onActivity(a -> Assert.assertTrue(
                (a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0));
        }

        Intent inboxGuest = ComposeHostActivity.inboxIntent(ctx, false, true);
        Assert.assertTrue(inboxGuest.getBooleanExtra(ComposeHostActivity.EXTRA_GUEST, false));
        try (ActivityScenario<ComposeHostActivity> sc = ActivityScenario.launch(inboxGuest)) {
            sc.onActivity(a -> Assert.assertTrue(
                (a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0));
        }
    }

    private static int countMatching(SQLiteDatabase database, String table, String where, String arg) {
        try (Cursor c = database.rawQuery("SELECT COUNT(*) FROM " + table + " WHERE " + where, new String[]{arg})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }
}
