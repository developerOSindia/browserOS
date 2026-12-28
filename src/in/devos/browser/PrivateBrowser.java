package in.devos.browser;

import android.os.Bundle;
import android.webkit.WebView;
import android.view.WindowManager;
import java.io.File;

public final class PrivateBrowser extends Browser {
    private static File profile;

    private static void erase(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) erase(child);
        file.delete();
    }

    @Override public void onCreate(Bundle state) {
        if (profile == null) {
            File data = getDataDir();
            String suffix = "guest_" + java.util.UUID.randomUUID();
            WebView.setDataDirectorySuffix(suffix);
            profile = new File(data,"app_webview_" + suffix);
            new Thread(() -> {
                File[] files = data.listFiles();
                if (files != null) for (File f: files)
                    if (f.getName().startsWith("app_webview_guest_") && !f.equals(profile)) erase(f);
            }).start();
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        super.onCreate(state);
    }

    @Override protected void onDestroy() {
        try {
            android.webkit.CookieManager.getInstance().removeAllCookies(null);
            android.webkit.CookieManager.getInstance().flush();
            android.webkit.WebStorage.getInstance().deleteAllData();
        } catch (Throwable ignored) {}
        if (profile != null && profile.exists()) {
            erase(profile);
        }
        super.onDestroy();
        if (isFinishing()) android.os.Process.killProcess(android.os.Process.myPid());
    }
}
