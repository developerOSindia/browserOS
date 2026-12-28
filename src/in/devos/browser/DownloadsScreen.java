package in.devos.browser;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import java.util.*;

final class DownloadsScreen {
    final Browser browser;
    final Dialog dialog;
    final DownloadLibrary library;
    final LinearLayout rows;
    final TextView summary;
    final Button all,offline;
    static final int ACCENT=0xffc64005;
    final LinkedHashMap<DownloadLibrary.Job,Card> cards=new LinkedHashMap<>();
    boolean savedOnly;
    final LinearLayout fileControls;
    final Button folderFilter;
    final EditText search;
    String folder="";
    String query="";

    DownloadsScreen(Browser browser){
        this.browser=browser;
        library=DownloadLibrary.get(browser);
        dialog=new Dialog(browser,android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout page=new LinearLayout(browser);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16),dp(12),dp(16),dp(12));
        page.setBackgroundColor(0xfff3f6fa);
        LinearLayout bar=new LinearLayout(browser);
        Button close=browser.action("back",Browser.NAVY,dialog::dismiss);
        close.setContentDescription(t("Back","पीछे"));
        bar.addView(close,dp(48),-1);
        TextView title=label(t("Downloads","डाउनलोड"),24,true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(12),0,0,0);
        bar.addView(title,new LinearLayout.LayoutParams(0,-1,1));
        page.addView(bar,-1,dp(54));

        LinearLayout filters=new LinearLayout(browser);
        filters.setBackground(browser.round(0xffe9eef4,12));
        filters.setPadding(dp(4),dp(3),dp(4),dp(3));
        all=browser.button(t("All downloads","सभी डाउनलोड"),()->{savedOnly=false; refresh();});
        offline=browser.button(t("My files","मेरी फ़ाइलें"),()->{savedOnly=true;refresh();});
        filters.addView(all,new LinearLayout.LayoutParams(0,dp(48),1));
        filters.addView(offline,new LinearLayout.LayoutParams(0,dp(48),1));
        page.addView(filters,-1,dp(54));
        fileControls=new LinearLayout(browser);
        fileControls.setGravity(Gravity.CENTER_VERTICAL);
        search=new EditText(browser);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setHint(t("Search saved videos","सहेजे वीडियो खोजें"));
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setPadding(dp(12),0,dp(8),0);
        search.setBackground(browser.round(Color.WHITE,10));
        fileControls.addView(search,new LinearLayout.LayoutParams(0,dp(48),1));
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){query=s.toString().trim();refresh();}
            public void afterTextChanged(android.text.Editable s){}
        });
        folderFilter=browser.button("",this::folders);
        folderFilter.setTextSize(13);
        fileControls.addView(folderFilter,dp(116),dp(48));
        page.addView(fileControls,-1,dp(58));
        summary=label("",14,false);
        summary.setPadding(dp(4),dp(12),dp(4),dp(12));
        page.addView(summary,-1,-2);
        ScrollView scroll=new ScrollView(browser);
        rows=new LinearLayout(browser);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        Button system=browser.button(t("Android Downloads","Android डाउनलोड"),()->{
            try{browser.startActivity(new android.content.Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));}
            catch(android.content.ActivityNotFoundException error){browser.say(t("Open Files to see system downloads","सिस्टम डाउनलोड के लिए फ़ाइलें खोलें"));}
        });
        system.setBackground(browser.round(0xffe9eef4,10));
        page.addView(system,-1,dp(48));
        LinearLayout navigation=new LinearLayout(browser);
        navigation.setPadding(0,dp(4),0,0);
        nav(navigation,"home",t("Home","होम"),()->{dialog.dismiss();browser.home();});
        nav(navigation,"plus",t("Tabs","टैब"),()->{dialog.dismiss();browser.showTabs();});
        nav(navigation,"download",t("Downloads","डाउनलोड"),()->{savedOnly=false;refresh();});
        nav(navigation,"menu",t("Menu","मेन्यू"),()->{dialog.dismiss();browser.menu();});
        page.addView(navigation,-1,dp(61));
        dialog.setContentView(page);
        dialog.setOnDismissListener(d->rows.removeCallbacks(tick));
    }

    void nav(LinearLayout row,String icon,String label,Runnable action){
        Button button=browser.action(icon,"download".equals(icon)?ACCENT:Browser.NAVY,action);
        button.setText(label);
        button.setTextSize(11);
        if("download".equals(icon))button.setBackground(browser.round(0xffffe5d8,14));
        row.addView(button,new LinearLayout.LayoutParams(0,-1,1));
    }

    int dp(int n){return browser.dp(n);}
    String t(String english,String hindi){return browser.t(english,hindi);}
    TextView label(String value,int size,boolean bold){
        TextView text=new TextView(browser);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(Browser.NAVY);
        if(bold)text.setTypeface(Typeface.DEFAULT_BOLD);
        return text;
    }

    void showFiles(){savedOnly=true;show();}
    void show(){dialog.show();refresh();rows.postDelayed(tick,500);}
    final Runnable tick=new Runnable(){
        public void run(){if(dialog.isShowing()){refresh();rows.postDelayed(this,500);}}
    };

    void refresh(){
        fileControls.setVisibility(savedOnly?View.VISIBLE:View.GONE);
        String folderLabel=folder.isEmpty()?t("Folders","फ़ोल्डर"):folder;
        folderFilter.setText(folderLabel+" ▾");
        folderFilter.setSingleLine();
        folderFilter.setEllipsize(android.text.TextUtils.TruncateAt.END);
        selected(all,!savedOnly);
        selected(offline,savedOnly);
        List<DownloadLibrary.Job> jobs=library.list();
        int saved=0,active=0;
        for(DownloadLibrary.Job job:jobs){
            if(job.complete())saved++;
            else if(!job.paused && !job.failed)active++;
        }
        summary.setText(savedOnly ? (saved==0?t("No saved videos yet","अभी कोई सहेजा गया वीडियो नहीं"):saved+t(" available offline"," ऑफ़लाइन उपलब्ध")) :
            jobs.isEmpty()?t("Save a video from the player to get started","शुरू करने के लिए प्लेयर से वीडियो सहेजें"):
            active+t(" active"," सक्रिय")+"  ·  "+saved+t(" saved"," सहेजे गए"));
        if(savedOnly){
            jobs.removeIf(job->!job.complete() || (!folder.isEmpty() && !folder.equals(job.collection)) ||
                !job.displayName.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)));
            if(jobs.isEmpty() && saved>0)summary.setText(t("No matching files","कोई फ़ाइल नहीं मिली"));
            else if(saved>0)summary.setText(jobs.size()+t(" files"," फ़ाइलें"));
        }
        if(!new ArrayList<>(cards.keySet()).equals(jobs)){
            cards.clear();
            rows.removeAllViews();
            for(DownloadLibrary.Job job:jobs)cards.put(job,new Card(job));
        }
        for(Card card:cards.values())card.update();
    }

    void selected(Button b,boolean active){
        b.setTextSize(14);
        b.setTextColor(active?ACCENT:Browser.NAVY);
        b.setBackground(browser.round(active?Color.WHITE:Color.TRANSPARENT,9));
    }

    final class Card {
        final DownloadLibrary.Job job;
        final Button action;
        final TextView detail,name;
        final Button options;
        final ProgressBar progress;
        Card(DownloadLibrary.Job job){
            this.job=job;
            LinearLayout box=new LinearLayout(browser);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(14),dp(12),dp(14),dp(8));
            box.setBackground(browser.round(Color.WHITE,16));
            LinearLayout.LayoutParams margin=new LinearLayout.LayoutParams(-1,-2);
            margin.bottomMargin=dp(10);
            rows.addView(box,margin);
            LinearLayout heading=new LinearLayout(browser);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            ImageView badge=new ImageView(browser);
            badge.setImageDrawable(browser.icon("play",ACCENT));
            badge.setScaleType(ImageView.ScaleType.CENTER);
            badge.setBackground(browser.round(0xffffe6d8,10));
            heading.addView(badge,dp(44),dp(44));
            LinearLayout copy=new LinearLayout(browser);
            copy.setPadding(dp(10),0,0,0);
            copy.setOrientation(LinearLayout.VERTICAL);
            name=label(job.displayName,16,true);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            copy.addView(name);
            detail=label("",13,false);
            detail.setPadding(0,dp(5),0,dp(3));
            copy.addView(detail);
            heading.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
            options=browser.button("⋮",()->fileMenu(job));
            options.setTextSize(22);
            options.setContentDescription(t("File options","फ़ाइल विकल्प"));
            heading.addView(options,dp(48),dp(48));
            box.addView(heading);
            progress=new ProgressBar(browser,null,android.R.attr.progressBarStyleHorizontal);
            progress.setMax(100);
            box.addView(progress,-1,dp(12));
            LinearLayout buttons=new LinearLayout(browser);
            buttons.setGravity(Gravity.END);
            action=browser.button("",()->{
                if(job.complete()){
                    dialog.dismiss();
                    if(browser.player!=null)browser.player.dialog.dismiss();
                    browser.offline(job.file(),job.displayName);
                }else if(job.paused || job.failed)library.resume(job);
                else library.pause(job);
                refresh();
            });
            action.setTextColor(Browser.ORANGE);
            buttons.addView(action,dp(125),dp(48));
            box.addView(buttons);
        }
        void update(){
            boolean done=job.complete();
            name.setText(job.displayName);
            String status=done?t("Available offline","ऑफ़लाइन उपलब्ध") :
                job.failed?t("Interrupted","रुक गया") : job.paused?t("Paused","रुका है"):t("Downloading","डाउनलोड हो रहा है");
            String speedTxt = "";
            if (!done && !job.paused && !job.failed && job.speedBytesPerSec > 0) {
                speedTxt = "  ·  ⚡ " + job.activeThreads + "T · "
                    + android.text.format.Formatter.formatShortFileSize(browser, job.speedBytesPerSec) + "/s";
            }
            detail.setText(status+(done ? "  ·  "+android.text.format.Formatter.formatShortFileSize(browser,job.file().length())+
                (job.collection.isEmpty()?"":"  ·  "+job.collection) : ("  ·  "+job.percent+"%"+speedTxt)));
            progress.setVisibility(done?View.GONE:View.VISIBLE);
            progress.setProgress(job.percent);
            progress.setProgressTintList(android.content.res.ColorStateList.valueOf(job.paused?0xffaf8172:ACCENT));
            action.setTextColor(done||job.paused?Browser.NAVY:Color.WHITE);
            action.setBackground(browser.round(done?0xffedf1f6:job.paused?0xffffe1d1:ACCENT,9));
            action.setText(done?t("▶ Play","▶ चलाएँ"):job.failed?t("Retry","फिर कोशिश करें"):
                job.paused?t("Resume","जारी रखें"):t("Pause","रोकें"));
        }
    }
    void folders(){
        TreeSet<String> names=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for(DownloadLibrary.Job job:library.list())if(job.complete() && !job.collection.isEmpty())names.add(job.collection);
        ArrayList<String> choices=new ArrayList<>(names);
        choices.add(0,t("All folders","सभी फ़ोल्डर"));
        new AlertDialog.Builder(browser).setTitle(t("Folders","फ़ोल्डर"))
            .setItems(choices.toArray(new String[0]),(d,i)->{folder=i==0?"":choices.get(i);refresh();}).show();
    }

    void fileMenu(DownloadLibrary.Job job){
        if(!job.complete()){confirmDelete(job);return;}
        String[] choices={t("Rename","नाम बदलें"),t("Move to folder","फ़ोल्डर में रखें"),
            t("Share","शेयर करें"),t("Delete","मिटाएँ")};
        new AlertDialog.Builder(browser).setTitle(job.displayName).setItems(choices,(d,i)->{
            if(i==0)edit(job,false);
            else if(i==1)edit(job,true);
            else if(i==2)share(job);
            else confirmDelete(job);
        }).show();
    }

    void edit(DownloadLibrary.Job job,boolean move){
        LinearLayout box=new LinearLayout(browser);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22),0,dp(22),0);
        EditText field=new EditText(browser);
        field.setSingleLine();
        String extension="";
        int dot=job.name.lastIndexOf('.');
        if(dot>0)extension=job.name.substring(dot);
        final String suffix=extension;
        String current=job.displayName;
        String stem=!suffix.isEmpty() && current.endsWith(suffix)?current.substring(0,current.length()-suffix.length()):current;
        field.setHint(move?t("Folder name","फ़ोल्डर का नाम"):t("File name","फ़ाइल का नाम"));
        field.setText(move?job.collection:stem);
        field.setSelectAllOnFocus(true);
        box.addView(field);
        AlertDialog edit=new AlertDialog.Builder(browser)
            .setTitle(move?t("Move to folder","फ़ोल्डर में रखें"):t("Rename file","फ़ाइल का नाम बदलें"))
            .setView(box).setNegativeButton(t("Cancel","रद्द करें"),null)
            .setPositiveButton(t("Save","सहेजें"),null).show();
        edit.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=field.getText().toString().trim();
            if(!move && value.isEmpty()){field.setError(t("Enter a name","नाम लिखें"));return;}
            try{
                library.organize(job,move?job.displayName:value+suffix,move?value:job.collection);
                edit.dismiss();
                refresh();
            }catch(java.io.IOException e){field.setError(t("Check the name and try again","नाम जाँचकर फिर कोशिश करें"));}
        });
    }

    void share(DownloadLibrary.Job job){
        if(!job.complete())return;
        try{
            android.net.Uri uri=androidx.core.content.FileProvider.getUriForFile(browser,
                browser.getPackageName()+".savedfiles",job.file(),job.displayName);
            android.content.Intent send=new android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType("video/*")
                .putExtra(android.content.Intent.EXTRA_STREAM,uri)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(android.content.ClipData.newRawUri(job.displayName,uri));
            browser.startActivity(android.content.Intent.createChooser(send,t("Share video","वीडियो शेयर करें")));
        }catch(RuntimeException e){browser.say(t("Could not share file","फ़ाइल शेयर नहीं हो सकी"));}
    }

    void confirmDelete(DownloadLibrary.Job job){
        new AlertDialog.Builder(browser).setTitle(t("Remove download?","डाउनलोड हटाएँ?"))
            .setMessage(job.displayName).setNegativeButton(t("Cancel","रद्द करें"),null)
            .setPositiveButton(t("Remove","हटाएँ"),(d,i)->{
                try{library.delete(job);refresh();}
                catch(java.io.IOException e){browser.say(t("Could not remove file","फ़ाइल नहीं हट सकी"));}
            }).show();
    }
}


