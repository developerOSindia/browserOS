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
        public final String expectedSha256;
        public final long expectedSizeBytes;
        public final String sourceUrl;

        public Entry(String name, String family, String params, String quantization,
                     long sizeMb, long minRamBudgetMb, String license, String notes) {
            this(name, family, params, quantization, sizeMb, minRamBudgetMb, license, notes, "", 0L, "");
        }

        public Entry(String name, String family, String params, String quantization,
                     long sizeMb, long minRamBudgetMb, String license, String notes,
                     String expectedSha256, long expectedSizeBytes, String sourceUrl) {
            this.name = name;
            this.family = family;
            this.params = params;
            this.quantization = quantization;
            this.sizeMb = sizeMb;
            this.minRamBudgetMb = minRamBudgetMb;
            this.license = license;
            this.notes = notes;
            this.expectedSha256 = expectedSha256 == null ? "" : expectedSha256;
            this.expectedSizeBytes = Math.max(0L, expectedSizeBytes);
            this.sourceUrl = sourceUrl == null ? "" : sourceUrl;
        }

        public boolean hasExpectedSha256() {
            return ModelDownloadVerifier.isValidSha256Hex(expectedSha256);
        }

        public boolean compatibleWith(DeviceCapabilityManager.Profile profile) {
            return profile.safeModelRamBudgetMb >= minRamBudgetMb &&
                profile.availStorageMb >= (sizeMb + 500L);
        }
    }

    public static final List<Entry> MODELS = Collections.unmodifiableList(Arrays.asList(
        new Entry("SmolLM2 360M Instruct", "SmolLM", "360M", "Q8_0", 369, 650, "Apache-2.0",
            "Fastest lightweight Q8_0 extraction & tagging",
            "48ab3034d0dd401fbc721eb1df3217902fee7dab9078992d66431f09b7750201",
            386404992L,
            "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct-GGUF/resolve/593b5a2e04c8f3e4ee880263f93e0bd2901ad47f/smollm2-360m-instruct-q8_0.gguf"),
        new Entry("Qwen2.5 0.5B Instruct", "Qwen", "0.5B", "Q4_K_M", 469, 700, "Apache-2.0",
            "Compact multilingual assistant (EN/HI)",
            "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
            491400032L,
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf"),
        new Entry("Llama 3.2 1B Instruct", "Llama", "1B", "Q4_K_M", 770, 1300, "Llama 3.2 Community",
            "Balanced summaries & Q&A",
            "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83",
            807694464L,
            "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/067b946cf014b7c697f3654f621d577a3e3afd1c/Llama-3.2-1B-Instruct-Q4_K_M.gguf"),
        new Entry("Qwen2.5 1.5B Instruct", "Qwen", "1.5B", "Q4_K_M", 1066, 1700, "Apache-2.0",
            "Strong tool calling & structured JSON",
            "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
            1117320736L,
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf"),
        new Entry("Gemma 2 2B Instruct", "Gemma", "2B", "Q4_K_M", 1629, 2300, "Gemma Terms",
            "High-quality local reasoning",
            "e0aee85060f168f0f2d8473d7ea41ce2f3230c1bc1374847505ea599288a7787",
            1708582752L,
            "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/855f67caed130e1befc571b52bd181be2e858883/gemma-2-2b-it-Q4_K_M.gguf"),
        new Entry("Llama 3.2 3B Instruct", "Llama", "3B", "Q4_K_M", 1926, 2800, "Llama 3.2 Community",
            "Best for flagship phones",
            "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff",
            2019377696L,
            "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/5ab33fa94d1d04e903623ae72c95d1696f09f9e8/Llama-3.2-3B-Instruct-Q4_K_M.gguf"),
        new Entry("Phi-3.5 Mini Instruct", "Phi", "3.8B", "Q4_K_M", 2282, 3200, "MIT",
            "Strong coding & research synthesis",
            "e4165e3a71af97f1b4820da61079826d8752a2088e313af0c7d346796c38eff5",
            2393232672L,
            "https://huggingface.co/bartowski/Phi-3.5-mini-instruct-GGUF/resolve/6d70da17e749a471ccb62ade694486011a75cda3/Phi-3.5-mini-instruct-Q4_K_M.gguf")
    ));
}
