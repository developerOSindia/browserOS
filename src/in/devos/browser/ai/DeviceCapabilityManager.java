package in.devos.browser.ai;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.os.StatFs;
import java.util.*;

/**
 * Inspects real device hardware, memory, storage, battery, thermal, and network state
 * to produce honest local-AI compatibility profiles and dynamic model recommendations.
 */
public final class DeviceCapabilityManager {
    public static final class Profile {
        public final long totalRamMb;
        public final long availRamMb;
        public final int memoryClassMb;
        public final boolean lowMemory;
        public final String cpuAbi;
        public final int cpuCores;
        public final long availStorageMb;
        public final int apiLevel;
        public final int batteryPct;
        public final boolean charging;
        public final int thermalStatus;
        public final boolean networkOnline;
        public final long safeModelRamBudgetMb;

        Profile(long totalRamMb, long availRamMb, int memoryClassMb, boolean lowMemory,
                String cpuAbi, int cpuCores, long availStorageMb, int apiLevel,
                int batteryPct, boolean charging, int thermalStatus, boolean networkOnline) {
            this.totalRamMb = totalRamMb;
            this.availRamMb = availRamMb;
            this.memoryClassMb = memoryClassMb;
            this.lowMemory = lowMemory;
            this.cpuAbi = cpuAbi;
            this.cpuCores = cpuCores;
            this.availStorageMb = availStorageMb;
            this.apiLevel = apiLevel;
            this.batteryPct = batteryPct;
            this.charging = charging;
            this.thermalStatus = thermalStatus;
            this.networkOnline = networkOnline;
            // Reserve ~1.4 GB for Android + WebView + DevOS UI
            long usable = Math.max(0L, availRamMb - 1400L);
            this.safeModelRamBudgetMb = Math.min(usable, totalRamMb / 2L);
        }

        public String recommendedTier() {
            if (lowMemory || safeModelRamBudgetMb < 600) return "Cloud or external local server (insufficient free RAM)";
            if (safeModelRamBudgetMb < 1400) return "Ultra-compact quantized models (~0.3B–0.5B Q4)";
            if (safeModelRamBudgetMb < 2600) return "Small quantized models (~1B–2B Q4)";
            return "Mid-size quantized models (~3B–4B Q4)";
        }

        public boolean isThermallyThrottled() {
            return thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE;
        }

        public String summaryText(boolean hindi) {
            String thermal = thermalStatus == PowerManager.THERMAL_STATUS_NONE ? (hindi ? "सामान्य" : "Normal")
                : (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ? (hindi ? "उच्च" : "High") : (hindi ? "हल्का गर्म" : "Warm"));
            return (hindi ? "RAM: " : "RAM: ") + availRamMb + " / " + totalRamMb + " MB free\n" +
                (hindi ? "मॉडल RAM बजट: " : "Safe model RAM budget: ") + safeModelRamBudgetMb + " MB\n" +
                "Memory class: " + memoryClassMb + " MB" + (lowMemory ? " (LOW)" : "") + "\n" +
                "CPU: " + cpuAbi + " · " + cpuCores + " cores\n" +
                (hindi ? "स्टोरेज खाली: " : "Free storage: ") + availStorageMb + " MB\n" +
                "Android API: " + apiLevel + "\n" +
                (hindi ? "बैटरी: " : "Battery: ") + batteryPct + "%" + (charging ? (hindi ? " (चार्ज हो रहा है)" : " (Charging)") : "") + "\n" +
                (hindi ? "तापमान स्थिति: " : "Thermal: ") + thermal + "\n" +
                (hindi ? "नेटवर्क: " : "Network: ") + (networkOnline ? (hindi ? "ऑनलाइन" : "Online") : (hindi ? "ऑफ़लाइन" : "Offline")) + "\n\n" +
                (hindi ? "सिफारिश: " : "Recommendation: ") + recommendedTier();
        }
    }

    private DeviceCapabilityManager() {}

    public static Profile inspect(Context context) {
        ActivityManager am = context.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        long totalRam = 0, availRam = 0;
        int memClass = 0;
        boolean lowMem = false;
        if (am != null) {
            am.getMemoryInfo(mi);
            totalRam = mi.totalMem / (1024L * 1024L);
            availRam = mi.availMem / (1024L * 1024L);
            memClass = am.getMemoryClass();
            lowMem = mi.lowMemory;
        }
        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown";
        int cores = Runtime.getRuntime().availableProcessors();
        long availStorage = 0;
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            availStorage = (stat.getAvailableBlocksLong() * stat.getBlockSizeLong()) / (1024L * 1024L);
        } catch (Exception ignored) {}

        int batteryPct = -1;
        boolean charging = false;
        try {
            Intent bi = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bi != null) {
                int level = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = bi.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                if (level >= 0 && scale > 0) batteryPct = Math.round(level * 100f / scale);
                int status = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
            }
        } catch (Exception ignored) {}

        int thermal = PowerManager.THERMAL_STATUS_NONE;
        if (Build.VERSION.SDK_INT >= 29) {
            PowerManager pm = context.getSystemService(PowerManager.class);
            if (pm != null) thermal = pm.getCurrentThermalStatus();
        }

        boolean online = false;
        try {
            ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
            if (cm != null) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
                online = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            }
        } catch (Exception ignored) {}

        return new Profile(totalRam, availRam, memClass, lowMem, abi, cores,
            availStorage, Build.VERSION.SDK_INT, batteryPct, charging, thermal, online);
    }
}
