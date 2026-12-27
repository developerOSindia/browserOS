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
    FrameLayout stage;
    EditText address;
    Button tabsButton;
    WebView current;
    ArrayList<WebView> tabs = new ArrayList<>();
    HashSet<WebView> desktopTabs = new HashSet<>();
    HashSet<WebView> pinnedTabs = new HashSet<>();
    java.util.concurrent.ConcurrentHashMap<WebView, String> tabHosts = new java.util.concurrent.ConcurrentHashMap<>();
    ArrayDeque<String> recentlyClosed = new ArrayDeque<>();
    ValueCallback<Uri[]> fileUploadCallback;
    static final int REQ_FILE_UPLOAD = 4102;
    static final int REQ_EXT_ZIP = 4103;
    ExtensionsScreen activeExtScreen;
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
        prefs = getPreferences(0);
        languageFile = new android.util.AtomicFile(new java.io.File(getFilesDir(),"language"));
        hindi = readHindi();
        strict = prefs.getBoolean("strict",false);
        shield = prefs.getBoolean("shield",true);
        popupBlock = prefs.getBoolean("popup_block",true);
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
        root.addView(bar,-1,dp(56));
        shieldButton = action(guest?"private_mode":"shield",GREEN,this::protections);
        bar.addView(shieldButton,dp(48),dp(48));
        address = new EditText(this);
        address.setSingleLine();
        address.setTextSize(15);
        address.setTextColor(theme.text);
        address.setHintTextColor(theme.textMuted);
        address.setSelectAllOnFocus(true);
        address.setInputType(17);
        address.setImeOptions(2);
        address.setBackground(round(theme.surfaceAlt,24));
        address.setPadding(dp(16),0,dp(12),0);
        address.setOnEditorActionListener(this::submit);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(address,new LinearLayout.LayoutParams(0,dp(44),1));
        tabsButton = button("0",this::showTabs);
        tabsButton.setTypeface(Typeface.DEFAULT_BOLD);
        reload = action("reload",theme.text,()->{ if(current!=null) current.reload(); });
        bar.addView(reload,dp(48),dp(48));
        stage = new FrameLayout(this);
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        bottom = new LinearLayout(this);
        root.addView(bottom,-1,dp(58));
        bottom.setElevation(dp(8));
        bottom.setBackgroundColor(theme.surface);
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
        String template = PrivacyEngine.SEARCH_ENGINES[
            Math.max(0, Math.min(PrivacyEngine.SEARCH_ENGINES.length - 1, idx))][1];
        return template.replace("{query}", Uri.encode(query));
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
        stage.removeAllViews();
        address.setText("");
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(16),dp(18),dp(16),dp(14));
        panel.setBackground(new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{guest?theme.homeTopPrivate:theme.homeTop,theme.bg,theme.bg}));
        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER);
        ImageView logo = new ImageView(this);
        logo.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        brand.addView(logo,dp(42),dp(42));
        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(12),0,0,0);
        TextView title = new TextView(this);
        title.setText(guest?t("Private Mode","निजी मोड"):t("browserOS","browserOS"));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(24);
        title.setTextColor(theme.text);
        brandText.addView(title);
        TextView tagline = new TextView(this);
        tagline.setText(guest?t("Isolated session · No history or saved keys","अलग सत्र · कोई इतिहास नहीं"):t("by developerOS · Free Local-First AI Browser","developerOS · लोकल-फ़र्स्ट AI ब्राउज़र"));
        tagline.setTextSize(11);
        tagline.setTextColor(guest?Theme.BRAND_CYAN:theme.textMuted);
        brandText.addView(tagline);
        brand.addView(brandText);
        panel.addView(brand,-1,dp(64));
        EditText search = new EditText(this);
        search.setSingleLine();
        search.setTextSize(16);
        search.setTextColor(theme.text);
        search.setHint(address.getHint());
        search.setHintTextColor(theme.textMuted);
        search.setInputType(17);
        search.setImeOptions(3);
        search.setOnEditorActionListener(this::submit);
        search.setCompoundDrawables(icon("search",Theme.BRAND_RED),null,null,null);
        search.setCompoundDrawablePadding(dp(12));
        search.setPadding(dp(18),0,dp(12),0);
        search.setBackground(round(theme.surface,30));
        search.setElevation(dp(3));
        LinearLayout.LayoutParams box = new LinearLayout.LayoutParams(-1,dp(52));
        box.setMargins(0,dp(10),0,dp(14));
        panel.addView(search,box);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setBackground(round(theme.surface,22));
        grid.setPadding(0,dp(6),0,dp(6));
        panel.addView(grid,-1,-2);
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
        Button status = button(shield?t("🛡 Ads: ","🛡 विज्ञापन: ")+blocked.get()+
            t("  ·  Popups: ","  ·  पॉपअप: ")+popupsBlocked.get():
            t("Ad & popup blocking off (tap to enable)","विज्ञापन व पॉपअप रोकना बंद"),this::protections);
        status.setTextSize(13);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setTextColor(shield?(theme.isDark()?0xff6ee7b7:GREEN):theme.text);
        status.setBackground(round(shield?(theme.isDark()?0xff0d2f24:0xffddf4ea):theme.surface,16));
        LinearLayout.LayoutParams strip = new LinearLayout.LayoutParams(-1,dp(48));
        strip.topMargin = dp(14);
        panel.addView(status,strip);

        // Quick-start guide so the app is self-explanatory on first launch
        LinearLayout guide = new LinearLayout(this);
        guide.setOrientation(LinearLayout.VERTICAL);
        guide.setBackground(round(theme.surface,18));
        guide.setPadding(dp(16),dp(14),dp(16),dp(14));
        TextView gHdr = new TextView(this);
        gHdr.setText(t("Quick Start — How to use browserOS","त्वरित गाइड — कैसे उपयोग करें"));
        gHdr.setTextColor(theme.text);
        gHdr.setTextSize(14);
        gHdr.setTypeface(Typeface.DEFAULT_BOLD);
        guide.addView(gHdr);
        TextView gTxt = new TextView(this);
        gTxt.setText(t(
            "• Local AI: Tap 'Local AI' to download Qwen2.5 0.5B & run on phone.\n" +
            "• Videos: Tap '▶ Player' over web videos for gestures & offline saving.\n" +
            "• Everything else: Tap the Menu button below to see all tools.",
            "• लोकल AI: 'लोकल AI' से Qwen2.5 0.5B डाउनलोड व सेटअप करें।\n" +
            "• वीडियो: किसी भी वेब वीडियो पर '▶ प्लेयर' से चलाएँ व सहेजें।\n" +
            "• सभी टूल्स: नीचे मेन्यू बटन दबाकर सभी सुविधाएँ देखें।"));
        gTxt.setTextColor(theme.textMuted);
        gTxt.setTextSize(12);
        gTxt.setPadding(0,dp(5),0,dp(10));
        guide.addView(gTxt);
        Button explore = button(t("Explore All Features  →","सभी सुविधाएँ देखें  →"),this::menu);
        explore.setTextColor(Color.WHITE);
        explore.setTextSize(13);
        explore.setTypeface(Typeface.DEFAULT_BOLD);
        explore.setBackground(theme.brandGradient(dp(12)));
        guide.addView(explore,-1,dp(42));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1,-2);
        glp.topMargin = dp(12);
        panel.addView(guide,glp);
        bar.setVisibility(View.GONE);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(panel);
        stage.addView(scroll);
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
        panel.addView(row,-1,dp(94));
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
        caption.setTypeface(Typeface.DEFAULT_BOLD);
        caption.setTextSize(12);
        caption.setGravity(Gravity.CENTER);
        caption.setPadding(0,dp(6),0,0);
        box.addView(caption);
        box.setContentDescription(name);
        box.setOnClickListener(v->action.run());
        row.addView(box,new LinearLayout.LayoutParams(0,-1,1));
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
        new AlertDialog.Builder(this).setTitle(t("Language","भाषा"))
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
        stage.addView(w);
        w.onResume();
        address.setText(w.getUrl());
        tabsButton.setText(""+tabs.size());
        w.requestFocus();
    }

    void open(String url) {
        if (current == null) {
            WebView w = new WebView(this);
            tabs.add(w);
            WebSettings settings = w.getSettings();
            settings.setJavaScriptEnabled(!strict);
            settings.setJavaScriptCanOpenWindowsAutomatically(!popupBlock);
            settings.setSupportMultipleWindows(true);
            if (guest) settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
            settings.setDomStorageEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            CookieManager.getInstance().setAcceptThirdPartyCookies(w,false);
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
                    boolean allowSiteAds = !guest && !pageHost.isEmpty() && DevOsDb.get(Browser.this).isAdsAllowed(pageHost);
                    if (shield && !allowSiteAds && req.isForMainFrame() && targetHost != null &&
                        !targetHost.equalsIgnoreCase(pageHost) && Policy.blocked(targetHost)) {
                        blocked.incrementAndGet();
                        popupsBlocked.incrementAndGet();
                        say(t("Blocked ad redirect: ","विज्ञापन रीडायरेक्ट रोका गया: ") + targetHost);
                        return true;
                    }
                    String cleaned = cleanUrl(safe);
                    if (cleaned.equals(raw)) return false;
                    if (req.isForMainFrame()) view.loadUrl(cleaned);
                    return true;
                }
                public void onReceivedSslError(WebView view, SslErrorHandler handler, android.net.http.SslError error) {
                    handler.cancel();
                    if (view == current) say(t("Connection blocked: SSL certificate error","कनेक्शन रोका गया: SSL त्रुटि"));
                }
                public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                    if (!shield || req.isForMainFrame()) return null;
                    String pageHost = tabHosts.getOrDefault(view, "");
                    if (!guest && !pageHost.isEmpty() && DevOsDb.get(Browser.this).isAdsAllowed(pageHost)) return null;
                    try { filters.get(); } catch (Exception e) { android.util.Log.e("DevOS","Filter unavailable",e); }
                    if (Policy.blocked(req.getUrl().getHost())) {
                        blocked.incrementAndGet();
                        return new WebResourceResponse("text/plain","UTF-8",403,"Blocked",
                            Collections.emptyMap(),new java.io.ByteArrayInputStream(new byte[0]));
                    }
                    return null;
                }
                public void onPageFinished(WebView v,String url) {
                    if (url != null) tabHosts.put(v, PrivacyEngine.hostOf(url));
                    if (!guest && url != null && url.startsWith("https://")) {
                        DevOsDb.get(Browser.this).recordVisit(url, v.getTitle());
                    }
                    String pageHost = url == null ? "" : PrivacyEngine.hostOf(url);
                    boolean allowSiteAds = !guest && !pageHost.isEmpty() && DevOsDb.get(Browser.this).isAdsAllowed(pageHost);
                    if (shield && !strict && !allowSiteAds) v.evaluateJavascript(
                        "(function(){" +
                        "if(!document.getElementById('browseros-filter')){" +
                        "let s=document.createElement('style');s.id='browseros-filter';" +
                        "s.textContent='ins.adsbygoogle,.adsbygoogle,[id^=google_ads_iframe],[data-ad-slot],[data-google-query-id]," +
                        ".ad-banner,.ad-slot,.ad-container,.ad-wrapper,.ad-box,.adsbox,.ad-overlay,.sticky-ad,.popup-ad," +
                        ".taboola,.outbrain,.OUTBRAIN,[class*=taboola],[class*=outbrain]," +
                        "iframe[src*=\"doubleclick\"],iframe[src*=\"googlesyndication\"],iframe[src*=\"adservice\"],iframe[src*=\"popads\"],iframe[src*=\"exoclick\"]" +
                        "{display:none!important;visibility:hidden!important}';" +
                        "(document.head||document.documentElement).appendChild(s);}" +
                        (popupBlock ? "window.open=function(){return null;};" : "") +
                        "})()",null);
                    if (url != null && url.startsWith("https://")) {
                        String extJs = ExtensionManager.get(Browser.this).buildInjectionJs(url, guest);
                        if (!extJs.isEmpty()) v.evaluateJavascript(extJs, null);
                    }
                }
                public void onPageStarted(WebView v,String url,Bitmap icon) {
                    if (url != null) tabHosts.put(v, PrivacyEngine.hostOf(url));
                    if (v == current) address.setText(url);
                }
                public void doUpdateVisitedHistory(WebView v,String url,boolean reload) {
                    if (url != null) tabHosts.put(v, PrivacyEngine.hostOf(url));
                    if (v == current) address.setText(url);
                }
            });
            w.setWebChromeClient(new WebChromeClient() {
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
                    if (popupBlock) {
                        popupsBlocked.incrementAndGet();
                        say(t("Popup blocked","पॉपअप रोका गया"));
                        return false;
                    }
                    return false;
                }
                public void onHideCustomView() { exitVideo(); }
                public void onPermissionRequest(PermissionRequest request) {
                    new AlertDialog.Builder(Browser.this)
                        .setTitle(t("Site permission request","वेबसाइट अनुमति"))
                        .setMessage(request.getOrigin().getHost()+"\n"+Arrays.toString(request.getResources()))
                        .setNegativeButton(t("Deny","अस्वीकार"),(d,i)->request.deny())
                        .setPositiveButton(t("Allow","अनुमति दें"),(d,i)->request.grant(request.getResources()))
                        .show();
                }
                public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> cb, FileChooserParams params) {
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
        player=new Player(this,urls,0);
        player.show();
    }

    void mediaLink() {
        EditText link=new EditText(this);
        link.setSingleLine();
        link.setHint("https://…");
        link.setInputType(17);
        new AlertDialog.Builder(this).setTitle(t("Play a video link","वीडियो लिंक चलाएँ")).setView(link)
            .setNegativeButton(t("Cancel","रद्द करें"),null)
            .setPositiveButton(t("Open","खोलें"),(d,i)->openMedia(link.getText().toString().trim())).show();
    }

    void confirm(String url,String mime){confirm(url,mime,null);}
    void confirm(String url,String mime,java.net.URI audio) {
        if(guest && ("video/*".equals(mime) || (url!=null && stream(url)))){
            say(t("Open the video in a regular tab to save it to the library","वीडियो सहेजने के लिए सामान्य टैब में खोलें"));
            return;
        }
        if (url == null || !url.equals(Policy.secure(url))) {
            say(t("HTTPS files only","केवल सुरक्षित लिंक से डाउनलोड करें"));
            return;
        }
        boolean playlist = Uri.parse(url).getPath().toLowerCase(Locale.ROOT).endsWith(".m3u8");
        String name = playlist ? t("HLS • selected source, up to 2 GB. Keep open.","चुना हुआ वीडियो, 2 जीबी तक। ऐप खुला रखें।") : URLUtil.guessFileName(url,null,mime).replaceAll("[^a-zA-Z0-9._-]","_");
        new AlertDialog.Builder(this).setTitle(t("Download file?","फ़ाइल डाउनलोड करें?"))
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


    final String[] keys={"","","",""};
    final String[] models={"","local","gemini-2.5-flash","@cf/meta/llama-3.1-8b-instruct"};
    String account="";
    int provider;
    void ask(){ new Assistant(this).show(); }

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
        player=new Player(this,source,0);
        player.show();
    }

    void files(){
        if(guest){say(t("Open Files from a regular tab","फ़ाइलें सामान्य टैब से खोलें"));return;}
        new DownloadsScreen(this).showFiles();
    }

    void downloads(){
        if(guest){ say(t("Open Downloads from a regular tab","डाउनलोड सामान्य टैब से खोलें"));return; }
        new DownloadsScreen(this).show();
    }

    void choose(List<String> labels, DialogInterface.OnClickListener action) {
        new AlertDialog.Builder(this).setItems(labels.toArray(new String[0]),action).show();
    }

    void openLocalModels() {
        new LocalModelsScreen(this, theme, hindi).show();
    }

    void openUnifiedSearch() {
        new UnifiedSearchScreen(this, theme, hindi, guest, new UnifiedSearchScreen.Listener() {
            @Override public void onOpenUrl(String url) { open(cleanUrl(url)); }
            @Override public void onSearchWeb(String query) { open(searchUrl(query)); }
            @Override public List<String> getOpenTabUrls() {
                List<String> urls = new ArrayList<>();
                for (WebView w : tabs) if (w.getUrl() != null) urls.add(w.getUrl());
                return urls;
            }
        }).show();
    }

    void pickSpace() {
        SharedPreferences bp = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE);
        String[] spaces = {t("Personal","व्यक्तिगत"), t("Work","कार्य"), t("Study","अध्ययन"), t("Research","शोध")};
        int cur = bp.getInt("active_space", 0);
        new AlertDialog.Builder(this)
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
        new AiHubScreen(this, theme, hindi, new AiHubScreen.Listener() {
            @Override public void onOpenAgent() { openAgent(); }
            @Override public void onOpenKnowledge() { openKnowledge(); }
            @Override public void onOpenClassicChat() { ask(); }
            @Override public void onOpenSettings() { openSettings(); }
        }).show();
    }

    void openKnowledge() {
        if (guest) { say(t("Open Knowledge from a regular tab","नॉलेज सामान्य टैब से खोलें")); return; }
        new KnowledgeScreen(this, theme, hindi, this::open).show();
    }

    void openHistory() {
        if (guest) { say(t("History is disabled in private mode","निजी मोड में इतिहास बंद है")); return; }
        new HistoryScreen(this, theme, hindi, this::open).show();
    }

    void openSettings() {
        new SettingsScreen(this, theme, hindi, guest, new SettingsScreen.Listener() {
            @Override public void onThemeChanged() { recreate(); }
            @Override public void onClearBrowsingData() {
                CookieManager.getInstance().removeAllCookies(null);
                CookieManager.getInstance().flush();
            }
        }).show();
    }

    void openAgent() {
        new AgentScreen(this, theme, hindi, guest, new AgentScreen.Bridge() {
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
        }).show();
    }

    void findInPage() {
        if (current == null) return;
        EditText box = new EditText(this);
        box.setSingleLine();
        box.setHint(t("Find on page…","पेज पर खोजें…"));
        new AlertDialog.Builder(this).setTitle(t("Find in page","पेज पर खोजें")).setView(box)
            .setNegativeButton(t("Clear","हटाएँ"),(d,i)->current.clearMatches())
            .setPositiveButton(t("Find","खोजें"),(d,i)->{
                String q = box.getText().toString().trim();
                if (!q.isEmpty()) current.findAllAsync(q);
            }).show();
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
        String jobName = "DevOS-" + System.currentTimeMillis();
        pm.print(jobName, current.createPrintDocumentAdapter(jobName), null);
    }

    void restoreSessionIfEnabled() {
        if (guest) return;
        SharedPreferences bp = getSharedPreferences("devos_browser_prefs", MODE_PRIVATE);
        if (!bp.getBoolean("persist_tabs", true)) return;
        List<DevOsDb.SavedTab> savedTabs = DevOsDb.get(this).loadTabs();
        tabsButton.setText("" + savedTabs.size());
        if (!savedTabs.isEmpty()) {
            // Reopen most recent saved tab lazily on tap from tabs list
            for (DevOsDb.SavedTab st : savedTabs) {
                if (Policy.secure(st.url) != null) recentlyClosed.addLast(st.url);
            }
        }
    }

    void saveSession() {
        if (guest) return;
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
        activeExtScreen = new ExtensionsScreen(this, theme, hindi, guest,
            current == null ? "" : current.getUrl(), new ExtensionsScreen.Listener() {
                @Override public void onImportZip() { pickExtensionZip(); }
                @Override public void onOpenExtensionAction(String extensionId) {
                    if ("browseros.privacy-shield".equals(extensionId)) protections();
                    else if ("browseros.web-clipper".equals(extensionId)) saveArticleOffline();
                    else if ("browseros.developer-tools".equals(extensionId)) new DevToolsScreen(Browser.this, theme, hindi).show();
                }
                @Override public void onExtensionsChanged() {
                    if (current != null) current.reload();
                }
            });
        activeExtScreen.show();
    }

    void openHub() {
        new HubScreen(this, theme, hindi, new HubScreen.Listener() {
            @Override public void onOpenExtensions() { openExtensions(); }
            @Override public void onOpenModels() { openLocalModels(); }
            @Override public void onOpenAgent() { openAgent(); }
            @Override public void onOpenSettings() { openSettings(); }
            @Override public void onOpenDevTools() { new DevToolsScreen(Browser.this, theme, hindi).show(); }
        }).show();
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
            new AlertDialog.Builder(this)
                .setTitle(t("Install ","इंस्टॉल करें: ") + pkg.manifest.name + "?")
                .setMessage(msg.toString().trim())
                .setNegativeButton(t("Cancel","रद्द करें"), null)
                .setPositiveButton(t("Install & Approve","अनुमति दें व इंस्टॉल"), (d, i) -> {
                    try {
                        in.devos.browser.extensions.installer.ExtensionInstaller.InstallResult res =
                            ExtensionManager.get(this).installFromZip(new java.io.ByteArrayInputStream(zipBytes), true);
                        say(t("Installed ","इंस्टॉल हुआ: ") + res.manifest.name + " v" + res.manifest.version);
                        if (activeExtScreen != null) activeExtScreen.refresh();
                        if (current != null) current.reload();
                    } catch (Exception ex) {
                        new AlertDialog.Builder(this)
                            .setTitle(t("Extension Rejected","एक्सटेंशन अस्वीकार"))
                            .setMessage(ex.getMessage() == null ? "Invalid package" : ex.getMessage())
                            .setPositiveButton(t("OK","ठीक है"), null)
                            .show();
                    }
                }).show();
        } catch (Exception e) {
            new AlertDialog.Builder(this)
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
        super.onActivityResult(requestCode, resultCode, data);
    }

    void showTabs() {
        List<String> names = new ArrayList<>();
        names.add(t("+ New tab","+ नया टैब"));
        if (!recentlyClosed.isEmpty()) names.add(t("↺ Reopen: ","↺ फिर खोलें: ") + recentlyClosed.peekFirst());
        for (WebView w : tabs) {
            String prefix = pinnedTabs.contains(w) ? "📌 " : "";
            names.add(prefix + (w.getUrl() == null ? t("Tab","टैब") : w.getUrl()));
        }
        int offset = recentlyClosed.isEmpty() ? 1 : 2;
        choose(names,(d,i)->{
            if (i==0) home();
            else if (offset == 2 && i == 1) open(recentlyClosed.removeFirst());
            else select(tabs.get(i - offset));
        });
    }

    Set<String> saved() { return new TreeSet<>(prefs.getStringSet("saved",Collections.emptySet())); }

    void bookmarks() {
        List<String> list = new ArrayList<>(saved());
        if (list.isEmpty()) say(t("No bookmarks yet","कोई बुकमार्क नहीं"));
        else choose(list,(d,i)->open(list.get(i)));
    }

    void closeTab() {
        WebView old = current;
        if (old == null) return;
        if (old.getUrl() != null && old.getUrl().startsWith("https://")) {
            recentlyClosed.addFirst(old.getUrl());
            while (recentlyClosed.size() > 10) recentlyClosed.removeLast();
        }
        desktopTabs.remove(old);
        pinnedTabs.remove(old);
        tabHosts.remove(old);
        home();
        tabs.remove(old);
        old.destroy();
        tabsButton.setText(""+tabs.size());
    }

    void openOnboarding() {
        new OnboardingScreen(this, theme, hindi, new OnboardingScreen.Listener() {
            @Override public void onOpenLocalModels() { openLocalModels(); }
            @Override public void onOpenAiSettings() { openSettings(); }
        }).show();
    }

    void openHelp() {
        new HelpCenterScreen(this, theme, hindi, this::openOnboarding).show();
    }

    void protections() {
        String host = current == null || current.getUrl() == null ? "" : PrivacyEngine.hostOf(current.getUrl());
        boolean siteAllowed = !guest && !host.isEmpty() && DevOsDb.get(this).isAdsAllowed(host);
        new PrivacyShieldScreen(this, theme, hindi, host, blocked.get(), popupsBlocked.get(),
            shield, popupBlock, strict, siteAllowed, guest, new PrivacyShieldScreen.Callback() {
                @Override public void onApply(boolean nextShield, boolean nextPopup, boolean nextStrict, boolean allowSite) {
                    shield = nextShield;
                    popupBlock = nextPopup;
                    strict = nextStrict;
                    prefs.edit().putBoolean("shield", shield).putBoolean("popup_block", popupBlock).putBoolean("strict", strict).apply();
                    if (!guest && !host.isEmpty()) {
                        DevOsDb.get(Browser.this).setSiteSettings(host, allowSite, -1, desktopTabs.contains(current));
                    }
                    stage.removeView(saveVideo);
                    for (WebView w : tabs) {
                        w.getSettings().setJavaScriptEnabled(!strict);
                        w.getSettings().setJavaScriptCanOpenWindowsAutomatically(!popupBlock);
                        w.reload();
                    }
                    if (current == null) home();
                }
                @Override public void onResetStats() {
                    blocked.set(0);
                    popupsBlocked.set(0);
                    if (current == null) home();
                }
            }).show();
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

    void menuRow(LinearLayout panel, Dialog sheet, String iconName, int color, String title, String desc, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackground(round(theme.surfaceAlt, 12));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(icon(iconName, color));
        iv.setScaleType(ImageView.ScaleType.CENTER);
        iv.setBackground(round((color & 0xffffff) | 0x20000000, 10));
        row.addView(iv, dp(36), dp(36));
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(12), 0, 0, 0);
        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextSize(14);
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        t1.setTextColor(theme.text);
        copy.addView(t1);
        TextView t2 = new TextView(this);
        t2.setText(desc);
        t2.setTextSize(11);
        t2.setTextColor(theme.textMuted);
        copy.addView(t2);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        row.setOnClickListener(v -> { sheet.dismiss(); action.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);
        panel.addView(row, lp);
    }

    void menu() {
        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(round(theme.surface, 24));
        panel.setPadding(dp(14), dp(12), dp(14), dp(18));

        TextView sheetTitle = new TextView(this);
        sheetTitle.setText(t("browserOS — All Features","browserOS — सभी सुविधाएँ"));
        sheetTitle.setTextSize(17);
        sheetTitle.setTypeface(Typeface.DEFAULT_BOLD);
        sheetTitle.setTextColor(theme.text);
        sheetTitle.setPadding(dp(8), dp(4), dp(8), dp(2));
        panel.addView(sheetTitle);

        if (current != null) {
            menuSection(panel, t("This Page", "यह पेज"));
            menuRow(panel, sheet, "play", Theme.BRAND_ORANGE, t("Video Player","वीडियो प्लेयर"),
                t("Open detected video with gestures & save","जेस्चर व डाउनलोड के साथ चलाएँ"), this::video);
            menuRow(panel, sheet, "search", Theme.BRAND_CYAN, t("Find in Page","पेज पर खोजें"),
                t("Search text inside current webpage","इस पेज में शब्द खोजें"), this::findInPage);
            menuRow(panel, sheet, "globe", theme.text, desktopTabs.contains(current)?t("Mobile Site","मोबाइल साइट"):t("Desktop Site","डेस्कटॉप साइट"),
                t("Switch user-agent for this tab","इस टैब का लेआउट बदलें"), this::toggleDesktopMode);
            String url = current.getUrl();
            if (!guest && url != null && Policy.secure(url) != null) {
                menuRow(panel, sheet, "book", GREEN, t("Save Article Offline","लेख ऑफ़लाइन सहेजें"),
                    t("Store text in Knowledge Library (FTS4)","नॉलेज लाइब्रेरी में सहेजें"), this::saveArticleOffline);
                menuRow(panel, sheet, "download", theme.text, t("Print / Save PDF","प्रिंट / PDF सहेजें"),
                    t("Export this webpage as PDF","PDF के रूप में सहेजें"), this::printPdf);
                Set<String> set = saved();
                menuRow(panel, sheet, "bookmark", Theme.BRAND_RED,
                    set.contains(url)?t("Remove Bookmark","बुकमार्क हटाएँ"):t("Save Bookmark","बुकमार्क जोड़ें"),
                    url, () -> {
                        if (!set.add(url)) set.remove(url);
                        prefs.edit().putStringSet("saved",set).apply();
                    });
            }
            menuRow(panel, sheet, "reload", theme.text, t("Reload","फिर लोड करें"),
                t("Refresh current tab","पेज रीफ़्रेश करें"), current::reload);
            menuRow(panel, sheet, "close", Theme.BRAND_RED, t("Close Tab","टैब बंद करें"),
                t("Moves URL to recently closed","हाल ही में बंद सूची में रखें"), this::closeTab);
        }

        menuSection(panel, t("Extensions & Hub", "एक्सटेंशन व हब"));
        menuRow(panel, sheet, "plus", Theme.BRAND_RED, t("Extensions","एक्सटेंशन"),
            t("Dark Mode, Reader, Web Clipper, ZIP import & API matrix","डार्क मोड, रीडर, क्लिपर और ZIP इंस्टॉल"), this::openExtensions);
        menuRow(panel, sheet, "globe", Theme.BRAND_CYAN, t("browserOS Hub","browserOS हब"),
            t("Browse extensions, models, skills, agents & themes","एक्सटेंशन, मॉडल, कौशल और थीम खोजें"), this::openHub);

        menuSection(panel, t("AI & Local Models", "AI और लोकल मॉडल"));
        menuRow(panel, sheet, "assistant", Theme.BRAND_RED, t("Run AI on Phone (Qwen / Llama)","फ़ोन पर AI चलाएँ (Qwen / Llama)"),
            t("Download GGUF models & connect Termux llama-server","मॉडल डाउनलोड करें और चलाएँ"), this::openLocalModels);
        menuRow(panel, sheet, "assistant", Theme.BRAND_ORANGE, t("browserOS AI Workspace","browserOS AI कार्यक्षेत्र"),
            t("Pulse, Studio (8 agents), Skills (11), Dev Tools & Lab","पल्स, स्टूडियो, कौशल और लैब"), this::openAiHub);
        menuRow(panel, sheet, "globe", Theme.BRAND_CYAN, t("browserOS Agent","browserOS एजेंट"),
            t("Autonomous research with permission approvals","अनुमति-आधारित स्वायत्त शोध"), this::openAgent);
        menuRow(panel, sheet, "assistant", GREEN, t("Ask browserOS","browserOS से पूछें"),
            t("Quick offline page search or BYOK chat","त्वरित खोज या अपनी कुंजी से चैट"), this::ask);
        menuRow(panel, sheet, "book", Theme.BRAND_CYAN, t("Knowledge Library","नॉलेज लाइब्रेरी"),
            t("Search saved articles, notes & reports","सहेजे लेख, नोट्स और रिपोर्ट"), this::openKnowledge);
        menuRow(panel, sheet, "plus", theme.text, t("Developer Tools","डेवलपर टूल्स"),
            t("Offline JSON, SHA-256, Base64 & Regex","ऑफ़लाइन डेवलपर उपयोगिताएँ"),
            () -> new DevToolsScreen(this, theme, hindi).show());

        menuSection(panel, t("Browse & Files", "ब्राउज़ और फ़ाइलें"));
        menuRow(panel, sheet, "search", Theme.BRAND_ORANGE, t("browserOS Search","browserOS खोज"),
            t("Search tabs, history, notes & web together","टैब, इतिहास, नोट्स और वेब खोजें"), this::openUnifiedSearch);
        menuRow(panel, sheet, "globe", Theme.BRAND_CYAN, t("browserOS Spaces","browserOS स्पेसेज़"),
            t("Personal, Work, Study or Research context","लॉजिकल कार्यक्षेत्र चुनें"), this::pickSpace);
        menuRow(panel, sheet, "reload", theme.text, t("History","इतिहास"),
            t("Search or clear visited pages","देखे गए पेज देखें या साफ़ करें"), this::openHistory);
        menuRow(panel, sheet, "bookmark", Theme.BRAND_RED, t("Bookmarks","बुकमार्क"),
            t("Open saved HTTPS links","सहेजे गए लिंक खोलें"), this::bookmarks);
        menuRow(panel, sheet, "download", Theme.BRAND_ORANGE, t("Downloads","डाउनलोड"),
            t("Concurrent queue with pause/resume","सक्रिय और पूरे डाउनलोड"), this::downloads);
        menuRow(panel, sheet, "book", GREEN, t("Offline Files","ऑफ़लाइन फ़ाइलें"),
            t("Folders, rename, search & share videos","फ़ोल्डर, नाम बदलें व शेयर करें"), this::files);
        menuRow(panel, sheet, "play", Theme.BRAND_CYAN, t("Play Video Link","वीडियो लिंक चलाएँ"),
            t("Open public MP4 or HLS .m3u8 URL","सीधा वीडियो लिंक चलाएँ"), this::mediaLink);

        menuSection(panel, t("Privacy & Settings", "गोपनीयता और सेटिंग्स"));
        menuRow(panel, sheet, "shield", GREEN, t("Ad & Popup Blocker","विज्ञापन व पॉपअप ब्लॉकर"),
            t("HaGeZi 100k+ rules, popunders, redirects & allowlist","पॉपअप, रीडायरेक्ट व साइट अनुमति"), this::protections);
        menuRow(panel, sheet, "private_mode", Theme.BRAND_CYAN,
            guest?t("End Private Session","निजी सत्र बंद करें"):t("Private Browsing","निजी ब्राउज़िंग"),
            t("Isolated :private process & screenshot lock","अलग प्रक्रिया व स्क्रीनशॉट लॉक"), this::privateMode);
        menuRow(panel, sheet, "menu", Theme.BRAND_ORANGE, t("Settings & Themes","सेटिंग्स और थीम"),
            t("AMOLED/Dark/Light, search engine, AI keys","थीम, सर्च इंजन और API कुंजियाँ"), this::openSettings);
        menuRow(panel, sheet, "globe", theme.text, t("Language (English / हिन्दी)","भाषा (English / हिन्दी)"),
            t("Switch app language anytime","ऐप की भाषा बदलें"), this::language);
        menuRow(panel, sheet, "book", Theme.BRAND_CYAN, t("Help & Getting Started","सहायता व गाइड"),
            t("Plain-language guides & welcome tour","कैसे उपयोग करें — चरणबद्ध गाइड"), this::openHelp);

        // Live searchable filter right at top of menu
        EditText menuSearch = new EditText(this);
        menuSearch.setSingleLine();
        menuSearch.setHint(t("Search features (e.g. qwen, popup, pdf)…","सुविधा खोजें (जैसे qwen, popup, pdf)…"));
        menuSearch.setTextColor(theme.text);
        menuSearch.setHintTextColor(theme.textMuted);
        menuSearch.setTextSize(13);
        menuSearch.setPadding(dp(14), 0, dp(14), 0);
        menuSearch.setBackground(round(theme.surfaceAlt, 12));
        LinearLayout.LayoutParams mslp = new LinearLayout.LayoutParams(-1, dp(42));
        mslp.setMargins(0, dp(8), 0, dp(4));
        panel.addView(menuSearch, 1, mslp);
        menuSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s.toString().trim().toLowerCase(Locale.ROOT);
                for (int i = 2; i < panel.getChildCount(); i++) {
                    View child = panel.getChildAt(i);
                    if (child instanceof LinearLayout) {
                        LinearLayout r = (LinearLayout) child;
                        StringBuilder text = new StringBuilder();
                        collectText(r, text);
                        child.setVisibility(q.isEmpty() || text.toString().toLowerCase(Locale.ROOT).contains(q)
                            ? View.VISIBLE : View.GONE);
                    } else if (child instanceof TextView) {
                        child.setVisibility(q.isEmpty() ? View.VISIBLE : View.GONE);
                    }
                }
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        scroll.addView(panel);
        sheet.setContentView(scroll);
        Window window = sheet.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setLayout(-1, Math.round(getResources().getDisplayMetrics().heightPixels * 0.85f));
        sheet.show();
    }

    void collectText(ViewGroup vg, StringBuilder out) {
        for (int i = 0; i < vg.getChildCount(); i++) {
            View c = vg.getChildAt(i);
            if (c instanceof TextView) out.append(' ').append(((TextView) c).getText());
            else if (c instanceof ViewGroup) collectText((ViewGroup) c, out);
        }
    }

    @Override public void onBackPressed() {
        if (full!=null) exitVideo();
        else if (current == null && guest) finish();
        else if (current == null) super.onBackPressed();
        else if (current.canGoBack()) current.goBack();
        else home();
    }
    @Override protected void onPause() {
        saveSession();
        if(player!=null) player.pause();
        root.removeCallbacks(detect);
        if (current!=null) current.onPause();
        super.onPause();
    }
    @Override protected void onResume() {
        super.onResume();
        applyLanguage();
        root.post(detect);
        if (current!=null) current.onResume();
    }
    @Override protected void onDestroy() {
        if(player!=null) player.dialog.dismiss();

        exitVideo();
        stage.removeAllViews();
        for (WebView w: tabs) w.destroy();
        super.onDestroy();
    }
}








