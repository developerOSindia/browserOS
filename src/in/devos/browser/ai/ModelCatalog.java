package in.devos.browser.ai;

import java.util.*;

/**
 * Curated catalog of open-weight quantized GGUF model families for on-device evaluation.
 * Weights are never bundled in the base APK; users must explicitly approve any download.
 */
public final class ModelCatalog {
    public static final class Entry {
        public final String name;
        public final String family;
        public final String params;
        public final String quantization;
        public final long sizeMb;
        public final long minRamBudgetMb;
        public final String license;
        public final String notes;

        public Entry(String name, String family, String params, String quantization,
                     long sizeMb, long minRamBudgetMb, String license, String notes) {
            this.name = name;
            this.family = family;
            this.params = params;
            this.quantization = quantization;
            this.sizeMb = sizeMb;
            this.minRamBudgetMb = minRamBudgetMb;
            this.license = license;
            this.notes = notes;
        }

        public boolean compatibleWith(DeviceCapabilityManager.Profile profile) {
            return profile.safeModelRamBudgetMb >= minRamBudgetMb &&
                profile.availStorageMb >= (sizeMb + 500L);
        }
    }

    public static final List<Entry> MODELS = Collections.unmodifiableList(Arrays.asList(
        new Entry("SmolLM2 360M Instruct", "SmolLM", "360M", "Q4_K_M", 270, 550, "Apache-2.0", "Fastest lightweight extraction & tagging"),
        new Entry("Qwen2.5 0.5B Instruct", "Qwen", "0.5B", "Q4_K_M", 400, 700, "Apache-2.0", "Compact multilingual assistant (EN/HI)"),
        new Entry("Llama 3.2 1B Instruct", "Llama", "1B", "Q4_K_M", 810, 1300, "Llama 3.2 Community", "Balanced summaries & Q&A"),
        new Entry("Qwen2.5 1.5B Instruct", "Qwen", "1.5B", "Q4_K_M", 1120, 1700, "Apache-2.0", "Strong tool calling & structured JSON"),
        new Entry("Gemma 2 2B Instruct", "Gemma", "2B", "Q4_K_M", 1630, 2300, "Gemma Terms", "High-quality local reasoning"),
        new Entry("Llama 3.2 3B Instruct", "Llama", "3B", "Q4_K_M", 2020, 2800, "Llama 3.2 Community", "Best for flagship phones"),
        new Entry("Phi-3.5 Mini Instruct", "Phi", "3.8B", "Q4_K_M", 2390, 3200, "MIT", "Strong coding & research synthesis")
    ));
}
