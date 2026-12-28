package in.devos.browser;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import in.devos.browser.extensions.runtime.ExtensionManager;
import in.devos.browser.privacy.PrivacyEngine;
import in.devos.browser.storage.DevOsDb;
import in.devos.browser.ui.*;

public class Browser extends Activity {
    static final int NAVY = 0xff11244a, GREEN = 0xff006b51;
    LinearLayout bottom;
    Button saveVideo;
    boolean guest, strict;
    final java.util.concurrent.FutureTask<Boolean> filters = new java.util.concurrent.FutureTask<>(()->{
        Policy.load(getAssets().open("light.txt"));
        return true;
    });

    static final int ORANGE = 0xffe9550b;
    Button shieldButton, reload;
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
    java.util.concurrent.ConcurrentHashMap<String, Boolean> allowedSiteCache = new java.util.concurrent.ConcurrentHashMap<>();
    java.util.concurrent.ConcurrentHashMap<String, Integer> jsOverrideCache = new java.util.concurrent.ConcurrentHashMap<>();
    boolean bottomOmnibar = false;
    LinearLayout findBar;
    EditText findInput;
    TextView findCount;
    Button siteLockBtn;
    boolean dataSaver = false;
    boolean noHistoryTracking = true;
    int textZoom = 100;
    int omnibarMode = 0; // 0 = Search, 1 = Ask AI (Comet), 2 = Agent [BETA]
    ArrayDeque<String> recentlyClosed = new ArrayDeque<>();
    ValueCallback<Uri[]> fileUploadCallback;
    static final int REQ_FILE_UPLOAD = 4102;
    static final int REQ_EXT_ZIP = 4103;
    static final int REQ_SUBTITLE = 4104;
    static final int REQ_COMPOSE_HOST = 4105;
    String pendingShieldHost = "";
    AgentScreen.Bridge activeAgentBridge;
    Theme theme;
    AtomicInteger blocked = new AtomicInteger();
    AtomicInteger popupsBlocked = new AtomicInteger();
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
        bar.setBackgroundColor(theme.surface);
        shieldButton = action(guest?"private_mode":"shield",GREEN,this::protections);
        bar.addView(shieldButton,dp(44),dp(48));
        siteLockBtn = action("lock", theme.isDark() ? 0xff6ee7b7 : GREEN, this::siteInfo);
        siteLockBtn.setContentDescription(t("Site info and permissions","साइट जानकारी व अनुमति"));
        siteLockBtn.setVisibility(View.GONE);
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
        address.setBackground(round(theme.surfaceAlt,24));
        address.setPadding(dp(14),0,dp(12),0);
        address.setOnEditorActionListener(this::submit);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(address,new LinearLayout.LayoutParams(0,dp(42),1));
        tabsButton = button("0",this::showTabs);
        tabsButton.setTypeface(Theme.font(this, true));
        reload = action("reload",theme.text,()->{ if(current!=null) current.reload(); });
        bar.addView(reload,dp(44),dp(48));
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
        saveVideo = button("",this::video);
        localize();
        saveVideo.setTextColor(Color.WHITE);
        saveVideo.setElevation(dp(5));
        saveVideo.setBackground(round(theme.accent,24));
        String incoming = getIntent().getDataString();
        if (incoming == null && Intent.ACTION_SEND.equals(getIntent().getAction())) {
            String shared = getIntent().getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null && !shared.trim().isEmpty()) {
                String trimmed = shared.trim();
                String secureShared = Policy.secure(trimmed);
                incoming = secureShared != null ? cleanUrl(secureShared) : searchUrl(trimmed);
            }
        }
        String url = Policy.secure(incoming == null ? "" : incoming);
        if (url != null) {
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
        logo.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        logo.setElevation(dp(8));
        SpatialEffects.attach3DTilt(logo, 10f);
        brand.addView(logo,dp(46),dp(46));
        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(12),0,0,0);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(guest?t("Private Mode","निजी मोड"):"browserOS");
        title.setTypeface(Theme.font(this, true));
        title.setTextSize(23);
        title.setTextColor(theme.text);
        titleRow.addView(title);
        TextView alphaTag = stageBadge(guest ? "ISOLATED" : "BETA", guest ? Theme.BRAND_CYAN : Theme.BRAND_ORANGE);
        LinearLayout.LayoutParams atlp = new LinearLayout.LayoutParams(-2,-2);
        atlp.leftMargin = dp(8);
        titleRow.addView(alphaTag, atlp);
        brandText.addView(titleRow);
        TextView tagline = new TextView(this);
        tagline.setText(guest?t("No history · Keys & downloads blocked","कोई इतिहास नहीं · अलग सत्र")
            :t("Comet AI · Brave Shields · UC Media · Free","Comet AI · Brave सुरक्षा · UC मीडिया"));
        tagline.setTextSize(11);
        tagline.setTypeface(Theme.font(this, false));
        tagline.setTextColor(guest?Theme.BRAND_CYAN:theme.textMuted);
        brandText.addView(tagline);
        brand.addView(brandText, new LinearLayout.LayoutParams(0,-2,1));
        panel.addView(brand,-1,dp(62));

        // Comet-style 3-mode Omnibar pill switcher with Apple sliding spring thumb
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
            t("✦ Ask AI", "✦ AI"),
            t("Agent • BETA", "एजेंट")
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
                openAgent();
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
            dot.setTextColor(theme.isDark() ? 0xff6ee7b7 : GREEN);
            dot.setSingleLine();
            dot.setPadding(0, 0, dp(10), 0);
            dot.setEllipsize(android.text.TextUtils.TruncateAt.END);
            aiPill.addView(dot, new LinearLayout.LayoutParams(0, -2, 1));
            TextView chatGo = new TextView(this);
            chatGo.setText(t("Chat →", "चैट →"));
            chatGo.setTextSize(11.5f);
            chatGo.setTypeface(Typeface.DEFAULT_BOLD);
            chatGo.setTextColor(theme.isDark() ? Color.WHITE : GREEN);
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
        shieldBtn.setTextColor(shield ? (theme.isDark() ? 0xff6ee7b7 : GREEN) : theme.text);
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

        // Compact Plug & Play Local AI Hero Card
        LinearLayout guide = new LinearLayout(this);
        guide.setOrientation(LinearLayout.VERTICAL);
        guide.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(18), dp(1)));
        guide.setPadding(dp(14), dp(12), dp(14), dp(12));
        guide.setElevation(dp(4));
        SpatialEffects.attach3DTilt(guide, 2.0f);
        TextView gHdr = new TextView(this);
        gHdr.setText(t("Plug & Play AI · Runs Offline On Phone","प्लग एंड प्ले AI · फ़ोन पर ऑफ़लाइन"));
        gHdr.setTextColor(theme.text);
        gHdr.setTextSize(13.5f);
        gHdr.setTypeface(Typeface.DEFAULT_BOLD);
        guide.addView(gHdr);
        TextView gTxt = new TextView(this);
        gTxt.setText(t(
            "Download Qwen2.5 0.5B in background, then tap '▶ Use Model'. Every tool below opens directly in one tap.",
            "Qwen2.5 0.5B डाउनलोड करें और '▶ मॉडल उपयोग करें' दबाएँ। नीचे हर टूल एक टैप में खुलता है।"));
        gTxt.setTextColor(theme.textMuted);
        gTxt.setTextSize(11.5f);
        gTxt.setPadding(0, dp(3), 0, dp(10));
        guide.addView(gTxt);
        LinearLayout ctaRow = new LinearLayout(this);
        TextView openAi = DesignTokens.primaryButton(this, theme, t("▶ Local AI Models", "▶ लोकल AI मॉडल"));
        openAi.setOnClickListener(v -> openLocalModels());
        ctaRow.addView(openAi, new LinearLayout.LayoutParams(0, dp(44), 1));
        View gap = new View(this);
        ctaRow.addView(gap, new LinearLayout.LayoutParams(dp(8), 1));
        TextView openShield = DesignTokens.secondaryButton(this, theme, t("Privacy Shield", "प्राइवेसी शील्ड"));
        openShield.setOnClickListener(v -> protections());
        ctaRow.addView(openShield, new LinearLayout.LayoutParams(0, dp(44), 1));
        guide.addView(ctaRow, -1, -2);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1,-2);
        glp.topMargin = dp(10);
        panel.addView(guide,glp);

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
            (f.stage.color & 0x00ffffff) | 0x26000000,
            f.stage.color);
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
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(9);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(color);
        b.setBackground(SpatialEffects.glassCard((color & 0x00ffffff) | 0x26000000, (color & 0x00ffffff) | 0x66000000, dp(6), dp(1)));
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
        current.evaluateJavascript("document.body ? document.body.innerText.slice(0,8000) : ''", raw -> {
            String page = "";
            try { Object v = new org.json.JSONTokener(raw).nextValue(); if (v instanceof String) page = (String) v; } catch (Exception ignored) {}
            startActivity(in.devos.browser.ui.compose.ComposeHostActivity.chatIntent(
                this, hindi, guest,
                t("Summarize this page in 5 concise bullet points.", "इस पेज का 5 छोटे बिंदुओं में सारांश दें।"),
                page));
        });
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
        saveVideo.setText(t("▶ Player","▶ प्लेयर"));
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

    void select(WebView w) {
        if (current != null) current.onPause();
        stage.removeAllViews();
        current = w;
        bar.setVisibility(View.VISIBLE);
        if (siteLockBtn != null) siteLockBtn.setVisibility(View.VISIBLE);
        closeFindBar();
        stage.addView(w);
        w.onResume();
        address.setText(w.getUrl());
        tabsButton.setText(""+tabs.size());
        w.requestFocus();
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

    void siteInfo() {
        if (current == null) { protections(); return; }
        String url = current.getUrl() == null ? "" : current.getUrl();
        String host = PrivacyEngine.hostOf(url);
        boolean isHttps = url.startsWith("https://");
        int jsOv = getJsOverrideCached(host);
        boolean jsEnabledNow = jsOv == 1 || (jsOv == -1 && !strict);
        boolean adsAllowed = isSiteAllowedCached(host);
        String[] items = {
            (isHttps ? "🔒 " + t("Secure HTTPS Connection","सुरक्षित HTTPS कनेक्शन")
                     : "⚠ " + t("Non-HTTPS Warning","असुरक्षित कनेक्शन")) + "\n" + host,
            t("JavaScript on this site: ","इस साइट पर JavaScript: ") + (jsEnabledNow ? "ON" : "OFF") + t(" (tap to toggle)"," (बदलें)"),
            t("Shields on this site: ","इस साइट पर सुरक्षा: ") + (adsAllowed ? t("PAUSED","बंद") : t("ACTIVE","चालू")) + t(" (tap to toggle)"," (बदलें)"),
            t("Open Full Privacy Shield","पूरा प्राइवेसी शील्ड खोलें")
        };
        new AlertDialog.Builder(this, theme.dialogTheme())
            .setTitle(host.isEmpty() ? t("Site Info","साइट जानकारी") : host)
            .setItems(items, (d, i) -> {
                if (i == 1 && !guest && !host.isEmpty()) {
                    int next = jsEnabledNow ? 0 : 1;
                    DevOsDb.get(this).setSiteSettings(host, adsAllowed, next, desktopTabs.contains(current));
                    jsOverrideCache.put(host, next);
                    current.getSettings().setJavaScriptEnabled(next == 1);
                    current.reload();
                    say(next == 1 ? t("JavaScript enabled for ","JavaScript चालू: ") + host : t("JavaScript disabled for ","JavaScript बंद: ") + host);
                } else if (i == 2 && !guest && !host.isEmpty()) {
                    boolean nextAllow = !adsAllowed;
                    DevOsDb.get(this).setSiteSettings(host, nextAllow, jsOv, desktopTabs.contains(current));
                    allowedSiteCache.put(host, nextAllow);
                    current.reload();
                    say(nextAllow ? t("Shield paused on ","सुरक्षा रोकी गई: ") + host : t("Shield active on ","सुरक्षा चालू: ") + host);
                } else if (i == 3) {
                    protections();
                }
            })
            .setNegativeButton(t("Close","बंद करें"), null)
            .show();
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

    void open(String url) {
        String checkedUrl = Policy.secure(url);
        if (checkedUrl == null) {
            say(t("Only HTTPS links are allowed","केवल HTTPS लिंक अनुमत हैं"));
            return;
        }
        url = checkedUrl;
        if (current == null) {
            WebView w = new WebView(this);
            tabs.add(w);
            WebSettings settings = w.getSettings();
            settings.setJavaScriptEnabled(!strict);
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
                    if (safe == null) {
                        popupsBlocked.incrementAndGet();
                        return true;
                    }
                    String targetHost = req.getUrl().getHost();
                    String pageHost = view.getUrl() == null ? "" : PrivacyEngine.hostOf(view.getUrl());
                    boolean allowSiteAds = isSiteAllowedCached(pageHost);
                    if (shield && !allowSiteAds && targetHost != null &&
                        !targetHost.equalsIgnoreCase(pageHost) && Policy.blocked(targetHost)) {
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
                        if (!cleaned.equals(raw)) {
                            view.loadUrl(cleaned);
                            return true;
                        }
                    }
                    return false;
                }
                public void onReceivedSslError(WebView view, SslErrorHandler handler, android.net.http.SslError error) {
                    handler.cancel();
                    if (view == current) say(t("Connection blocked: SSL certificate error","कनेक्शन रोका गया: SSL त्रुटि"));
                }
                public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                    if (!shield || req.isForMainFrame()) return null;
                    String pageHost = tabHosts.getOrDefault(view, "");
                    if (isSiteAllowedCached(pageHost)) return null;
                    if (!filters.isDone()) {
                        try { filters.get(); } catch (Exception e) { android.util.Log.e("browserOS","Filter unavailable",e); }
                    }
                    if (Policy.blocked(req.getUrl().getHost())) {
                        blocked.incrementAndGet();
                        return new WebResourceResponse(mimeForBlocked(req.getUrl()), "UTF-8", 200, "OK",
                            Collections.emptyMap(), new java.io.ByteArrayInputStream(new byte[0]));
                    }
                    return null;
                }
                public void onPageFinished(WebView v,String url) {
                    if (url != null) tabHosts.put(v, PrivacyEngine.hostOf(url));
                    if (!guest && !noHistoryTracking && url != null && url.startsWith("https://")) {
                        DevOsDb.get(Browser.this).recordVisit(url, v.getTitle());
                    }
                    String pageHost = url == null ? "" : PrivacyEngine.hostOf(url);
                    boolean allowSiteAds = isSiteAllowedCached(pageHost);
                    boolean injectShield = shield && !strict && !allowSiteAds;
                    boolean injectPopup = popupBlock && !strict && !allowSiteAds;
                    if (injectShield || injectPopup) {
                        StringBuilder js = new StringBuilder("(function(){");
                        if (injectShield) {
                            js.append("if(!document.getElementById('browseros-filter')){")
                              .append("let s=document.createElement('style');s.id='browseros-filter';")
                              .append("s.textContent='ins.adsbygoogle,.adsbygoogle,[id^=google_ads_iframe],[data-ad-slot],[data-google-query-id],")
                              .append(".ad-banner,.ad-slot,.adsbox,.ad-overlay,.sticky-ad,.popup-ad,")
                              .append(".taboola,.outbrain,.OUTBRAIN,[class*=taboola],[class*=outbrain],")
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
                    if (url != null) {
                        String h = PrivacyEngine.hostOf(url);
                        tabHosts.put(v, h);
                        int ov = getJsOverrideCached(h);
                        v.getSettings().setJavaScriptEnabled(ov == 1 || (ov == -1 && !strict));
                    }
                    if (v == current) address.setText(url);
                }
                public void doUpdateVisitedHistory(WebView v,String url,boolean reload) {
                    if (url != null) tabHosts.put(v, PrivacyEngine.hostOf(url));
                    if (v == current) address.setText(url);
                }
            });
            w.setWebChromeClient(new WebChromeClient() {
                public void onProgressChanged(WebView view, int newProgress) {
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
                    stage.removeView(saveVideo);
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
        current.requestFocus();
        current.loadUrl(url);
    }

    void exitVideo() {
        if (full == null) return;
        bottom.setVisibility(View.VISIBLE);
        stage.removeView(saveVideo);
        stage.removeView(full);
        bar.setVisibility(View.VISIBLE);
        full = null;
        callback.onCustomViewHidden();
    }

    void overlay(int y) {

        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(94),dp(44),Gravity.TOP|Gravity.RIGHT);
        p.topMargin = Math.max(dp(4),Math.min(stage.getHeight()-dp(50),y));
        p.rightMargin = dp(10);
        if (saveVideo.getParent()==null) stage.addView(saveVideo,p);
        else saveVideo.setLayoutParams(p);
    }

    final Runnable detect = new Runnable() {
        public void run() {
            WebView w = current;
            if (w != null && full == null && !strict) {
                w.evaluateJavascript("(function(){for(let v of document.querySelectorAll('video')){let r=v.getBoundingClientRect();if(r.width>120&&r.height>65&&r.bottom>55&&r.top<innerHeight-55&&/^https:/i.test(v.currentSrc||v.src))return Math.round(Math.max(0,r.top)*devicePixelRatio)}return -1})()",value->{
                    if (current!=w || full!=null || isFinishing()) return;
                    int y=-1;
                    try { y=Integer.parseInt(value); } catch(RuntimeException ignored) {}
                    if (y<0) stage.removeView(saveVideo); else overlay(y+dp(8));
                });
            }
            root.postDelayed(this,850);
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

    void video() {
        WebView w=current;
        if(w==null) return;
        String pageUrl=w.getUrl();
        String pageTitle=w.getTitle();
        String ua=w.getSettings().getUserAgentString();
        String js="(function(){let vs=Array.from(document.querySelectorAll('video'));"+
            "let v=vs.find(x=>!x.paused)||vs.find(x=>{let r=x.getBoundingClientRect();return r.bottom>0&&r.top<innerHeight})||vs[0];"+
            "if(!v)return [];let urls=[[v.currentSrc||v.src,v.videoHeight?v.videoHeight+'p':'']];"+
            "for(let s of v.querySelectorAll('source')) urls.push([s.src,s.label||s.getAttribute('label')||s.getAttribute('res')||'']);"+
            "return [v.currentTime,...urls]})()";
        w.evaluateJavascript(js,result->{
            if(current!=w) return;
            LinkedHashMap<String,String> urls=new LinkedHashMap<>();
            long position=0;
            try {
                org.json.JSONArray data=new org.json.JSONArray(result);
                position=(long)(1000*data.optDouble(0,0));
                for(int i=1;i<data.length();i++){
                    org.json.JSONArray entry=data.getJSONArray(i);
                    String url=entry.getString(0);
                    String path=Uri.parse(url).getPath();
                    if(!url.equals(Policy.secure(url)) || (path!=null && path.toLowerCase(Locale.ROOT).endsWith(".mpd"))) continue;
                    String label=entry.optString(1);
                    if(!label.matches("[0-9]{2,4}p?")) label=URLUtil.guessFileName(url,null,null);
                    if(stream(url)) label=t("Automatic","अपने आप");
                    urls.putIfAbsent(url,label);
                }
            } catch(Exception ignored) {}
            if(urls.isEmpty()) {
                say(t("No direct video found. Try a public MP4 or HLS link.","सीधा वीडियो नहीं मिला। सार्वजनिक वीडियो लिंक आज़माएँ।"));
                return;
            }
            w.evaluateJavascript("document.querySelectorAll('video').forEach(v=>v.pause())",null);
            exitVideo();
            if (player != null) player.dialog.dismiss();
            player=new Player(this,urls,position,safeReferer(pageUrl),ua,pageTitle);
            player.show();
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
        if (guest) {
            say(t("Autonomous cross-tab Agent is paused in isolated Private Mode", "निजी मोड में स्वायत्त क्रॉस-टैब एजेंट बंद है"));
            in.devos.browser.ui.compose.AgentHostBridge.register(null);
            activeAgentBridge = null;
            startActivity(in.devos.browser.ui.compose.ComposeHostActivity.agentIntent(this, hindi, true));
            return;
        }
        activeAgentBridge = new AgentScreen.Bridge() {
            @Override public String currentUrl() { return current == null ? "" : (current.getUrl() == null ? "" : current.getUrl()); }
            @Override public String currentTitle() { return current == null ? "" : (current.getTitle() == null ? "" : current.getTitle()); }
            @Override public List<String> listTabs() {
                List<String> out = new ArrayList<>();
                for (WebView w : tabs) out.add((w.getTitle() == null ? "" : w.getTitle() + " - ") + (w.getUrl() == null ? "" : w.getUrl()));
                return out;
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
            @Override public void openUrl(String url) { open(cleanUrl(url)); }
            @Override public void searchWeb(String query) { open(searchUrl(query)); }
            @Override public void requestDownload(String url) { confirm(url, "video/*"); }
        };
        in.devos.browser.ui.compose.AgentHostBridge.register(activeAgentBridge);
        startActivity(in.devos.browser.ui.compose.ComposeHostActivity.agentIntent(this, hindi, false));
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
        try {
            DevOsDb.get(this).clearAllBrowsingData();
            if (getSharedPreferences("player_positions", 0).getAll().size() > 0) {
                getSharedPreferences("player_positions", 0).edit().clear().apply();
            }
            for (WebView w : tabs) w.clearHistory();
        } catch (Exception ignored) {}
    }

    void toggleNoHistoryTracking() {
        noHistoryTracking = !noHistoryTracking;
        prefs.edit().putBoolean("no_history_tracking", noHistoryTracking).apply();
        if (noHistoryTracking) wipeAllHistoryData();
        say(noHistoryTracking
            ? t("No history tracking ON — history cleared","इतिहास ट्रैकिंग बंद — डेटा साफ़ किया गया")
            : t("History tracking enabled","इतिहास ट्रैकिंग चालू"));
    }

    void restoreSessionIfEnabled() {
        if (guest || noHistoryTracking) return;
        SharedPreferences bp = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE);
        if (!bp.getBoolean("persist_tabs", true)) return;
        List<DevOsDb.SavedTab> savedTabs = DevOsDb.get(this).loadTabs();
        tabsButton.setText("" + tabs.size());
        if (!savedTabs.isEmpty()) {
            // Reopen most recent saved tab lazily on tap from tabs list
            for (DevOsDb.SavedTab st : savedTabs) {
                if (Policy.secure(st.url) != null) recentlyClosed.addLast(st.url);
            }
        }
    }

    void saveSession() {
        if (guest || noHistoryTracking) return;
        List<DevOsDb.SavedTab> list = new ArrayList<>();
        for (WebView w : tabs) {
            String u = w.getUrl();
            if (u != null && u.startsWith("https://")) {
                list.add(new DevOsDb.SavedTab(u, w.getTitle(), pinnedTabs.contains(w), desktopTabs.contains(w)));
            }
        }
        DevOsDb.get(this).replaceTabs(list);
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
        startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.hubIntent(this, hindi), REQ_COMPOSE_HOST);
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
            noHistoryTracking = prefs.getBoolean("no_history_tracking", true);
            if (!prevNoHistory && noHistoryTracking) wipeAllHistoryData();
            boolean nextBottom = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE).getBoolean("bottom_omnibar", false);
            for (WebView w : tabs) w.getSettings().setBlockNetworkImage(dataSaver);
            if (resultCode == RESULT_OK && data != null) {
                if (data.getBooleanExtra(in.devos.browser.ui.compose.ComposeHostActivity.RESULT_CLEAR_DATA, false)) {
                    CookieManager.getInstance().removeAllCookies(null);
                    CookieManager.getInstance().flush();
                    android.webkit.WebStorage.getInstance().deleteAllData();
                    for (WebView w : tabs) { w.clearHistory(); w.clearCache(true); }
                    allowedSiteCache.clear();
                    jsOverrideCache.clear();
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
                    if (noHistoryTracking) wipeAllHistoryData();
                    prefs.edit().putBoolean("shield", shield).putBoolean("popup_block", popupBlock).putBoolean("strict", strict).apply();
                    if (!guest && !pendingShieldHost.isEmpty()) {
                        DevOsDb.get(this).setSiteSettings(pendingShieldHost, allowSite, getJsOverrideCached(pendingShieldHost), desktopTabs.contains(current));
                        allowedSiteCache.put(pendingShieldHost, allowSite);
                    }
                    stage.removeView(saveVideo);
                    for (WebView w : tabs) {
                        w.getSettings().setJavaScriptEnabled(!strict);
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

        if (tabs.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setBackground(SpatialEffects.glassCard(theme.surface, theme.border, dp(18), dp(1)));
            empty.setPadding(dp(20), dp(28), dp(20), dp(28));
            TextView et = new TextView(this);
            et.setText(t("No open tabs yet", "अभी कोई खुला टैब नहीं"));
            et.setTextColor(theme.text);
            et.setTextSize(15.5f);
            et.setTypeface(Theme.font(this, true));
            et.setGravity(Gravity.CENTER);
            empty.addView(et);
            TextView es = new TextView(this);
            es.setText(t("Tap + New Tab below to search or enter any website.", "कोई वेबसाइट खोलने के लिए नीचे + नया टैब दबाएँ।"));
            es.setTextColor(theme.textMuted);
            es.setTextSize(12.5f);
            es.setTypeface(Theme.font(this, false));
            es.setGravity(Gravity.CENTER);
            es.setPadding(0, dp(6), 0, 0);
            empty.addView(es);
            grid.addView(empty, -1, -2);
        } else {
            int[] badgePalette = {Theme.BRAND_RED, Theme.BRAND_ORANGE, Theme.BRAND_CYAN, 0xff10b981};
            for (int i = 0; i < tabs.size(); i += 2) {
                LinearLayout pair = new LinearLayout(this);
                pair.setOrientation(LinearLayout.HORIZONTAL);
                addVisualTabCard(pair, sheet, tabs.get(i), badgePalette[i % badgePalette.length]);
                View gap = new View(this);
                pair.addView(gap, new LinearLayout.LayoutParams(dp(10), 1));
                if (i + 1 < tabs.size()) {
                    addVisualTabCard(pair, sheet, tabs.get(i + 1), badgePalette[(i + 1) % badgePalette.length]);
                } else {
                    pair.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
                }
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
                plp.bottomMargin = dp(10);
                grid.addView(pair, plp);
                SpatialEffects.staggerEntrance(pair, i / 2);
            }
        }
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
            active ? (theme.isDark() ? 0xee1e1718 : 0xfffff4f1) : theme.surface,
            active ? Theme.BRAND_ORANGE : theme.border,
            dp(18),
            dp(active ? 1 : 1)
        ));
        card.setMinimumHeight(dp(122));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView avatar = new TextView(this);
        avatar.setText(monogram);
        avatar.setTextSize(13);
        avatar.setTypeface(Theme.font(this, true));
        avatar.setTextColor(badgeColor);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(round((badgeColor & 0x00ffffff) | 0x26000000, 10));
        top.addView(avatar, dp(28), dp(28));

        View flex = new View(this);
        top.addView(flex, new LinearLayout.LayoutParams(0, 1, 1));

        TextView pinBtn = new TextView(this);
        pinBtn.setText(pinned ? "PIN" : "pin");
        pinBtn.setTextSize(9.5f);
        pinBtn.setTypeface(Theme.font(this, true));
        pinBtn.setTextColor(pinned ? Theme.BRAND_ORANGE : theme.textMuted);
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
            tabsButton.setText("" + tabs.size());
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
        tvHost.setTextColor(active ? Theme.BRAND_ORANGE : theme.textMuted);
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
        String js = "(function(){try{" +
            "var root=document.querySelector('article')||document.querySelector('main')||document.body;" +
            "var parts=[document.title||''];" +
            "var nodes=root.querySelectorAll('h1,h2,h3,p,li,blockquote');" +
            "var total=0;" +
            "for(var i=0;i<nodes.length;i++){" +
            "  var txt=(nodes[i].innerText||'').trim();" +
            "  if(txt.length>25){parts.push(txt);total+=txt.length;if(total>18000)break;}" +
            "}" +
            "return parts.join('\\n\\n');" +
            "}catch(e){return '';}})()";
        current.evaluateJavascript(js, val -> {
            String text = "";
            try {
                Object parsed = new org.json.JSONTokener(val).nextValue();
                if (parsed instanceof String) text = (String) parsed;
            } catch (Exception ignored) {}
            if (text == null || text.trim().length() < 40) {
                say(t("Not enough article text for Reader Mode","रीडर मोड के लिए पर्याप्त लेख नहीं मिला"));
                return;
            }
            Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(theme.isDark() ? 0xff0d111a : 0xfffaf8f5);
            root.setPadding(dp(16), dp(14), dp(16), dp(14));

            LinearLayout hdr = new LinearLayout(this);
            hdr.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = new TextView(this);
            title.setText(t("Reader Mode","रीडर मोड"));
            title.setTextColor(theme.text);
            title.setTextSize(16);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            hdr.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

            final float[] fontSize = {16.5f};
            TextView body = new TextView(this);
            body.setText(text.trim());
            body.setTextColor(theme.isDark() ? 0xffe5e7eb : 0xff1f2937);
            body.setTextSize(fontSize[0]);
            body.setLineSpacing(dp(4), 1.32f);
            body.setTextIsSelectable(true);

            TextView minus = DesignTokens.secondaryButton(this, theme, "A-");
            minus.setPadding(dp(10), 0, dp(10), 0);
            minus.setOnClickListener(v -> { fontSize[0] = Math.max(12f, fontSize[0] - 1.5f); body.setTextSize(fontSize[0]); });
            hdr.addView(minus, new LinearLayout.LayoutParams(-2, dp(36)));
            View sp1 = new View(this); hdr.addView(sp1, new LinearLayout.LayoutParams(dp(6), 1));
            TextView plus = DesignTokens.secondaryButton(this, theme, "A+");
            plus.setPadding(dp(10), 0, dp(10), 0);
            plus.setOnClickListener(v -> { fontSize[0] = Math.min(26f, fontSize[0] + 1.5f); body.setTextSize(fontSize[0]); });
            hdr.addView(plus, new LinearLayout.LayoutParams(-2, dp(36)));
            View sp2 = new View(this); hdr.addView(sp2, new LinearLayout.LayoutParams(dp(6), 1));
            TextView close = DesignTokens.primaryButton(this, theme, "✕");
            close.setPadding(dp(12), 0, dp(12), 0);
            close.setOnClickListener(v -> dlg.dismiss());
            hdr.addView(close, new LinearLayout.LayoutParams(-2, dp(36)));
            root.addView(hdr, -1, -2);

            ScrollView sv = new ScrollView(this);
            sv.setPadding(0, dp(14), 0, dp(18));
            sv.addView(body);
            root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
            dlg.setContentView(root);
            dlg.show();
        });
    }

    Set<String> saved() { return new TreeSet<>(prefs.getStringSet("saved",Collections.emptySet())); }

    void bookmarks() {
        List<String> list = new ArrayList<>(saved());
        if (list.isEmpty()) { say(t("No bookmarks yet","कोई बुकमार्क नहीं")); return; }
        choose(list, (d, i) -> {
            String url = list.get(i);
            choose(Arrays.asList(
                t("Open bookmark","खोलें"),
                t("Copy link","लिंक कॉपी करें"),
                t("Delete bookmark","हटाएँ")
            ), (d2, j) -> {
                if (j == 0) open(url);
                else if (j == 1) {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("bookmark", url));
                    say(t("Copied link","लिंक कॉपी किया गया"));
                } else if (j == 2) {
                    Set<String> set = saved();
                    set.remove(url);
                    prefs.edit().putStringSet("saved", set).apply();
                    say(t("Bookmark deleted","बुकमार्क हटाया गया"));
                }
            });
        });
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
        tabsButton.setText(""+tabs.size());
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
                if (current != null && current.getUrl() != null) {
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
            case "workflow_studio": startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.workflowsIntent(this, hindi), REQ_COMPOSE_HOST); break;
            case "agent_inbox": startActivityForResult(in.devos.browser.ui.compose.ComposeHostActivity.inboxIntent(this, hindi), REQ_COMPOSE_HOST); break;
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

    @Override public void onBackPressed() {
        if (full!=null) exitVideo();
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
        activeAgentBridge = null;
        in.devos.browser.ui.compose.AgentHostBridge.register(null);
        if(player!=null) player.dialog.dismiss();

        exitVideo();
        stage.removeAllViews();
        for (WebView w: tabs) w.destroy();
        super.onDestroy();
    }
}








