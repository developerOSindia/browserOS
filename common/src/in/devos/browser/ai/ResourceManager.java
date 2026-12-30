package in.devos.browser.ai;

/**
 * Adaptive resource and safety policy engine (pure Java, JVM-testable).
 * Provides Eco, Balanced, and Turbo profiles while ALWAYS enforcing thermal,
 * battery, and memory safety caps regardless of the selected mode.
 */
public final class ResourceManager {
    public enum Mode {
        ECO("Eco", "इको"),
        BALANCED("Balanced", "संतुलित"),
        TURBO("Turbo", "टर्बो");

        public final String labelEn, labelHi;
        Mode(String en, String hi) { this.labelEn = en; this.labelHi = hi; }
        public String label(boolean hindi) { return hindi ? labelHi : labelEn; }
    }

    public static final class Budget {
        public final int maxContextTokens;
        public final int maxThreads;
        public final int maxAgentSteps;
        public final boolean allowInference;
        public final boolean unloadIdleModel;
        public final String reason;

        public Budget(int maxContextTokens, int maxThreads, int maxAgentSteps,
                      boolean allowInference, boolean unloadIdleModel, String reason) {
            this.maxContextTokens = maxContextTokens;
            this.maxThreads = maxThreads;
            this.maxAgentSteps = maxAgentSteps;
            this.allowInference = allowInference;
            this.unloadIdleModel = unloadIdleModel;
            this.reason = reason;
        }
    }

    private ResourceManager() {}

    public static Budget computeBudget(Mode mode, long safeRamBudgetMb, int cpuCores,
                                       int batteryPct, boolean charging, boolean thermallyThrottled,
                                       boolean lowMemory) {
        int safeCores = Math.max(1, cpuCores);

        // Hard safety limits apply in EVERY mode (including TURBO).
        if (lowMemory || safeRamBudgetMb < 400) {
            return new Budget(512, 1, 3, false, true, "Low memory safety limit");
        }
        if (thermallyThrottled) {
            return new Budget(1024, Math.min(2, safeCores), 4, false, true, "Thermal throttling protection");
        }
        if (batteryPct >= 0 && batteryPct <= 15 && !charging) {
            return new Budget(1024, Math.min(2, safeCores), 4, false, true, "Low battery protection (<=15%)");
        }

        int ctx, threads, steps;
        boolean unload;
        if (mode == Mode.ECO) {
            ctx = 1024;
            threads = Math.max(1, safeCores / 4);
            steps = 6;
            unload = true;
        } else if (mode == Mode.TURBO) {
            ctx = safeRamBudgetMb >= 2600 ? 4096 : 2048;
            threads = Math.max(1, safeCores - 1);
            steps = 16;
            unload = false;
        } else {
            // BALANCED
            ctx = safeRamBudgetMb >= 1800 ? 2048 : 1024;
            threads = Math.max(1, safeCores / 2);
            steps = 10;
            unload = true;
        }
        return new Budget(ctx, threads, steps, true, unload, mode.labelEn + " policy active");
    }
}
