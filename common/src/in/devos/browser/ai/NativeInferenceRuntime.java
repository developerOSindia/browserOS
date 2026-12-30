package in.devos.browser.ai;

/**
 * Contract for embedded or local-server token generation runtimes.
 * Never fabricates output when native libraries (e.g., llama.cpp JNI) are unavailable.
 */
public interface NativeInferenceRuntime {

    enum BackendType {
        EMBEDDED_LLAMA_CPP,
        EMBEDDED_LITERT_LM,
        LOCAL_HTTP_SERVER,
        UNAVAILABLE
    }

    interface TokenListener {
        void onToken(String token);
        void onComplete(BenchmarkResult stats);
        void onError(String message);
    }

    final class ModelConfig {
        public final String modelPath;
        public final int contextSize;
        public final int threads;
        public final boolean useGpu;

        public ModelConfig(String modelPath, int contextSize, int threads, boolean useGpu) {
            this.modelPath = modelPath;
            this.contextSize = Math.max(256, Math.min(contextSize, 32768));
            this.threads = Math.max(1, Math.min(threads, 16));
            this.useGpu = useGpu;
        }
    }

    final class BenchmarkResult {
        public final long loadTimeMs;
        public final long timeToFirstTokenMs;
        public final int generatedTokens;
        public final long totalGenerationMs;
        public final double tokensPerSecond;

        public BenchmarkResult(long loadTimeMs, long timeToFirstTokenMs, int generatedTokens, long totalGenerationMs) {
            this.loadTimeMs = Math.max(0, loadTimeMs);
            this.timeToFirstTokenMs = Math.max(0, timeToFirstTokenMs);
            this.generatedTokens = Math.max(0, generatedTokens);
            this.totalGenerationMs = Math.max(0, totalGenerationMs);
            this.tokensPerSecond = totalGenerationMs > 0
                    ? (this.generatedTokens * 1000.0) / totalGenerationMs
                    : 0.0;
        }
    }

    BackendType backendType();
    boolean isAvailable();
    String unavailableReason();
    boolean loadModel(ModelConfig config);
    boolean isModelLoaded();
    String loadedModelPath();
    void generateStream(String prompt, int maxTokens, double temperature, TokenListener listener);
    void cancel();
    void unload();

    /**
     * Honest fallback implementation used when Android NDK / libllama.so is not bundled
     * in this build. Always reports unavailability instead of pretending to generate tokens.
     */
    final class UnavailableEmbeddedRuntime implements NativeInferenceRuntime {
        private final String reason;

        public UnavailableEmbeddedRuntime() {
            this("Embedded llama.cpp/LiteRT-LM native library is not bundled in this build (Android NDK not installed). Use Termux llama-server on 127.0.0.1:8080, Ollama, or LM Studio.");
        }

        public UnavailableEmbeddedRuntime(String reason) {
            this.reason = reason;
        }

        @Override public BackendType backendType() { return BackendType.UNAVAILABLE; }
        @Override public boolean isAvailable() { return false; }
        @Override public String unavailableReason() { return reason; }
        @Override public boolean loadModel(ModelConfig config) { return false; }
        @Override public boolean isModelLoaded() { return false; }
        @Override public String loadedModelPath() { return null; }

        @Override
        public void generateStream(String prompt, int maxTokens, double temperature, TokenListener listener) {
            if (listener != null) listener.onError(reason);
        }

        @Override public void cancel() {}
        @Override public void unload() {}
    }
}
