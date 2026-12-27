package in.devos.browser.ai;

/**
 * Pure-Java deterministic AI routing engine.
 * Never silently sends private browsing data or local files to a cloud provider.
 */
public final class SmartModelRouter {
    public enum RoutingMode {
        LOCAL_ONLY,
        CLOUD_ONLY,
        MANUAL,
        HYBRID,
        BATTERY_SAVER,
        MAX_PRIVACY
    }

    public enum Target {
        OFFLINE_DETERMINISTIC,
        LOCAL_MODEL,
        CLOUD_MODEL,
        REQUIRE_CLOUD_CONSENT
    }

    public static final class Context {
        public final boolean isPrivateSession;
        public final boolean includesLocalFile;
        public final boolean localModelAvailable;
        public final boolean cloudKeyConfigured;
        public final boolean lowBattery;
        public final boolean thermallyThrottled;
        public final boolean lowMemory;
        public final boolean complexReasoning;

        public Context(boolean isPrivateSession, boolean includesLocalFile, boolean localModelAvailable,
                       boolean cloudKeyConfigured, boolean lowBattery, boolean thermallyThrottled,
                       boolean lowMemory, boolean complexReasoning) {
            this.isPrivateSession = isPrivateSession;
            this.includesLocalFile = includesLocalFile;
            this.localModelAvailable = localModelAvailable;
            this.cloudKeyConfigured = cloudKeyConfigured;
            this.lowBattery = lowBattery;
            this.thermallyThrottled = thermallyThrottled;
            this.lowMemory = lowMemory;
            this.complexReasoning = complexReasoning;
        }
    }

    public static Target route(RoutingMode mode, Context ctx) {
        if (mode == RoutingMode.MAX_PRIVACY || ctx.isPrivateSession) {
            return ctx.localModelAvailable && !ctx.lowMemory ? Target.LOCAL_MODEL : Target.OFFLINE_DETERMINISTIC;
        }
        if (mode == RoutingMode.LOCAL_ONLY) {
            return ctx.localModelAvailable && !ctx.lowMemory ? Target.LOCAL_MODEL : Target.OFFLINE_DETERMINISTIC;
        }
        if (mode == RoutingMode.BATTERY_SAVER) {
            if (ctx.lowBattery || ctx.thermallyThrottled) return Target.OFFLINE_DETERMINISTIC;
            return ctx.localModelAvailable ? Target.LOCAL_MODEL : Target.OFFLINE_DETERMINISTIC;
        }
        if (mode == RoutingMode.CLOUD_ONLY) {
            if (!ctx.cloudKeyConfigured) return Target.OFFLINE_DETERMINISTIC;
            return ctx.includesLocalFile ? Target.REQUIRE_CLOUD_CONSENT : Target.CLOUD_MODEL;
        }
        if (mode == RoutingMode.HYBRID) {
            if (ctx.localModelAvailable && !ctx.lowMemory && !ctx.thermallyThrottled && !ctx.complexReasoning) {
                return Target.LOCAL_MODEL;
            }
            if (ctx.cloudKeyConfigured) {
                return Target.REQUIRE_CLOUD_CONSENT;
            }
            return ctx.localModelAvailable && !ctx.lowMemory ? Target.LOCAL_MODEL : Target.OFFLINE_DETERMINISTIC;
        }
        // MANUAL fallback
        return ctx.cloudKeyConfigured ? Target.CLOUD_MODEL
            : (ctx.localModelAvailable ? Target.LOCAL_MODEL : Target.OFFLINE_DETERMINISTIC);
    }
}
