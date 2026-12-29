package in.devos.browser;

import android.animation.ValueAnimator;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import in.devos.browser.ai.AiProvider;
import in.devos.browser.ai.EmbeddedLlamaRuntime;
import in.devos.browser.ai.NativeInferenceRuntime;
import in.devos.browser.extensions.runtime.ExtensionManager;
import in.devos.browser.privacy.FilterSubscriptionManager;
import in.devos.browser.privacy.LinkSafetyChecker;
import in.devos.browser.privacy.PrivacyEngine;
import in.devos.browser.storage.DevOsDb;
import in.devos.browser.ui.*;

public class Browser extends Activity {
    static final int NAVY = 0xff11244a, GREEN = 0xff006b51;
    LinearLayout bottom, videoSnifferBar;
    Button snifferPlayBtn, snifferDlBtn;
    boolean guest, strict;
    final java.util.concurrent.FutureTask<Boolean> filters = new java.util.concurrent.FutureTask<>(()->{
        Policy.load(getAssets().open("light.txt"));
        return true;
    });

    static final int ORANGE = 0xffe9550b;
    Button shieldButton, reload, askPageBtn;
    android.util.AtomicFile languageFile;

    android.graphics.drawable.Drawable icon(String name,int color) {
        int id = getResources().getIdentifier(name,"drawable",getPackageName());
        android.graphics.drawable.Drawable image = getDrawable(id).mutate();
        image.setTint(color);
        image.setBounds(0,0,dp(24),dp(24));
        return image;
    }

    Button action(String image,int color,Runnable task) {
        Button b = button("",task);
        b.setCompoundDrawables(null,icon(image,color),null,null);
        b.setPadding(0,dp(12),0,0);
        b.setBackgroundColor(Color.TRANSPARENT);
        return b;
    }

    void nav(Button b) {
        SpatialEffects.attachSpringTap(b, true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,dp(48),1);
        p.gravity = Gravity.CENTER_VERTICAL;
        bottom.addView(b,p);
    }

    void privateMode() {
        if (guest) finish();
        else startActivity(new Intent(this,PrivateBrowser.class));
    }

    SharedPreferences prefs;
    LinearLayout root, bar;
    ProgressBar loadBar;
    FrameLayout stage;
    EditText address;
    Button tabsButton;
    WebView current;
    ArrayList<WebView> tabs = new ArrayList<>();
    HashSet<WebView> desktopTabs = new HashSet<>();
    HashSet<WebView> pinnedTabs = new HashSet<>();
    java.util.concurrent.ConcurrentHashMap<WebView, String> tabHosts = new java.util.concurrent.ConcurrentHashMap<>();
    java.util.concurrent.ConcurrentHashMap<WebView, long[]> tabRedirects = new java.util.concurrent.ConcurrentHashMap<>();
    final java.util.Map<WebView, String> tabLastDispatchedUrl =
        Collections.synchronizedMap(new java.util.WeakHashMap<>());
    java.util.concurrent.ConcurrentHashMap<String, Boolean> allowedSiteCache = new java.util.concurrent.ConcurrentHashMap<>();
    java.util.concurrent.ConcurrentHashMap<String, Integer> jsOverrideCache = new java.util.concurrent.ConcurrentHashMap<>();
    final java.util.Map<String, FilterSubscriptionManager.ProtectionLevel> sessionSiteLevels =
        new java.util.concurrent.ConcurrentHashMap<>();
    boolean bottomOmnibar = false;
    boolean simpleMode = false;
    final java.util.Set<String> sessionAllowedRiskyHosts = java.util.concurrent.ConcurrentHashMap.newKeySet();
    LinearLayout findBar;
    EditText findInput;
    TextView findCount;
    Button siteLockBtn;
    boolean dataSaver = false;
    boolean noHistoryTracking = true;
    int textZoom = 100;
    int omnibarMode = 0; // 0 = Search, 1 = Ask AI, 2 = Agent [BETA]
    ArrayDeque<String> recentlyClosed = new ArrayDeque<>();
    ValueCallback<Uri[]> fileUploadCallback;
    static final int REQ_FILE_UPLOAD = 4102;
    static final int REQ_EXT_ZIP = 4103;
    static final int REQ_SUBTITLE = 4104;
    static final int REQ_COMPOSE_HOST = 4105;
    String pendingShieldHost = "";
    AgentScreen.Bridge activeAgentBridge;
    final in.devos.browser.agent.NavigationTracker agentNavTracker = new in.devos.browser.agent.NavigationTracker();
    volatile String agentLastObsId = "";
    volatile String agentLastObsUrl = "";
    final java.util.concurrent.atomic.AtomicLong agentObsSeq = new java.util.concurrent.atomic.AtomicLong(0L);
    Theme theme;
    private Object backInvokedCallback;

    private static String tabIdOf(WebView w) {
        return w == null ? "" : String.valueOf(System.identityHashCode(w));
    }

    private void markPriorLoadIfInFlight(long reqId, WebView w) {
        if (w == null || w.getProgress() >= 100) return;
        String liveUrl = w.getUrl() == null ? "" : w.getUrl();
        String lastUrl = tabLastDispatchedUrl.get(w);
        if (lastUrl == null) lastUrl = "";
        if (liveUrl.isEmpty() && lastUrl.isEmpty()) return;
        if (!liveUrl.isEmpty()) {
            agentNavTracker.markPriorLoadInFlight(reqId, liveUrl);
        }
        if (!lastUrl.isEmpty() && !lastUrl.equals(liveUrl)) {
            agentNavTracker.markPriorLoadInFlight(reqId, lastUrl);
        }
    }
    AtomicInteger blocked = new AtomicInteger();
    AtomicInteger popupsBlocked = new AtomicInteger();
    AtomicInteger customBlocked = new AtomicInteger();
    int lastTabCount = 0;
    volatile boolean shield, popupBlock;
    boolean hindi;
    View full;
    WebChromeClient.CustomViewCallback callback;

    String t(String en, String hi) { return hindi ? hi : en; }
    int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    void say(String s) { Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }

    Button button(String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(NAVY);
        b.setTextSize(16);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(4),0,dp(4),0);
        b.setBackgroundColor(Color.WHITE);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 33) {
            android.window.OnBackInvokedCallback cb = this::handleBackAction;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            backInvokedCallback = cb;
        }
        guest = this instanceof PrivateBrowser;
        theme = Theme.load(this);
        new Thread(filters).start();
        if (!guest) {
            for (String dom : getSharedPreferences("devos_custom_blocklist", MODE_PRIVATE)
                    .getStringSet("domains", Collections.emptySet())) {
                Policy.addUserBlockDomain(dom);
            }
            new Thread(() -> {
                java.io.File[] entries = getDataDir().listFiles();
                if (entries != null) for (java.io.File f : entries) {
                    if (f.getName().startsWith("app_webview_guest_")) deleteRecursive(f);
                }
            }).start();
        }
        prefs = getPreferences(0);
        languageFile = new android.util.AtomicFile(new java.io.File(getFilesDir(),"language"));
        hindi = readHindi();
        strict = prefs.getBoolean("strict",false);
        shield = prefs.getBoolean("shield",true);
        popupBlock = prefs.getBoolean("popup_block",true);
        dataSaver = prefs.getBoolean("data_saver",false);
        noHistoryTracking = prefs.getBoolean("no_history_tracking",true);
        bottomOmnibar = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE).getBoolean("bottom_omnibar", false);
        simpleMode = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE).getBoolean("simple_mode", false);
        textZoom = prefs.getInt("text_zoom",100);
        if (!guest && noHistoryTracking) {
            wipeAllHistoryData();
        }
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        root.setOnApplyWindowInsetsListener((v,i) -> {
            v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(),
                i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
            return i;
        });
        setContentView(root);
        bar = new LinearLayout(this);
        bar.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, 0f, dp(1)));
        bar.setPadding(dp(4), 0, dp(6), 0);
        bar.setElevation(dp(4));
        shieldButton = action(guest?"private_mode":"shield", theme.adaptiveColor(0xff10b981), this::protections);
        SpatialEffects.attachSpringTap(shieldButton, true);
        bar.addView(shieldButton,dp(42),dp(48));
        siteLockBtn = action("lock", theme.isDark() ? 0xff6ee7b7 : theme.adaptiveColor(0xff10b981), this::siteInfo);
        siteLockBtn.setContentDescription(t("Site info and permissions","साइट जानकारी व अनुमति"));
        siteLockBtn.setVisibility(View.GONE);
        SpatialEffects.attachSpringTap(siteLockBtn, true);
        bar.addView(siteLockBtn, dp(34), dp(48));
        address = new EditText(this);
        address.setSingleLine();
        address.setTextSize(14.5f);
        address.setTypeface(Theme.font(this, false));
        address.setTextColor(theme.text);
        address.setHintTextColor(theme.textMuted);
        address.setSelectAllOnFocus(true);
        address.setInputType(17);
        boolean privateInput = guest || noHistoryTracking;
        address.setImeOptions(privateInput ? (2 | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) : 2);
        if (privateInput) address.setSaveEnabled(false);
        address.setBackground(SpatialEffects.glassCard(theme.surfaceAlt, theme.border, dp(22), dp(1)));
        address.setPadding(dp(14),0,dp(12),0);
        address.setOnEditorActionListener(this::submit);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(address,new LinearLayout.LayoutParams(0,dp(40),1));
        askPageBtn = button("✦", this::summarizePage);
        askPageBtn.setTextSize(14);
        askPageBtn.setTypeface(Theme.font(this, true));
        askPageBtn.setTextColor(Color.WHITE);
        askPageBtn.setBackground(theme.brandGradient(dp(18)));
        askPageBtn.setContentDescription(t("Ask AI about this page", "इस पेज के बारे में AI से पूछें"));
        askPageBtn.setVisibility(View.GONE);
        SpatialEffects.attachSpringTap(askPageBtn, true);
        LinearLayout.LayoutParams askLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        askLp.leftMargin = dp(6);
        bar.addView(askPageBtn, askLp);
        tabsButton = button("0",this::showTabs);
        tabsButton.setTypeface(Theme.font(this, true));
        reload = action("reload",theme.text,()->{ if(current!=null) current.reload(); });
        SpatialEffects.attachSpringTap(reload, true);
        bar.addView(reload,dp(42),dp(48));
        loadBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        loadBar.setMax(100);
        loadBar.setVisibility(View.GONE);
        loadBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.BRAND_ORANGE));
        loadBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.TRANSPARENT));
        buildFindBar();
        stage = new FrameLayout(this);
        if (bottomOmnibar) {
            root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
            root.addView(findBar, -1, dp(48));
            root.addView(loadBar, -1, dp(3));
            root.addView(bar, -1, dp(56));
        } else {
            root.addView(bar, -1, dp(56));
            root.addView(loadBar, -1, dp(3));
            root.addView(findBar, -1, dp(48));
            root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        bottom = new LinearLayout(this);
        root.addView(bottom,-1,dp(60));
        bottom.setElevation(dp(12));
        android.graphics.drawable.GradientDrawable bottomBg = new android.graphics.drawable.GradientDrawable();
        bottomBg.setColor(theme.isDark() ? 0xf20b0e15 : 0xf8ffffff);
        android.graphics.drawable.GradientDrawable topLine = new android.graphics.drawable.GradientDrawable();
        topLine.setColor(theme.isDark() ? 0x22ffffff : 0x16000000);
        android.graphics.drawable.LayerDrawable bottomLayers = new android.graphics.drawable.LayerDrawable(
            new android.graphics.drawable.Drawable[]{topLine, bottomBg});
        bottomLayers.setLayerInset(1, 0, dp(1), 0, 0);
        bottom.setBackground(bottomLayers);
        nav(action("back",theme.text,this::onBackPressed));
        nav(action("forward",theme.text,()->{if(current!=null && current.canGoForward()) current.goForward();}));
        nav(action("menu",theme.accent,this::menu));
        FrameLayout tabSlot = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable badge = round(theme.surface,6);
        badge.setStroke(dp(2),theme.text);
        tabsButton.setStateListAnimator(null);
        tabsButton.setBackground(badge);
        tabsButton.setPadding(0,0,0,0);
        tabsButton.setTextSize(13);
        tabsButton.setTextColor(theme.text);
        tabSlot.addView(tabsButton,new FrameLayout.LayoutParams(dp(26),dp(26),Gravity.CENTER));
        SpatialEffects.attachSpringTap(tabSlot, true);
        tabSlot.setOnClickListener(v->showTabs());
        bottom.addView(tabSlot,new LinearLayout.LayoutParams(0,-1,1));
        nav(action("home",theme.text,this::home));
        videoSnifferBar = new LinearLayout(this);
        videoSnifferBar.setOrientation(LinearLayout.HORIZONTAL);
        videoSnifferBar.setGravity(Gravity.CENTER_VERTICAL);
        videoSnifferBar.setPadding(dp(6), dp(4), dp(6), dp(4));
        videoSnifferBar.setBackground(SpatialEffects.glassCard(
            theme.isDark() ? 0xe6131823 : 0xf4ffffff,
            (Theme.BRAND_ORANGE & 0x00ffffff) | 0x88000000,
            dp(24), dp(1)));
        videoSnifferBar.setElevation(dp(8));
        snifferPlayBtn = button("", this::video);
        snifferPlayBtn.setTextSize(12.5f);
        snifferPlayBtn.setTypeface(Theme.font(this, true));
        snifferPlayBtn.setTextColor(Color.WHITE);
        snifferPlayBtn.setBackground(theme.brandGradient(dp(18)));
        snifferPlayBtn.setPadding(dp(12), 0, dp(12), 0);
        SpatialEffects.attachSpringTap(snifferPlayBtn, true);
        videoSnifferBar.addView(snifferPlayBtn, new LinearLayout.LayoutParams(-2, dp(34)));
        snifferDlBtn = button("↓", this::downloadSniffedVideo);
        snifferDlBtn.setTextSize(15);
        snifferDlBtn.setTypeface(Theme.font(this, true));
        snifferDlBtn.setTextColor(theme.adaptiveColor(Theme.BRAND_ORANGE));
        snifferDlBtn.setBackground(round((Theme.BRAND_ORANGE & 0x00ffffff) | 0x22000000, 18));
        snifferDlBtn.setContentDescription(t("Download video", "वीडियो डाउनलोड करें"));
        SpatialEffects.attachSpringTap(snifferDlBtn, true);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        dlLp.leftMargin = dp(6);
        videoSnifferBar.addView(snifferDlBtn, dlLp);
        localize();
        String incoming = getIntent().getDataString();
        String sharedRawForCheck = null;
        if (incoming == null && Intent.ACTION_SEND.equals(getIntent().getAction())) {
            String shared = getIntent().getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null && !shared.trim().isEmpty()) {
                String trimmed = shared.trim();
                String extracted = LinkSafetyChecker.extractFirstUrl(trimmed);
                if (!extracted.isEmpty()) {
                    sharedRawForCheck = trimmed;
                } else {
                    String secureShared = Policy.secure(trimmed);
                    incoming = secureShared != null ? cleanUrl(secureShared) : searchUrl(trimmed);
                }
            }
        }
        String url = Policy.secure(incoming == null ? "" : incoming);
        if (sharedRawForCheck != null) {
            restoreSessionIfEnabled();
            home();
            final String msgToCheck = sharedRawForCheck;
            root.post(() -> showLinkCheckResultDialog(msgToCheck));
        } else if (url != null) {
            if (media(url)) { home(); openMedia(url); }
            else open(url);
        } else {
            restoreSessionIfEnabled();
            home();
            if (!guest && OnboardingScreen.shouldShow(this)) {
                root.post(this::openOnboarding);
            }
        }
    }

    String searchUrl(String query) {
        SharedPreferences bp = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE);
        int idx = bp.getInt("search_engine", 0);
        if (idx == PrivacyEngine.SEARCH_ENGINES.length) {
            String custom = bp.getString("custom_search_url", "");
            if (PrivacyEngine.isValidSearchTemplate(custom)) {
                return custom.replace("{query}", Uri.encode(query));
            }
        }
        String template = PrivacyEngine.SEARCH_ENGINES[
            Math.max(0, Math.min(PrivacyEngine.SEARCH_ENGINES.length - 1, idx))][1];
        return template.replace("{query}", Uri.encode(query));
    }

    void buildFindBar() {
        findBar = new LinearLayout(this);
        findBar.setOrientation(LinearLayout.HORIZONTAL);
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        findBar.setBackgroundColor(theme.surface);
        findBar.setPadding(dp(12), dp(4), dp(8), dp(4));
        findBar.setVisibility(View.GONE);
        findInput = new EditText(this);
        findInput.setSingleLine();
        findInput.setHint(t("Find on page…","पेज पर खोजें…"));
        findInput.setTextSize(14);
        findInput.setTypeface(Theme.font(this, false));
        findInput.setTextColor(theme.text);
        findInput.setHintTextColor(theme.textMuted);
        findInput.setBackground(round(theme.surfaceAlt, 12));
        findInput.setPadding(dp(12), 0, dp(10), 0);
        if (guest || noHistoryTracking) {
            findInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            findInput.setSaveEnabled(false);
        } else {
            findInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        }
        findInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (current == null) return;
                String q = s.toString().trim();
                if (q.isEmpty()) {
                    current.clearMatches();
                    findCount.setText("");
                } else {
                    current.findAllAsync(q);
                }
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        findInput.setOnEditorActionListener((v, actId, ev) -> {
            if (current != null && (ev == null || ev.getAction() == KeyEvent.ACTION_DOWN)) current.findNext(true);
            return true;
        });
        findBar.addView(findInput, new LinearLayout.LayoutParams(0, dp(36), 1));
        findCount = new TextView(this);
        findCount.setTextSize(12);
        findCount.setTypeface(Theme.font(this, true));
        findCount.setTextColor(theme.textMuted);
        findCount.setPadding(dp(8), 0, dp(4), 0);
        findBar.addView(findCount, new LinearLayout.LayoutParams(-2, -2));
        Button prev = button("▲", () -> { if (current != null) current.findNext(false); });
        prev.setTextSize(12);
        prev.setTextColor(theme.text);
        prev.setBackgroundColor(Color.TRANSPARENT);
        findBar.addView(prev, dp(36), dp(40));
        Button next = button("▼", () -> { if (current != null) current.findNext(true); });
        next.setTextSize(12);
        next.setTextColor(theme.text);
        next.setBackgroundColor(Color.TRANSPARENT);
        findBar.addView(next, dp(36), dp(40));
        Button close = button("✕", this::closeFindBar);
        close.setTextSize(14);
        close.setTextColor(theme.textMuted);
        close.setBackgroundColor(Color.TRANSPARENT);
        findBar.addView(close, dp(36), dp(40));
    }

    @Override @SuppressWarnings("deprecation")
    public void startActivity(Intent intent) {
        super.startActivity(intent);
        if (intent != null && intent.getComponent() != null
            && intent.getComponent().getClassName().endsWith("ComposeHostActivity")) {
            overridePendingTransition(R.anim.apple_push_in, R.anim.apple_push_out);
        }
    }

    @Override @SuppressWarnings("deprecation")
    public void startActivityForResult(Intent intent, int requestCode) {
        super.startActivityForResult(intent, requestCode);
        if (intent != null && intent.getComponent() != null
            && intent.getComponent().getClassName().endsWith("ComposeHostActivity")) {
            overridePendingTransition(R.anim.apple_push_in, R.anim.apple_push_out);
        }
    }

    void closeFindBar() {
        if (findBar == null) return;
        findBar.setVisibility(View.GONE);
        if (findInput != null) findInput.setText("");
        if (findCount != null) findCount.setText("");
        if (current != null) current.clearMatches();
        getSystemService(android.view.inputmethod.InputMethodManager.class)
            .hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    String cleanUrl(String url) {
        SharedPreferences bp = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE);
        return bp.getBoolean("strip_tracking", true) ? PrivacyEngine.stripTrackingParams(url) : url;
    }

    boolean submit(TextView v,int id,KeyEvent event) {
        if(event!=null && event.getAction()!=KeyEvent.ACTION_DOWN) return true;
        String s = v.getText().toString().trim();
        if (s.isEmpty()) return true;
        String target = Policy.secure(s);
        if (target == null && s.contains(".") && !s.contains(":"))
            target = Policy.secure("https://" + s);
        if (target == null) target = searchUrl(s);
        else target = cleanUrl(target);
        getSystemService(android.view.inputmethod.InputMethodManager.class)
            .hideSoftInputFromWindow(v.getWindowToken(),0);
        if(media(target)) openMedia(target); else open(target);
        return true;
    }

    void home() {
        if (current != null) current.onPause();
        current = null;
        if (loadBar != null) loadBar.setVisibility(View.GONE);
        closeFindBar();
        if (siteLockBtn != null) siteLockBtn.setVisibility(View.GONE);
        if (askPageBtn != null) askPageBtn.setVisibility(View.GONE);
        stage.removeAllViews();
        address.setText("");
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(16),dp(16),dp(16),dp(14));
        panel.setBackground(SpatialEffects.ambientBackdrop(theme.bg, theme.isDark(), guest));

        // Glowing spatial brand header + maturity pill
        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.browseros_icon);
        logo.setContentDescription("browserOS");
        logo.setElevation(dp(8));
        SpatialEffects.attach3DTilt(logo, 10f);
        brand.addView(logo,dp(46),dp(46));
        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(12),0,0,0);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        if (guest) {
            title.setText(t("Private Mode","निजी मोड"));
            title.setTextColor(theme.text);
        } else {
            android.text.SpannableString wordmark = new android.text.SpannableString("browserOS");
            int baseColor = theme.isDark() ? 0xffffffff : 0xff26162a;
            int osColor = theme.isDark() ? 0xffff873d : 0xffb84a00;
            wordmark.setSpan(new android.text.style.ForegroundColorSpan(baseColor), 0, 7, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            wordmark.setSpan(new android.text.style.ForegroundColorSpan(osColor), 7, 9, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            title.setText(wordmark);
        }
        title.setTypeface(Theme.font(this, true));
        title.setTextSize(23);
        titleRow.addView(title);
        TextView alphaTag = stageBadge(guest ? "ISOLATED" : "BETA", guest ? Theme.BRAND_CYAN : Theme.BRAND_ORANGE);
        LinearLayout.LayoutParams atlp = new LinearLayout.LayoutParams(-2,-2);
        atlp.leftMargin = dp(8);
        titleRow.addView(alphaTag, atlp);
        brandText.addView(titleRow);
        TextView tagline = new TextView(this);
        tagline.setText(guest?t("No history · Keys & downloads blocked","कोई इतिहास नहीं · अलग सत्र")
            :t("AI Assistant · Privacy Protection · Media · Free","AI सहायक · गोपनीयता सुरक्षा · मीडिया"));
        tagline.setTextSize(11);
        tagline.setTypeface(Theme.font(this, false));
        tagline.setTextColor(guest?theme.adaptiveColor(Theme.BRAND_CYAN):theme.textMuted);
        brandText.addView(tagline);
        brand.addView(brandText, new LinearLayout.LayoutParams(0,-2,1));
        panel.addView(brand,-1,dp(60));

        // Simple / Family Mode: calm, large-text 4-card layout designed for parents & non-technical users
        if (simpleMode) {
            renderSimpleFamilyHome(panel);
            return;
        }

        // Minimal 3-mode Omnibar pill switcher with Apple sliding spring thumb
        FrameLayout modeContainer = new FrameLayout(this);
        modeContainer.setPadding(dp(4), dp(4), dp(4), dp(4));
        modeContainer.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(16), dp(1)));
        View modeThumb = new View(this);
        modeThumb.setBackground(theme.brandGradient(dp(12)));
        modeContainer.addView(modeThumb, new FrameLayout.LayoutParams(0, dp(34)));

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        modeRow.setElevation(dp(2));
        EditText search = new EditText(this);
        String[] modeNames = {
            t("Search", "खोज"),
            t("✦ Ask", "✦ AI"),
            t("Agent", "एजेंट")
        };
        Button[] modeBtns = new Button[3];
        Runnable syncMode = () -> {
            for (int m = 0; m < 3; m++) {
                boolean active = (omnibarMode == m);
                modeBtns[m].setTextColor(active ? Color.WHITE : theme.textMuted);
                modeBtns[m].setBackgroundColor(Color.TRANSPARENT);
            }
            modeContainer.post(() -> {
                int innerW = modeRow.getWidth();
                if (innerW > 0) {
                    int segW = innerW / 3;
                    ViewGroup.LayoutParams tlp = modeThumb.getLayoutParams();
                    if (tlp.width != segW) {
                        tlp.width = segW;
                        modeThumb.setLayoutParams(tlp);
                    }
                    SpatialEffects.glidePill(modeThumb, omnibarMode * segW);
                }
            });
            search.setHint(omnibarMode == 0 ? address.getHint()
                : (omnibarMode == 1 ? t("Ask on-device AI anything…", "ऑफ़लाइन AI से कुछ भी पूछें…")
                : t("Give browserOS Agent a task…", "एजेंट को कार्य दें…")));
        };
        for (int m = 0; m < 3; m++) {
            final int idx = m;
            Button mb = button(modeNames[m], () -> {
                if (omnibarMode != idx) {
                    modeContainer.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    omnibarMode = idx;
                    syncMode.run();
                }
            });
            mb.setTextSize(12);
            mb.setTypeface(Theme.font(this, true));
            mb.setMinHeight(0);
            mb.setMinimumHeight(0);
            mb.setBackgroundColor(Color.TRANSPARENT);
            modeBtns[m] = mb;
            modeRow.addView(mb, new LinearLayout.LayoutParams(0, dp(34), 1));
        }
        modeContainer.addView(modeRow, new FrameLayout.LayoutParams(-1, dp(34)));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.topMargin = dp(8);
        panel.addView(modeContainer, mlp);

        search.setSingleLine();
        search.setTextSize(15);
        search.setTypeface(Theme.font(this, false));
        search.setTextColor(theme.text);
        search.setHintTextColor(theme.textMuted);
        search.setInputType(17);
        boolean privSearch = guest || noHistoryTracking;
        search.setImeOptions(privSearch ? (3 | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) : 3);
        if (privSearch) search.setSaveEnabled(false);
        search.setOnEditorActionListener((v, actId, ev) -> {
            if (ev != null && ev.getAction() != KeyEvent.ACTION_DOWN) return true;
            String q = v.getText().toString().trim();
            if (q.isEmpty()) return true;
            if (omnibarMode == 1) {
                v.setText("");
                startActivity(in.devos.browser.ui.compose.ComposeHostActivity.chatIntent(this, hindi, guest, q, ""));
                return true;
            }
            if (omnibarMode == 2) {
                v.setText("");
                openAgent(q, true);
                return true;
            }
            return submit(v, actId, ev);
        });
        search.setCompoundDrawables(icon("search", Theme.BRAND_ORANGE), null, null, null);
        search.setCompoundDrawablePadding(dp(12));
        search.setPadding(dp(16), 0, dp(12), 0);
        search.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(26), dp(1)));
        search.setElevation(dp(8));
        syncMode.run();
        LinearLayout.LayoutParams box = new LinearLayout.LayoutParams(-1, dp(52));
        box.setMargins(0, dp(8), 0, dp(12));
        panel.addView(search, box);

        // Active Local AI status pill (shown cleanly when an offline GGUF is ready)
        in.devos.browser.ai.LocalModelManager.DownloadableModel activeModel =
            new in.devos.browser.ai.LocalModelManager(this).getActiveModel();
        if (activeModel != null) {
            LinearLayout aiPill = new LinearLayout(this);
            aiPill.setGravity(Gravity.CENTER_VERTICAL);
            aiPill.setPadding(dp(12), dp(7), dp(12), dp(7));
            aiPill.setBackground(DesignTokens.interactiveCard(
                this,
                theme.isDark() ? 0xdd0e241d : 0xffe8f8f2,
                0x4410b981,
                0x2810b981,
                DesignTokens.RADIUS_PILL));
            TextView dot = new TextView(this);
            dot.setText("●  " + activeModel.name + t(" · Ready", " · तैयार"));
            dot.setTextSize(11.5f);
            dot.setTypeface(Theme.font(this, true));
            dot.setTextColor(theme.isDark() ? 0xff6ee7b7 : theme.adaptiveColor(0xff10b981));
            dot.setSingleLine();
            dot.setPadding(0, 0, dp(10), 0);
            dot.setEllipsize(android.text.TextUtils.TruncateAt.END);
            aiPill.addView(dot, new LinearLayout.LayoutParams(0, -2, 1));
            TextView chatGo = new TextView(this);
            chatGo.setText(t("Chat →", "चैट →"));
            chatGo.setTextSize(11.5f);
            chatGo.setTypeface(Typeface.DEFAULT_BOLD);
            chatGo.setTextColor(theme.isDark() ? Color.WHITE : theme.adaptiveColor(0xff10b981));
            aiPill.addView(chatGo);
            aiPill.setOnClickListener(v -> {
                if (in.devos.browser.ai.EmbeddedLlamaRuntime.get().isModelLoaded()) {
                    ask();
                } else {
                    openLocalModels();
                }
            });
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
            alp.bottomMargin = dp(10);
            panel.addView(aiPill, alp);
        }

        // 3D-Tilt Glass Action Grid (4×2 Top Shortcuts)
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(22), dp(1)));
        grid.setElevation(dp(6));
        grid.setPadding(dp(4), dp(6), dp(4), dp(6));
        panel.addView(grid, -1, -2);
        LinearLayout row = row(grid);
        tile(row,"assistant",t("Local AI","लोकल AI"),this::openLocalModels);
        tile(row,"globe",t("Agent","एजेंट"),this::openAgent);
        tile(row,"book",t("Knowledge","नॉलेज"),this::openKnowledge);
        tile(row,"play",t("Player","प्लेयर"),this::mediaLink);
        row = row(grid);
        tile(row,"search",t("Search","खोज"),this::openUnifiedSearch);
        tile(row,"bookmark",t("Files","फ़ाइलें"),this::files);
        tile(row,"download",t("Downloads","डाउनलोड"),this::downloads);
        tile(row,"private_mode",guest?t("Exit","बाहर जाएँ"):t("Private","निजी"),this::privateMode);

        // Brave-style Live Shields + UC Data Saver Glass Strip
        LinearLayout shieldBar = new LinearLayout(this);
        shieldBar.setGravity(Gravity.CENTER_VERTICAL);
        shieldBar.setBackground(SpatialEffects.glassCard(
            shield ? (theme.isDark() ? 0xcc0d2f24 : 0xdcdef7ec) : theme.surface,
            shield ? 0x5510b981 : theme.border, dp(16), dp(1)));
        shieldBar.setPadding(dp(12), dp(4), dp(6), dp(4));
        Button shieldBtn = button(shield
            ? t("🛡 Ads: ","🛡 विज्ञापन: ") + blocked.get() + t(" · Popups: "," · पॉपअप: ") + popupsBlocked.get()
            : t("🛡 Shields Off", "🛡 सुरक्षा बंद"), this::protections);
        shieldBtn.setTextSize(12);
        shieldBtn.setTypeface(Typeface.DEFAULT_BOLD);
        shieldBtn.setBackgroundColor(Color.TRANSPARENT);
        shieldBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        shieldBtn.setTextColor(shield ? (theme.isDark() ? 0xff6ee7b7 : theme.adaptiveColor(0xff10b981)) : theme.text);
        shieldBar.addView(shieldBtn, new LinearLayout.LayoutParams(0, dp(40), 1));
        Button dsBtn = button(dataSaver ? t("⚡ Saver ON","⚡ सेवर ON") : t("Data Saver","डेटा सेवर"), this::toggleDataSaver);
        dsBtn.setTextSize(11);
        dsBtn.setTypeface(Typeface.DEFAULT_BOLD);
        dsBtn.setTextColor(dataSaver ? Color.BLACK : theme.text);
        dsBtn.setBackground(dataSaver ? round(0xff10b981, 10) : SpatialEffects.glassCard(theme.surfaceAlt, theme.border, dp(10), dp(1)));
        dsBtn.setPadding(dp(10), 0, dp(10), 0);
        shieldBar.addView(dsBtn, new LinearLayout.LayoutParams(-2, dp(32)));
        LinearLayout.LayoutParams strip = new LinearLayout.LayoutParams(-1, dp(50));
        strip.topMargin = dp(12);
        panel.addView(shieldBar, strip);

        // Quick 1-Tap Toggles Strip (no extra clicks required)
        android.widget.HorizontalScrollView toggleScroll = new android.widget.HorizontalScrollView(this);
        toggleScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        addHomeChip(toggleRow, t("AI Chat", "AI चैट"), Theme.BRAND_CYAN, this::ask);
        addHomeChip(toggleRow, t("Dark Web", "डार्क वेब"), Theme.BRAND_ORANGE, this::toggleDarkWeb);
        addHomeChip(toggleRow, t("Extensions", "एक्सटेंशन"), Theme.BRAND_RED, this::openExtensions);
        addHomeChip(toggleRow, t("Bookmarks", "बुकमार्क"), 0xff10b981, this::bookmarks);
        addHomeChip(toggleRow, t("History", "इतिहास"), Theme.BRAND_CYAN, this::openHistory);
        addHomeChip(toggleRow, t("Spaces", "स्पेसेज़"), Theme.BRAND_ORANGE, this::pickSpace);
        addHomeChip(toggleRow, hindi ? "English" : "हिन्दी", 0xff10b981, this::language);
        toggleScroll.addView(toggleRow);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = dp(10);
        panel.addView(toggleScroll, tlp);

        // Quick-Dial Bookmarks Strip when saved bookmarks exist (!guest)
        if (!guest) {
            Set<String> quickBookmarks = saved();
            if (!quickBookmarks.isEmpty()) {
                android.widget.HorizontalScrollView qdScroll = new android.widget.HorizontalScrollView(this);
                qdScroll.setHorizontalScrollBarEnabled(false);
                LinearLayout qdRow = new LinearLayout(this);
                qdRow.setGravity(Gravity.CENTER_VERTICAL);
                for (String bUrl : quickBookmarks) {
                    String bHost = PrivacyEngine.hostOf(bUrl);
                    String label = bHost.isEmpty() ? bUrl : bHost.replaceFirst("^www\\.", "");
                    addHomeChip(qdRow, "★ " + label, Theme.BRAND_ORANGE, () -> open(cleanUrl(bUrl)));
                }
                qdScroll.addView(qdRow);
                LinearLayout.LayoutParams qdlp = new LinearLayout.LayoutParams(-1, -2);
                qdlp.topMargin = dp(8);
                panel.addView(qdScroll, qdlp);
            }
        }

        // Show compact Local AI setup card ONLY when no on-device model is active (minimal, zero redundancy)
        if (activeModel == null) {
            LinearLayout guide = new LinearLayout(this);
            guide.setGravity(Gravity.CENTER_VERTICAL);
            guide.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(18), dp(1)));
            guide.setPadding(dp(14), dp(11), dp(10), dp(11));
            LinearLayout gCol = new LinearLayout(this);
            gCol.setOrientation(LinearLayout.VERTICAL);
            TextView gHdr = new TextView(this);
            gHdr.setText(t("Run Open-Source AI Offline", "ऑफ़लाइन ओपन-सोर्स AI चलाएँ"));
            gHdr.setTextColor(theme.text);
            gHdr.setTextSize(13f);
            gHdr.setTypeface(Theme.font(this, true));
            gCol.addView(gHdr);
            TextView gTxt = new TextView(this);
            gTxt.setText(t("Qwen3 · Qwen2.5 · Llama 3.2 · No keys needed", "Qwen3 · Qwen2.5 · Llama 3.2 · बिना API कुंजी"));
            gTxt.setTextColor(theme.textMuted);
            gTxt.setTextSize(11f);
            gCol.addView(gTxt);
            guide.addView(gCol, new LinearLayout.LayoutParams(0, -2, 1));
            TextView openAi = DesignTokens.primaryButton(this, theme, t("Models →", "मॉडल →"));
            openAi.setPadding(dp(14), 0, dp(14), 0);
            openAi.setOnClickListener(v -> openLocalModels());
            guide.addView(openAi, new LinearLayout.LayoutParams(-2, dp(38)));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, -2);
            glp.topMargin = dp(10);
            panel.addView(guide, glp);
        }

        // Full Categorized Feature Directory RIGHT ON THE MAIN SCREEN
        java.util.LinkedHashMap<String, java.util.List<FeatureRegistry.Feature>> groups = new java.util.LinkedHashMap<>();
        for (FeatureRegistry.Feature f : FeatureRegistry.FEATURES) {
            if (f.requiresPage) continue;
            if (guest && f.regularOnly) continue;
            String cat = f.category(hindi);
            if (!groups.containsKey(cat)) groups.put(cat, new java.util.ArrayList<>());
            groups.get(cat).add(f);
        }
        for (java.util.Map.Entry<String, java.util.List<FeatureRegistry.Feature>> entry : groups.entrySet()) {
            java.util.List<FeatureRegistry.Feature> list = entry.getValue();
            if (list == null || list.isEmpty()) continue;
            TextView sec = new TextView(this);
            sec.setText(entry.getKey());
            sec.setTextColor(theme.textMuted);
            sec.setTextSize(11.5f);
            sec.setTypeface(Theme.font(this, true));
            sec.setLetterSpacing(0.06f);
            sec.setAllCaps(true);
            sec.setPadding(dp(4), dp(18), dp(4), dp(8));
            panel.addView(sec);

            for (int i = 0; i < list.size(); i += 2) {
                LinearLayout pair = new LinearLayout(this) {
                    @Override protected void onMeasure(int wSpec, int hSpec) {
                        super.onMeasure(wSpec, hSpec);
                        int maxH = dp(118);
                        for (int c = 0; c < getChildCount(); c++) {
                            int ch = getChildAt(c).getMeasuredHeight();
                            if (ch > maxH) maxH = ch;
                        }
                        int exactH = View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.EXACTLY);
                        for (int c = 0; c < getChildCount(); c++) {
                            View child = getChildAt(c);
                            if (child instanceof LinearLayout && child.getMeasuredHeight() != maxH) {
                                int cw = View.MeasureSpec.makeMeasureSpec(child.getMeasuredWidth(), View.MeasureSpec.EXACTLY);
                                child.measure(cw, exactH);
                            }
                        }
                        setMeasuredDimension(getMeasuredWidth(), maxH);
                    }
                };
                pair.setOrientation(LinearLayout.HORIZONTAL);
                pair.setBaselineAligned(false);
                addHomeFeatureCard(pair, list.get(i));
                View mid = new View(this);
                pair.addView(mid, new LinearLayout.LayoutParams(dp(8), 1));
                if (i + 1 < list.size()) {
                    addHomeFeatureCard(pair, list.get(i + 1));
                } else {
                    View spacer = new View(this);
                    pair.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
                }
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
                plp.bottomMargin = dp(8);
                panel.addView(pair, plp);
            }
        }

        // Subtle footer hint for page-specific tools
        TextView foot = new TextView(this);
        foot.setText(t(
            "Page tools (Summarize, Find in Page, Desktop Mode, Save PDF, Zoom, Share Clean Link) appear automatically when browsing a webpage.",
            "पेज टूल्स (सारांश, पेज पर खोजें, डेस्कटॉप मोड, PDF, ज़ूम, साफ़ लिंक) वेबसाइट खोलने पर मेन्यू में उपलब्ध होते हैं।"));
        foot.setTextColor(theme.textMuted);
        foot.setTextSize(11);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(dp(12), dp(12), dp(12), dp(24));
        panel.addView(foot);

        // Staggered Apple spring arrival for top hero blocks
        for (int si = 0; si < Math.min(panel.getChildCount(), 7); si++) {
            SpatialEffects.staggerEntrance(panel.getChildAt(si), si);
        }

        bar.setVisibility(View.GONE);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(panel);
        stage.addView(scroll);
    }

    void addHomeChip(LinearLayout parent, String label, int accentColor, Runnable action) {
        TextView chip = new TextView(this);
        chip.setText(label);
        chip.setTextColor(theme.text);
        chip.setTextSize(12);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(14), dp(8), dp(14), dp(8));
        chip.setBackground(DesignTokens.interactiveCard(
            this,
            theme.surface,
            (accentColor & 0x00ffffff) | 0x55000000,
            (accentColor & 0x00ffffff) | 0x33000000,
            DesignTokens.RADIUS_PILL));
        chip.setMinHeight(dp(36));
        chip.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        parent.addView(chip, lp);
    }

    void addHomeFeatureCard(LinearLayout row, FeatureRegistry.Feature f) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(11), dp(12), dp(11));
        card.setBackground(DesignTokens.interactiveCard(
            this, theme.surface, theme.border,
            theme.isDark() ? 0x26ffffff : 0x14000000,
            DesignTokens.RADIUS_LG));
        card.setMinimumHeight(dp(110));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(icon(f.icon, f.color));
        ic.setScaleType(ImageView.ScaleType.CENTER);
        ic.setBackground(round((f.color & 0x00ffffff) | 0x24000000, 10));
        top.addView(ic, dp(32), dp(32));
        View flex = new View(this);
        top.addView(flex, new LinearLayout.LayoutParams(0, 1, 1));
        TextView badge = DesignTokens.pillBadge(
            this, f.stage.label,
            (f.stage.color & 0x00ffffff) | (theme.isDark() ? 0x26000000 : 0x1a000000),
            theme.adaptiveColor(f.stage.color));
        top.addView(badge);
        card.addView(top, -1, -2);

        TextView title = new TextView(this);
        title.setText(f.name(hindi));
        title.setTextColor(theme.text);
        title.setTextSize(12.5f);
        title.setTypeface(Theme.font(this, true));
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(0, dp(8), 0, dp(2));
        card.addView(title);

        TextView sub = new TextView(this);
        sub.setText(f.desc(hindi));
        sub.setTextColor(theme.textMuted);
        sub.setTextSize(10.5f);
        sub.setTypeface(Theme.font(this, false));
        sub.setMaxLines(2);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(sub);

        card.setContentDescription(f.name(hindi) + ". " + f.desc(hindi));
        SpatialEffects.attach3DTilt(card, 3.0f);
        card.setOnClickListener(v -> runFeature(f.id));
        row.addView(card, new LinearLayout.LayoutParams(0, -2, 1));
    }

    android.graphics.drawable.GradientDrawable round(int color,int radius) {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    LinearLayout row(LinearLayout panel) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0,dp(8),0,dp(8));
        row.setMinimumHeight(dp(90));
        panel.addView(row,-1,-2);
        return row;
    }

    void tile(LinearLayout row,String symbol,String name,Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int color = new int[]{Theme.BRAND_RED,Theme.BRAND_ORANGE,Theme.BRAND_CYAN,GREEN}[row.getChildCount()%4];
        ImageView b = new ImageView(this);
        b.setImageDrawable(icon(symbol,color));
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setBackground(round((color & 0xffffff)|0x22000000,16));
        box.addView(b,dp(46),dp(46));
        TextView caption = new TextView(this);
        caption.setText(name);
        caption.setTextColor(theme.text);
        caption.setTypeface(Theme.font(this, true));
        caption.setTextSize(11.5f);
        caption.setGravity(Gravity.CENTER);
        caption.setPadding(0,dp(6),0,0);
        box.addView(caption);
        box.setContentDescription(name);
        SpatialEffects.attach3DTilt(box, 8f);
        box.setOnClickListener(v->action.run());
        row.addView(box,new LinearLayout.LayoutParams(0,-1,1));
    }

    TextView stageBadge(String label, int color) {
        int fg = theme.adaptiveColor(color);
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(9);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(fg);
        b.setBackground(SpatialEffects.glassCard((color & 0x00ffffff) | (theme.isDark() ? 0x26000000 : 0x1a000000), (fg & 0x00ffffff) | 0x66000000, dp(6), dp(1)));
        b.setPadding(dp(6), dp(2), dp(6), dp(2));
        return b;
    }

    void toggleDataSaver() {
        dataSaver = !dataSaver;
        prefs.edit().putBoolean("data_saver", dataSaver).apply();
        for (WebView w : tabs) w.getSettings().setBlockNetworkImage(dataSaver);
        say(dataSaver ? t("Data Saver ON (images blocked)","डेटा सेवर चालू (इमेज बंद)")
                      : t("Data Saver OFF (images restored)","डेटा सेवर बंद"));
        if (current == null) home();
    }

    void toggleDarkWeb() {
        in.devos.browser.extensions.runtime.ExtensionManager em = in.devos.browser.extensions.runtime.ExtensionManager.get(this);
        in.devos.browser.extensions.registry.ExtensionRegistry.Record rec = em.registry.get("browseros.dark-mode");
        boolean next = rec == null || !rec.enabled;
        em.setEnabled("browseros.dark-mode", next);
        if (current != null) current.reload();
        say(next ? t("Dark Web Mode ON","डार्क वेब मोड चालू") : t("Dark Web Mode OFF","डार्क वेब मोड बंद"));
    }

    void pickPageZoom() {
        String[] labels = {"85%", "100% (Default)", "125%", "150%"};
        int[] values = {85, 100, 125, 150};
        int cur = 1;
        for (int i = 0; i < values.length; i++) if (values[i] == textZoom) cur = i;
        new AlertDialog.Builder(this, theme.dialogTheme())
            .setTitle(t("Text Size / Zoom","फ़ॉन्ट आकार / ज़ूम"))
            .setSingleChoiceItems(labels, cur, (d, i) -> {
                d.dismiss();
                textZoom = values[i];
                prefs.edit().putInt("text_zoom", textZoom).apply();
                for (WebView w : tabs) w.getSettings().setTextZoom(textZoom);
                say(t("Text Zoom: ","ज़ूम: ") + textZoom + "%");
            }).show();
    }

    void shareCleanLink() {
        if (current == null || current.getUrl() == null) return;
        String clean = PrivacyEngine.stripTrackingParams(current.getUrl());
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, clean);
        startActivity(Intent.createChooser(share, t("Share clean link","साफ़ लिंक शेयर करें")));
    }

    void summarizePage() {
        if (current == null) return;
        String pageTitle = current.getTitle() == null ? "" : current.getTitle();
        String pageUrl = current.getUrl() == null ? "" : current.getUrl();
        current.evaluateJavascript("document.body ? document.body.innerText.slice(0,8000) : ''", raw -> {
            String page = "";
            try { Object v = new org.json.JSONTokener(raw).nextValue(); if (v instanceof String) page = (String) v; } catch (Exception ignored) {}
            openPageAiSheet(pageTitle, pageUrl, page);
        });
    }

    void openPageAiSheet(String pageTitle, String pageUrl, String rawPageText) {
        final String pageText = rawPageText == null ? ""
            : (rawPageText.length() > 8000 ? rawPageText.substring(0, 8000) : rawPageText);
        final String host = PrivacyEngine.hostOf(pageUrl);

        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(SpatialEffects.glassCard(
            theme.isDark() ? 0xf50a0e17 : 0xfaf6f7fb, theme.border, dp(26), dp(1)));
        panel.setPadding(dp(16), dp(10), dp(16), dp(16));

        View grabber = new View(this);
        grabber.setBackground(round(theme.isDark() ? 0x44FFFFFF : 0x33000000, 3));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(40), dp(4));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.bottomMargin = dp(10);
        panel.addView(grabber, glp);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView hdrTitle = new TextView(this);
        hdrTitle.setText(t("✦ Ask AI About This Page", "✦ इस पेज के बारे में AI से पूछें"));
        hdrTitle.setTextColor(theme.text);
        hdrTitle.setTextSize(17);
        hdrTitle.setTypeface(Theme.font(this, true));
        titleCol.addView(hdrTitle);
        TextView sub = new TextView(this);
        String subtitle = (pageTitle != null && !pageTitle.trim().isEmpty()) ? pageTitle.trim() : host;
        sub.setText(subtitle.isEmpty() ? t("Current webpage", "वर्तमान वेबपेज") : subtitle);
        sub.setTextColor(theme.textMuted);
        sub.setTextSize(11.5f);
        sub.setSingleLine();
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleCol.addView(sub);
        hdr.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));
        TextView badge = stageBadge("BETA", Theme.BRAND_ORANGE);
        hdr.addView(badge);
        panel.addView(hdr, -1, -2);

        TextView engineView = new TextView(this);
        engineView.setTextSize(11f);
        engineView.setTypeface(Theme.font(this, true));
        engineView.setTextColor(theme.adaptiveColor(Theme.BRAND_CYAN));
        engineView.setPadding(0, dp(6), 0, dp(4));
        panel.addView(engineView);

        // 1-tap quick prompt chips
        android.widget.HorizontalScrollView chipsScroll = new android.widget.HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipsRow = new LinearLayout(this);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);

        final TextView answerView = new TextView(this);
        answerView.setTextColor(theme.text);
        answerView.setTextSize(13.5f);
        answerView.setTypeface(Theme.font(this, false));
        answerView.setLineSpacing(dp(3), 1.25f);
        answerView.setTextIsSelectable(true);

        final String[] lastPrompt = {t("Summarize this page in 5 concise bullet points.", "इस पेज का 5 छोटे बिंदुओं में सारांश दें।")};
        final AtomicBoolean sheetCancelled = new AtomicBoolean(false);
        final AtomicInteger querySeq = new AtomicInteger(0);
        final AiProvider provider = new AiProvider(this, guest);
        final in.devos.browser.engine.PageActionHelper.DetailLevel[] detailLevel = {
            in.devos.browser.engine.PageActionHelper.DetailLevel.CONCISE
        };
        final String[] cloudConsentHost = {""};

        // Inline Read Aloud bar (Play/Pause/Stop + Speed + Voice/Lang status)
        final LinearLayout ttsBar = new LinearLayout(this);
        ttsBar.setOrientation(LinearLayout.VERTICAL);
        ttsBar.setVisibility(View.GONE);
        ttsBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        ttsBar.setBackground(SpatialEffects.glassCard(theme.surfaceAlt, theme.border, dp(14), dp(1)));
        final TextView ttsStatus = new TextView(this);
        ttsStatus.setTextSize(11.5f);
        ttsStatus.setTextColor(theme.text);
        ttsBar.addView(ttsStatus);
        final LinearLayout ttsControls = new LinearLayout(this);
        ttsControls.setGravity(Gravity.CENTER_VERTICAL);
        final float[] ttsRate = {1.0f};
        final ReadAloudController[] sheetTts = {null};
        final TextView ttsPlayPause = DesignTokens.secondaryButton(this, theme, t("Pause", "रोकें"));
        ttsPlayPause.setMinHeight(dp(36));
        ttsPlayPause.setPadding(dp(10), 0, dp(10), 0);
        ttsPlayPause.setOnClickListener(v -> {
            ReadAloudController rc = sheetTts[0];
            if (rc == null) return;
            if (rc.isPlaying()) rc.pause();
            else if (rc.isPaused()) rc.resume();
            else rc.playText(pageText);
        });
        ttsControls.addView(ttsPlayPause, new LinearLayout.LayoutParams(-2, dp(36)));
        final TextView ttsSpeed = DesignTokens.secondaryButton(this, theme, "1.0×");
        ttsSpeed.setMinHeight(dp(36));
        ttsSpeed.setPadding(dp(10), 0, dp(10), 0);
        ttsSpeed.setOnClickListener(v -> {
            float[] rates = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
            int nextIdx = 0;
            for (int i = 0; i < rates.length; i++) if (Math.abs(rates[i] - ttsRate[0]) < 0.05f) nextIdx = (i + 1) % rates.length;
            ttsRate[0] = rates[nextIdx];
            ttsSpeed.setText(String.format(Locale.ROOT, "%.2g×", ttsRate[0]));
            if (sheetTts[0] != null) sheetTts[0].setRate(ttsRate[0]);
        });
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(-2, dp(36));
        spLp.leftMargin = dp(6);
        ttsControls.addView(ttsSpeed, spLp);
        final TextView ttsLangBtn = DesignTokens.secondaryButton(this, theme, t("Voice", "आवाज़"));
        ttsLangBtn.setMinHeight(dp(36));
        ttsLangBtn.setPadding(dp(10), 0, dp(10), 0);
        ttsLangBtn.setOnClickListener(v -> {
            ReadAloudController rc = sheetTts[0];
            if (rc == null || !rc.isReady()) { say(t("Speech engine not ready", "TTS तैयार नहीं है")); return; }
            List<android.speech.tts.Voice> voices = rc.listInstalledVoices();
            if (voices.isEmpty()) { say(t("No offline voices installed — check Android TTS Settings", "कोई ऑफ़लाइन आवाज़ नहीं मिली")); return; }
            String[] labels = new String[Math.min(12, voices.size())];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = voices.get(i).getLocale().getDisplayName() + " (" + voices.get(i).getLocale().toLanguageTag() + ")";
            }
            new AlertDialog.Builder(this).setTitle(t("Choose Offline Voice", "आवाज़ चुनें"))
                .setItems(labels, (d, which) -> rc.setVoice(voices.get(which))).show();
        });
        LinearLayout.LayoutParams vlLp = new LinearLayout.LayoutParams(-2, dp(36));
        vlLp.leftMargin = dp(6);
        ttsControls.addView(ttsLangBtn, vlLp);
        final TextView ttsStop = DesignTokens.secondaryButton(this, theme, t("Stop", "बंद"));
        ttsStop.setMinHeight(dp(36));
        ttsStop.setPadding(dp(10), 0, dp(10), 0);
        ttsStop.setOnClickListener(v -> {
            if (sheetTts[0] != null) sheetTts[0].stop();
            ttsBar.setVisibility(View.GONE);
        });
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-2, dp(36));
        stLp.leftMargin = dp(6);
        ttsControls.addView(ttsStop, stLp);
        ttsBar.addView(ttsControls, -1, -2);
        panel.addView(ttsBar, -1, -2);

        // Detail level segmented pills (Concise / Detailed / Simple)
        LinearLayout detailRow = new LinearLayout(this);
        detailRow.setPadding(0, dp(4), 0, dp(4));
        String[] dLabels = {t("Concise", "संक्षिप्त"), t("Detailed", "विस्तृत"), t("Simple", "सरल")};
        TextView[] dBtns = new TextView[3];
        Runnable paintDetail = () -> {
            for (int i = 0; i < 3; i++) {
                boolean sel = detailLevel[0].ordinal() == i;
                dBtns[i].setTextColor(sel ? Color.WHITE : theme.textMuted);
                dBtns[i].setBackground(sel ? round(theme.adaptiveColor(Theme.BRAND_ORANGE), 10) : round(theme.surfaceAlt, 10));
            }
        };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView b = new TextView(this);
            b.setText(dLabels[i]);
            b.setTextSize(11.5f);
            b.setGravity(Gravity.CENTER);
            b.setTypeface(Theme.font(this, true));
            b.setOnClickListener(v -> {
                detailLevel[0] = in.devos.browser.engine.PageActionHelper.DetailLevel.values()[idx];
                paintDetail.run();
            });
            dBtns[i] = b;
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(32), 1);
            if (i > 0) blp.leftMargin = dp(6);
            detailRow.addView(b, blp);
        }
        paintDetail.run();
        panel.addView(detailRow, -1, -2);

        // Initial provider transparency label
        EmbeddedLlamaRuntime initialLlama = EmbeddedLlamaRuntime.get();
        AiProvider.Kind initialKind = provider.getSelectedKind();
        boolean initialCloud = !initialLlama.isModelLoaded() && initialKind != AiProvider.Kind.OFFLINE
            && initialKind != AiProvider.Kind.LOCAL && initialKind != AiProvider.Kind.LM_STUDIO
            && initialKind != AiProvider.Kind.OLLAMA
            && (!initialKind.requiresKey() || !provider.getApiKey(initialKind).isEmpty());
        engineView.setText(in.devos.browser.engine.PageActionHelper.buildExternalConsentNotice(
            initialLlama.isModelLoaded() ? "On-Device Llama" : (initialCloud ? initialKind.label(hindi) : "Offline Tools"),
            pageUrl, Math.min(pageText.length(), 8000), !initialCloud));

        java.util.function.Consumer<String> runQueryDirect = prompt -> {
            if (pageText.trim().isEmpty()) {
                engineView.setText(t("Engine: No readable text on page", "इंजन: पेज पर पठनीय पाठ नहीं मिला"));
                answerView.setText(t("No visible article text found on this webpage.", "इस वेबपेज पर पढ़ने योग्य पाठ नहीं मिला।"));
                return;
            }
            lastPrompt[0] = prompt;
            final int mySeq = querySeq.incrementAndGet();
            answerView.setText(t("Thinking…", "सोच रहा है…"));

            new Thread(() -> {
                if (sheetCancelled.get() || querySeq.get() != mySeq) return;
                EmbeddedLlamaRuntime llama = EmbeddedLlamaRuntime.get();
                if (llama.isModelLoaded()) {
                    runOnUiThread(() -> {
                        if (!sheetCancelled.get() && querySeq.get() == mySeq) {
                            engineView.setText(t("Local On-Device Llama (data stays on phone)", "लोकल मॉडल (डेटा फ़ोन पर)"));
                            answerView.setText("");
                        }
                    });
                    String excerpt = pageText.length() > 3000 ? pageText.substring(0, 3000) : pageText;
                    List<Map<String, Object>> msgs = new ArrayList<>();
                    Map<String, Object> sys = new LinkedHashMap<>();
                    sys.put("role", "system");
                    sys.put("content", "You are a helpful browser assistant. Answer strictly from the provided webpage excerpt. Preserve source links, note uncertainty or missing facts, and never invent claims.");
                    msgs.add(sys);
                    Map<String, Object> usr = new LinkedHashMap<>();
                    usr.put("role", "user");
                    usr.put("content", prompt + "\n\nWebpage (" + host + "):\n" + excerpt);
                    msgs.add(usr);
                    String formatted = llama.formatChat(msgs);
                    final StringBuilder acc = new StringBuilder();
                    final boolean[] failed = {false};
                    final AtomicBoolean handled = new AtomicBoolean(false);
                    llama.generateStream(formatted, 384, 0.35, new NativeInferenceRuntime.TokenListener() {
                        @Override public void onToken(String token) {
                            if (sheetCancelled.get() || querySeq.get() != mySeq) return;
                            acc.append(token);
                            String snap = in.devos.browser.agent.AgentActionParser.stripThinkTags(acc.toString());
                            if (!snap.isEmpty()) {
                                runOnUiThread(() -> {
                                    if (!sheetCancelled.get() && querySeq.get() == mySeq) answerView.setText(snap);
                                });
                            }
                        }
                        @Override public void onComplete(NativeInferenceRuntime.BenchmarkResult stats) {
                            if (sheetCancelled.get() || querySeq.get() != mySeq) return;
                            if (acc.length() == 0 && handled.compareAndSet(false, true)) {
                                String fb = Offline.find(prompt.toLowerCase(Locale.ROOT).contains("summar") ? "summary" : prompt, pageText,
                                    t("No matching points found.", "कोई संबंधित बिंदु नहीं मिला।"));
                                runOnUiThread(() -> {
                                    if (!sheetCancelled.get() && querySeq.get() == mySeq) {
                                        engineView.setText(t("Engine: Offline Extractive", "इंजन: ऑफ़लाइन सारांश"));
                                        answerView.setText(fb);
                                    }
                                });
                            }
                        }
                        @Override public void onError(String message) {
                            failed[0] = true;
                        }
                    });
                    if (handled.get() || (!failed[0] && acc.length() > 0)) return;
                }

                if (sheetCancelled.get() || querySeq.get() != mySeq) return;
                AiProvider.Kind kind = provider.getSelectedKind();
                String apiKey = kind.requiresKey() ? provider.getApiKey(kind) : "";
                if (kind != AiProvider.Kind.OFFLINE && (!kind.requiresKey() || (apiKey != null && !apiKey.isEmpty()))) {
                    runOnUiThread(() -> {
                        if (!sheetCancelled.get() && querySeq.get() == mySeq) {
                            engineView.setText(t("Engine: ", "इंजन: ") + kind.label(hindi));
                        }
                    });
                    try {
                        org.json.JSONArray arr = new org.json.JSONArray();
                        arr.put(new org.json.JSONObject()
                            .put("role", "user")
                            .put("content", prompt + "\n\nWebpage (" + host + "):\n" + pageText));
                        AiProvider.Response resp = provider.complete(
                            kind,
                            provider.getModel(kind),
                            apiKey,
                            provider.getEndpoint(kind),
                            provider.getAccountId(),
                            "Answer strictly based on the provided webpage text. Be concise, preserve links, and state uncertainty.",
                            arr
                        );
                        if (!sheetCancelled.get() && querySeq.get() == mySeq) {
                            String cleaned = in.devos.browser.agent.AgentActionParser.stripThinkTags(resp.text);
                            runOnUiThread(() -> {
                                if (!sheetCancelled.get() && querySeq.get() == mySeq) answerView.setText(cleaned);
                            });
                            return;
                        }
                    } catch (Exception ignored) {}
                }

                if (sheetCancelled.get() || querySeq.get() != mySeq) return;
                boolean isSum = prompt.toLowerCase(Locale.ROOT).contains("summar")
                    || prompt.toLowerCase(Locale.ROOT).contains("bullet")
                    || prompt.toLowerCase(Locale.ROOT).contains("key facts")
                    || prompt.contains("सारांश");
                String offlineAns = Offline.find(
                    isSum ? "summary" : prompt,
                    pageText,
                    t("No direct match found in page text. Load a local GGUF model or configure an AI key for deeper answers.",
                      "पेज में सीधा मिलान नहीं मिला। गहरे उत्तरों के लिए लोकल मॉडल या AI कुंजी जोड़ें।")
                );
                runOnUiThread(() -> {
                    if (!sheetCancelled.get() && querySeq.get() == mySeq) {
                        engineView.setText(t("Offline Extractive (no network call) · Generated excerpt", "ऑफ़लाइन एक्सट्रैक्टिव (नेटवर्क नहीं)"));
                        answerView.setText(offlineAns + "\n\n" + t("Source: ", "स्रोत: ") + pageUrl);
                    }
                });
            }).start();
        };

        // Consent gate before sending page text to an external cloud BYO provider
        java.util.function.Consumer<String> runQuery = prompt -> {
            EmbeddedLlamaRuntime llama = EmbeddedLlamaRuntime.get();
            AiProvider.Kind kind = provider.getSelectedKind();
            boolean isExternalCloud = !llama.isModelLoaded()
                && kind != AiProvider.Kind.OFFLINE
                && kind != AiProvider.Kind.LOCAL
                && kind != AiProvider.Kind.LM_STUDIO
                && kind != AiProvider.Kind.OLLAMA
                && (!kind.requiresKey() || !provider.getApiKey(kind).isEmpty());
            if (isExternalCloud && !host.equals(cloudConsentHost[0])) {
                String notice = in.devos.browser.engine.PageActionHelper.buildExternalConsentNotice(
                    kind.label(hindi), pageUrl, Math.min(pageText.length(), 8000), false);
                new AlertDialog.Builder(this)
                    .setTitle(t("Send page text to AI provider?", "पेज पाठ AI प्रदाता को भेजें?"))
                    .setMessage(notice)
                    .setNegativeButton(t("Cancel", "रद्द करें"), null)
                    .setPositiveButton(t("Send Once", "अभी भेजें"), (d, w) -> {
                        cloudConsentHost[0] = host;
                        runQueryDirect.accept(prompt);
                    })
                    .show();
                return;
            }
            runQueryDirect.accept(prompt);
        };

        addHomeChip(chipsRow, t("Summarize", "सारांश"), Theme.BRAND_ORANGE,
            () -> runQuery.accept(in.devos.browser.engine.PageActionHelper.buildPrompt(
                in.devos.browser.engine.PageActionHelper.ActionId.SUMMARIZE_CONCISE, detailLevel[0], "", "")));
        addHomeChip(chipsRow, t("Explain Simply", "सरल भाषा"), 0xff10b981,
            () -> runQuery.accept(in.devos.browser.engine.PageActionHelper.buildPrompt(
                in.devos.browser.engine.PageActionHelper.ActionId.SIMPLER_LANGUAGE,
                in.devos.browser.engine.PageActionHelper.DetailLevel.SIMPLER, "", "")));
        addHomeChip(chipsRow, t("Read Aloud", "सुनें"), Theme.BRAND_CYAN, () -> {
            if (pageText.trim().isEmpty()) { say(t("No readable text on this page", "कोई पठनीय पाठ नहीं")); return; }
            ttsBar.setVisibility(View.VISIBLE);
            if (sheetTts[0] == null) {
                sheetTts[0] = new ReadAloudController(this, new ReadAloudController.Listener() {
                    @Override public void onReady(boolean available, String message) {
                        ttsStatus.setText(message);
                        if (available) sheetTts[0].playText(pageText);
                    }
                    @Override public void onSentenceChanged(int index, int total, String sentence) {
                        if (index >= 0) {
                            ttsStatus.setText(t("Reading " + (index + 1) + "/" + total, "पढ़ रहा है " + (index + 1) + "/" + total)
                                + (sentence.isEmpty() ? "" : ": " + (sentence.length() > 80 ? sentence.substring(0, 80) + "…" : sentence)));
                        } else {
                            ttsStatus.setText(t("Finished reading", "पढ़ना पूरा हुआ"));
                        }
                    }
                    @Override public void onStateChanged(boolean playing, boolean paused) {
                        ttsPlayPause.setText(playing ? t("Pause", "रोकें") : (paused ? t("Resume", "जारी") : t("Play", "सुनें")));
                    }
                    @Override public void onError(String message) {
                        ttsStatus.setText(message);
                    }
                });
            } else {
                sheetTts[0].playText(pageText);
            }
        });
        addHomeChip(chipsRow, t("Key Details", "ज़रूरी विवरण"), Theme.BRAND_ORANGE, () -> {
            in.devos.browser.engine.PageActionHelper.KeyDetails kd =
                in.devos.browser.engine.PageActionHelper.extractKeyDetails(pageText);
            engineView.setText(t("On-device extraction (no network call) · verify details on page", "ऑफ़लाइन विवरण (सत्यापित करें)"));
            answerView.setText(kd.formatMarkdown(pageUrl));
        });
        addHomeChip(chipsRow, t("Explain Term", "शब्द समझाएँ"), Theme.BRAND_CYAN, () -> {
            if (current == null) return;
            current.evaluateJavascript("String(window.getSelection()||'')", rawSel -> {
                String sel = "";
                try { Object v = new org.json.JSONTokener(rawSel).nextValue(); if (v instanceof String) sel = ((String) v).trim(); } catch (Exception ignored) {}
                if (!sel.isEmpty()) {
                    runQuery.accept(in.devos.browser.engine.PageActionHelper.buildPrompt(
                        in.devos.browser.engine.PageActionHelper.ActionId.EXPLAIN_TERM, detailLevel[0], "", sel));
                } else {
                    EditText termIn = new EditText(this);
                    termIn.setHint(t("Paste word or short phrase", "शब्द या वाक्य लिखें"));
                    new AlertDialog.Builder(this).setTitle(t("Explain a Term", "शब्द समझाएँ")).setView(termIn)
                        .setNegativeButton(t("Cancel", "रद्द करें"), null)
                        .setPositiveButton(t("Explain", "समझाएँ"), (d, w) -> {
                            String term = termIn.getText().toString().trim();
                            if (!term.isEmpty()) {
                                runQuery.accept(in.devos.browser.engine.PageActionHelper.buildPrompt(
                                    in.devos.browser.engine.PageActionHelper.ActionId.EXPLAIN_TERM, detailLevel[0], "", term));
                            }
                        }).show();
                }
            });
        });
        addHomeChip(chipsRow, t("Translate", "अनुवाद"), 0xff10b981, () -> {
            boolean hasAi = EmbeddedLlamaRuntime.get().isModelLoaded()
                || (provider.getSelectedKind() != AiProvider.Kind.OFFLINE
                && (!provider.getSelectedKind().requiresKey() || !provider.getApiKey(provider.getSelectedKind()).isEmpty()));
            if (!hasAi) {
                engineView.setText(t("Translation unavailable offline", "अनुवाद के लिए मॉडल या कुंजी आवश्यक"));
                answerView.setText(t(
                    "Download a local GGUF model (e.g. Qwen2.5 / Qwen3) or configure an AI provider API key to translate pages and view the original side-by-side.",
                    "अनुवाद के लिए लोकल GGUF मॉडल डाउनलोड करें या अपनी AI API कुंजी जोड़ें।"));
                return;
            }
            String[] langs = {"Hindi (हिन्दी)", "English", "Spanish", "French", "German", "Arabic", "Tamil", "Bengali"};
            new AlertDialog.Builder(this).setTitle(t("Translate Page To…", "किस भाषा में अनुवाद करें?"))
                .setItems(langs, (d, which) -> {
                    String origPreview = pageText.length() > 400 ? pageText.substring(0, 400) + "…" : pageText;
                    runQuery.accept(in.devos.browser.engine.PageActionHelper.buildPrompt(
                        in.devos.browser.engine.PageActionHelper.ActionId.TRANSLATE, detailLevel[0], langs[which], "")
                        + "\nInclude a short 'Original excerpt' section so the user can compare side by side.\nOriginal preview: " + origPreview);
                }).show();
        });
        addHomeChip(chipsRow, t("Study / Quiz", "प्रश्नोत्तरी"), Theme.BRAND_CYAN,
            () -> runQuery.accept(in.devos.browser.engine.PageActionHelper.buildPrompt(
                in.devos.browser.engine.PageActionHelper.ActionId.LEARNING_MODE, detailLevel[0], "", "")));
        addHomeChip(chipsRow, t("Explain Form", "फ़ॉर्म समझाएँ"), Theme.BRAND_ORANGE, () -> {
            if (current == null) return;
            String fjs = "(function(){var bad=/password|passwd|otp|totp|2fa|mfa|cvv|cvc|card|credit|debit|ssn|aadhaar|pan|secret|pin|token/i;"
                + "var out=[],els=document.querySelectorAll('input,select,textarea');"
                + "for(var i=0;i<els.length&&out.length<25;i++){var e=els[i];var tp=(e.type||'').toLowerCase();"
                + "if(tp==='password'||tp==='hidden'||tp==='file')continue;"
                + "var meta=(e.name||'')+' '+(e.id||'')+' '+(e.placeholder||'')+' '+(e.getAttribute('aria-label')||'');"
                + "if(bad.test(meta))continue;"
                + "var lbl=(e.getAttribute('aria-label')||e.placeholder||e.name||e.id||'').trim();"
                + "out.push({tag:e.tagName.toLowerCase(),tp:tp,lbl:lbl,name:e.name||'',req:!!e.required});}"
                + "return JSON.stringify(out);})()";
            current.evaluateJavascript(fjs, raw -> {
                List<in.devos.browser.engine.PageActionHelper.FormFieldInfo> list = new ArrayList<>();
                try {
                    Object v = new org.json.JSONTokener(raw).nextValue();
                    if (v instanceof String) {
                        org.json.JSONArray arr = new org.json.JSONArray((String) v);
                        for (int i = 0; i < arr.length(); i++) {
                            org.json.JSONObject o = arr.optJSONObject(i);
                            if (o == null) continue;
                            list.add(new in.devos.browser.engine.PageActionHelper.FormFieldInfo(
                                o.optString("tag"), o.optString("tp"), o.optString("lbl"), o.optString("name"), o.optBoolean("req")));
                        }
                    }
                } catch (Exception ignored) {}
                engineView.setText(t("On-device form guide (passwords & hidden fields excluded)", "फ़ॉर्म मार्गदर्शिका (गोप्य फ़ील्ड छोड़े गए)"));
                answerView.setText(in.devos.browser.engine.PageActionHelper.describeVisibleFormFields(list));
            });
        });
        addHomeChip(chipsRow, t("Video Summary", "वीडियो सारांश"), Theme.BRAND_RED, () -> {
            if (current == null) return;
            String vjs = "(function(){var v=document.querySelector('video');if(!v)return JSON.stringify({has:false,txt:''});"
                + "var txt='';var ts=v.textTracks||[];for(var i=0;i<ts.length;i++){var c=ts[i].cues||[];"
                + "for(var k=0;k<c.length&&txt.length<4000;k++){if(c[k].text)txt+=c[k].text+' ';}}"
                + "return JSON.stringify({has:true,txt:txt.trim()});})()";
            current.evaluateJavascript(vjs, raw -> {
                boolean hasVid = false;
                String transcript = "";
                try {
                    Object v = new org.json.JSONTokener(raw).nextValue();
                    if (v instanceof String) {
                        org.json.JSONObject o = new org.json.JSONObject((String) v);
                        hasVid = o.optBoolean("has", false);
                        transcript = o.optString("txt", "").trim();
                    }
                } catch (Exception ignored) {}
                if (!hasVid) {
                    engineView.setText(t("No video detected", "कोई वीडियो नहीं मिला"));
                    answerView.setText(t("No HTML5 <video> element was found on this page.", "इस पेज पर कोई वीडियो नहीं मिला।"));
                } else if (transcript.isEmpty()) {
                    engineView.setText(t("Video summary unavailable", "कैप्शन उपलब्ध नहीं"));
                    answerView.setText(t(
                        "This video does not expose readable captions or transcript cues to WebView. browserOS will not guess or invent a video summary.",
                        "इस वीडियो में पठनीय कैप्शन या ट्रांसक्रिप्ट नहीं मिले। browserOS बिना प्रमाण के सारांश नहीं बनाता।"));
                } else {
                    runQuery.accept(in.devos.browser.engine.PageActionHelper.buildPrompt(
                        in.devos.browser.engine.PageActionHelper.ActionId.VIDEO_SUMMARY, detailLevel[0], "", "")
                        + "\n\nCaptions:\n" + transcript);
                }
            });
        });
        if (!guest && !noHistoryTracking) {
            addHomeChip(chipsRow, t("Save", "सहेजें"), 0xff10b981, () -> {
                EditText colIn = new EditText(this);
                colIn.setHint(t("Collection tag (e.g. research, bills)", "कलेक्शन टैग (उदा. research)"));
                new AlertDialog.Builder(this).setTitle(t("Save to Collection", "कलेक्शन में सहेजें")).setView(colIn)
                    .setNegativeButton(t("Cancel", "रद्द करें"), null)
                    .setPositiveButton(t("Save", "सहेजें"), (d, w) -> {
                        String tag = colIn.getText().toString().trim();
                        if (tag.isEmpty()) tag = "saved";
                        DevOsDb.get(this).addKnowledge("article", pageTitle, pageUrl, pageText, tag);
                        say(t("Saved to #", "सहेजा गया #") + tag);
                    }).show();
            });
            addHomeChip(chipsRow, t("Compare", "तुलना"), Theme.BRAND_CYAN, () -> {
                sheet.dismiss();
                openKnowledge();
            });
        }
        sheet.setOnDismissListener(d -> {
            sheetCancelled.set(true);
            provider.cancelActive();
            if (sheetTts[0] != null) { sheetTts[0].shutdown(); sheetTts[0] = null; }
        });
        chipsScroll.addView(chipsRow);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp(4);
        clp.bottomMargin = dp(8);
        panel.addView(chipsScroll, clp);

        LinearLayout askRow = new LinearLayout(this);
        askRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText askInput = new EditText(this);
        askInput.setSingleLine();
        askInput.setHint(t("Ask a question about this page…", "इस पेज के बारे में प्रश्न पूछें…"));
        askInput.setTextColor(theme.text);
        askInput.setHintTextColor(theme.textMuted);
        askInput.setTextSize(13.5f);
        askInput.setTypeface(Theme.font(this, false));
        askInput.setBackground(SpatialEffects.glassCard(theme.surfaceAlt, theme.border, dp(14), dp(1)));
        askInput.setPadding(dp(12), 0, dp(12), 0);
        if (guest || noHistoryTracking) {
            askInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            askInput.setSaveEnabled(false);
        } else {
            askInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        }
        Runnable submitQ = () -> {
            String q = askInput.getText().toString().trim();
            if (!q.isEmpty()) {
                getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(askInput.getWindowToken(), 0);
                runQuery.accept(q);
            }
        };
        askInput.setOnEditorActionListener((v, actId, ev) -> {
            if (ev != null && ev.getAction() != KeyEvent.ACTION_DOWN) return true;
            submitQ.run();
            return true;
        });
        askRow.addView(askInput, new LinearLayout.LayoutParams(0, dp(42), 1));
        TextView askGo = DesignTokens.primaryButton(this, theme, t("Ask", "पूछें"));
        askGo.setMinHeight(dp(42));
        askGo.setPadding(dp(14), 0, dp(14), 0);
        askGo.setOnClickListener(v -> submitQ.run());
        LinearLayout.LayoutParams aglp = new LinearLayout.LayoutParams(-2, dp(42));
        aglp.leftMargin = dp(8);
        askRow.addView(askGo, aglp);
        panel.addView(askRow, -1, -2);

        ScrollView ansScroll = new ScrollView(this);
        LinearLayout ansCard = new LinearLayout(this);
        ansCard.setOrientation(LinearLayout.VERTICAL);
        ansCard.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(16), dp(1)));
        ansCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        ansCard.addView(answerView, -1, -2);
        ansScroll.addView(ansCard);
        LinearLayout.LayoutParams aslp = new LinearLayout.LayoutParams(-1, 0, 1);
        aslp.topMargin = dp(10);
        aslp.bottomMargin = dp(10);
        panel.addView(ansScroll, aslp);

        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        TextView fullChat = DesignTokens.primaryButton(this, theme, t("Full Chat →", "चैट →"));
        fullChat.setOnClickListener(v -> {
            sheet.dismiss();
            startActivity(in.devos.browser.ui.compose.ComposeHostActivity.chatIntent(
                this, hindi, guest, lastPrompt[0], pageText));
        });
        footer.addView(fullChat, new LinearLayout.LayoutParams(0, dp(46), 1));
        if (!guest) {
            View agap = new View(this);
            footer.addView(agap, new LinearLayout.LayoutParams(dp(8), 1));
            TextView runAgentBtn = DesignTokens.secondaryButton(this, theme, t("✦ Agent", "✦ एजेंट"));
            runAgentBtn.setOnClickListener(v -> {
                sheet.dismiss();
                openAgent("Analyze " + (host.isEmpty() ? "this page" : host) + ": " + lastPrompt[0], true);
            });
            footer.addView(runAgentBtn, new LinearLayout.LayoutParams(-2, dp(46)));
        }
        View fgap = new View(this);
        footer.addView(fgap, new LinearLayout.LayoutParams(dp(8), 1));
        TextView closeBtn = DesignTokens.secondaryButton(this, theme, t("Close", "बंद"));
        closeBtn.setOnClickListener(v -> sheet.dismiss());
        footer.addView(closeBtn, new LinearLayout.LayoutParams(-2, dp(46)));
        panel.addView(footer, -1, -2);

        sheet.setOnDismissListener(d -> {
            sheetCancelled.set(true);
            provider.cancelActive();
            if (EmbeddedLlamaRuntime.get().isModelLoaded()) {
                EmbeddedLlamaRuntime.get().cancel();
            }
        });

        sheet.setContentView(panel);
        Window window = sheet.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setWindowAnimations(R.style.AppleSheetAnimation);
        window.setDimAmount(0.55f);
        window.setLayout(-1, Math.round(getResources().getDisplayMetrics().heightPixels * 0.78f));
        sheet.show();

        runQuery.accept(lastPrompt[0]);
    }

    void chatWithTabs() {
        if (tabs.isEmpty()) {
            startActivity(in.devos.browser.ui.compose.ComposeHostActivity.chatIntent(
                this, hindi, guest, t("What can you help me browse today?", "आज आप मेरी क्या मदद कर सकते हैं?"), ""));
            return;
        }
        StringBuilder sb = new StringBuilder("Open tabs:\n");
        for (int i = 0; i < tabs.size(); i++) {
            WebView w = tabs.get(i);
            sb.append(i + 1).append(". ").append(w.getTitle() == null ? "Tab" : w.getTitle())
              .append(" — ").append(w.getUrl() == null ? "" : w.getUrl()).append('\n');
        }
        startActivity(in.devos.browser.ui.compose.ComposeHostActivity.chatIntent(
            this, hindi, guest,
            t("Compare and summarize what I have open across these tabs.", "इन सभी खुले टैब का सारांश व तुलना करें।"),
            sb.toString()));
    }

    boolean readHindi() {
        try { return languageFile.readFully()[0]=='h'; }
        catch (java.io.IOException e) {
            return getSharedPreferences("Browser",0).getBoolean("hi",Locale.getDefault().getLanguage().equals("hi"));
        }
    }

    void localize() {
        address.setHint(t("Search or enter address","खोजें या वेब पता लिखें"));
        shieldButton.setContentDescription(t("Privacy","गोपनीयता"));
        reload.setContentDescription(t("Reload","फिर से खोलें"));
        String[] labels = hindi ? new String[]{"पीछे","आगे","मेन्यू","टैब","होम"}
            : new String[]{"Back","Forward","Menu","Tabs","Home"};
        for(int i=0;i<labels.length;i++) bottom.getChildAt(i).setContentDescription(labels[i]);
        tabsButton.setContentDescription(labels[3]);
        if (snifferPlayBtn != null) snifferPlayBtn.setText(t("▶ Video","▶ वीडियो"));
    }

    void language() {
        new AlertDialog.Builder(this, theme.dialogTheme()).setTitle(t("Language","भाषा"))
            .setSingleChoiceItems(new String[]{"English","हिन्दी"},hindi?1:0,(dialog,i)->{
                dialog.dismiss();
                java.io.FileOutputStream out=null;
                try {
                    out=languageFile.startWrite();
                    out.write(i==1?'h':'e');
                    languageFile.finishWrite(out);
                } catch(java.io.IOException e) {
                    languageFile.failWrite(out);
                    say(t("Could not save language","भाषा नहीं बदली जा सकी"));
                    return;
                }
                applyLanguage();
            }).show();
    }

    void applyLanguage() {
        boolean next = readHindi();
        if(next==hindi) return;
        hindi=next;
        localize();
        if(current==null) home();
    }

    void updateTabsBadge() {
        int count = tabs.size();
        tabsButton.setText("" + count);
        if (count != lastTabCount) {
            lastTabCount = count;
            if (ValueAnimator.areAnimatorsEnabled()) {
                tabsButton.animate().cancel();
                tabsButton.animate().scaleX(1.22f).scaleY(1.22f).setDuration(110)
                    .withEndAction(() -> tabsButton.animate().scaleX(1f).scaleY(1f).setDuration(180).start())
                    .start();
            }
        }
    }

    void select(WebView w) {
        if (current != null) current.onPause();
        stage.removeAllViews();
        current = w;
        bar.setVisibility(View.VISIBLE);
        if (siteLockBtn != null) siteLockBtn.setVisibility(View.VISIBLE);
        if (askPageBtn != null) askPageBtn.setVisibility(View.VISIBLE);
        closeFindBar();
        stage.addView(w);
        w.onResume();
        syncSiteProtection(PrivacyEngine.hostOf(w.getUrl()));
        address.setText(w.getUrl());
        updateTabsBadge();
        w.requestFocus();
    }

    FilterSubscriptionManager.ProtectionLevel computeSiteProtectionLevel(String host) {
        String clean = FilterSubscriptionManager.normalizeHost(host);
        if (!clean.isEmpty()) {
            FilterSubscriptionManager.ProtectionLevel override = sessionSiteLevels.get(clean);
            if (override != null) return override;
            if (!guest) {
                if (isSiteAllowedCached(clean)) return FilterSubscriptionManager.ProtectionLevel.OFF;
                int jsOv = getJsOverrideCached(clean);
                if (jsOv == 0) return FilterSubscriptionManager.ProtectionLevel.STRICT;
                if (jsOv == 1) return FilterSubscriptionManager.ProtectionLevel.BALANCED;
            }
        }
        if (strict) return FilterSubscriptionManager.ProtectionLevel.STRICT;
        return shield ? FilterSubscriptionManager.ProtectionLevel.BALANCED : FilterSubscriptionManager.ProtectionLevel.OFF;
    }

    boolean isJsEnabledForSite(String host) {
        String clean = FilterSubscriptionManager.normalizeHost(host);
        if (!clean.isEmpty()) {
            FilterSubscriptionManager.ProtectionLevel override = sessionSiteLevels.get(clean);
            if (override != null) {
                if (override == FilterSubscriptionManager.ProtectionLevel.STRICT) return false;
                if (override == FilterSubscriptionManager.ProtectionLevel.BALANCED) return true;
                if (!guest) {
                    int ov = getJsOverrideCached(clean);
                    if (ov != -1) return ov == 1;
                }
                return true;
            }
            if (!guest) {
                int ov = getJsOverrideCached(clean);
                if (ov != -1) return ov == 1;
            }
        }
        return !strict;
    }

    void syncSiteProtection(String host) {
        String clean = FilterSubscriptionManager.normalizeHost(host);
        if (clean.isEmpty()) return;
        Policy.subscriptions().setSiteProtection(clean, computeSiteProtectionLevel(clean));
    }

    void applySiteProtectionLevel(String host, FilterSubscriptionManager.ProtectionLevel level) {
        String clean = FilterSubscriptionManager.normalizeHost(host);
        if (clean.isEmpty() || level == null) return;
        sessionSiteLevels.put(clean, level);
        Policy.subscriptions().setSiteProtection(clean, level);
        if (!guest) {
            boolean allowAds = (level == FilterSubscriptionManager.ProtectionLevel.OFF);
            int nextJsOv = (level == FilterSubscriptionManager.ProtectionLevel.STRICT) ? 0 : 1;
            DevOsDb.get(this).setSiteSettings(clean, allowAds, nextJsOv, current != null && desktopTabs.contains(current));
            allowedSiteCache.put(clean, allowAds);
            jsOverrideCache.put(clean, nextJsOv);
        }
    }

    boolean isSiteAllowedCached(String host) {
        if (guest || host == null || host.isEmpty()) return false;
        Boolean cached = allowedSiteCache.get(host);
        if (cached != null) return cached;
        boolean allowed = DevOsDb.get(this).isAdsAllowed(host);
        allowedSiteCache.put(host, allowed);
        return allowed;
    }

    int getJsOverrideCached(String host) {
        if (guest || host == null || host.isEmpty()) return -1;
        Integer cached = jsOverrideCache.get(host);
        if (cached != null) return cached;
        int ov = DevOsDb.get(this).getJsOverride(host);
        jsOverrideCache.put(host, ov);
        return ov;
    }

    static String mimeForBlocked(Uri uri) {
        String p = uri.getPath();
        if (p == null) return "text/plain";
        String low = p.toLowerCase(Locale.ROOT);
        if (low.endsWith(".js") || low.endsWith(".mjs")) return "text/javascript";
        if (low.endsWith(".css")) return "text/css";
        if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".gif") || low.endsWith(".webp")) return "image/gif";
        if (low.endsWith(".html") || low.endsWith(".htm")) return "text/html";
        return "text/plain";
    }

    void hideFloatingOverlays() {
        if (current == null) return;
        String js = "(function(){var hidden=0;var vw=window.innerWidth||1,vh=window.innerHeight||1;" +
            "var all=document.querySelectorAll('div,section,aside,dialog,[role=\"dialog\"],[aria-modal=\"true\"]');" +
            "for(var i=0;i<all.length;i++){" +
            "  var el=all[i];if(!el||el.id==='browseros-filter')continue;" +
            "  var st=getComputedStyle(el);if(!st)continue;" +
            "  if(st.position==='fixed'||st.position==='sticky'){" +
            "    var r=el.getBoundingClientRect();" +
            "    var cls=((el.id||'')+' '+(el.className||'')).toLowerCase();" +
            "    var big=(r.width>=vw*0.55&&r.height>=vh*0.25)||(r.width>=vw*0.85&&r.height>=vh*0.14);" +
            "    var modal=/modal|overlay|backdrop|consent|cookie|gdpr|paywall|popup|interstitial/.test(cls)||el.getAttribute('aria-modal')==='true';" +
            "    if((big||modal)&&st.display!=='none'&&st.visibility!=='hidden'){" +
            "      el.style.setProperty('display','none','important');" +
            "      el.style.setProperty('visibility','hidden','important');" +
            "      hidden++;" +
            "    }" +
            "  }" +
            "}" +
            "if(document.documentElement)document.documentElement.style.setProperty('overflow','auto','important');" +
            "if(document.body)document.body.style.setProperty('overflow','auto','important');" +
            "return hidden;})()";
        current.evaluateJavascript(js, val -> {
            int count = 0;
            try { count = Integer.parseInt(val); } catch (Exception ignored) {}
            if (count > 0) customBlocked.addAndGet(count);
            say(count > 0
                ? t("Hid " + count + " floating overlay(s)", count + " फ़्लोटिंग ओवरले छुपाए गए")
                : t("No blocking overlays detected", "कोई अवरोधक ओवरले नहीं मिला"));
        });
    }

    void siteInfo() {
        if (current == null) { protections(); return; }
        String url = current.getUrl() == null ? "" : current.getUrl();
        String host = PrivacyEngine.hostOf(url);
        syncSiteProtection(host);
        boolean isHttps = url.startsWith("https://");
        boolean jsEnabledNow = isJsEnabledForSite(host);
        FilterSubscriptionManager.ProtectionLevel curLevel = Policy.subscriptions().getSiteProtection(host);

        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(SpatialEffects.glassCard(
            theme.isDark() ? 0xf50a0e17 : 0xfaf6f7fb, theme.border, dp(26), dp(1)));
        panel.setPadding(dp(16), dp(10), dp(16), dp(16));

        View grabber = new View(this);
        grabber.setBackground(round(theme.isDark() ? 0x44FFFFFF : 0x33000000, 3));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(40), dp(4));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.bottomMargin = dp(10);
        panel.addView(grabber, glp);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView hdrTitle = new TextView(this);
        hdrTitle.setText(host.isEmpty() ? t("Site Info & Shield", "साइट जानकारी व सुरक्षा") : host);
        hdrTitle.setTextColor(theme.text);
        hdrTitle.setTextSize(17);
        hdrTitle.setTypeface(Theme.font(this, true));
        hdrTitle.setSingleLine();
        hdrTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hdr.addView(hdrTitle, new LinearLayout.LayoutParams(0, -2, 1));
        TextView connBadge = stageBadge(
            isHttps ? t("HTTPS", "HTTPS") : t("WARN", "चेतावनी"),
            isHttps ? 0xff10b981 : Theme.BRAND_ORANGE);
        hdr.addView(connBadge);
        panel.addView(hdr, -1, -2);

        TextView connDesc = new TextView(this);
        connDesc.setText(isHttps
            ? "🔒 " + t("Secure HTTPS connection · Certificates verified", "सुरक्षित HTTPS कनेक्शन")
            : "⚠ " + t("Non-HTTPS warning", "असुरक्षित कनेक्शन"));
        connDesc.setTextColor(theme.textMuted);
        connDesc.setTextSize(12);
        connDesc.setPadding(0, dp(4), 0, dp(10));
        panel.addView(connDesc);

        // Per-site ProtectionLevel selector (STRICT / BALANCED / OFF)
        TextView lvlHdr = new TextView(this);
        lvlHdr.setText(t("SITE PROTECTION LEVEL", "साइट सुरक्षा स्तर"));
        lvlHdr.setTextColor(theme.textMuted);
        lvlHdr.setTextSize(10.5f);
        lvlHdr.setTypeface(Theme.font(this, true));
        lvlHdr.setLetterSpacing(0.06f);
        lvlHdr.setPadding(0, 0, 0, dp(6));
        panel.addView(lvlHdr);

        LinearLayout levelRow = new LinearLayout(this);
        levelRow.setPadding(dp(4), dp(4), dp(4), dp(4));
        levelRow.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(14), dp(1)));
        FilterSubscriptionManager.ProtectionLevel[] levels = {
            FilterSubscriptionManager.ProtectionLevel.STRICT,
            FilterSubscriptionManager.ProtectionLevel.BALANCED,
            FilterSubscriptionManager.ProtectionLevel.OFF
        };
        String[] lvlNames = {t("STRICT", "सख्त"), t("BALANCED", "संतुलित"), t("OFF", "बंद")};
        int[] lvlColors = {Theme.BRAND_RED, 0xff10b981, Theme.BRAND_ORANGE};
        for (int i = 0; i < levels.length; i++) {
            final FilterSubscriptionManager.ProtectionLevel lv = levels[i];
            boolean selected = (curLevel == lv);
            TextView pill = new TextView(this);
            pill.setText(lvlNames[i]);
            pill.setGravity(Gravity.CENTER);
            pill.setTextSize(12);
            pill.setTypeface(Theme.font(this, true));
            pill.setTextColor(selected ? Color.WHITE : theme.textMuted);
            pill.setBackground(selected ? round(theme.adaptiveColor(lvlColors[i]), 10) : null);
            pill.setOnClickListener(v -> {
                sheet.dismiss();
                if (!host.isEmpty()) {
                    applySiteProtectionLevel(host, lv);
                    current.getSettings().setJavaScriptEnabled(isJsEnabledForSite(host));
                    current.reload();
                    say(t("Site protection: ", "साइट सुरक्षा: ") + lv.name());
                }
            });
            levelRow.addView(pill, new LinearLayout.LayoutParams(0, dp(36), 1));
        }
        panel.addView(levelRow, -1, -2);

        // Live blocked breakdown card
        LinearLayout statsCard = new LinearLayout(this);
        statsCard.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(16), dp(1)));
        statsCard.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(-1, -2);
        sclp.topMargin = dp(10);
        sclp.bottomMargin = dp(10);
        String[] statTitles = {
            t("Ads / Trackers", "विज्ञापन / ट्रैकर"),
            t("Popups", "पॉपअप"),
            t("Custom / Overlays", "कस्टम / ओवरले")
        };
        int[] statVals = {blocked.get(), popupsBlocked.get(), customBlocked.get()};
        int[] statCols = {Theme.BRAND_RED, Theme.BRAND_CYAN, Theme.BRAND_ORANGE};
        for (int i = 0; i < 3; i++) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            TextView valTv = new TextView(this);
            valTv.setText(String.valueOf(statVals[i]));
            valTv.setTextColor(theme.adaptiveColor(statCols[i]));
            valTv.setTextSize(19);
            valTv.setTypeface(Theme.font(this, true));
            col.addView(valTv);
            TextView lblTv = new TextView(this);
            lblTv.setText(statTitles[i]);
            lblTv.setTextColor(theme.textMuted);
            lblTv.setTextSize(10.5f);
            lblTv.setGravity(Gravity.CENTER);
            col.addView(lblTv);
            statsCard.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        }
        panel.addView(statsCard, sclp);

        // 1-tap Hide Floating Overlay (LIVE)
        menuRow(panel, sheet, "shield", Theme.BRAND_ORANGE,
            t("Hide Floating Overlay", "फ़्लोटिंग ओवरले छुपाएँ"),
            t("Dismiss sticky modals & cookie overlays without breaking scroll", "पेज स्क्रॉल तोड़े बिना पॉपअप/ओवरले हटाएँ"),
            FeatureRegistry.Stage.LIVE, this::hideFloatingOverlays);

        if (!guest && !host.isEmpty()) {
            menuRow(panel, sheet, "lock", Theme.BRAND_CYAN,
                t("JavaScript: ", "JavaScript: ") + (jsEnabledNow ? "ON" : "OFF"),
                t("Tap to toggle scripts on ", "इस साइट पर स्क्रिप्ट बदलें: ") + host,
                FeatureRegistry.Stage.LIVE, () -> {
                    int next = jsEnabledNow ? 0 : 1;
                    boolean allowAds = (curLevel == FilterSubscriptionManager.ProtectionLevel.OFF);
                    String cleanHost = FilterSubscriptionManager.normalizeHost(host);
                    DevOsDb.get(this).setSiteSettings(cleanHost, allowAds, next, desktopTabs.contains(current));
                    jsOverrideCache.put(cleanHost, next);
                    sessionSiteLevels.put(cleanHost, allowAds
                        ? FilterSubscriptionManager.ProtectionLevel.OFF
                        : (next == 0 ? FilterSubscriptionManager.ProtectionLevel.STRICT : FilterSubscriptionManager.ProtectionLevel.BALANCED));
                    syncSiteProtection(cleanHost);
                    current.getSettings().setJavaScriptEnabled(next == 1);
                    current.reload();
                    say(next == 1 ? t("JavaScript enabled for ", "JavaScript चालू: ") + host
                                  : t("JavaScript disabled for ", "JavaScript बंद: ") + host);
                });
        }

        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        TextView fullShield = DesignTokens.primaryButton(this, theme, t("Open Full Privacy Shield", "पूरा प्राइवेसी शील्ड खोलें"));
        fullShield.setOnClickListener(v -> { sheet.dismiss(); protections(); });
        footer.addView(fullShield, new LinearLayout.LayoutParams(0, dp(46), 1));
        View fgap = new View(this);
        footer.addView(fgap, new LinearLayout.LayoutParams(dp(8), 1));
        TextView closeBtn = DesignTokens.secondaryButton(this, theme, t("Close", "बंद करें"));
        closeBtn.setOnClickListener(v -> sheet.dismiss());
        footer.addView(closeBtn, new LinearLayout.LayoutParams(-2, dp(46)));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
        flp.topMargin = dp(4);
        panel.addView(footer, flp);

        sheet.setContentView(panel);
        Window window = sheet.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setWindowAnimations(R.style.AppleSheetAnimation);
        window.setDimAmount(0.55f);
        window.setLayout(-1, -2);
        sheet.show();
    }

    @Override public void onActionModeStarted(ActionMode mode) {
        super.onActionModeStarted(mode);
        if (current == null || mode == null || mode.getMenu() == null) return;
        Menu m = mode.getMenu();
        m.add(0, 9101, 0, t("Ask AI","AI से पूछें")).setOnMenuItemClickListener(it -> {
            withSelectedText(sel -> startActivity(in.devos.browser.ui.compose.ComposeHostActivity.chatIntent(
                this, hindi, guest, t("Explain and summarize this passage clearly:","इसे सरल भाषा में समझाएँ:"), sel)));
            mode.finish();
            return true;
        });
        m.add(0, 9102, 1, t("Web Search","वेब खोज")).setOnMenuItemClickListener(it -> {
            withSelectedText(sel -> { home(); open(searchUrl(sel)); });
            mode.finish();
            return true;
        });
    }

    void withSelectedText(java.util.function.Consumer<String> cb) {
        if (current == null) return;
        current.evaluateJavascript("(window.getSelection()||'').toString().slice(0,2000)", raw -> {
            String text = "";
            try {
                Object v = new org.json.JSONTokener(raw).nextValue();
                if (v instanceof String) text = ((String) v).trim();
            } catch (Exception ignored) {}
            if (!text.isEmpty()) cb.accept(text);
        });
    }

    static final int OPEN_STARTED = 0;
    static final int OPEN_BLOCKED_POLICY = 1;
    static final int OPEN_PAUSED_LINK_GATE = 2;

    void open(String url) {
        openInternal(url, false, null);
    }

    void open(String url, boolean bypassSafetyGate) {
        openInternal(url, bypassSafetyGate, null);
    }

    /**
     * Opens a URL and invokes {@code onTabBound} with the target WebView immediately BEFORE
     * {@code loadUrl(url)} so {@link NavigationTracker} is bound to the exact tab before any
     * callback can fire. Returns {@link #OPEN_STARTED}, {@link #OPEN_BLOCKED_POLICY}, or
     * {@link #OPEN_PAUSED_LINK_GATE}.
     */
    int openInternal(String url, boolean bypassSafetyGate, java.util.function.Consumer<String> onTabBound) {
        String checkedUrl = Policy.secure(url);
        if (checkedUrl == null) {
            say(t("Only HTTPS links are allowed","केवल HTTPS लिंक अनुमत हैं"));
            return OPEN_BLOCKED_POLICY;
        }
        url = checkedUrl;
        String initHost = PrivacyEngine.hostOf(url);
        if (!bypassSafetyGate && !initHost.isEmpty() && !sessionAllowedRiskyHosts.contains(initHost)) {
            boolean isBlockedHost = Policy.blocked(url);
            LinkSafetyChecker.Report report = LinkSafetyChecker.check(url, isBlockedHost);
            if (report.level != LinkSafetyChecker.Level.GREEN) {
                final String targetToOpen = url;
                showLinkGateDialog(report, () -> {
                    sessionAllowedRiskyHosts.add(initHost);
                    open(targetToOpen, true);
                });
                return OPEN_PAUSED_LINK_GATE;
            }
        }
        syncSiteProtection(initHost);
        if (current == null) {
            WebView w = new WebView(this);
            tabs.add(w);
            WebSettings settings = w.getSettings();
            settings.setJavaScriptEnabled(isJsEnabledForSite(initHost));
            settings.setJavaScriptCanOpenWindowsAutomatically(!popupBlock);
            settings.setSupportMultipleWindows(true);
            if (guest || noHistoryTracking) settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
            else settings.setCacheMode(WebSettings.LOAD_DEFAULT);
            settings.setOffscreenPreRaster(false);
            settings.setDomStorageEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            settings.setBlockNetworkImage(dataSaver);
            settings.setTextZoom(textZoom);
            CookieManager.getInstance().setAcceptThirdPartyCookies(w,false);
            w.setFindListener((activeIdx, totalMatches, doneCounting) -> {
                if (w != current || findCount == null) return;
                if (doneCounting) {
                    findCount.setText(totalMatches == 0 ? "0/0" : (activeIdx + 1) + "/" + totalMatches);
                }
            });
            w.setWebViewClient(new WebViewClient() {
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                    String raw = req.getUrl().toString();
                    String safe = Policy.secure(raw);
                    String tid = tabIdOf(view);
                    if (safe == null) {
                        if (req.isForMainFrame()) {
                            agentNavTracker.isRedirectAllowed(tid, raw);
                        }
                        popupsBlocked.incrementAndGet();
                        return true;
                    }
                    if (req.isForMainFrame() && !agentNavTracker.isRedirectAllowed(tid, safe)) {
                        popupsBlocked.incrementAndGet();
                        return true;
                    }
                    String targetHost = req.getUrl().getHost();
                    String pageHost = view.getUrl() == null ? "" : PrivacyEngine.hostOf(view.getUrl());
                    boolean allowSiteAds = isSiteAllowedCached(pageHost);
                    boolean hostBlocked = pageHost.isEmpty()
                        ? Policy.blocked(targetHost)
                        : Policy.blockedForSite(targetHost, pageHost);
                    if (shield && !allowSiteAds && targetHost != null &&
                        !targetHost.equalsIgnoreCase(pageHost) && hostBlocked) {
                        blocked.incrementAndGet();
                        if (req.isForMainFrame()) {
                            popupsBlocked.incrementAndGet();
                            say(t("Blocked ad redirect: ","विज्ञापन रीडायरेक्ट रोका गया: ") + targetHost);
                        }
                        return true;
                    }
                    if (popupBlock && req.isForMainFrame() && !req.hasGesture()
                        && targetHost != null && !targetHost.equalsIgnoreCase(pageHost)) {
                        String lowPath = req.getUrl().getPath() == null ? "" : req.getUrl().getPath().toLowerCase(Locale.ROOT);
                        boolean likelyAuthOrPay = lowPath.contains("/oauth") || lowPath.contains("/login")
                            || lowPath.contains("/signin") || lowPath.contains("/sso")
                            || lowPath.contains("/auth") || lowPath.contains("/checkout") || lowPath.contains("/pay");
                        if (!likelyAuthOrPay) {
                            long[] state = tabRedirects.computeIfAbsent(view, k -> new long[]{0L, 0L});
                            long now = System.currentTimeMillis();
                            if (now - state[0] < 1500L) {
                                state[1]++;
                                if (state[1] >= 4) {
                                    popupsBlocked.incrementAndGet();
                                    say(t("Blocked redirect loop","रीडायरेक्ट लूप रोका गया"));
                                    state[1] = 0L;
                                    return true;
                                }
                            } else {
                                state[1] = 0L;
                            }
                            state[0] = now;
                        }
                    }
                    if (req.isForMainFrame() && "GET".equalsIgnoreCase(req.getMethod())) {
                        String cleaned = cleanUrl(safe);
                        if (!cleaned.isEmpty() && !cleaned.equals(raw)) {
                            if (!agentNavTracker.onUrlNormalized(tid, safe, cleaned)) {
                                popupsBlocked.incrementAndGet();
                                return true;
                            }
                            tabLastDispatchedUrl.put(view, cleaned);
                            view.loadUrl(cleaned);
                            return true;
                        }
                    }
                    if (req.isForMainFrame()) {
                        tabLastDispatchedUrl.put(view, safe);
                    }
                    return false;
                }
                public void onReceivedSslError(WebView view, SslErrorHandler handler, android.net.http.SslError error) {
                    handler.cancel();
                    if (error != null) {
                        agentNavTracker.onMainFrameSslError(tabIdOf(view), error.getUrl(), "SSL certificate error");
                    }
                    if (view == current) say(t("Connection blocked: SSL certificate error","कनेक्शन रोका गया: SSL त्रुटि"));
                }
                public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                    if (!shield || req.isForMainFrame()) return null;
                    String pageHost = tabHosts.getOrDefault(view, "");
                    if (!pageHost.isEmpty() && isSiteAllowedCached(pageHost)) return null;
                    if (!filters.isDone()) {
                        try { filters.get(); } catch (Exception e) { android.util.Log.e("browserOS","Filter unavailable",e); }
                    }
                    String targetHost = req.getUrl().getHost();
                    boolean isBlocked = pageHost.isEmpty()
                        ? Policy.blocked(targetHost)
                        : Policy.blockedForSite(targetHost, pageHost);
                    if (isBlocked) {
                        blocked.incrementAndGet();
                        if (targetHost != null && (Policy.userBlockDomains().contains(FilterSubscriptionManager.normalizeHost(targetHost))
                            || Policy.subscriptions().isBlockedDomain(targetHost))) {
                            customBlocked.incrementAndGet();
                        }
                        return new WebResourceResponse(mimeForBlocked(req.getUrl()), "UTF-8", 200, "OK",
                            Collections.emptyMap(), new java.io.ByteArrayInputStream(new byte[0]));
                    }
                    return null;
                }
                public void onPageFinished(WebView v,String url) {
                    agentNavTracker.onPageFinished(tabIdOf(v), url);
                    if (url != null) tabHosts.put(v, PrivacyEngine.hostOf(url));
                    if (!guest && url != null && url.startsWith("https://")) {
                        DevOsDb.get(Browser.this).recordVisitIfAllowed(url, v.getTitle());
                    }
                    String pageHost = url == null ? "" : PrivacyEngine.hostOf(url);
                    syncSiteProtection(pageHost);
                    boolean allowSiteAds = isSiteAllowedCached(pageHost)
                        || Policy.subscriptions().getSiteProtection(pageHost) == FilterSubscriptionManager.ProtectionLevel.OFF;
                    boolean siteStrict = !isJsEnabledForSite(pageHost);
                    boolean injectShield = shield && !siteStrict && !allowSiteAds;
                    boolean injectPopup = popupBlock && !siteStrict && !allowSiteAds;
                    if (injectShield || injectPopup) {
                        StringBuilder js = new StringBuilder("(function(){");
                        if (injectShield) {
                            js.append("if(!document.getElementById('browseros-filter')){")
                              .append("let s=document.createElement('style');s.id='browseros-filter';")
                              .append("s.textContent='ins.adsbygoogle,.adsbygoogle,[id^=google_ads_iframe],[data-ad-slot],[data-google-query-id],")
                              .append(".ad-banner,.ad-slot,.adsbox,.ad-overlay,.sticky-ad,.popup-ad,")
                              .append(".taboola,.outbrain,.OUTBRAIN,[class*=taboola],[class*=outbrain],")
                              .append("#onetrust-banner-sdk,#onetrust-consent-sdk,.onetrust-pc-dark-filter,#CybotCookiebotDialog,#CybotCookiebotDialogBodyUnderlay,")
                              .append(".qc-cmp2-container,.cc-window,.cc-banner,[id*=cookie-banner],[class*=cookie-banner],[id*=cookie-consent],[class*=cookie-consent],[class*=gdpr-banner],")
                              .append("iframe[src*=\"doubleclick\"],iframe[src*=\"googlesyndication\"],iframe[src*=\"adservice\"],iframe[src*=\"popads\"],iframe[src*=\"exoclick\"]")
                              .append("{display:none!important;visibility:hidden!important}';")
                              .append("(document.head||document.documentElement).appendChild(s);}");
                        }
                        if (injectPopup) {
                            js.append("window.open=function(){return null;};");
                        }
                        js.append("})()");
                        v.evaluateJavascript(js.toString(), null);
                    }
                    if (url != null && url.startsWith("https://")) {
                        String extJs = ExtensionManager.get(Browser.this).buildInjectionJs(url, guest);
                        if (!extJs.isEmpty()) v.evaluateJavascript(extJs, null);
                    }
                }
                public void onPageStarted(WebView v,String url,Bitmap icon) {
                    if (v == current) {
                        agentLastObsId = "";
                        agentLastObsUrl = "";
                    }
                    agentNavTracker.onPageStarted(tabIdOf(v), url);
                    if (url != null) {
                        tabLastDispatchedUrl.put(v, url);
                        String h = PrivacyEngine.hostOf(url);
                        tabHosts.put(v, h);
                        syncSiteProtection(h);
                        v.getSettings().setJavaScriptEnabled(isJsEnabledForSite(h));
                    }
                    if (v == current) address.setText(url);
                }
                public void onReceivedError(WebView v, WebResourceRequest req, android.webkit.WebResourceError err) {
                    if (req != null && req.isForMainFrame()) {
                        agentNavTracker.onError(
                            tabIdOf(v),
                            req.getUrl() == null ? "" : req.getUrl().toString(),
                            err == null ? "Page load error" : String.valueOf(err.getDescription()));
                    }
                }
                public void onReceivedHttpError(WebView v, WebResourceRequest req, WebResourceResponse resp) {
                    if (req != null && req.isForMainFrame() && resp != null && resp.getStatusCode() >= 400) {
                        agentNavTracker.onError(
                            tabIdOf(v),
                            req.getUrl() == null ? "" : req.getUrl().toString(),
                            "HTTP " + resp.getStatusCode());
                    }
                }
                public void doUpdateVisitedHistory(WebView v,String url,boolean reload) {
                    agentNavTracker.onSameDocumentUpdate(tabIdOf(v), url);
                    if (url != null) tabHosts.put(v, PrivacyEngine.hostOf(url));
                    if (v == current) address.setText(url);
                }
            });
            w.setWebChromeClient(new WebChromeClient() {
                public void onProgressChanged(WebView view, int newProgress) {
                    agentNavTracker.onProgress(tabIdOf(view), newProgress);
                    if (view != current || loadBar == null) return;
                    if (newProgress >= 100) {
                        loadBar.setVisibility(View.GONE);
                    } else {
                        loadBar.setVisibility(View.VISIBLE);
                        loadBar.setProgress(newProgress);
                    }
                }
                public void onShowCustomView(View v,CustomViewCallback cb) {
                    if (w != current || full != null) { cb.onCustomViewHidden(); return; }
                    stage.removeView(videoSnifferBar);
                    bottom.setVisibility(View.GONE);
                    full = v;
                    callback = cb;
                    bar.setVisibility(View.GONE);
                    stage.addView(v,-1,-1);
                    overlay(12);
                }
                public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                    if (popupBlock && !isUserGesture) {
                        popupsBlocked.incrementAndGet();
                        say(t("Popup blocked","पॉपअप रोका गया"));
                        return false;
                    }
                    WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                    WebView temp = new WebView(Browser.this);
                    temp.setWebViewClient(new WebViewClient() {
                        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                            String next = Policy.secure(r.getUrl().toString());
                            if (next != null) { home(); open(cleanUrl(next)); }
                            v.destroy();
                            return true;
                        }
                    });
                    transport.setWebView(temp);
                    resultMsg.sendToTarget();
                    return true;
                }
                public void onHideCustomView() { exitVideo(); }
                public void onPermissionRequest(PermissionRequest request) {
                    Uri origin = request.getOrigin();
                    if (w != current || isFinishing() || origin == null || !"https".equalsIgnoreCase(origin.getScheme())) {
                        request.deny();
                        return;
                    }
                    new AlertDialog.Builder(Browser.this, theme.dialogTheme())
                        .setTitle(t("Site permission request","वेबसाइट अनुमति"))
                        .setMessage(origin.getHost()+"\n"+Arrays.toString(request.getResources()))
                        .setNegativeButton(t("Deny","अस्वीकार"),(d,i)->request.deny())
                        .setOnCancelListener(d->request.deny())
                        .setPositiveButton(t("Allow","अनुमति दें"),(d,i)->request.grant(request.getResources()))
                        .show();
                }
                public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> cb, FileChooserParams params) {
                    if (webView != current) return false;
                    if (fileUploadCallback != null) fileUploadCallback.onReceiveValue(null);
                    fileUploadCallback = cb;
                    try {
                        startActivityForResult(params.createIntent(), REQ_FILE_UPLOAD);
                        return true;
                    } catch (Exception e) {
                        fileUploadCallback = null;
                        return false;
                    }
                }
            });
            w.setDownloadListener((fileUrl,ua,disposition,mime,size) -> {
                if (w == current) { if(stream(fileUrl)) openMedia(fileUrl); else confirm(fileUrl,mime); }
            });
            w.setOnLongClickListener(v -> {
                WebView.HitTestResult hit = w.getHitTestResult();
                if (hit == null || hit.getExtra() == null) return false;
                int type = hit.getType();
                String extra = hit.getExtra();
                if (!extra.startsWith("https://")) return false;
                if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                    showLinkContextMenu(extra);
                    return true;
                }
                if (type == WebView.HitTestResult.IMAGE_TYPE) {
                    showImageContextMenu(extra);
                    return true;
                }
                return false;
            });
            select(w);
        }
        if (onTabBound != null && current != null) {
            onTabBound.accept(tabIdOf(current));
        }
        tabLastDispatchedUrl.put(current, url);
        current.requestFocus();
        current.loadUrl(url);
        return OPEN_STARTED;
    }

    void exitVideo() {
        if (full == null) return;
        bottom.setVisibility(View.VISIBLE);
        stage.removeView(videoSnifferBar);
        stage.removeView(full);
        bar.setVisibility(View.VISIBLE);
        full = null;
        callback.onCustomViewHidden();
    }

    void overlay(int y) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        p.topMargin = Math.max(dp(4), Math.min(stage.getHeight() - dp(54), y));
        p.rightMargin = dp(10);
        if (videoSnifferBar.getParent() == null) {
            if (ValueAnimator.areAnimatorsEnabled()) {
                videoSnifferBar.setAlpha(0f);
                videoSnifferBar.setScaleX(0.9f);
                videoSnifferBar.setScaleY(0.9f);
                stage.addView(videoSnifferBar, p);
                videoSnifferBar.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start();
            } else {
                videoSnifferBar.setAlpha(1f);
                videoSnifferBar.setScaleX(1f);
                videoSnifferBar.setScaleY(1f);
                stage.addView(videoSnifferBar, p);
            }
        } else {
            videoSnifferBar.setLayoutParams(p);
        }
    }

    static boolean isAllowedSniffedVideoUrl(String raw) {
        String safe = Policy.secure(raw);
        if (safe == null) return false;
        String path = Uri.parse(safe).getPath();
        if (path != null && path.toLowerCase(Locale.ROOT).endsWith(".mpd")) return false;
        String host = PrivacyEngine.hostOf(safe);
        if (host.isEmpty() || Policy.blocked(host) || PrivacyEngine.isPrivateOrLocalHost(host)) return false;
        return true;
    }

    final Runnable detect = new Runnable() {
        public void run() {
            WebView w = current;
            if (w != null && full == null && !strict) {
                String detectJs = "(function(){for(let v of document.querySelectorAll('video')){" +
                    "let r=v.getBoundingClientRect();let u=v.currentSrc||v.src||'';" +
                    "if(!u){let s=v.querySelector('source');if(s)u=s.src||'';}" +
                    "if(r.width>120&&r.height>65&&r.bottom>55&&r.top<innerHeight-55&&/^https?:/i.test(u))" +
                    "return JSON.stringify({y:Math.round(Math.max(0,r.top)*devicePixelRatio),u:[u]});}" +
                    "try{let es=performance.getEntriesByType('resource');let found=[];" +
                    "for(let i=es.length-1;i>=0&&found.length<6;i--){let n=es[i].name||'';" +
                    "if(/^https?:/i.test(n)&&/\\.(m3u8|mp4|m4v|webm)(\\?|#|$)/i.test(n))found.push(n);}" +
                    "if(found.length>0)return JSON.stringify({y:12,u:found});}catch(e){}" +
                    "return '';})()";
                w.evaluateJavascript(detectJs, raw -> {
                    if (current != w || full != null || isFinishing()) return;
                    int y = -1;
                    try {
                        Object parsed = new org.json.JSONTokener(raw).nextValue();
                        if (parsed instanceof String && !((String) parsed).isEmpty()) {
                            org.json.JSONObject obj = new org.json.JSONObject((String) parsed);
                            org.json.JSONArray arr = obj.optJSONArray("u");
                            boolean anyValid = false;
                            if (arr != null) {
                                for (int i = 0; i < arr.length(); i++) {
                                    if (isAllowedSniffedVideoUrl(arr.optString(i))) { anyValid = true; break; }
                                }
                            }
                            if (anyValid) y = obj.optInt("y", 12);
                        }
                    } catch (Exception ignored) {}
                    if (y < 0) stage.removeView(videoSnifferBar);
                    else overlay(y + dp(8));
                });
            }
            root.postDelayed(this, 850);
        }
    };

    static boolean media(String url) {
        String path = url == null ? null : Uri.parse(url).getPath();
        return path != null && path.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|m4v|webm|m3u8)");
    }

    static boolean stream(String url) {
        String path = url == null ? null : Uri.parse(url).getPath();
        return path != null && path.toLowerCase(Locale.ROOT).endsWith(".m3u8");
    }

    static String safeReferer(String pageUrl) {
        String safe = pageUrl == null ? null : Policy.secure(pageUrl);
        if (safe == null) return null;
        Uri u = Uri.parse(safe);
        String host = u.getEncodedAuthority();
        if (host == null) return null;
        String path = u.getEncodedPath();
        return "https://" + host + (path == null || path.isEmpty() ? "/" : path);
    }

    static final String VIDEO_SNIFF_JS = "(function(){" +
        "var out=[];var pos=0;" +
        "var vs=Array.from(document.querySelectorAll('video'));" +
        "var primary=vs.find(function(x){return !x.paused;})||vs.find(function(x){var r=x.getBoundingClientRect();return r.bottom>0&&r.top<innerHeight;})||vs[0];" +
        "if(primary){pos=primary.currentTime||0;}" +
        "for(var i=0;i<vs.length;i++){" +
        "  var v=vs[i];" +
        "  var cur=v.currentSrc||v.src||'';" +
        "  if(cur)out.push([cur,v.videoHeight?v.videoHeight+'p':'']);" +
        "  var srcs=v.querySelectorAll('source');" +
        "  for(var j=0;j<srcs.length;j++){var s=srcs[j];if(s.src)out.push([s.src,s.label||s.getAttribute('label')||s.getAttribute('res')||'']);}" +
        "}" +
        "try{" +
        "  var es=performance.getEntriesByType('resource');" +
        "  for(var k=es.length-1;k>=0&&out.length<24;k--){" +
        "    var n=es[k].name||'';" +
        "    if(/\\.(m3u8|mp4|m4v|webm)(\\?|#|$)/i.test(n))out.push([n,'']);" +
        "  }" +
        "}catch(e){}" +
        "return [pos].concat(out);})()";

    LinkedHashMap<String, String> parseSniffedStreams(String result, long[] posOut) {
        LinkedHashMap<String, String> urls = new LinkedHashMap<>();
        try {
            org.json.JSONArray data = new org.json.JSONArray(result);
            if (posOut != null && posOut.length > 0) posOut[0] = (long) (1000 * data.optDouble(0, 0));
            for (int i = 1; i < data.length(); i++) {
                org.json.JSONArray entry = data.getJSONArray(i);
                String raw = entry.optString(0, "");
                if (!isAllowedSniffedVideoUrl(raw)) continue;
                String safe = Policy.secure(raw);
                String label = entry.optString(1, "");
                if (!label.matches("[0-9]{2,4}p?")) {
                    label = stream(safe) ? t("HLS Stream", "HLS स्ट्रीम") : URLUtil.guessFileName(safe, null, null);
                }
                urls.putIfAbsent(safe, label);
            }
        } catch (Exception ignored) {}
        return urls;
    }

    void video() {
        WebView w = current;
        if (w == null) return;
        String pageUrl = w.getUrl();
        String pageTitle = w.getTitle();
        String ua = w.getSettings().getUserAgentString();
        w.evaluateJavascript(VIDEO_SNIFF_JS, result -> {
            if (current != w) return;
            long[] pos = {0L};
            LinkedHashMap<String, String> urls = parseSniffedStreams(result, pos);
            if (urls.isEmpty()) {
                say(t("No direct video found. Try a public MP4 or HLS link.", "सीधा वीडियो नहीं मिला। सार्वजनिक वीडियो लिंक आज़माएँ।"));
                return;
            }
            if (urls.size() > 1) {
                List<String> keys = new ArrayList<>(urls.keySet());
                List<String> labels = new ArrayList<>();
                for (String u : keys) {
                    String host = PrivacyEngine.hostOf(u);
                    labels.add(urls.get(u) + " · " + host);
                }
                new AlertDialog.Builder(this, theme.dialogTheme())
                    .setTitle(t("Choose Video Stream (" + keys.size() + ")", "वीडियो स्ट्रीम चुनें (" + keys.size() + ")"))
                    .setItems(labels.toArray(new String[0]), (d, idx) -> {
                        String chosen = keys.get(idx);
                        LinkedHashMap<String, String> ordered = new LinkedHashMap<>();
                        ordered.put(chosen, urls.get(chosen));
                        for (String k : keys) if (!k.equals(chosen)) ordered.put(k, urls.get(k));
                        launchPlayerWithStreams(w, ordered, pos[0], pageUrl, ua, pageTitle);
                    })
                    .setNegativeButton(t("Cancel", "रद्द करें"), null)
                    .show();
            } else {
                launchPlayerWithStreams(w, urls, pos[0], pageUrl, ua, pageTitle);
            }
        });
    }

    void launchPlayerWithStreams(WebView w, LinkedHashMap<String, String> urls, long position,
                                 String pageUrl, String ua, String pageTitle) {
        w.evaluateJavascript("document.querySelectorAll('video').forEach(v=>v.pause())", null);
        exitVideo();
        if (player != null) player.dialog.dismiss();
        player = new Player(this, urls, position, safeReferer(pageUrl), ua, pageTitle);
        player.show();
    }

    void downloadSniffedVideo() {
        if (guest) {
            say(t("Downloads are disabled in Private Mode to keep URLs isolated", "गोपनीयता के लिए निजी मोड में डाउनलोड बंद हैं"));
            return;
        }
        WebView w = current;
        if (w == null) return;
        w.evaluateJavascript(VIDEO_SNIFF_JS, result -> {
            if (current != w) return;
            LinkedHashMap<String, String> urls = parseSniffedStreams(result, null);
            if (urls.isEmpty()) {
                say(t("No downloadable video stream found.", "डाउनलोड करने योग्य वीडियो नहीं मिला।"));
                return;
            }
            if (urls.size() > 1) {
                List<String> keys = new ArrayList<>(urls.keySet());
                List<String> labels = new ArrayList<>();
                for (String u : keys) labels.add(urls.get(u) + " · " + PrivacyEngine.hostOf(u));
                new AlertDialog.Builder(this, theme.dialogTheme())
                    .setTitle(t("Download Stream (" + keys.size() + ")", "डाउनलोड स्ट्रीम चुनें (" + keys.size() + ")"))
                    .setItems(labels.toArray(new String[0]), (d, idx) -> {
                        String chosen = keys.get(idx);
                        confirm(chosen, "video/*");
                    })
                    .setNegativeButton(t("Cancel", "रद्द करें"), null)
                    .show();
            } else {
                String only = urls.keySet().iterator().next();
                confirm(only, "video/*");
            }
        });
    }

    Player player;

    void openMedia(String url) {
        if(url==null || !url.equals(Policy.secure(url))) {
            say(t("Enter an HTTPS video link","सुरक्षित वीडियो लिंक लिखें"));
            return;
        }
        LinkedHashMap<String,String> urls=new LinkedHashMap<>();
        urls.put(url,stream(url)?t("Automatic","अपने आप"):URLUtil.guessFileName(url,null,null));
        if (player != null) player.dialog.dismiss();
        player=new Player(this,urls,0);
        player.show();
    }

    void mediaLink() {
        EditText link = new EditText(this);
        link.setSingleLine();
        link.setHint("https://…");
        link.setInputType(17);
        link.setTextColor(theme.text);
        link.setHintTextColor(theme.textMuted);
        link.setTypeface(Theme.font(this, false));
        link.setBackgroundTintList(android.content.res.ColorStateList.valueOf(theme.accent));
        int p = dp(18);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(p, dp(8), p, dp(4));
        wrap.addView(link, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this, theme.dialogTheme()).setTitle(t("Play a video link","वीडियो लिंक चलाएँ")).setView(wrap)
            .setNegativeButton(t("Cancel","रद्द करें"),null)
            .setPositiveButton(t("Open","खोलें"),(d,i)->openMedia(link.getText().toString().trim())).show();
    }

    void confirm(String url,String mime){confirm(url,mime,null);}
    void confirm(String url,String mime,java.net.URI audio) {
        if (guest) {
            say(t("Downloads are disabled in Private Mode to keep URLs isolated","गोपनीयता के लिए निजी मोड में डाउनलोड बंद हैं"));
            return;
        }
        if (url == null || !url.equals(Policy.secure(url))) {
            say(t("HTTPS files only","केवल सुरक्षित लिंक से डाउनलोड करें"));
            return;
        }
        boolean playlist = Uri.parse(url).getPath().toLowerCase(Locale.ROOT).endsWith(".m3u8");
        String name = playlist ? t("HLS • selected source, up to 2 GB. Keep open.","चुना हुआ वीडियो, 2 जीबी तक। ऐप खुला रखें।") : URLUtil.guessFileName(url,null,mime).replaceAll("[^a-zA-Z0-9._-]","_");
        new AlertDialog.Builder(this, theme.dialogTheme()).setTitle(t("Download file?","फ़ाइल डाउनलोड करें?"))
            .setMessage(Uri.parse(url).getHost()+"\n"+name+(guest?t("\nThis file stays in Downloads after exit.","\nयह फ़ाइल डाउनलोड में रहेगी।"):""))
            .setNegativeButton(t("Cancel","रद्द करें"),null)
            .setPositiveButton(t("Download","डाउनलोड"),(d,i)-> {
                try {
                    if (playlist || "video/*".equals(mime)) { saveStream(url,playlist,name,audio); return; }
                    DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url))
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                            System.currentTimeMillis()+"-"+name)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    getSystemService(DownloadManager.class).enqueue(r);
                    say(t("Download queued","डाउनलोड कतार में है"));
                } catch (RuntimeException e) { say(t("Cannot start download","डाउनलोड शुरू नहीं हुआ")); }
            }).show();
    }


    void ask(){
        startActivity(in.devos.browser.ui.compose.ComposeHostActivity.chatIntent(this, hindi, guest, "", ""));
    }

    void saveStream(String url,boolean playlist,String name,java.net.URI audio) {
        try{
            String fileName=playlist?
                URLUtil.guessFileName(url,null,null).replaceFirst("\\.[^.]+$","")+(audio==null?".ts":".mp4"):name;
            DownloadLibrary.get(this).add(url,playlist,fileName,audio);
            say(t("Added to Downloads","डाउनलोड में जोड़ा गया"));
            if(player==null)downloads();
        }catch(java.io.IOException e){
            say(t("Cannot start download","डाउनलोड शुरू नहीं हुआ"));
        }
    }

    void offline(java.io.File file,String title){
        String uri=Uri.fromFile(file).toString();
        LinkedHashMap<String,String> source=new LinkedHashMap<>();
        source.put(uri,title);
        if (player != null) player.dialog.dismiss();
        player=new Player(this,source,0);
        player.show();
    }

    void files(){
        if(guest){say(t("Open Files from a regular tab","फ़ाइलें सामान्य टैब से खोलें"));return;}
        startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.downloadsIntent(this, hindi, true), REQ_COMPOSE_HOST);
    }

    void downloads(){
        if(guest){ say(t("Open Downloads from a regular tab","डाउनलोड सामान्य टैब से खोलें"));return; }
        startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.downloadsIntent(this, hindi, false), REQ_COMPOSE_HOST);
    }

    void choose(List<String> labels, DialogInterface.OnClickListener action) {
        new AlertDialog.Builder(this, theme.dialogTheme()).setItems(labels.toArray(new String[0]),action).show();
    }

    void openLocalModels() {
        startActivity(in.devos.browser.ui.compose.ComposeHostActivity.modelsIntent(this, hindi, guest));
    }

    void openUnifiedSearch() {
        ArrayList<String> urls = new ArrayList<>();
        for (WebView w : tabs) if (w.getUrl() != null) urls.add(w.getUrl());
        startActivityForResult(
            in.devos.browser.ui.compose.ComposeHostActivity.searchIntent(this, hindi, guest, urls),
            REQ_COMPOSE_HOST
        );
    }

    void pickSpace() {
        SharedPreferences bp = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE);
        String[] spaces = {t("Personal","व्यक्तिगत"), t("Work","कार्य"), t("Study","अध्ययन"), t("Research","शोध")};
        int cur = bp.getInt("active_space", 0);
        new AlertDialog.Builder(this, theme.dialogTheme())
            .setTitle(t("browserOS Spaces (logical)", "browserOS स्पेसेज़"))
            .setSingleChoiceItems(spaces, cur, (d, i) -> {
                d.dismiss();
                bp.edit().putInt("active_space", i).apply();
                say(t("Space: ", "स्पेस: ") + spaces[i] + t(" (use Private mode for cookie isolation)", " (कुकी अलगाव के लिए निजी मोड चुनें)"));
            })
            .setNegativeButton(t("Cancel","रद्द करें"), null)
            .show();
    }

    void openAiHub() {
        startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.aiHubIntent(this, hindi, guest), REQ_COMPOSE_HOST);
    }

    void openKnowledge() {
        if (guest) { say(t("Open Knowledge from a regular tab","नॉलेज सामान्य टैब से खोलें")); return; }
        startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.knowledgeIntent(this, hindi), REQ_COMPOSE_HOST);
    }

    void openHistory() {
        if (guest) { say(t("History is disabled in private mode","निजी मोड में इतिहास बंद है")); return; }
        startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.historyIntent(this, hindi), REQ_COMPOSE_HOST);
    }

    void openSettings() {
        startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.settingsIntent(this, hindi, guest), REQ_COMPOSE_HOST);
    }

    void openAgent() {
        openAgent("", false);
    }

    void openAgent(String initialGoal, boolean autoStart) {
        if (guest) {
            say(t("Autonomous cross-tab Agent is paused in isolated Private Mode", "निजी मोड में स्वायत्त क्रॉस-टैब एजेंट बंद है"));
            in.devos.browser.ui.compose.AgentHostBridge.register(null);
            activeAgentBridge = null;
            startActivity(in.devos.browser.ui.compose.ComposeHostActivity.agentIntent(this, hindi, true, initialGoal, false));
            return;
        }
        activeAgentBridge = new AgentScreen.Bridge() {
            private String currentUrlSafe() {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    return current == null ? "" : (current.getUrl() == null ? "" : current.getUrl());
                }
                final String[] out = {""};
                final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
                runOnUiThread(() -> {
                    out[0] = current == null ? "" : (current.getUrl() == null ? "" : current.getUrl());
                    l.countDown();
                });
                try { l.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return out[0];
            }
            private String currentTitleSafe() {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    return current == null ? "" : (current.getTitle() == null ? "" : current.getTitle());
                }
                final String[] out = {""};
                final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
                runOnUiThread(() -> {
                    out[0] = current == null ? "" : (current.getTitle() == null ? "" : current.getTitle());
                    l.countDown();
                });
                try { l.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return out[0];
            }
            private boolean[] navStateSafe() {
                final boolean[] out = {false, false, false}; // loading, canGoBack, canGoForward
                final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
                runOnUiThread(() -> {
                    if (current != null) {
                        out[0] = current.getProgress() > 0 && current.getProgress() < 100;
                        out[1] = current.canGoBack();
                        out[2] = current.canGoForward();
                    }
                    l.countDown();
                });
                try { l.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return out;
            }
            @Override public String currentUrl() { return currentUrlSafe(); }
            @Override public String currentTitle() { return currentTitleSafe(); }
            @Override public boolean isLoading() { return navStateSafe()[0]; }
            @Override public boolean canGoBack() { return navStateSafe()[1]; }
            @Override public boolean canGoForward() { return navStateSafe()[2]; }
            @Override public String lastObservationId() { return agentLastObsId; }
            @Override public String lastObservationUrl() { return agentLastObsUrl; }
            @Override public String searchUrlFor(String query) { return searchUrl(query == null ? "" : query); }
            @Override public List<String> listTabs() {
                final List<String> out = new ArrayList<>();
                final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
                runOnUiThread(() -> {
                    for (WebView w : tabs) out.add((w.getTitle() == null ? "" : w.getTitle() + " - ") + (w.getUrl() == null ? "" : w.getUrl()));
                    l.countDown();
                });
                try { l.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return out;
            }
            @Override public in.devos.browser.agent.ToolResult waitForPageReadyBlocking(
                    String expectedUrl, boolean restrictDomains, java.util.Set<String> allowedDomains,
                    String exactApprovedUrl, long timeoutMs, in.devos.browser.agent.AgentCancellationToken token) {
                String tid = tabIdOf(current);
                String priorUrl = currentUrlSafe();
                long reqId = agentNavTracker.begin(tid, expectedUrl, priorUrl, restrictDomains, allowedDomains, exactApprovedUrl, true);
                try {
                    in.devos.browser.agent.NavigationTracker.Outcome outcome = agentNavTracker.await(reqId, timeoutMs, token);
                    return outcome.toToolResult(currentTitleSafe());
                } finally {
                    agentNavTracker.finishAndClear(reqId);
                }
            }
            @Override public in.devos.browser.agent.ToolResult searchWebBlocking(
                    String query, boolean restrictDomains, java.util.Set<String> allowedDomains,
                    String exactApprovedUrl, long timeoutMs, in.devos.browser.agent.AgentCancellationToken token) {
                final String targetUrl = cleanUrl(searchUrl(query == null ? "" : query));
                if (!PrivacyEngine.isPublicHttpsUrl(targetUrl)) {
                    return in.devos.browser.agent.ToolResult.denied("Blocked non-public or insecure search URL: " + targetUrl);
                }
                String host = PrivacyEngine.hostOf(targetUrl);
                if (!in.devos.browser.agent.PermissionGateway.resolvesToPublicAddresses(host)) {
                    return in.devos.browser.agent.ToolResult.denied("Blocked search host resolving to private or unverified IP: " + host);
                }
                String priorUrl = currentUrlSafe();
                // Register tracking BEFORE triggering search navigation so fast callbacks cannot be missed
                long reqId = agentNavTracker.begin(tabIdOf(current), targetUrl, priorUrl, restrictDomains, allowedDomains, exactApprovedUrl, true);
                agentNavTracker.awaitDispatch(reqId);
                try {
                    runOnUiThread(() -> {
                        int st = openInternal(targetUrl, false, boundTid -> {
                            agentNavTracker.bindTab(reqId, boundTid);
                            markPriorLoadIfInFlight(reqId, current);
                            agentNavTracker.markDispatchInitiated(reqId);
                        });
                        if (st == OPEN_PAUSED_LINK_GATE) {
                            agentNavTracker.pauseForSafetyGate(reqId, targetUrl, "Search destination paused by Link Safety Gate for user review.");
                        } else if (st == OPEN_BLOCKED_POLICY) {
                            agentNavTracker.fail(reqId, targetUrl, "Search destination blocked by browser policy.");
                        }
                    });
                    in.devos.browser.agent.NavigationTracker.Outcome outcome = agentNavTracker.await(reqId, timeoutMs, token);
                    return outcome.toToolResult(currentTitleSafe());
                } finally {
                    agentNavTracker.finishAndClear(reqId);
                }
            }
            @Override public in.devos.browser.agent.ToolResult openUrlBlocking(
                    String url, boolean restrictDomains, java.util.Set<String> allowedDomains,
                    String exactApprovedUrl, long timeoutMs, in.devos.browser.agent.AgentCancellationToken token) {
                if (!PrivacyEngine.isPublicHttpsUrl(url)) {
                    return in.devos.browser.agent.ToolResult.denied("Blocked non-public or insecure URL: " + url);
                }
                String host = PrivacyEngine.hostOf(url);
                if (!in.devos.browser.agent.PermissionGateway.resolvesToPublicAddresses(host)) {
                    return in.devos.browser.agent.ToolResult.denied("Blocked host resolving to private or unverified IP: " + host);
                }
                final String safeClean = cleanUrl(url);
                String priorUrl = currentUrlSafe();
                // Register navigation BEFORE triggering loadUrl so fast callbacks cannot be missed
                long reqId = agentNavTracker.begin(tabIdOf(current), safeClean, priorUrl, restrictDomains, allowedDomains, exactApprovedUrl, true);
                agentNavTracker.awaitDispatch(reqId);
                try {
                    runOnUiThread(() -> {
                        int st = openInternal(safeClean, false, boundTid -> {
                            agentNavTracker.bindTab(reqId, boundTid);
                            markPriorLoadIfInFlight(reqId, current);
                            agentNavTracker.markDispatchInitiated(reqId);
                        });
                        if (st == OPEN_PAUSED_LINK_GATE) {
                            agentNavTracker.pauseForSafetyGate(reqId, safeClean, "Navigation paused by Link Safety Gate for user review.");
                        } else if (st == OPEN_BLOCKED_POLICY) {
                            agentNavTracker.fail(reqId, safeClean, "Navigation blocked by browser policy.");
                        }
                    });
                    in.devos.browser.agent.NavigationTracker.Outcome outcome = agentNavTracker.await(reqId, timeoutMs, token);
                    return outcome.toToolResult(currentTitleSafe());
                } finally {
                    agentNavTracker.finishAndClear(reqId);
                }
            }
            @Override public in.devos.browser.agent.ToolResult openNewTabBlocking(
                    String url, boolean restrictDomains, java.util.Set<String> allowedDomains,
                    String exactApprovedUrl, long timeoutMs, in.devos.browser.agent.AgentCancellationToken token) {
                if (!PrivacyEngine.isPublicHttpsUrl(url)) {
                    return in.devos.browser.agent.ToolResult.denied("Blocked non-public or insecure URL: " + url);
                }
                String host = PrivacyEngine.hostOf(url);
                if (!in.devos.browser.agent.PermissionGateway.resolvesToPublicAddresses(host)) {
                    return in.devos.browser.agent.ToolResult.denied("Blocked host resolving to private or unverified IP: " + host);
                }
                final String safeClean = cleanUrl(url);
                long reqId = agentNavTracker.begin("", safeClean, "", restrictDomains, allowedDomains, exactApprovedUrl, true);
                agentNavTracker.awaitDispatch(reqId);
                try {
                    runOnUiThread(() -> {
                        current = null;
                        int st = openInternal(safeClean, false, boundTid -> {
                            agentNavTracker.bindTab(reqId, boundTid);
                            markPriorLoadIfInFlight(reqId, current);
                            agentNavTracker.markDispatchInitiated(reqId);
                        });
                        if (st == OPEN_PAUSED_LINK_GATE) {
                            agentNavTracker.pauseForSafetyGate(reqId, safeClean, "New tab paused by Link Safety Gate for user review.");
                        } else if (st == OPEN_BLOCKED_POLICY) {
                            agentNavTracker.fail(reqId, safeClean, "New tab blocked by browser policy.");
                        }
                    });
                    in.devos.browser.agent.NavigationTracker.Outcome outcome = agentNavTracker.await(reqId, timeoutMs, token);
                    return outcome.toToolResult(currentTitleSafe());
                } finally {
                    agentNavTracker.finishAndClear(reqId);
                }
            }
            @Override public in.devos.browser.agent.ToolResult goBackBlocking(
                    boolean restrictDomains, java.util.Set<String> allowedDomains,
                    String exactApprovedUrl, long timeoutMs, in.devos.browser.agent.AgentCancellationToken token) {
                if (!navStateSafe()[1]) {
                    return in.devos.browser.agent.ToolResult.error("Cannot go back: no previous page in active tab.", false);
                }
                String priorUrl = currentUrlSafe();
                long reqId = agentNavTracker.begin(tabIdOf(current), "", priorUrl, restrictDomains, allowedDomains, exactApprovedUrl, true);
                agentNavTracker.awaitDispatch(reqId);
                try {
                    runOnUiThread(() -> {
                        if (current != null && current.canGoBack()) {
                            agentNavTracker.bindTab(reqId, tabIdOf(current));
                            markPriorLoadIfInFlight(reqId, current);
                            agentNavTracker.markDispatchInitiated(reqId);
                            tabLastDispatchedUrl.remove(current);
                            current.goBack();
                        } else {
                            agentNavTracker.fail(reqId, "", "Cannot go back: no active history entry.");
                        }
                    });
                    in.devos.browser.agent.NavigationTracker.Outcome outcome = agentNavTracker.await(reqId, timeoutMs, token);
                    return outcome.toToolResult(currentTitleSafe());
                } finally {
                    agentNavTracker.finishAndClear(reqId);
                }
            }
            @Override public String readPageTextBlocking() {
                if (current == null) return "";
                final String[] result = {""};
                final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                runOnUiThread(() -> {
                    if (current == null) { latch.countDown(); return; }
                    current.evaluateJavascript("document.body ? document.body.innerText.slice(0,12000) : ''", raw -> {
                        try {
                            Object v = new org.json.JSONTokener(raw).nextValue();
                            if (v instanceof String) result[0] = (String) v;
                        } catch (Exception ignored) {}
                        latch.countDown();
                    });
                });
                try { latch.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                return result[0];
            }
            @Override public String extractLinksBlocking() {
                if (current == null) return "";
                final String[] result = {""};
                final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                String js = "(function(){var out=[],seen={};var a=document.querySelectorAll('a[href]');"
                    + "for(var i=0;i<a.length&&out.length<30;i++){var h=a[i].href||'';"
                    + "if(h.indexOf('https://')!==0||seen[h])continue;seen[h]=1;"
                    + "var t=(a[i].innerText||a[i].title||'').replace(/\\s+/g,' ').trim().slice(0,60);"
                    + "out.push({t:t||h,u:h.slice(0,300)});}return JSON.stringify(out);})()";
                runOnUiThread(() -> {
                    if (current == null) { latch.countDown(); return; }
                    current.evaluateJavascript(js, raw -> {
                        try {
                            Object v = new org.json.JSONTokener(raw).nextValue();
                            if (v instanceof String) {
                                org.json.JSONArray arr = new org.json.JSONArray((String) v);
                                StringBuilder sb = new StringBuilder();
                                for (int i = 0; i < arr.length() && i < 20; i++) {
                                    org.json.JSONObject o = arr.optJSONObject(i);
                                    if (o == null) continue;
                                    String u = o.optString("u", "");
                                    if (!PrivacyEngine.isPublicHttpsUrl(u)) continue;
                                    String lbl = o.optString("t", u).replace("[", "(").replace("]", ")");
                                    sb.append("- [").append(lbl).append("](").append(u).append(")\n");
                                }
                                result[0] = sb.toString().trim();
                            }
                        } catch (Exception ignored) {}
                        latch.countDown();
                    });
                });
                try { latch.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                return result[0];
            }
            @Override public String extractTableBlocking() {
                if (current == null) return "";
                final String[] result = {""};
                final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                String js = "(function(){var ts=document.querySelectorAll('table');var out=[];"
                    + "for(var t=0;t<ts.length&&t<3;t++){var rows=ts[t].querySelectorAll('tr');var rOut=[];"
                    + "for(var r=0;r<rows.length&&r<12;r++){var cells=rows[r].querySelectorAll('th,td');var cOut=[];"
                    + "for(var c=0;c<cells.length&&c<8;c++){cOut.push((cells[c].innerText||'').replace(/\\s+/g,' ').trim().slice(0,40));}"
                    + "if(cOut.length)rOut.push(cOut.join(' | '));}if(rOut.length)out.push(rOut.join('\\n'));}"
                    + "return out.join('\\n---\\n').slice(0,3500);})()";
                runOnUiThread(() -> {
                    if (current == null) { latch.countDown(); return; }
                    current.evaluateJavascript(js, raw -> {
                        try {
                            Object v = new org.json.JSONTokener(raw).nextValue();
                            if (v instanceof String) result[0] = (String) v;
                        } catch (Exception ignored) {}
                        latch.countDown();
                    });
                });
                try { latch.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                return result[0];
            }
            @Override public String fillVisibleFieldBlocking(String field, String value) {
                return fillVisibleFieldBoundBlocking(field, value, currentUrlSafe()).message;
            }
            @Override public in.devos.browser.agent.ToolResult fillVisibleFieldBoundBlocking(String field, String value, String expectedUrl) {
                if (current == null) return in.devos.browser.agent.ToolResult.error("No open webpage.", false);
                String nowUrl = currentUrlSafe();
                if (expectedUrl != null && !expectedUrl.isEmpty() && !expectedUrl.equals(nowUrl)) {
                    return in.devos.browser.agent.ToolResult.denied("Page changed before filling field; re-observe first.");
                }
                if (in.devos.browser.agent.AgentActionParser.isSensitiveFormField(field)) {
                    return in.devos.browser.agent.ToolResult.denied("Blocked: never fills password, OTP, payment, or sensitive ID fields.");
                }
                final java.util.concurrent.atomic.AtomicReference<in.devos.browser.agent.JsActionOutcome> outcomeRef =
                    new java.util.concurrent.atomic.AtomicReference<>(
                        new in.devos.browser.agent.JsActionOutcome(in.devos.browser.agent.JsActionOutcome.Kind.PARSE_ERROR, false, "Timed out waiting for WebView callback — outcome unknown (not retried)."));
                final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                String fJson = org.json.JSONObject.quote(field == null ? "" : field.trim().toLowerCase(Locale.ROOT));
                String vJson = org.json.JSONObject.quote(value == null ? "" : value);
                String js = "(function(q,val){if(!q)return JSON.stringify({ok:false,status:'missing',msg:'Empty field query'});"
                    + "var bad=/password|passwd|otp|totp|2fa|mfa|cvv|cvc|card|credit|debit|ssn|aadhaar|aadhar|pan|secret|pin|token|iban|bank/i;"
                    + "var badAc=/one-time-code|current-password|new-password|cc-/i;"
                    + "var els=document.querySelectorAll('input,textarea');"
                    + "for(var i=0;i<els.length;i++){var e=els[i];var tp=(e.type||'').toLowerCase();"
                    + "if(tp==='password'||tp==='hidden'||tp==='file'||tp==='submit'||tp==='button')continue;"
                    + "var st=window.getComputedStyle(e);if(st.display==='none'||st.visibility==='hidden'||parseFloat(st.opacity)===0)continue;"
                    + "var ac=(e.getAttribute('autocomplete')||'').toLowerCase();"
                    + "if(badAc.test(ac))continue;"
                    + "var meta=((e.name||'')+' '+(e.id||'')+' '+(e.placeholder||'')+' '+(e.getAttribute('aria-label')||'')).toLowerCase();"
                    + "if(bad.test(meta))continue;"
                    + "if(meta.indexOf(q)>=0){e.focus();e.value=val;"
                    + "e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));"
                    + "return JSON.stringify({ok:true,status:'executed',msg:'Filled field: '+(e.placeholder||e.name||e.id||'input')});}}"
                    + "return JSON.stringify({ok:false,status:'missing',msg:'No matching safe field found.'});})(" + fJson + "," + vJson + ")";
                runOnUiThread(() -> {
                    WebView targetView = current;
                    if (targetView == null) {
                        outcomeRef.set(new in.devos.browser.agent.JsActionOutcome(
                            in.devos.browser.agent.JsActionOutcome.Kind.MISSING, false, "No active browser tab."));
                        latch.countDown();
                        return;
                    }
                    String uiUrl = targetView.getUrl() == null ? "" : targetView.getUrl();
                    if (expectedUrl != null && !expectedUrl.isEmpty() && !expectedUrl.equals(uiUrl)) {
                        outcomeRef.set(new in.devos.browser.agent.JsActionOutcome(
                            in.devos.browser.agent.JsActionOutcome.Kind.STALE, false, "Page changed before filling field; re-observe first."));
                        latch.countDown();
                        return;
                    }
                    targetView.evaluateJavascript(js, raw -> {
                        outcomeRef.set(in.devos.browser.agent.JsActionOutcome.parse(raw));
                        latch.countDown();
                    });
                });
                try { latch.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return outcomeRef.get().toToolResult();
            }
            @Override public void openUrl(String url) {
                if (PrivacyEngine.isPublicHttpsUrl(url)) runOnUiThread(() -> open(cleanUrl(url)));
            }
            @Override public void searchWeb(String query) { runOnUiThread(() -> open(searchUrl(query))); }
            @Override public void requestDownload(String url) {
                if (PrivacyEngine.isPublicHttpsUrl(url)) runOnUiThread(() -> confirm(url, "video/*"));
            }
            @Override public in.devos.browser.agent.PageObservation observePageBlocking() {
                if (current == null) return null;
                boolean[] ns = navStateSafe();
                String url = currentUrlSafe();
                String title = currentTitleSafe();
                String obsId = "obs-" + agentObsSeq.incrementAndGet() + "-" + Integer.toHexString((url + "|" + System.nanoTime()).hashCode());
                String obsJson = org.json.JSONObject.quote(obsId);
                final in.devos.browser.agent.PageObservation[] holder = {null};
                final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                String js = "(function(obs){"
                    + "var prev=document.querySelectorAll('[data-bos-id]');for(var p=0;p<prev.length;p++){prev[p].removeAttribute('data-bos-id');prev[p].removeAttribute('data-bos-obs');}"
                    + "var bad=/password|passwd|otp|totp|2fa|mfa|cvv|cvc|card|credit|debit|ssn|aadhaar|pan|secret|pin|token/i;"
                    + "var labelMap=Object.create(null);var lbs=document.querySelectorAll('label[for]');"
                    + "for(var lb=0;lb<lbs.length&&lb<80;lb++){var lf=lbs[lb].getAttribute('for');if(lf)labelMap[lf]=(lbs[lb].innerText||'').replace(/\\s+/g,' ').trim().slice(0,60);}"
                    + "var els=document.querySelectorAll('a[href],button,input,select,textarea,[role=\"button\"]');"
                    + "var elems=[],n=0;"
                    + "for(var i=0;i<els.length&&n<40;i++){var e=els[i];"
                    + "var st=window.getComputedStyle(e);if(st.display==='none'||st.visibility==='hidden'||parseFloat(st.opacity)===0)continue;"
                    + "if(e.getAttribute('aria-hidden')==='true')continue;"
                    + "var r=e.getBoundingClientRect();if(r.width<2||r.height<2)continue;"
                    + "var tp=(e.type||'').toLowerCase();"
                    + "if(tp==='password'||tp==='hidden'||tp==='file')continue;"
                    + "var ac=(e.getAttribute('autocomplete')||'').toLowerCase();"
                    + "if(/one-time-code|current-password|new-password|cc-/i.test(ac))continue;"
                    + "var meta=((e.name||'')+' '+(e.id||'')+' '+(e.getAttribute('aria-label')||'')+' '+(e.id&&labelMap[e.id]||'')).toLowerCase();"
                    + "if(e.tagName.toLowerCase()==='input'&&bad.test(meta))continue;"
                    + "n++;e.setAttribute('data-bos-id',String(n));e.setAttribute('data-bos-obs',obs);"
                    + "var tag=e.tagName.toLowerCase();"
                    + "var role=e.getAttribute('role')||'';"
                    + "var assoc=(e.id&&labelMap[e.id])||'';"
                    + "var txt=(assoc||e.innerText||e.value||e.placeholder||e.getAttribute('aria-label')||e.title||'').replace(/\\s+/g,' ').trim().slice(0,60);"
                    + "var href='';if(tag==='a'&&e.href&&e.href.indexOf('https://')===0)href=e.href.slice(0,220);"
                    + "elems.push({id:n,tag:tag,role:role,tp:tp,txt:txt,href:href});}"
                    + "var body=(document.body?document.body.innerText:'').slice(0,4000);"
                    + "var links=[],seen={};var as=document.querySelectorAll('a[href]');"
                    + "for(var k=0;k<as.length&&links.length<20;k++){var h=as[k].href||'';"
                    + "if(h.indexOf('https://')!==0||seen[h])continue;seen[h]=1;"
                    + "var lt=(as[k].innerText||as[k].title||'').replace(/\\s+/g,' ').trim().slice(0,60);"
                    + "links.push({l:lt||h,u:h.slice(0,260)});}"
                    + "var tbls=[];var ts=document.querySelectorAll('table');"
                    + "for(var ti=0;ti<ts.length&&ti<2;ti++){var trs=ts[ti].querySelectorAll('tr');var rows=[];"
                    + "for(var ri=0;ri<trs.length&&ri<6;ri++){var cs=trs[ri].querySelectorAll('th,td');var cells=[];"
                    + "for(var ci=0;ci<cs.length&&ci<6;ci++){cells.push((cs[ci].innerText||'').replace(/\\s+/g,' ').trim().slice(0,40));}"
                    + "if(cells.length)rows.push(cells.join(' | '));}if(rows.length)tbls.push(rows.join('\\n'));}"
                    + "var canvasCnt=document.querySelectorAll('canvas').length;"
                    + "var iframeCnt=document.querySelectorAll('iframe').length;"
                    + "var pdfCnt=document.querySelectorAll('embed[type*=\"pdf\"],object[type*=\"pdf\"]').length;"
                    + "return JSON.stringify({elems:elems,body:body,links:links,tables:tbls.join('\\n---\\n').slice(0,800),canvas:canvasCnt,iframes:iframeCnt,pdfs:pdfCnt});})(" + obsJson + ")";
                runOnUiThread(() -> {
                    WebView targetView = current;
                    if (targetView == null) { latch.countDown(); return; }
                    String uiUrl = targetView.getUrl() == null ? "" : targetView.getUrl();
                    if (!url.equals(uiUrl)) { latch.countDown(); return; }
                    targetView.evaluateJavascript(js, raw -> {
                        try {
                            Object v = new org.json.JSONTokener(raw).nextValue();
                            if (v instanceof String) {
                                org.json.JSONObject o = new org.json.JSONObject((String) v);
                                List<in.devos.browser.agent.PageObservation.InteractiveElement> elList = new ArrayList<>();
                                org.json.JSONArray arr = o.optJSONArray("elems");
                                if (arr != null) {
                                    for (int i = 0; i < arr.length(); i++) {
                                        org.json.JSONObject eo = arr.optJSONObject(i);
                                        if (eo == null) continue;
                                        elList.add(new in.devos.browser.agent.PageObservation.InteractiveElement(
                                            eo.optInt("id", i + 1), eo.optString("tag", ""), eo.optString("role", ""),
                                            eo.optString("tp", ""), eo.optString("txt", ""), eo.optString("href", "")));
                                    }
                                }
                                List<in.devos.browser.agent.PageObservation.LinkRef> linkList = new ArrayList<>();
                                org.json.JSONArray la = o.optJSONArray("links");
                                if (la != null) {
                                    for (int i = 0; i < la.length(); i++) {
                                        org.json.JSONObject lo = la.optJSONObject(i);
                                        if (lo == null) continue;
                                        String lu = lo.optString("u", "");
                                        if (PrivacyEngine.isPublicHttpsUrl(lu)) {
                                            linkList.add(new in.devos.browser.agent.PageObservation.LinkRef(lo.optString("l", lu), lu));
                                        }
                                    }
                                }
                                String afterUrl = targetView.getUrl() == null ? "" : targetView.getUrl();
                                if (targetView == current && url.equals(afterUrl)) {
                                    String visText = o.optString("body", "");
                                    String tableText = o.optString("tables", "");
                                    int canvasCnt = o.optInt("canvas", 0);
                                    int iframeCnt = o.optInt("iframes", 0);
                                    int pdfCnt = o.optInt("pdfs", 0);
                                    StringBuilder lim = new StringBuilder(
                                        "DOM observation excludes cross-origin iframes, canvas/PDF contents, and sensitive/hidden fields.");
                                    if (canvasCnt > 0 || iframeCnt > 0 || pdfCnt > 0) {
                                        lim.append(" Detected on page:");
                                        if (canvasCnt > 0) lim.append(' ').append(canvasCnt).append(" canvas");
                                        if (iframeCnt > 0) lim.append(' ').append(iframeCnt).append(" iframe(s)");
                                        if (pdfCnt > 0) lim.append(' ').append(pdfCnt).append(" PDF embed(s)");
                                        lim.append('.');
                                    }
                                    in.devos.browser.agent.AgentPageGuard.CheckResult guard =
                                        in.devos.browser.agent.AgentPageGuard.detectBlocker(url, title, visText);
                                    agentLastObsId = obsId;
                                    agentLastObsUrl = url;
                                    holder[0] = new in.devos.browser.agent.PageObservation(
                                        obsId, url, title, ns[0], ns[1], ns[2], visText, elList, linkList, tableText,
                                        guard.blocker, "dom", lim.toString(), System.currentTimeMillis());
                                }
                            }
                        } catch (Exception ignored) {}
                        latch.countDown();
                    });
                });
                try { latch.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return holder[0];
            }
            @Override public String observeDomBlocking() {
                in.devos.browser.agent.PageObservation obs = observePageBlocking();
                return obs == null ? "" : obs.formatElementsBounded(3000);
            }
            @Override public void scrollPage(String direction) {
                runOnUiThread(() -> {
                    if (current == null) return;
                    int dy = "up".equalsIgnoreCase(direction) ? -900 : 900;
                    current.scrollBy(0, dy);
                });
            }
            @Override public void goBack() {
                runOnUiThread(() -> { if (current != null && current.canGoBack()) current.goBack(); });
            }
            @Override public void switchTab(int index) {
                runOnUiThread(() -> {
                    int idx = index - 1;
                    if (idx >= 0 && idx < tabs.size()) select(tabs.get(idx));
                });
            }
            @Override public void openNewTab(String url) {
                if (PrivacyEngine.isPublicHttpsUrl(url)) runOnUiThread(() -> { current = null; open(cleanUrl(url)); });
            }
            @Override public String clickElementBlocking(int id) {
                return clickElementBoundBlocking(id, agentLastObsId, agentLastObsUrl).message;
            }
            @Override public in.devos.browser.agent.ToolResult clickElementBoundBlocking(int id, String expectedObsId, String expectedUrl) {
                if (current == null || id <= 0) {
                    return in.devos.browser.agent.ToolResult.error("Invalid element ID.", false);
                }
                String nowUrl = currentUrlSafe();
                if (expectedObsId == null || expectedObsId.trim().isEmpty()
                        || !expectedObsId.equals(agentLastObsId)
                        || (expectedUrl != null && !expectedUrl.isEmpty() && !expectedUrl.equals(nowUrl))) {
                    return in.devos.browser.agent.ToolResult.denied("Stale element reference: page or DOM changed. Run observe_dom again.");
                }
                final java.util.concurrent.atomic.AtomicReference<in.devos.browser.agent.JsActionOutcome> outcomeRef =
                    new java.util.concurrent.atomic.AtomicReference<>(
                        new in.devos.browser.agent.JsActionOutcome(in.devos.browser.agent.JsActionOutcome.Kind.PARSE_ERROR, false, "Timed out waiting for click callback — outcome unknown (not retried)."));
                final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                String obsJson = org.json.JSONObject.quote(expectedObsId);
                String js = "(function(id,obs){try{"
                    + "var anyEl=document.querySelector('[data-bos-id=\"'+id+'\"]');"
                    + "var e=document.querySelector('[data-bos-id=\"'+id+'\"][data-bos-obs='+JSON.stringify(obs)+']');"
                    + "if(!e){if(anyEl)return JSON.stringify({ok:false,status:'stale',msg:'Stale element ['+id+'] does not match observation '+obs+'. Run observe_dom again.'});"
                    + "return JSON.stringify({ok:false,status:'missing',msg:'Element ['+id+'] not found for observation '+obs+'.'});}"
                    + "if(!e.isConnected||e.disabled||e.getAttribute('aria-disabled')==='true')return JSON.stringify({ok:false,status:'stale',msg:'Element ['+id+'] is detached or disabled. Run observe_dom again.'});"
                    + "var tp=(e.type||'').toLowerCase();"
                    + "var bad=/password|passwd|otp|totp|2fa|mfa|cvv|cvc|card|credit|debit|ssn|aadhaar|pan|secret|pin|token/i;"
                    + "var ac=(e.getAttribute('autocomplete')||'').toLowerCase();"
                    + "var meta=((e.name||'')+' '+(e.id||'')+' '+(e.getAttribute('aria-label')||'')).toLowerCase();"
                    + "if(tp==='password'||tp==='file'||tp==='hidden'||/one-time-code|current-password|new-password|cc-/i.test(ac)||(e.tagName.toLowerCase()==='input'&&bad.test(meta)))return JSON.stringify({ok:false,status:'blocked',msg:'Blocked sensitive input.'});"
                    + "e.scrollIntoView({block:'center'});e.click();"
                    + "var t=(e.innerText||e.value||e.getAttribute('aria-label')||e.tagName).replace(/\\s+/g,' ').trim().slice(0,50);"
                    + "return JSON.stringify({ok:true,status:'executed',msg:'Clicked ['+id+']: '+t});"
                    + "}catch(err){return JSON.stringify({ok:false,status:'failed',msg:'Click failed: '+String(err&&err.message||err)});}})(" + id + "," + obsJson + ")";
                runOnUiThread(() -> {
                    WebView targetView = current;
                    if (targetView == null) {
                        outcomeRef.set(new in.devos.browser.agent.JsActionOutcome(
                            in.devos.browser.agent.JsActionOutcome.Kind.MISSING, false, "No active browser tab."));
                        latch.countDown();
                        return;
                    }
                    String uiUrl = targetView.getUrl() == null ? "" : targetView.getUrl();
                    if (!expectedObsId.equals(agentLastObsId)
                            || (expectedUrl != null && !expectedUrl.isEmpty() && !expectedUrl.equals(uiUrl))) {
                        outcomeRef.set(new in.devos.browser.agent.JsActionOutcome(
                            in.devos.browser.agent.JsActionOutcome.Kind.STALE, false,
                            "Stale element reference: page or DOM changed before click. Run observe_dom again."));
                        latch.countDown();
                        return;
                    }
                    targetView.evaluateJavascript(js, raw -> {
                        in.devos.browser.agent.JsActionOutcome parsed = in.devos.browser.agent.JsActionOutcome.parse(raw);
                        if (parsed.ok) {
                            // Invalidate observation immediately so it cannot be reused before re-observation
                            agentLastObsId = "";
                            agentLastObsUrl = "";
                        }
                        outcomeRef.set(parsed);
                        latch.countDown();
                    });
                });
                try { latch.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return outcomeRef.get().toToolResult();
            }
        };
        in.devos.browser.ui.compose.AgentHostBridge.register(activeAgentBridge);
        startActivity(in.devos.browser.ui.compose.ComposeHostActivity.agentIntent(this, hindi, false, initialGoal, autoStart));
    }

    void findInPage() {
        if (current == null || findBar == null) return;
        if (findBar.getVisibility() != View.VISIBLE) {
            findBar.setAlpha(0f);
            findBar.setTranslationY(-dp(16));
            findBar.setVisibility(View.VISIBLE);
            findBar.animate().alpha(1f).translationY(0f).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2.0f)).start();
        }
        findInput.requestFocus();
        getSystemService(android.view.inputmethod.InputMethodManager.class)
            .showSoftInput(findInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
    }

    void toggleDesktopMode() {
        if (current == null) return;
        boolean next = !desktopTabs.contains(current);
        if (next) desktopTabs.add(current); else desktopTabs.remove(current);
        WebSettings s = current.getSettings();
        s.setUserAgentString(next
            ? "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            : null);
        s.setUseWideViewPort(next);
        s.setLoadWithOverviewMode(next);
        current.reload();
        say(next ? t("Desktop mode on","डेस्कटॉप मोड चालू") : t("Mobile mode on","मोबाइल मोड चालू"));
    }

    void saveArticleOffline() {
        if (current == null || guest) return;
        String url = current.getUrl();
        String title = current.getTitle();
        current.evaluateJavascript("document.body ? document.body.innerText.slice(0,25000) : ''", raw -> {
            String text = "";
            try {
                Object v = new org.json.JSONTokener(raw).nextValue();
                if (v instanceof String) text = (String) v;
            } catch (Exception ignored) {}
            if (text.trim().isEmpty()) { say(t("Nothing to save","सहेजने के लिए पाठ नहीं मिला")); return; }
            DevOsDb.get(this).addKnowledge("article", title, url, text, "offline");
            say(t("Saved to Knowledge Library","नॉलेज लाइब्रेरी में सहेजा गया"));
        });
    }

    void printPdf() {
        if (current == null) return;
        android.print.PrintManager pm = getSystemService(android.print.PrintManager.class);
        if (pm == null) return;
        String jobName = "browserOS-" + System.currentTimeMillis();
        pm.print(jobName, current.createPrintDocumentAdapter(jobName), null);
    }

    void wipeAllHistoryData() {
        recentlyClosed.clear();
        allowedSiteCache.clear();
        jsOverrideCache.clear();
        sessionSiteLevels.clear();
        try {
            if (!guest) {
                in.devos.browser.storage.ZeroHistoryPolicy.wipeAllHistoryNow(this);
            }
            for (WebView w : tabs) w.clearHistory();
        } catch (Exception ignored) {}
    }

    void toggleNoHistoryTracking() {
        if (guest) {
            noHistoryTracking = true;
            say(t("Private session is already ephemeral — change Zero Logs in regular mode","निजी सत्र पहले से अस्थायी है — सामान्य मोड में बदलें"));
            return;
        }
        boolean next = !in.devos.browser.storage.ZeroHistoryPolicy.isZeroHistory(this);
        noHistoryTracking = next;
        in.devos.browser.storage.ZeroHistoryPolicy.setZeroHistory(this, next);
        if (next) {
            recentlyClosed.clear();
            allowedSiteCache.clear();
            jsOverrideCache.clear();
            sessionSiteLevels.clear();
            for (WebView w : tabs) w.clearHistory();
        }
        say(noHistoryTracking
            ? t("No history tracking ON — history cleared","इतिहास ट्रैकिंग बंद — डेटा साफ़ किया गया")
            : t("History tracking enabled","इतिहास ट्रैकिंग चालू"));
    }

    void restoreSessionIfEnabled() {
        if (guest || in.devos.browser.storage.ZeroHistoryPolicy.isZeroHistory(this)) return;
        SharedPreferences bp = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE);
        if (!bp.getBoolean("persist_tabs", true)) return;
        List<DevOsDb.SavedTab> savedTabs = DevOsDb.get(this).loadTabs();
        updateTabsBadge();
        if (!savedTabs.isEmpty()) {
            // Reopen most recent saved tab lazily on tap from tabs list
            for (DevOsDb.SavedTab st : savedTabs) {
                if (Policy.secure(st.url) != null) recentlyClosed.addLast(st.url);
            }
        }
    }

    void saveSession() {
        if (guest || in.devos.browser.storage.ZeroHistoryPolicy.isZeroHistory(this)) return;
        List<DevOsDb.SavedTab> list = new ArrayList<>();
        for (WebView w : tabs) {
            String u = w.getUrl();
            if (u != null && u.startsWith("https://")) {
                list.add(new DevOsDb.SavedTab(u, w.getTitle(), pinnedTabs.contains(w), desktopTabs.contains(w)));
            }
        }
        DevOsDb.get(this).replaceTabsIfAllowed(list);
    }

    void openExtensions() {
        startActivityForResult(
            in.devos.browser.ui.compose.ComposeHostActivity.extensionsIntent(
                this, hindi, guest, current == null ? "" : (current.getUrl() == null ? "" : current.getUrl())
            ),
            REQ_COMPOSE_HOST
        );
    }

    void openHub() {
        startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.hubIntent(this, hindi, guest), REQ_COMPOSE_HOST);
    }

    void pickExtensionZip() {
        if (guest) { say(t("Install extensions from a regular tab","एक्सटेंशन सामान्य टैब से इंस्टॉल करें")); return; }
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/zip");
        try { startActivityForResult(pick, REQ_EXT_ZIP); }
        catch (Exception e) { say(t("No file picker available","फ़ाइल पिकर उपलब्ध नहीं")); }
    }

    void importExtensionUri(Uri uri) {
        if (uri == null) return;
        try (java.io.InputStream stream = getContentResolver().openInputStream(uri)) {
            if (stream == null) return;
            java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int total = 0;
            for (int n; (n = stream.read(buf)) != -1;) {
                total += n;
                if (total > in.devos.browser.extensions.installer.ExtensionValidator.MAX_TOTAL_BYTES) {
                    throw new java.io.IOException("Extension ZIP exceeds 5 MB limit");
                }
                raw.write(buf, 0, n);
            }
            byte[] zipBytes = raw.toByteArray();
            in.devos.browser.extensions.installer.ExtensionValidator.ValidatedPackage pkg =
                in.devos.browser.extensions.installer.ExtensionValidator.validateZipBytes(zipBytes);
            StringBuilder msg = new StringBuilder();
            msg.append("ID: ").append(pkg.manifest.id)
               .append("\nVersion: ").append(pkg.manifest.version)
               .append("\nLicense: ").append(pkg.manifest.license)
               .append("\nSHA-256: ").append(pkg.sha256.substring(0, 16)).append("…\n\nPermissions:\n");
            if (pkg.manifest.permissions.isEmpty()) msg.append("• None\n");
            for (String p : pkg.manifest.permissions) msg.append("• ").append(p).append("\n");
            new AlertDialog.Builder(this, theme.dialogTheme())
                .setTitle(t("Install ","इंस्टॉल करें: ") + pkg.manifest.name + "?")
                .setMessage(msg.toString().trim())
                .setNegativeButton(t("Cancel","रद्द करें"), null)
                .setPositiveButton(t("Install & Approve","अनुमति दें व इंस्टॉल"), (d, i) -> {
                    try {
                        in.devos.browser.extensions.installer.ExtensionInstaller.InstallResult res =
                            ExtensionManager.get(this).installFromZip(new java.io.ByteArrayInputStream(zipBytes), true);
                        say(t("Installed ","इंस्टॉल हुआ: ") + res.manifest.name + " v" + res.manifest.version);
                        if (current != null) current.reload();
                    } catch (Exception ex) {
                        new AlertDialog.Builder(this, theme.dialogTheme())
                            .setTitle(t("Extension Rejected","एक्सटेंशन अस्वीकार"))
                            .setMessage(ex.getMessage() == null ? "Invalid package" : ex.getMessage())
                            .setPositiveButton(t("OK","ठीक है"), null)
                            .show();
                    }
                }).show();
        } catch (Exception e) {
            new AlertDialog.Builder(this, theme.dialogTheme())
                .setTitle(t("Extension Rejected","एक्सटेंशन अस्वीकार"))
                .setMessage(e.getMessage() == null ? "Invalid package" : e.getMessage())
                .setPositiveButton(t("OK","ठीक है"), null)
                .show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_EXT_ZIP && resultCode == RESULT_OK && data != null) {
            importExtensionUri(data.getData());
            return;
        }
        if (requestCode == REQ_FILE_UPLOAD && fileUploadCallback != null) {
            Uri[] result = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            fileUploadCallback.onReceiveValue(result);
            fileUploadCallback = null;
            return;
        }
        if (requestCode == REQ_SUBTITLE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null && player != null) {
                player.attachExternalSubtitle(data.getData());
            }
            return;
        }
        if (requestCode == REQ_COMPOSE_HOST) {
            dataSaver = prefs.getBoolean("data_saver", false);
            boolean prevNoHistory = noHistoryTracking;
            noHistoryTracking = guest ? true : in.devos.browser.storage.ZeroHistoryPolicy.isZeroHistory(this);
            if (!guest && !prevNoHistory && noHistoryTracking) wipeAllHistoryData();
            boolean nextBottom = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE).getBoolean("bottom_omnibar", false);
            boolean nextSimple = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE).getBoolean("simple_mode", false);
            boolean simpleChanged = nextSimple != simpleMode;
            simpleMode = nextSimple;
            for (WebView w : tabs) w.getSettings().setBlockNetworkImage(dataSaver);
            if (simpleChanged && current == null) home();
            if (resultCode == RESULT_OK && data != null) {
                if (data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_CLEAR_DATA, false)) {
                    recentlyClosed.clear();
                    CookieManager.getInstance().removeAllCookies(null);
                    CookieManager.getInstance().flush();
                    android.webkit.WebStorage.getInstance().deleteAllData();
                    for (WebView w : tabs) { w.clearHistory(); w.clearCache(true); }
                    allowedSiteCache.clear();
                    jsOverrideCache.clear();
                    sessionSiteLevels.clear();
                }
                if (data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_RESET_STATS, false)) {
                    blocked.set(0);
                    popupsBlocked.set(0);
                }
                if (data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_PRIVACY_APPLY, false)) {
                    shield = data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.EXTRA_SHIELD, shield);
                    popupBlock = data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.EXTRA_POPUP_BLOCK, popupBlock);
                    strict = data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.EXTRA_STRICT, strict);
                    boolean allowSite = data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.EXTRA_ALLOW_SITE, false);
                    if (!guest && noHistoryTracking) wipeAllHistoryData();
                    prefs.edit().putBoolean("shield", shield).putBoolean("popup_block", popupBlock).putBoolean("strict", strict).apply();
                    String cleanPending = FilterSubscriptionManager.normalizeHost(pendingShieldHost);
                    if (!cleanPending.isEmpty()) {
                        FilterSubscriptionManager.ProtectionLevel nextLevel = (allowSite || !shield)
                            ? FilterSubscriptionManager.ProtectionLevel.OFF
                            : (strict ? FilterSubscriptionManager.ProtectionLevel.STRICT : FilterSubscriptionManager.ProtectionLevel.BALANCED);
                        sessionSiteLevels.put(cleanPending, nextLevel);
                        Policy.subscriptions().setSiteProtection(cleanPending, nextLevel);
                        if (!guest) {
                            int nextJsOv = (nextLevel == FilterSubscriptionManager.ProtectionLevel.STRICT) ? 0
                                : (allowSite ? 1 : -1);
                            DevOsDb.get(this).setSiteSettings(cleanPending, allowSite, nextJsOv, desktopTabs.contains(current));
                            allowedSiteCache.put(cleanPending, allowSite);
                            jsOverrideCache.put(cleanPending, nextJsOv);
                        }
                    }
                    stage.removeView(videoSnifferBar);
                    for (WebView w : tabs) {
                        String h = tabHosts.getOrDefault(w, PrivacyEngine.hostOf(w.getUrl()));
                        syncSiteProtection(h);
                        w.getSettings().setJavaScriptEnabled(isJsEnabledForSite(h));
                        w.getSettings().setJavaScriptCanOpenWindowsAutomatically(!popupBlock);
                        w.reload();
                    }
                }
                String playPath = data.getStringExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_PLAY_PATH);
                if (playPath != null && !playPath.isEmpty()) {
                    String playTitle = data.getStringExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_PLAY_TITLE);
                    offline(new java.io.File(playPath), playTitle == null ? "Offline Video" : playTitle);
                }
                String openUrl = data.getStringExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_OPEN_URL);
                if (openUrl != null && !openUrl.isEmpty()) {
                    open(cleanUrl(openUrl));
                }
                String searchWebQuery = data.getStringExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_SEARCH_WEB);
                if (searchWebQuery != null && !searchWebQuery.isEmpty()) {
                    open(searchUrl(searchWebQuery));
                }
                String hubAction = data.getStringExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_HUB_ACTION);
                if ("extensions".equals(hubAction)) openExtensions();
                else if ("agent".equals(hubAction)) openAgent();
                else if ("import_ext_zip".equals(hubAction)) pickExtensionZip();
                else if ("ext:browseros.privacy-shield".equals(hubAction)) protections();
                else if ("ext:browseros.web-clipper".equals(hubAction)) saveArticleOffline();
                else if ("ext:browseros.developer-tools".equals(hubAction)) startActivity(in.devos.browser.ui.compose.ComposeHostActivity.devToolsIntent(this, hindi));
                if (data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_EXT_CHANGED, false) && current != null) {
                    current.reload();
                }
                if (data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_THEME_CHANGED, false)) {
                    recreate();
                    return;
                }
            }
            if (nextBottom != bottomOmnibar) {
                recreate();
                return;
            }
            if (current == null) home();
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    void showTabs() {
        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(SpatialEffects.glassCard(
            theme.isDark() ? 0xf50a0e17 : 0xfaf6f7fb, theme.border, dp(26), dp(1)));
        panel.setPadding(dp(14), dp(10), dp(14), dp(16));

        View grabber = new View(this);
        grabber.setBackground(round(theme.isDark() ? 0x44FFFFFF : 0x33000000, 3));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(40), dp(4));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.bottomMargin = dp(10);
        panel.addView(grabber, glp);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView hdrTitle = new TextView(this);
        hdrTitle.setText(guest ? t("Private Tabs · ", "निजी टैब · ") + tabs.size()
            : t("Open Tabs · ", "खुले टैब · ") + tabs.size());
        hdrTitle.setTextColor(theme.text);
        hdrTitle.setTextSize(18);
        hdrTitle.setTypeface(Theme.font(this, true));
        header.addView(hdrTitle, new LinearLayout.LayoutParams(0, -2, 1));

        if (!tabs.isEmpty()) {
            Button askTabsBtn = button(t("✦ Ask", "✦ AI"), () -> {
                sheet.dismiss();
                chatWithTabs();
            });
            askTabsBtn.setTextSize(12);
            askTabsBtn.setTypeface(Theme.font(this, true));
            askTabsBtn.setTextColor(theme.adaptiveColor(Theme.BRAND_CYAN));
            askTabsBtn.setBackgroundColor(Color.TRANSPARENT);
            SpatialEffects.attachSpringTap(askTabsBtn, true);
            header.addView(askTabsBtn, new LinearLayout.LayoutParams(-2, dp(36)));
        }

        boolean hasUnpinned = false;
        for (WebView w : tabs) if (!pinnedTabs.contains(w)) { hasUnpinned = true; break; }
        if (hasUnpinned && tabs.size() > 1) {
            Button clearBtn = button(t("Clear", "साफ़ करें"), () -> {
                sheet.dismiss();
                closeUnpinnedTabs();
            });
            clearBtn.setTextSize(12);
            clearBtn.setTypeface(Theme.font(this, true));
            clearBtn.setTextColor(Theme.BRAND_RED);
            clearBtn.setBackgroundColor(Color.TRANSPARENT);
            SpatialEffects.attachSpringTap(clearBtn, true);
            header.addView(clearBtn, new LinearLayout.LayoutParams(-2, dp(36)));
        }
        panel.addView(header, -1, -2);

        EditText tabSearch = new EditText(this);
        tabSearch.setSingleLine();
        tabSearch.setHint(t("Search open tabs…", "खुले टैब खोजें…"));
        tabSearch.setTextColor(theme.text);
        tabSearch.setHintTextColor(theme.textMuted);
        tabSearch.setTextSize(13);
        tabSearch.setTypeface(Theme.font(this, false));
        tabSearch.setBackground(SpatialEffects.glassCard(theme.surfaceAlt, theme.border, dp(12), dp(1)));
        tabSearch.setPadding(dp(12), 0, dp(12), 0);
        if (guest || noHistoryTracking) {
            tabSearch.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            tabSearch.setSaveEnabled(false);
        }
        LinearLayout.LayoutParams tslp = new LinearLayout.LayoutParams(-1, dp(40));
        tslp.topMargin = dp(8);
        panel.addView(tabSearch, tslp);

        if (!recentlyClosed.isEmpty()) {
            android.widget.HorizontalScrollView rcScroll = new android.widget.HorizontalScrollView(this);
            rcScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout rcRow = new LinearLayout(this);
            String last = recentlyClosed.peekFirst();
            String lastHost = PrivacyEngine.hostOf(last);
            addHomeChip(rcRow, "↺ " + (lastHost.isEmpty() ? last : lastHost), Theme.BRAND_CYAN, () -> {
                sheet.dismiss();
                if (!recentlyClosed.isEmpty()) open(recentlyClosed.removeFirst());
            });
            rcScroll.addView(rcRow);
            LinearLayout.LayoutParams rclp = new LinearLayout.LayoutParams(-1, -2);
            rclp.topMargin = dp(8);
            panel.addView(rcScroll, rclp);
        }

        ScrollView scroll = new ScrollView(this);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(0, dp(12), 0, dp(10));

        Runnable renderTabs = () -> {
            grid.removeAllViews();
            String query = tabSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
            List<WebView> filtered = new ArrayList<>();
            for (WebView w : tabs) {
                if (query.isEmpty()) {
                    filtered.add(w);
                } else {
                    String title = w.getTitle() == null ? "" : w.getTitle().toLowerCase(Locale.ROOT);
                    String url = w.getUrl() == null ? "" : w.getUrl().toLowerCase(Locale.ROOT);
                    if (title.contains(query) || url.contains(query)) filtered.add(w);
                }
            }
            if (filtered.isEmpty()) {
                LinearLayout empty = new LinearLayout(this);
                empty.setOrientation(LinearLayout.VERTICAL);
                empty.setGravity(Gravity.CENTER);
                empty.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(18), dp(1)));
                empty.setPadding(dp(20), dp(28), dp(20), dp(28));
                TextView et = new TextView(this);
                et.setText(tabs.isEmpty() ? t("No open tabs yet", "अभी कोई खुला टैब नहीं")
                    : t("No tabs match your search", "कोई टैब नहीं मिला"));
                et.setTextColor(theme.text);
                et.setTextSize(15.5f);
                et.setTypeface(Theme.font(this, true));
                et.setGravity(Gravity.CENTER);
                empty.addView(et);
                TextView es = new TextView(this);
                es.setText(tabs.isEmpty()
                    ? t("Tap + New Tab below to search or enter any website.", "कोई वेबसाइट खोलने के लिए नीचे + नया टैब दबाएँ।")
                    : t("Clear the search box to see all open tabs.", "सभी टैब देखने के लिए खोज साफ़ करें।"));
                es.setTextColor(theme.textMuted);
                es.setTextSize(12.5f);
                es.setTypeface(Theme.font(this, false));
                es.setGravity(Gravity.CENTER);
                es.setPadding(0, dp(6), 0, 0);
                empty.addView(es);
                grid.addView(empty, -1, -2);
            } else {
                int[] badgePalette = {Theme.BRAND_RED, Theme.BRAND_ORANGE, Theme.BRAND_CYAN, 0xff10b981};
                for (int i = 0; i < filtered.size(); i += 2) {
                    LinearLayout pair = new LinearLayout(this);
                    pair.setOrientation(LinearLayout.HORIZONTAL);
                    addVisualTabCard(pair, sheet, filtered.get(i), badgePalette[i % badgePalette.length]);
                    View gap = new View(this);
                    pair.addView(gap, new LinearLayout.LayoutParams(dp(10), 1));
                    if (i + 1 < filtered.size()) {
                        addVisualTabCard(pair, sheet, filtered.get(i + 1), badgePalette[(i + 1) % badgePalette.length]);
                    } else {
                        pair.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
                    }
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
                    plp.bottomMargin = dp(10);
                    grid.addView(pair, plp);
                    if (query.isEmpty()) SpatialEffects.staggerEntrance(pair, i / 2);
                }
            }
        };
        renderTabs.run();
        tabSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderTabs.run(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        scroll.addView(grid);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        TextView newTabBtn = DesignTokens.primaryButton(this, theme, t("+ New Tab", "+ नया टैब"));
        newTabBtn.setOnClickListener(v -> { sheet.dismiss(); home(); });
        footer.addView(newTabBtn, new LinearLayout.LayoutParams(0, dp(48), 1));
        if (current != null && current.getUrl() != null && current.getUrl().startsWith("https://")) {
            View gap = new View(this);
            footer.addView(gap, new LinearLayout.LayoutParams(dp(8), 1));
            TextView dupBtn = DesignTokens.secondaryButton(this, theme, t("Duplicate", "डुप्लिकेट"));
            dupBtn.setOnClickListener(v -> { sheet.dismiss(); duplicateCurrentTab(); });
            footer.addView(dupBtn, new LinearLayout.LayoutParams(-2, dp(48)));
        }
        panel.addView(footer, -1, -2);

        sheet.setContentView(panel);
        Window window = sheet.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setWindowAnimations(R.style.AppleSheetAnimation);
        window.setDimAmount(0.55f);
        window.setLayout(-1, Math.round(getResources().getDisplayMetrics().heightPixels * 0.72f));
        sheet.show();
    }

    void addVisualTabCard(LinearLayout pair, Dialog sheet, WebView w, int badgeColor) {
        boolean active = (w == current);
        boolean pinned = pinnedTabs.contains(w);
        String url = w.getUrl() == null ? "" : w.getUrl();
        String host = PrivacyEngine.hostOf(url);
        String title = (w.getTitle() == null || w.getTitle().trim().isEmpty())
            ? (host.isEmpty() ? t("New Tab", "नया टैब") : host)
            : w.getTitle().trim();
        String monogram = host.isEmpty() ? "B" : host.substring(0, 1).toUpperCase(Locale.ROOT);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(11), dp(10), dp(11));
        card.setBackground(SpatialEffects.glassCard(
            active ? (theme.isDark() ? 0xf2241a18 : 0xfffff1ec) : theme.surface,
            active ? Theme.BRAND_ORANGE : theme.border,
            dp(18),
            dp(active ? 2 : 1)
        ));
        if (active) card.setElevation(dp(8));
        card.setMinimumHeight(dp(122));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView avatar = new TextView(this);
        avatar.setText(monogram);
        avatar.setTextSize(13);
        avatar.setTypeface(Theme.font(this, true));
        avatar.setTextColor(theme.adaptiveColor(badgeColor));
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(round((badgeColor & 0x00ffffff) | 0x26000000, 10));
        top.addView(avatar, dp(28), dp(28));

        View flex = new View(this);
        top.addView(flex, new LinearLayout.LayoutParams(0, 1, 1));

        TextView pinBtn = new TextView(this);
        pinBtn.setText(pinned ? "PINNED" : "pin");
        pinBtn.setTextSize(9.5f);
        pinBtn.setTypeface(Theme.font(this, true));
        pinBtn.setTextColor(pinned ? theme.adaptiveColor(Theme.BRAND_ORANGE) : theme.textMuted);
        pinBtn.setPadding(dp(6), dp(3), dp(6), dp(3));
        pinBtn.setBackground(round((pinned ? Theme.BRAND_ORANGE : theme.textMuted) & 0x00ffffff | (pinned ? 0x2c000000 : 0x16000000), 8));
        pinBtn.setOnClickListener(v -> {
            if (!pinnedTabs.add(w)) pinnedTabs.remove(w);
            sheet.dismiss();
            showTabs();
        });
        top.addView(pinBtn);

        TextView closeBtn = new TextView(this);
        closeBtn.setText("✕");
        closeBtn.setTextSize(13);
        closeBtn.setTextColor(theme.textMuted);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setPadding(dp(8), dp(2), dp(4), dp(2));
        closeBtn.setOnClickListener(v -> {
            if (!noHistoryTracking && url.startsWith("https://")) {
                recentlyClosed.addFirst(url);
                while (recentlyClosed.size() > 10) recentlyClosed.removeLast();
            }
            desktopTabs.remove(w);
            pinnedTabs.remove(w);
            tabHosts.remove(w);
            tabRedirects.remove(w);
            tabs.remove(w);
            if (current == w) current = null;
            w.destroy();
            updateTabsBadge();
            sheet.dismiss();
            if (current == null) {
                if (!tabs.isEmpty()) select(tabs.get(0));
                else home();
            }
            if (!tabs.isEmpty()) showTabs();
        });
        top.addView(closeBtn);
        card.addView(top, -1, -2);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(theme.text);
        tvTitle.setTextSize(13.5f);
        tvTitle.setTypeface(Theme.font(this, true));
        tvTitle.setMaxLines(2);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvTitle.setPadding(0, dp(10), 0, dp(4));
        card.addView(tvTitle);

        TextView tvHost = new TextView(this);
        tvHost.setText(host.isEmpty() ? url : host);
        tvHost.setTextColor(active ? theme.adaptiveColor(Theme.BRAND_ORANGE) : theme.textMuted);
        tvHost.setTextSize(11);
        tvHost.setTypeface(Theme.font(this, false));
        tvHost.setMaxLines(1);
        tvHost.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(tvHost);

        SpatialEffects.attachSpringTap(card, true);
        card.setOnClickListener(v -> {
            sheet.dismiss();
            select(w);
        });
        pair.addView(card, new LinearLayout.LayoutParams(0, -2, 1));
    }

    void duplicateCurrentTab() {
        if (current == null || current.getUrl() == null || !current.getUrl().startsWith("https://")) return;
        String url = current.getUrl();
        home();
        open(url);
        say(t("Tab duplicated","टैब डुप्लिकेट किया गया"));
    }

    void togglePinCurrentTab() {
        if (current == null) return;
        if (!pinnedTabs.add(current)) {
            pinnedTabs.remove(current);
            say(t("Tab unpinned","टैब अनपिन किया गया"));
        } else {
            say(t("Tab pinned","टैब पिन किया गया"));
        }
    }

    void closeUnpinnedTabs() {
        List<WebView> toClose = new ArrayList<>();
        for (WebView w : tabs) if (!pinnedTabs.contains(w)) toClose.add(w);
        if (toClose.isEmpty()) return;
        for (WebView w : toClose) {
            if (!noHistoryTracking && w.getUrl() != null && w.getUrl().startsWith("https://")) {
                recentlyClosed.addFirst(w.getUrl());
                while (recentlyClosed.size() > 10) recentlyClosed.removeLast();
            }
            desktopTabs.remove(w);
            tabHosts.remove(w);
            tabRedirects.remove(w);
            tabs.remove(w);
            if (w == current) current = null;
            w.destroy();
        }
        tabsButton.setText(""+tabs.size());
        updateTabsBadge();
        if (current == null) {
            if (!tabs.isEmpty()) select(tabs.get(0));
            else home();
        }
        say(t("Closed " + toClose.size() + " tab(s)", toClose.size() + " टैब बंद किए गए"));
    }

    void showLinkContextMenu(String rawUrl) {
        String clean = PrivacyEngine.stripTrackingParams(rawUrl);
        List<String> opts = Arrays.asList(
            t("Open in new tab","नए टैब में खोलें"),
            t("Copy clean link","साफ़ लिंक कॉपी करें"),
            t("Share clean link","साफ़ लिंक शेयर करें"),
            t("Save bookmark","बुकमार्क सहेजें")
        );
        choose(opts, (d, i) -> {
            if (i == 0) { home(); open(rawUrl); }
            else if (i == 1) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("url", clean));
                say(t("Copied clean link","साफ़ लिंक कॉपी किया गया"));
            } else if (i == 2) {
                Intent sh = new Intent(Intent.ACTION_SEND);
                sh.setType("text/plain");
                sh.putExtra(Intent.EXTRA_TEXT, clean);
                startActivity(Intent.createChooser(sh, t("Share link","लिंक शेयर करें")));
            } else if (i == 3 && !guest) {
                Set<String> set = saved();
                set.add(clean);
                prefs.edit().putStringSet("saved", set).apply();
                say(t("Bookmark saved","बुकमार्क सहेजा गया"));
            }
        });
    }

    void showImageContextMenu(String rawUrl) {
        List<String> opts = Arrays.asList(
            t("Open image in new tab","इमेज नए टैब में खोलें"),
            t("Download image","इमेज डाउनलोड करें"),
            t("Copy image URL","इमेज URL कॉपी करें")
        );
        choose(opts, (d, i) -> {
            if (i == 0) { home(); open(rawUrl); }
            else if (i == 1 && !guest) confirm(rawUrl, "image/*");
            else if (i == 2) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("image_url", rawUrl));
                say(t("Copied image URL","इमेज URL कॉपी किया गया"));
            }
        });
    }

    void openReaderMode() {
        if (current == null) { say(t("Open a webpage first","पहले कोई वेबसाइट खोलें")); return; }
        final String artUrl = current.getUrl() == null ? "" : current.getUrl();
        final String fallbackTitle = current.getTitle() == null ? "" : current.getTitle();
        String js = "(function(){try{" +
            "var root=document.querySelector('article')||document.querySelector('main')||document.body;" +
            "var parts=[];" +
            "var nodes=root.querySelectorAll('h1,h2,h3,p,li,blockquote');" +
            "var total=0;" +
            "for(var i=0;i<nodes.length;i++){" +
            "  var txt=(nodes[i].innerText||'').trim();" +
            "  if(txt.length>25){parts.push(txt);total+=txt.length;if(total>18000)break;}" +
            "}" +
            "var body=parts.join('\\n\\n');" +
            "if(body.length<40&&document.body)body=(document.body.innerText||'').slice(0,18000);" +
            "return JSON.stringify({title:document.title||'',body:body});" +
            "}catch(e){return '';}})()";
        current.evaluateJavascript(js, val -> {
            String artTitle = fallbackTitle;
            String text = "";
            try {
                Object parsed = new org.json.JSONTokener(val).nextValue();
                if (parsed instanceof String && !((String) parsed).isEmpty()) {
                    org.json.JSONObject obj = new org.json.JSONObject((String) parsed);
                    String jt = obj.optString("title", "").trim();
                    if (!jt.isEmpty()) artTitle = jt;
                    text = obj.optString("body", "").trim();
                }
            } catch (Exception ignored) {}
            if (text == null || text.trim().length() < 40) {
                say(t("Not enough article text for Reader Mode","रीडर मोड के लिए पर्याप्त लेख नहीं मिला"));
                return;
            }
            final String cleanTitle = artTitle.isEmpty() ? t("Reader Mode", "रीडर मोड") : artTitle;
            final String cleanText = text.trim();
            int wordCount = cleanText.isEmpty() ? 0 : cleanText.split("\\s+").length;
            int readMins = Math.max(1, Math.round(wordCount / 200f));

            Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
            LinearLayout readerRoot = new LinearLayout(this);
            readerRoot.setOrientation(LinearLayout.VERTICAL);

            LinearLayout hdr = new LinearLayout(this);
            hdr.setGravity(Gravity.CENTER_VERTICAL);
            hdr.setPadding(dp(16), dp(14), dp(16), dp(10));
            LinearLayout titleCol = new LinearLayout(this);
            titleCol.setOrientation(LinearLayout.VERTICAL);
            TextView titleTv = new TextView(this);
            titleTv.setText(cleanTitle);
            titleTv.setTextSize(16.5f);
            titleTv.setTypeface(Theme.font(this, true));
            titleTv.setMaxLines(2);
            titleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titleCol.addView(titleTv);
            TextView metaTv = new TextView(this);
            metaTv.setText("~" + readMins + " min read · " + wordCount + " words");
            metaTv.setTextSize(11.5f);
            metaTv.setTypeface(Theme.font(this, true));
            metaTv.setPadding(0, dp(2), 0, 0);
            titleCol.addView(metaTv);
            hdr.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));

            TextView close = DesignTokens.primaryButton(this, theme, "✕");
            close.setMinHeight(dp(38));
            close.setPadding(dp(14), 0, dp(14), 0);
            close.setOnClickListener(v -> dlg.dismiss());
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, dp(38));
            clp.leftMargin = dp(10);
            hdr.addView(close, clp);
            readerRoot.addView(hdr, -1, -2);

            android.content.SharedPreferences bPrefs = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE);
            boolean extraSpacing = bPrefs.getBoolean("extra_spacing", false);
            boolean highContrast = bPrefs.getBoolean("high_contrast", false);
            final float[] fontSize = {16.5f * (textZoom / 100f)};
            fontSize[0] = Math.max(13f, Math.min(26f, fontSize[0]));
            TextView body = new TextView(this);
            body.setText(cleanText);
            body.setTextSize(fontSize[0]);
            body.setTypeface(Theme.font(this, false));
            body.setLineSpacing(dp(extraSpacing ? 9 : 5), extraSpacing ? 1.62f : 1.38f);
            if (extraSpacing) body.setLetterSpacing(0.03f);
            body.setTextIsSelectable(true);
            body.setPadding(dp(20), dp(8), dp(20), dp(24));

            ScrollView sv = new ScrollView(this);
            sv.addView(body);
            readerRoot.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

            // Reader Read Aloud with live sentence highlighting
            final ReadAloudController[] readerTts = {null};
            final TextView listenBtn = DesignTokens.secondaryButton(this, theme, t("Listen", "सुनें"));
            listenBtn.setMinHeight(dp(38));
            listenBtn.setPadding(dp(10), 0, dp(10), 0);
            final Runnable[] clearHighlight = {() -> body.setText(cleanText)};
            listenBtn.setOnClickListener(v -> {
                if (readerTts[0] == null) {
                    readerTts[0] = new ReadAloudController(this, new ReadAloudController.Listener() {
                        @Override public void onReady(boolean available, String message) {
                            if (available) {
                                readerTts[0].playText(cleanText);
                            } else {
                                say(message);
                            }
                        }
                        @Override public void onSentenceChanged(int index, int total, String sentence) {
                            if (index < 0 || sentence.isEmpty()) {
                                clearHighlight[0].run();
                                return;
                            }
                            int start = cleanText.indexOf(sentence);
                            if (start >= 0) {
                                android.text.SpannableString span = new android.text.SpannableString(cleanText);
                                span.setSpan(new android.text.style.BackgroundColorSpan(0x55FF914D),
                                    start, Math.min(cleanText.length(), start + sentence.length()),
                                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                                body.setText(span);
                            }
                        }
                        @Override public void onStateChanged(boolean playing, boolean paused) {
                            listenBtn.setText(playing ? t("Pause", "रोकें") : (paused ? t("Resume", "जारी") : t("Listen", "सुनें")));
                        }
                        @Override public void onError(String message) { say(message); }
                    });
                } else if (readerTts[0].isPlaying()) {
                    readerTts[0].pause();
                } else if (readerTts[0].isPaused()) {
                    readerTts[0].resume();
                } else {
                    readerTts[0].playText(cleanText);
                }
            });
            dlg.setOnDismissListener(d -> {
                if (readerTts[0] != null) { readerTts[0].shutdown(); readerTts[0] = null; }
            });

            // Bottom Apple Liquid Glass Control Bar
            LinearLayout controlBar = new LinearLayout(this);
            controlBar.setOrientation(LinearLayout.VERTICAL);
            controlBar.setPadding(dp(14), dp(10), dp(14), dp(14));

            LinearLayout themeRow = new LinearLayout(this);
            themeRow.setGravity(Gravity.CENTER_VERTICAL);
            String[] themeLabels = {
                t("Paper", "पेपर"),
                t("Sepia", "सेपिया"),
                t("Dark", "डार्क"),
                t("Obsidian", "ओब्सीडियन")
            };
            int[] bgColors = {0xfffaf8f5, 0xfff4ecd8, 0xff111622, 0xff000000};
            int[] barColors = {0xeeefece6, 0xeee8dec4, 0xee1a2130, 0xee141414};
            int[] textColors = {0xff1f2937, 0xff433422, 0xffe5e7eb, 0xfff3f4f6};
            int[] mutedColors = {0xff6b7280, 0xff7a654d, 0xff9ca3af, 0xff9ca3af};
            int[] borderColors = {0x1c000000, 0x26433422, 0x2effffff, 0x33ffffff};
            final int[] activeTheme = {theme.mode == Theme.MODE_AMOLED ? 3 : (theme.isDark() ? 2 : 0)};
            TextView[] themeBtns = new TextView[4];

            Runnable applyReaderTheme = () -> {
                int idx = activeTheme[0];
                readerRoot.setBackgroundColor(highContrast && idx >= 2 ? 0xff000000 : (highContrast ? 0xffffffff : bgColors[idx]));
                int ink = highContrast && idx >= 2 ? 0xffffffff : (highContrast ? 0xff000000 : textColors[idx]);
                titleTv.setTextColor(ink);
                metaTv.setTextColor(highContrast ? ink : mutedColors[idx]);
                body.setTextColor(ink);
                controlBar.setBackground(SpatialEffects.glassCard(barColors[idx], highContrast ? ink : borderColors[idx], dp(22), dp(highContrast ? 2 : 1)));
                for (int i = 0; i < 4; i++) {
                    boolean sel = (i == idx);
                    themeBtns[i].setTextColor(sel ? Color.WHITE : ink);
                    themeBtns[i].setBackground(sel
                        ? theme.brandGradient(dp(12))
                        : round((mutedColors[idx] & 0x00ffffff) | 0x1c000000, 12));
                }
            };

            for (int i = 0; i < 4; i++) {
                final int idx = i;
                TextView tb = new TextView(this);
                tb.setText(themeLabels[i]);
                tb.setGravity(Gravity.CENTER);
                tb.setTextSize(12);
                tb.setTypeface(Theme.font(this, true));
                tb.setPadding(dp(8), dp(6), dp(8), dp(6));
                tb.setOnClickListener(v -> { activeTheme[0] = idx; applyReaderTheme.run(); });
                themeBtns[i] = tb;
                LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(0, dp(34), 1);
                if (i > 0) tblp.leftMargin = dp(6);
                themeRow.addView(tb, tblp);
            }
            controlBar.addView(themeRow, -1, -2);

            LinearLayout actionRow = new LinearLayout(this);
            actionRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(-1, -2);
            arlp.topMargin = dp(10);

            TextView sizeLbl = new TextView(this);
            sizeLbl.setText(Math.round(fontSize[0]) + "sp");
            sizeLbl.setTextColor(theme.textMuted);
            sizeLbl.setTextSize(11.5f);
            sizeLbl.setTypeface(Theme.font(this, true));
            sizeLbl.setGravity(Gravity.CENTER);

            TextView minus = DesignTokens.secondaryButton(this, theme, "A-");
            minus.setMinHeight(dp(38));
            minus.setPadding(dp(12), 0, dp(12), 0);
            minus.setOnClickListener(v -> {
                fontSize[0] = Math.max(13f, fontSize[0] - 1.5f);
                body.setTextSize(fontSize[0]);
                sizeLbl.setText(Math.round(fontSize[0]) + "sp");
            });
            actionRow.addView(minus, new LinearLayout.LayoutParams(-2, dp(38)));
            actionRow.addView(sizeLbl, new LinearLayout.LayoutParams(dp(42), -2));

            TextView plus = DesignTokens.secondaryButton(this, theme, "A+");
            plus.setMinHeight(dp(38));
            plus.setPadding(dp(12), 0, dp(12), 0);
            plus.setOnClickListener(v -> {
                fontSize[0] = Math.min(26f, fontSize[0] + 1.5f);
                body.setTextSize(fontSize[0]);
                sizeLbl.setText(Math.round(fontSize[0]) + "sp");
            });
            actionRow.addView(plus, new LinearLayout.LayoutParams(-2, dp(38)));

            View flex = new View(this);
            actionRow.addView(flex, new LinearLayout.LayoutParams(0, 1, 1));

            LinearLayout.LayoutParams lblp = new LinearLayout.LayoutParams(-2, dp(38));
            lblp.rightMargin = dp(6);
            actionRow.addView(listenBtn, lblp);

            TextView aiSumBtn = DesignTokens.primaryButton(this, theme, t("✦ AI", "✦ AI"));
            aiSumBtn.setMinHeight(dp(38));
            aiSumBtn.setPadding(dp(12), 0, dp(12), 0);
            aiSumBtn.setOnClickListener(v -> {
                String excerpt = cleanText.length() > 8000 ? cleanText.substring(0, 8000) : cleanText;
                openPageAiSheet(cleanTitle, artUrl, excerpt);
            });
            actionRow.addView(aiSumBtn, new LinearLayout.LayoutParams(-2, dp(38)));

            if (!guest && !noHistoryTracking) {
                TextView saveBtn = DesignTokens.secondaryButton(this, theme, t("Save", "सहेजें"));
                saveBtn.setMinHeight(dp(38));
                saveBtn.setPadding(dp(12), 0, dp(12), 0);
                saveBtn.setOnClickListener(v -> {
                    if (!saveBtn.isEnabled()) return;
                    DevOsDb.get(this).addKnowledge("article", cleanTitle, artUrl, cleanText, "reader");
                    saveBtn.setText(t("Saved ✓", "सहेजा ✓"));
                    saveBtn.setEnabled(false);
                    say(t("Saved to Knowledge Library", "नॉलेज लाइब्रेरी में सहेजा गया"));
                });
                LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-2, dp(38));
                sblp.leftMargin = dp(6);
                actionRow.addView(saveBtn, sblp);
            }
            controlBar.addView(actionRow, arlp);

            LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(-1, -2);
            cblp.setMargins(dp(12), dp(4), dp(12), dp(12));
            readerRoot.addView(controlBar, cblp);

            applyReaderTheme.run();
            dlg.setContentView(readerRoot);
            dlg.show();
        });
    }

    Set<String> saved() { return new TreeSet<>(prefs.getStringSet("saved",Collections.emptySet())); }

    void renderSimpleFamilyHome(LinearLayout panel) {
        TextView subtitle = new TextView(this);
        subtitle.setText(t("Family Safe Mode · Protected & Simple", "परिवार सुरक्षा मोड · सुरक्षित और सरल"));
        subtitle.setTextSize(13f);
        subtitle.setTypeface(Theme.font(this, true));
        subtitle.setTextColor(theme.adaptiveColor(0xff10b981));
        subtitle.setPadding(dp(4), dp(4), dp(4), dp(12));
        panel.addView(subtitle, -1, -2);

        EditText box = new EditText(this);
        box.setSingleLine();
        box.setHint(t("Search or paste a link to check…", "खोजें या जाँचने के लिए लिंक पेस्ट करें…"));
        box.setTextSize(15.5f);
        box.setTypeface(Theme.font(this, false));
        box.setTextColor(theme.text);
        box.setHintTextColor(theme.textMuted);
        box.setInputType(17);
        box.setImeOptions(3);
        box.setCompoundDrawables(icon("shield", 0xff10b981), null, null, null);
        box.setCompoundDrawablePadding(dp(12));
        box.setPadding(dp(16), 0, dp(14), 0);
        box.setBackground(SpatialEffects.glassCard(theme.surface, 0x5510b981, dp(28), dp(2)));
        box.setOnEditorActionListener((v, actId, ev) -> {
            if (ev != null && ev.getAction() != KeyEvent.ACTION_DOWN) return true;
            String q = v.getText().toString().trim();
            if (q.isEmpty()) return true;
            getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(v.getWindowToken(), 0);
            if (!LinkSafetyChecker.extractFirstUrl(q).isEmpty() || q.contains(".")) {
                showLinkCheckResultDialog(q);
            } else {
                open(searchUrl(q));
            }
            return true;
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(56));
        blp.bottomMargin = dp(18);
        panel.addView(box, blp);

        // 4 large unmistakable calm family cards
        addSimpleCard(panel, "shield", 0xff10b981,
            t("Check a Link", "लिंक जाँचें"),
            t("Paste a WhatsApp or SMS message to check if it is safe before opening.", "WhatsApp या SMS का लिंक खोलने से पहले जाँचें कि वह सुरक्षित है या नहीं।"),
            this::checkLinkDialog);
        addSimpleCard(panel, "book", Theme.BRAND_ORANGE,
            t("My Drive", "मेरी ड्राइव"),
            t("Your private offline folder for bills, documents, IDs, and saved videos.", "बिल, दस्तावेज़ और सहेजे गए वीडियो के लिए आपका निजी फ़ोल्डर।"),
            this::files);
        addSimpleCard(panel, "assistant", Theme.BRAND_CYAN,
            t("Safety Helper", "सुरक्षा सहायक"),
            t("Ask in English or Hindi: 'Is this message a scam?' or explain a webpage.", "अंग्रेज़ी या हिन्दी में पूछें कि कोई संदेश या पेज सुरक्षित है या नहीं।"),
            () -> startActivity(in.devos.browser.ui.compose.ComposeHostActivity.chatIntent(
                this, hindi, guest, "", "")));
        addSimpleCard(panel, "menu", 0xff708090,
            t("Settings & Full Mode", "सेटिंग्स व पूरा मोड"),
            t("Adjust text size, language, theme, or turn off Family Mode anytime.", "फ़ॉन्ट, भाषा, थीम बदलें या सामान्य मोड पर वापस जाएँ।"),
            this::openSettings);

        if (!guest) {
            Set<String> quickBookmarks = saved();
            if (!quickBookmarks.isEmpty()) {
                TextView tHdr = new TextView(this);
                tHdr.setText(t("TRUSTED SITES", "भरोसेमंद साइटें"));
                tHdr.setTextSize(11.5f);
                tHdr.setTypeface(Theme.font(this, true));
                tHdr.setTextColor(theme.textMuted);
                tHdr.setPadding(dp(4), dp(12), dp(4), dp(8));
                panel.addView(tHdr, -1, -2);
                android.widget.HorizontalScrollView qdScroll = new android.widget.HorizontalScrollView(this);
                qdScroll.setHorizontalScrollBarEnabled(false);
                LinearLayout qdRow = new LinearLayout(this);
                for (String bUrl : quickBookmarks) {
                    String bHost = PrivacyEngine.hostOf(bUrl);
                    String label = bHost.isEmpty() ? bUrl : bHost.replaceFirst("^www\\.", "");
                    addHomeChip(qdRow, "★ " + label, 0xff10b981, () -> open(cleanUrl(bUrl)));
                }
                qdScroll.addView(qdRow);
                panel.addView(qdScroll, -1, -2);
            }
        }

        bar.setVisibility(View.GONE);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(panel);
        stage.addView(scroll);
    }

    void addSimpleCard(LinearLayout parent, String iconName, int accentColor,
                       String titleText, String descText, Runnable onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(DesignTokens.interactiveCard(
            this, theme.surface, (accentColor & 0x00ffffff) | 0x44000000,
            (accentColor & 0x00ffffff) | 0x22000000, dp(20)));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(icon(iconName, theme.adaptiveColor(accentColor)));
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(round((accentColor & 0x00ffffff) | 0x1e000000, 14));
        badge.addView(iv, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
        card.addView(badge, new LinearLayout.LayoutParams(dp(50), dp(50)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, 0, 0);
        TextView tvTitle = new TextView(this);
        tvTitle.setText(titleText);
        tvTitle.setTextSize(17f);
        tvTitle.setTypeface(Theme.font(this, true));
        tvTitle.setTextColor(theme.text);
        col.addView(tvTitle);
        TextView tvDesc = new TextView(this);
        tvDesc.setText(descText);
        tvDesc.setTextSize(12.5f);
        tvDesc.setTypeface(Theme.font(this, false));
        tvDesc.setTextColor(theme.textMuted);
        tvDesc.setPadding(0, dp(3), 0, 0);
        col.addView(tvDesc);
        card.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        card.setOnClickListener(v -> onClick.run());
        SpatialEffects.attachSpringTap(card, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        parent.addView(card, lp);
    }

    void checkLinkDialog() {
        EditText input = new EditText(this);
        input.setHint(t("Paste link or WhatsApp/SMS message…", "लिंक या WhatsApp/SMS संदेश पेस्ट करें…"));
        input.setTextColor(theme.text);
        input.setHintTextColor(theme.textMuted);
        input.setTypeface(Theme.font(this, false));
        input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(theme.accent));
        int p = dp(18);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(p, dp(8), p, dp(4));
        wrap.addView(input, new FrameLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this, theme.dialogTheme())
            .setTitle(t("Check a Link (Offline)", "लिंक जाँचें (ऑफ़लाइन)"))
            .setMessage(t("Checked 100% locally on your phone. Nothing is opened or uploaded.", "पूरी तरह फ़ोन पर जाँच होती है। लिंक खोला नहीं जाता।"))
            .setView(wrap)
            .setNegativeButton(t("Cancel", "रद्द करें"), null)
            .setPositiveButton(t("Check Now", "जाँचें"), (d, i) -> {
                String text = input.getText().toString().trim();
                if (!text.isEmpty()) showLinkCheckResultDialog(text);
            }).show();
    }

    void showLinkCheckResultDialog(String rawInput) {
        String extracted = LinkSafetyChecker.extractFirstUrl(rawInput);
        String checkTarget = extracted.isEmpty()
            ? (rawInput.startsWith("http") ? rawInput : "https://" + rawInput.trim())
            : extracted;
        boolean blockedMatch = Policy.blocked(checkTarget);
        LinkSafetyChecker.Report report = extracted.isEmpty()
            ? LinkSafetyChecker.check(checkTarget, blockedMatch)
            : LinkSafetyChecker.checkMessage(rawInput, blockedMatch);
        final String openUrl = Policy.secure(report.url);
        showLinkGateDialog(report, openUrl == null ? null : () -> {
            if (!report.host.isEmpty()) sessionAllowedRiskyHosts.add(report.host);
            open(openUrl, true);
        });
    }

    void showLinkGateDialog(LinkSafetyChecker.Report report, Runnable onOpenAnyway) {
        String dot = report.level == LinkSafetyChecker.Level.RED ? "🔴 "
            : (report.level == LinkSafetyChecker.Level.AMBER ? "🟡 " : "🟢 ");
        StringBuilder body = new StringBuilder();
        if (!report.host.isEmpty()) {
            body.append(t("Website: ", "वेबसाइट: ")).append(report.host).append("\n\n");
        }
        body.append(report.advice(hindi)).append("\n");
        List<String> reasons = report.reasons(hindi);
        if (!reasons.isEmpty()) {
            body.append("\n").append(t("What we noticed:", "हमने क्या देखा:")).append("\n");
            for (String r : reasons) body.append("• ").append(r).append("\n");
        }
        AlertDialog.Builder dlg = new AlertDialog.Builder(this, theme.dialogTheme())
            .setTitle(dot + report.headline(hindi))
            .setMessage(body.toString().trim())
            .setPositiveButton(t("Go Back Safely", "सुरक्षित वापस जाएँ"), null);
        if (onOpenAnyway != null) {
            String secondLabel = report.level == LinkSafetyChecker.Level.GREEN
                ? t("Open Website", "वेबसाइट खोलें")
                : t("Open anyway (risky)", "फिर भी खोलें");
            dlg.setNegativeButton(secondLabel, (d, i) -> onOpenAnyway.run());
        }
        dlg.show();
    }

    void exportBookmarksHtml() {
        Set<String> list = saved();
        if (list.isEmpty()) {
            say(t("No bookmarks to export", "निर्यात के लिए कोई बुकमार्क नहीं है"));
            return;
        }
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
            .append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
            .append("<TITLE>browserOS Bookmarks</TITLE>\n<H1>browserOS Bookmarks</H1>\n<DL><p>\n");
        for (String rawUrl : list) {
            if (!PrivacyEngine.isPublicHttpsUrl(rawUrl)) continue;
            String host = PrivacyEngine.hostOf(rawUrl);
            String escUrl = rawUrl.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
            String escTitle = (host.isEmpty() ? rawUrl : host).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            html.append("    <DT><A HREF=\"").append(escUrl).append("\">").append(escTitle).append("</A>\n");
        }
        html.append("</DL><p>\n");
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/html");
            send.putExtra(Intent.EXTRA_SUBJECT, "browserOS-bookmarks.html");
            send.putExtra(Intent.EXTRA_TEXT, html.toString());
            startActivity(Intent.createChooser(send, t("Export Bookmarks (HTML)", "बुकमार्क निर्यात करें (HTML)")));
        } catch (Exception e) {
            say(t("Could not open share menu", "शेयर मेन्यू नहीं खुल सका"));
        }
    }

    void bookmarks() {
        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(SpatialEffects.glassCard(
            theme.isDark() ? 0xf50a0e17 : 0xfaf6f7fb, theme.border, dp(26), dp(1)));
        panel.setPadding(dp(14), dp(10), dp(14), dp(16));

        View grabber = new View(this);
        grabber.setBackground(round(theme.isDark() ? 0x44FFFFFF : 0x33000000, 3));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(40), dp(4));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.bottomMargin = dp(10);
        panel.addView(grabber, glp);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView hdrTitle = new TextView(this);
        hdrTitle.setTextColor(theme.text);
        hdrTitle.setTextSize(18);
        hdrTitle.setTypeface(Theme.font(this, true));
        header.addView(hdrTitle, new LinearLayout.LayoutParams(0, -2, 1));
        if (!guest) {
            TextView exportBtn = DesignTokens.secondaryButton(this, theme, t("Export", "निर्यात"));
            exportBtn.setMinHeight(dp(36));
            exportBtn.setPadding(dp(12), 0, dp(12), 0);
            exportBtn.setOnClickListener(v -> exportBookmarksHtml());
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-2, dp(36));
            elp.rightMargin = dp(8);
            header.addView(exportBtn, elp);
        }
        TextView closeHdr = DesignTokens.secondaryButton(this, theme, "✕");
        closeHdr.setMinHeight(dp(36));
        closeHdr.setPadding(dp(12), 0, dp(12), 0);
        closeHdr.setOnClickListener(v -> sheet.dismiss());
        header.addView(closeHdr, new LinearLayout.LayoutParams(-2, dp(36)));
        panel.addView(header, -1, -2);

        EditText bmSearch = new EditText(this);
        bmSearch.setSingleLine();
        bmSearch.setHint(t("Search bookmarks…", "बुकमार्क खोजें…"));
        bmSearch.setTextColor(theme.text);
        bmSearch.setHintTextColor(theme.textMuted);
        bmSearch.setTextSize(13);
        bmSearch.setTypeface(Theme.font(this, false));
        bmSearch.setBackground(SpatialEffects.glassCard(theme.surfaceAlt, theme.border, dp(12), dp(1)));
        bmSearch.setPadding(dp(12), 0, dp(12), 0);
        if (guest || noHistoryTracking) {
            bmSearch.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            bmSearch.setSaveEnabled(false);
        }
        LinearLayout.LayoutParams bslp = new LinearLayout.LayoutParams(-1, dp(40));
        bslp.topMargin = dp(8);
        bslp.bottomMargin = dp(8);
        panel.addView(bmSearch, bslp);

        ScrollView scroll = new ScrollView(this);
        LinearLayout listHost = new LinearLayout(this);
        listHost.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listHost);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        final Runnable[] renderHolder = new Runnable[1];
        renderHolder[0] = () -> {
            listHost.removeAllViews();
            List<String> all = new ArrayList<>(saved());
            hdrTitle.setText(t("Bookmarks · ", "बुकमार्क · ") + all.size());
            String q = bmSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
            List<String> filtered = new ArrayList<>();
            for (String u : all) {
                if (q.isEmpty() || u.toLowerCase(Locale.ROOT).contains(q)) filtered.add(u);
            }
            if (filtered.isEmpty()) {
                LinearLayout empty = new LinearLayout(this);
                empty.setOrientation(LinearLayout.VERTICAL);
                empty.setGravity(Gravity.CENTER);
                empty.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(18), dp(1)));
                empty.setPadding(dp(20), dp(28), dp(20), dp(28));
                TextView et = new TextView(this);
                et.setText(all.isEmpty() ? t("No bookmarks saved yet", "अभी कोई बुकमार्क नहीं")
                    : t("No bookmarks match your search", "कोई बुकमार्क नहीं मिला"));
                et.setTextColor(theme.text);
                et.setTextSize(15);
                et.setTypeface(Theme.font(this, true));
                et.setGravity(Gravity.CENTER);
                empty.addView(et);
                TextView es = new TextView(this);
                es.setText(all.isEmpty()
                    ? t("Open any webpage and use Menu → Save / Remove Bookmark to add one.", "किसी पेज पर जाकर मेन्यू से बुकमार्क सहेजें।")
                    : t("Try a different keyword or clear search.", "कोई अन्य शब्द आज़माएँ।"));
                es.setTextColor(theme.textMuted);
                es.setTextSize(12);
                es.setGravity(Gravity.CENTER);
                es.setPadding(0, dp(6), 0, 0);
                empty.addView(es);
                listHost.addView(empty, -1, -2);
                return;
            }
            for (String rawUrl : filtered) {
                String clean = PrivacyEngine.stripTrackingParams(rawUrl);
                String host = PrivacyEngine.hostOf(clean);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(12), dp(10), dp(12), dp(10));
                card.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(16), dp(1)));

                TextView hostTv = new TextView(this);
                hostTv.setText(host.isEmpty() ? clean : host);
                hostTv.setTextColor(theme.text);
                hostTv.setTextSize(14);
                hostTv.setTypeface(Theme.font(this, true));
                hostTv.setSingleLine();
                hostTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                card.addView(hostTv);

                TextView urlTv = new TextView(this);
                urlTv.setText(clean);
                urlTv.setTextColor(theme.textMuted);
                urlTv.setTextSize(11.5f);
                urlTv.setMaxLines(1);
                urlTv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                urlTv.setPadding(0, dp(2), 0, dp(8));
                card.addView(urlTv);

                LinearLayout actions = new LinearLayout(this);
                actions.setGravity(Gravity.CENTER_VERTICAL);
                TextView openBtn = DesignTokens.primaryButton(this, theme, t("Open", "खोलें"));
                openBtn.setMinHeight(dp(34));
                openBtn.setTextSize(12);
                openBtn.setPadding(dp(14), 0, dp(14), 0);
                openBtn.setOnClickListener(v -> { sheet.dismiss(); open(clean); });
                actions.addView(openBtn, new LinearLayout.LayoutParams(-2, dp(34)));

                TextView copyBtn = DesignTokens.secondaryButton(this, theme, t("Copy", "कॉपी"));
                copyBtn.setMinHeight(dp(34));
                copyBtn.setTextSize(12);
                copyBtn.setPadding(dp(12), 0, dp(12), 0);
                copyBtn.setOnClickListener(v -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("bookmark", clean));
                    say(t("Copied clean link", "साफ़ लिंक कॉपी किया गया"));
                });
                LinearLayout.LayoutParams cplp = new LinearLayout.LayoutParams(-2, dp(34));
                cplp.leftMargin = dp(8);
                actions.addView(copyBtn, cplp);

                View flex = new View(this);
                actions.addView(flex, new LinearLayout.LayoutParams(0, 1, 1));

                TextView delBtn = new TextView(this);
                delBtn.setText(t("Delete", "हटाएँ"));
                delBtn.setTextColor(Theme.BRAND_RED);
                delBtn.setTextSize(12);
                delBtn.setTypeface(Theme.font(this, true));
                delBtn.setGravity(Gravity.CENTER);
                delBtn.setPadding(dp(10), dp(4), dp(6), dp(4));
                delBtn.setOnClickListener(v -> {
                    Set<String> set = saved();
                    set.remove(rawUrl);
                    prefs.edit().putStringSet("saved", set).apply();
                    say(t("Bookmark deleted", "बुकमार्क हटाया गया"));
                    renderHolder[0].run();
                    if (current == null) home();
                });
                actions.addView(delBtn, new LinearLayout.LayoutParams(-2, dp(34)));
                card.addView(actions, -1, -2);

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
                clp.bottomMargin = dp(8);
                listHost.addView(card, clp);
            }
        };
        renderHolder[0].run();
        bmSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderHolder[0].run(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        sheet.setContentView(panel);
        Window window = sheet.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setWindowAnimations(R.style.AppleSheetAnimation);
        window.setDimAmount(0.55f);
        window.setLayout(-1, Math.round(getResources().getDisplayMetrics().heightPixels * 0.74f));
        sheet.show();
    }

    static void deleteRecursive(java.io.File f) {
        java.io.File[] children = f.listFiles();
        if (children != null) for (java.io.File c : children) deleteRecursive(c);
        f.delete();
    }

    void closeTab() {
        WebView old = current;
        if (old == null) return;
        if (!noHistoryTracking && old.getUrl() != null && old.getUrl().startsWith("https://")) {
            recentlyClosed.addFirst(old.getUrl());
            while (recentlyClosed.size() > 10) recentlyClosed.removeLast();
        }
        desktopTabs.remove(old);
        pinnedTabs.remove(old);
        tabHosts.remove(old);
        tabRedirects.remove(old);
        home();
        tabs.remove(old);
        old.destroy();
        updateTabsBadge();
    }

    void openOnboarding() {
        startActivity(in.devos.browser.ui.compose.ComposeHostActivity.onboardingIntent(this, hindi));
    }

    void openHelp() {
        startActivity(in.devos.browser.ui.compose.ComposeHostActivity.helpIntent(this, hindi));
    }

    void protections() {
        pendingShieldHost = current == null || current.getUrl() == null ? "" : PrivacyEngine.hostOf(current.getUrl());
        boolean siteAllowed = !guest && !pendingShieldHost.isEmpty() && DevOsDb.get(this).isAdsAllowed(pendingShieldHost);
        startActivityForResult(
            in.devos.browser.ui.compose.ComposeHostActivity.privacyIntent(
                this, hindi, guest, pendingShieldHost,
                blocked.get(), popupsBlocked.get(),
                shield, popupBlock, strict, siteAllowed
            ),
            REQ_COMPOSE_HOST
        );
    }

    void menuSection(LinearLayout panel, String title) {
        TextView hdr = new TextView(this);
        hdr.setText(title.toUpperCase(Locale.ROOT));
        hdr.setTextSize(11);
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.setTextColor(theme.accent);
        hdr.setPadding(dp(10), dp(14), dp(10), dp(4));
        panel.addView(hdr);
    }

    void menuRow(LinearLayout panel, Dialog sheet, String iconName, int color, String title, String desc,
                 FeatureRegistry.Stage stage, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));
        row.setBackground(SpatialEffects.glassCard(theme.surfaceAlt, theme.border, dp(14), dp(1)));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(icon(iconName, color));
        iv.setScaleType(ImageView.ScaleType.CENTER);
        iv.setBackground(round((color & 0xffffff) | 0x24000000, 10));
        row.addView(iv, dp(36), dp(36));
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(12), 0, 0, 0);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextSize(14);
        t1.setTypeface(Theme.font(this, true));
        t1.setTextColor(theme.text);
        titleRow.addView(t1, new LinearLayout.LayoutParams(0, -2, 1));
        if (stage != null) {
            TextView badge = stageBadge(stage.label, stage.color);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.leftMargin = dp(6);
            titleRow.addView(badge, blp);
        }
        copy.addView(titleRow);
        TextView t2 = new TextView(this);
        t2.setText(desc);
        t2.setTextSize(11);
        t2.setTypeface(Theme.font(this, false));
        t2.setTextColor(theme.textMuted);
        copy.addView(t2);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        SpatialEffects.attach3DTilt(row, 2.5f);
        row.setOnClickListener(v -> { sheet.dismiss(); action.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(7);
        panel.addView(row, lp);
    }

    void runFeature(String id) {
        switch (id) {
            case "page_summarize": summarizePage(); break;
            case "page_dark": toggleDarkWeb(); break;
            case "page_datasaver": toggleDataSaver(); break;
            case "page_zoom": pickPageZoom(); break;
            case "page_share_clean": shareCleanLink(); break;
            case "chat_tabs": chatWithTabs(); break;
            case "page_player": video(); break;
            case "page_find": findInPage(); break;
            case "page_reader": openReaderMode(); break;
            case "page_duplicate": duplicateCurrentTab(); break;
            case "page_pin": togglePinCurrentTab(); break;
            case "page_desktop": toggleDesktopMode(); break;
            case "page_clip": saveArticleOffline(); break;
            case "page_pdf": printPdf(); break;
            case "page_bookmark":
                if (!guest && current != null && current.getUrl() != null) {
                    String u = current.getUrl();
                    Set<String> set = saved();
                    if (!set.add(u)) set.remove(u);
                    prefs.edit().putStringSet("saved", set).apply();
                    say(set.contains(u) ? t("Bookmark saved","बुकमार्क सहेजा गया") : t("Bookmark removed","बुकमार्क हटाया गया"));
                }
                break;
            case "page_reload": if (current != null) current.reload(); break;
            case "page_close": closeTab(); break;
            case "extensions": openExtensions(); break;
            case "hub": openHub(); break;
            case "local_models": openLocalModels(); break;
            case "ai_hub": openAiHub(); break;
            case "agent": openAgent(); break;
            case "classic_ai": ask(); break;
            case "mcp": startActivity(in.devos.browser.ui.compose.ComposeHostActivity.mcpIntent(this, hindi, guest)); break;
            case "workflow_studio":
                if (guest) { say(t("Automation Studio is available in regular mode","ऑटोमेशन स्टूडियो सामान्य मोड में उपलब्ध है")); break; }
                startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.workflowsIntent(this, hindi), REQ_COMPOSE_HOST);
                break;
            case "bot_team": startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.botTeamIntent(this, hindi, guest), REQ_COMPOSE_HOST); break;
            case "agent_inbox":
                if (guest) { say(t("Agent Inbox is available in regular mode","एजेंट इनबॉक्स सामान्य मोड में उपलब्ध है")); break; }
                startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.inboxIntent(this, hindi), REQ_COMPOSE_HOST);
                break;
            case "connectivity": startActivity(in.devos.browser.ui.compose.ComposeHostActivity.connectivityIntent(this, hindi)); break;
            case "knowledge": openKnowledge(); break;
            case "devtools": startActivity(in.devos.browser.ui.compose.ComposeHostActivity.devToolsIntent(this, hindi)); break;
            case "search": openUnifiedSearch(); break;
            case "spaces": pickSpace(); break;
            case "history": openHistory(); break;
            case "bookmarks": bookmarks(); break;
            case "downloads": downloads(); break;
            case "files": files(); break;
            case "play_link": mediaLink(); break;
            case "check_link": checkLinkDialog(); break;
            case "privacy": protections(); break;
            case "private": privateMode(); break;
            case "settings": openSettings(); break;
            case "language": language(); break;
            case "help": openHelp(); break;
        }
    }

    void menu() {
        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(SpatialEffects.glassCard(theme.isDark() ? 0xf20b0f18 : 0xf6f6f7fb, theme.border, dp(26), dp(1)));
        panel.setPadding(dp(14), dp(12), dp(14), dp(18));

        // Subtle Apple bottom-sheet drag handle
        View grabber = new View(this);
        grabber.setBackground(round(theme.isDark() ? 0x44FFFFFF : 0x33000000, 3));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(40), dp(4));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.bottomMargin = dp(10);
        panel.addView(grabber, glp);

        TextView sheetTitle = new TextView(this);
        sheetTitle.setText(t("browserOS — All Features","browserOS — सभी सुविधाएँ"));
        sheetTitle.setTextSize(17);
        sheetTitle.setTypeface(Theme.font(this, true));
        sheetTitle.setTextColor(theme.text);
        sheetTitle.setPadding(dp(8), dp(4), dp(8), dp(2));
        panel.addView(sheetTitle);

        EditText menuSearch = new EditText(this);
        menuSearch.setSingleLine();
        menuSearch.setHint(t("Search features (e.g. qwen, popup, pip, mcp)…","सुविधा खोजें (जैसे qwen, popup, pdf)…"));
        menuSearch.setTextColor(theme.text);
        menuSearch.setHintTextColor(theme.textMuted);
        menuSearch.setTextSize(13);
        menuSearch.setPadding(dp(14), 0, dp(14), 0);
        menuSearch.setBackground(round(theme.surfaceAlt, 12));
        LinearLayout.LayoutParams mslp = new LinearLayout.LayoutParams(-1, dp(42));
        mslp.setMargins(0, dp(8), 0, dp(4));
        panel.addView(menuSearch, mslp);

        LinearLayout listHost = new LinearLayout(this);
        listHost.setOrientation(LinearLayout.VERTICAL);
        panel.addView(listHost);

        Runnable render = () -> {
            listHost.removeAllViews();
            String q = menuSearch.getText().toString().trim();
            String lastCat = "";
            for (FeatureRegistry.Feature f : FeatureRegistry.FEATURES) {
                if (f.requiresPage && current == null) continue;
                if (f.regularOnly && guest) continue;
                if (!f.matches(q)) continue;
                String cat = f.category(hindi);
                if (q.isEmpty() && !cat.equals(lastCat)) {
                    menuSection(listHost, cat);
                    lastCat = cat;
                }
                String title = f.name(hindi);
                if (f.id.equals("private") && guest) title = t("End Private Session","निजी सत्र बंद करें");
                int iconColor = f.color == 0xff708090 ? theme.text : f.color;
                menuRow(listHost, sheet, f.icon, iconColor, title, f.desc(hindi), f.stage, () -> runFeature(f.id));
            }
        };
        render.run();
        menuSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { render.run(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        scroll.addView(panel);
        sheet.setContentView(scroll);
        Window window = sheet.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setWindowAnimations(R.style.AppleSheetAnimation);
        window.setDimAmount(0.50f);
        window.setLayout(-1, Math.round(getResources().getDisplayMetrics().heightPixels * 0.86f));
        sheet.show();
    }

    private void handleBackAction() {
        if (full != null) exitVideo();
        else if (current == null) finish();
        else if (current.canGoBack()) current.goBack();
        else home();
    }

    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (full != null) exitVideo();
        else if (current == null && guest) finish();
        else if (current == null) super.onBackPressed();
        else if (current.canGoBack()) current.goBack();
        else home();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (player != null) player.onOrientationChanged(newConfig);
    }

    @Override public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (player != null) player.onPipChanged(isInPictureInPictureMode);
    }

    @Override protected void onPause() {
        saveSession();
        if (!isInPictureInPictureMode()) {
            if (player != null) player.pause();
            root.removeCallbacks(detect);
            if (current != null) current.onPause();
        }
        super.onPause();
    }
    @Override protected void onResume() {
        super.onResume();
        applyLanguage();
        root.post(detect);
        if (current!=null) current.onResume();
    }
    @Override protected void onStop() {
        if (player != null && !isInPictureInPictureMode()) {
            player.pause();
        }
        super.onStop();
    }
    @Override protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                (android.window.OnBackInvokedCallback) backInvokedCallback);
            backInvokedCallback = null;
        }
        activeAgentBridge = null;
        in.devos.browser.ui.compose.AgentHostBridge.register(null);
        if (player != null) {
            if (!guest && player.isBackgroundAudioActive()) {
                player.handoffToBackgroundService();
            } else {
                player.dialog.dismiss();
            }
            player = null;
        }

        exitVideo();
        stage.removeAllViews();
        for (WebView w: tabs) w.destroy();
        super.onDestroy();
    }
}








