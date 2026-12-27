package in.devos.browser.ui;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * browserOS Lab experimental feature flags.
 * All experimental flags default to OFF.
 */
public final class LabFlags {
    private static final String PREFS = "browseros_lab_flags";

    public static final String FLAG_LOCAL_SERVER = "lab_local_server";
    public static final String FLAG_DEVICE_MESH = "lab_device_mesh";
    public static final String FLAG_MULTIMODAL = "lab_multimodal";
    public static final String FLAG_OFFLINE_ZIM = "lab_offline_zim";
    public static final String FLAG_FLOW_BUILDER = "lab_flow_builder";

    public static boolean isEnabled(Context context, String flag) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(flag, false);
    }

    public static void toggle(Context context, String flag) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        p.edit().putBoolean(flag, !p.getBoolean(flag, false)).apply();
    }
}
