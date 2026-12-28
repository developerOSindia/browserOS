package in.devos.browser.ui;

import android.app.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import in.devos.browser.agent.AgentStudio;
import in.devos.browser.agent.SkillRegistry;
import in.devos.browser.ai.LocalModelManager;
import in.devos.browser.extensions.registry.ExtensionRegistry;
import in.devos.browser.extensions.runtime.ExtensionManager;
import java.util.*;

/**
 * browserOS Hub — unified local-first catalog for Extensions, AI Models,
 * AI Skills, Agents, Themes, and Tools. No fake ratings, reviews, or download counts.
 */
public final class HubScreen {
    public interface Listener {
        void onOpenExtensions();
        void onOpenModels();
        void onOpenAgent();
        void onOpenSettings();
        void onOpenDevTools();
    }

    private static final class CatalogItem {
        final String category, title, meta, desc;
        final Runnable action;
        CatalogItem(String category, String title, String meta, String desc, Runnable action) {
            this.category = category;
            this.title = title;
            this.meta = meta;
            this.desc = desc;
            this.action = action;
        }
    }

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final Listener listener;
    private final Dialog dialog;
    private final LinearLayout rows;
    private final List<CatalogItem> allItems = new ArrayList<>();
    private String selectedCategory = "All";
    private String query = "";

    public HubScreen(Activity activity, Theme theme, boolean hindi, Listener listener) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.listener = listener;
        this.dialog = new Dialog(activity, theme.isDark()
            ? android.R.style.Theme_Material_NoActionBar
            : android.R.style.Theme_Material_Light_NoActionBar);

        populateRealCatalog();

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        root.setPadding(dp(14), dp(8), dp(14), dp(12));

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(btn("‹", dialog::dismiss), dp(48), dp(48));
        top.addView(label(t("browserOS Hub", "browserOS हब"), 19, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, -1, dp(52));

        TextView subtitle = label(t("Free · No account · Real metadata only", "निःशुल्क · कोई खाता नहीं"), 12, false);
        subtitle.setTextColor(Theme.BRAND_CYAN);
        subtitle.setPadding(dp(8), 0, dp(8), dp(6));
        root.addView(subtitle);

        EditText search = new EditText(activity);
        search.setSingleLine();
        search.setHint(t("Search extensions, models, skills, agents…", "एक्सटेंशन, मॉडल, कौशल खोजें…"));
        search.setTextColor(theme.text);
        search.setHintTextColor(theme.textMuted);
        search.setPadding(dp(14), 0, dp(14), 0);
        search.setBackground(theme.round(theme.surface, dp(12)));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                refresh();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, dp(44));
        slp.bottomMargin = dp(8);
        root.addView(search, slp);

        HorizontalScrollView chipScroll = new HorizontalScrollView(activity);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(activity);
        String[] cats = {"All", "Extensions", "AI Models", "Skills", "Agents", "Themes", "Tools"};
        for (String cat : cats) {
            Button b = btn(cat, () -> { selectedCategory = cat; refresh(); });
            b.setTextSize(12);
            b.setTextColor(theme.text);
            b.setBackground(theme.round(theme.surface, dp(16)));
            b.setPadding(dp(14), 0, dp(14), 0);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, dp(34));
            clp.rightMargin = dp(6);
            chips.addView(b, clp);
        }
        chipScroll.addView(chips);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.bottomMargin = dp(10);
        root.addView(chipScroll, hlp);

        ScrollView scroll = new ScrollView(activity);
        rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        dialog.setContentView(root);
    }

    private void populateRealCatalog() {
        ExtensionManager em = ExtensionManager.get(activity);
        for (ExtensionRegistry.Record r : em.registry.all()) {
            allItems.add(new CatalogItem("Extensions", r.manifest.name,
                "v" + r.manifest.version + " · " + r.manifest.license + (r.enabled ? " · ON" : " · OFF"),
                r.manifest.description, () -> { dialog.dismiss(); listener.onOpenExtensions(); }));
        }
        for (LocalModelManager.DownloadableModel m : LocalModelManager.CATALOG) {
            allItems.add(new CatalogItem("AI Models", m.name,
                m.sizeMb + " MB · " + m.license,
                m.description(hindi), () -> { dialog.dismiss(); listener.onOpenModels(); }));
        }
        for (SkillRegistry.Skill s : new SkillRegistry().all()) {
            allItems.add(new CatalogItem("Skills", s.name,
                s.allowedTools.size() + " tools · Declarative",
                s.description, () -> { dialog.dismiss(); listener.onOpenAgent(); }));
        }
        for (AgentStudio.Profile p : new AgentStudio().all()) {
            allItems.add(new CatalogItem("Agents", p.name,
                "max " + p.maxSteps + " steps · " + p.allowedTools.size() + " tools",
                p.role, () -> { dialog.dismiss(); listener.onOpenAgent(); }));
        }
        allItems.add(new CatalogItem("Themes", "AMOLED Black", "Built-in · #000000",
            "Pure black developerOS surface theme for OLED displays.", () -> { dialog.dismiss(); listener.onOpenSettings(); }));
        allItems.add(new CatalogItem("Themes", "Graphite Dark", "Built-in · #1B1B1B",
            "High-contrast dark theme with Signal Red & Flame Orange accents.", () -> { dialog.dismiss(); listener.onOpenSettings(); }));
        allItems.add(new CatalogItem("Tools", "Developer Tools", "Built-in · Offline",
            "JSON formatter, SHA-256 hash, Base64 encode/decode & Regex tester.", () -> { dialog.dismiss(); listener.onOpenDevTools(); }));
    }

    public void show() {
        dialog.show();
        refresh();
    }

    private void refresh() {
        rows.removeAllViews();
        for (CatalogItem item : allItems) {
            if (!"All".equals(selectedCategory) && !item.category.equals(selectedCategory)) continue;
            String hay = (item.category + " " + item.title + " " + item.desc).toLowerCase(Locale.ROOT);
            if (!query.isEmpty() && !hay.contains(query)) continue;
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(theme.round(theme.surface, dp(14)));
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            TextView badge = label(item.category.toUpperCase(Locale.ROOT) + "  ·  " + item.meta, 10, true);
            badge.setTextColor(Theme.BRAND_CYAN);
            card.addView(badge);
            card.addView(label(item.title, 15, true));
            TextView desc = label(item.desc, 12, false);
            desc.setTextColor(theme.textMuted);
            desc.setPadding(0, dp(2), 0, 0);
            card.addView(desc);
            card.setOnClickListener(v -> item.action.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            rows.addView(card, lp);
        }
    }

    private TextView label(String s, int sp, boolean bold) {
        TextView v = new TextView(activity);
        v.setText(s);
        v.setTextSize(sp);
        v.setTextColor(theme.text);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private Button btn(String s, Runnable r) {
        Button b = new Button(activity);
        b.setText(s);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setTextColor(theme.text);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private String t(String en, String hi) { return hindi ? hi : en; }
    private int dp(int n) { return Math.round(n * activity.getResources().getDisplayMetrics().density); }
}
