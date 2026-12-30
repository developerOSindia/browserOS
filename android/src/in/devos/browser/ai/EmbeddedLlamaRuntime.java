package in.devos.browser.ai;

import android.os.ParcelFileDescriptor;
import java.io.File;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import kotlin.Unit;
import org.nehuatl.llamacpp.LlamaContext;

/**
 * Real plug-and-play embedded llama.cpp runtime powered by llamacpp-kotlin (Apache-2.0).
 * Runs standard .gguf models directly inside browserOS on ARM64 Android — no Termux,
 * no local HTTP server, and no shell commands required.
 */
public final class EmbeddedLlamaRuntime implements NativeInferenceRuntime {
    private static final EmbeddedLlamaRuntime INSTANCE = new EmbeddedLlamaRuntime();

    public static EmbeddedLlamaRuntime get() {
        return INSTANCE;
    }

    private final Object lock = new Object();
    private volatile LlamaContext context;
    private volatile String modelPath;
    private volatile long lastLoadMs;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean generating = new AtomicBoolean(false);

    private EmbeddedLlamaRuntime() {}

    @Override
    public BackendType backendType() {
        return BackendType.EMBEDDED_LLAMA_CPP;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public String unavailableReason() {
        return "";
    }

    @Override
    public synchronized boolean loadModel(ModelConfig config) {
        if (config == null || config.modelPath == null) return false;
        File file = new File(config.modelPath);
        if (!file.isFile() || file.length() < 1024 * 1024) return false;
        if (context != null && config.modelPath.equals(modelPath)) return true;

        unload();
        long t0 = System.currentTimeMillis();
        ParcelFileDescriptor pfd = null;
        int detachedFd = -1;
        try {
            pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            detachedFd = pfd.detachFd();
            pfd = null;

            Map<String, Object> params = new LinkedHashMap<>();
            params.put("model", file.toURI().toString());
            params.put("model_fd", detachedFd);
            params.put("n_ctx", config.contextSize);
            params.put("n_batch", Math.min(256, config.contextSize));
            params.put("n_threads", config.threads);
            params.put("n_gpu_layers", 0);
            params.put("use_mmap", true);
            params.put("use_mlock", false);
            params.put("embedding", false);

            LlamaContext created = new LlamaContext(1, params);
            detachedFd = -1; // ownership transferred to native LlamaContext
            synchronized (lock) {
                this.context = created;
                this.modelPath = config.modelPath;
                this.lastLoadMs = Math.max(1L, System.currentTimeMillis() - t0);
            }
            return true;
        } catch (Throwable e) {
            android.util.Log.e("browserOSLlama", "Failed to load model", e);
            if (pfd != null) {
                try { pfd.close(); } catch (Exception ignored) {}
            }
            if (detachedFd >= 0) {
                try { ParcelFileDescriptor.adoptFd(detachedFd).close(); } catch (Exception ignored) {}
            }
            unload();
            return false;
        }
    }

    @Override
    public boolean isModelLoaded() {
        return context != null;
    }

    @Override
    public String loadedModelPath() {
        return modelPath;
    }

    private volatile LlamaContext pendingRelease;

    /** Formats multi-turn chat using the GGUF's embedded template when available, with ChatML fallback. */
    public String formatChat(List<Map<String, Object>> messages) {
        synchronized (lock) {
            LlamaContext ctx = context;
            if (ctx != null && !generating.get()) {
                try {
                    String formatted = ctx.getFormattedChat(messages, "");
                    if (formatted != null && !formatted.trim().isEmpty()) return formatted;
                } catch (Throwable ignored) {}
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> msg : messages) {
            String role = String.valueOf(msg.get("role"));
            String content = String.valueOf(msg.get("content"));
            sb.append("<|im_start|>").append(role).append('\n').append(content).append("<|im_end|>\n");
        }
        sb.append("<|im_start|>assistant\n");
        return sb.toString();
    }

    @Override
    public void generateStream(String prompt, int maxTokens, double temperature, TokenListener listener) {
        if (!generating.compareAndSet(false, true)) {
            if (listener != null) listener.onError("Previous reply is still finishing — please wait a moment.");
            return;
        }
        final LlamaContext ctx;
        synchronized (lock) {
            ctx = this.context;
            if (ctx == null) {
                generating.set(false);
                if (listener != null) listener.onError("No local model loaded yet. Open Local AI Models and tap Use Model.");
                return;
            }
            cancelled.set(false);
        }
        final long startMs = System.currentTimeMillis();
        final long[] firstTokenMs = {-1L};
        final int[] tokenCount = {0};

        ctx.setTokenCallback(token -> {
            if (!cancelled.get() && token != null && !token.isEmpty()) {
                if (firstTokenMs[0] < 0) firstTokenMs[0] = System.currentTimeMillis() - startMs;
                tokenCount[0]++;
                if (listener != null) listener.onToken(token);
            }
            return Unit.INSTANCE;
        });

        try {
            int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("prompt", prompt);
            params.put("n_predict", Math.max(16, Math.min(maxTokens, 1024)));
            params.put("temperature", temperature);
            params.put("top_k", 40);
            params.put("top_p", 0.92);
            params.put("n_threads", threads);
            params.put("emit_partial_completion", true);
            params.put("stop", Arrays.asList("<|im_end|>", "<|eot_id|>", "</s>", "<|end|>"));

            Map<String, Object> result = ctx.completion(params);
            android.util.Log.d("browserOSLlama", "completion result keys=" + (result == null ? "null" : result.keySet()));
            if (result != null && result.get("error") != null) {
                if (listener != null) listener.onError("Engine error: " + result.get("error"));
                return;
            }
            long totalMs = Math.max(1L, System.currentTimeMillis() - startMs);
            if (tokenCount[0] == 0 && result != null) {
                Object rawTxt = result.get("text") != null ? result.get("text") : result.get("content");
                String txt = rawTxt == null ? "" : String.valueOf(rawTxt);
                if (!txt.isEmpty() && listener != null) {
                    listener.onToken(txt);
                    tokenCount[0] = Math.max(1, txt.split("\\s+").length);
                }
            }
            long ttft = firstTokenMs[0] < 0 ? totalMs : firstTokenMs[0];
            if (listener != null) {
                listener.onComplete(new BenchmarkResult(lastLoadMs, ttft, tokenCount[0], totalMs));
            }
        } catch (Throwable e) {
            if (listener != null) {
                listener.onError(cancelled.get() ? "Generation stopped." : ("Inference error: " + e.getMessage()));
            }
        } finally {
            try { ctx.setTokenCallback(null); } catch (Throwable ignored) {}
            LlamaContext deferred = null;
            synchronized (lock) {
                generating.set(false);
                if (pendingRelease == ctx) {
                    deferred = pendingRelease;
                    pendingRelease = null;
                }
                lock.notifyAll();
            }
            if (deferred != null) {
                try { deferred.release(); } catch (Throwable ignored) {}
            }
        }
    }

    @Override
    public void cancel() {
        cancelled.set(true);
        LlamaContext ctx;
        synchronized (lock) {
            ctx = this.context;
        }
        if (ctx != null) {
            try { ctx.stopCompletion(); } catch (Throwable ignored) {}
        }
    }

    @Override
    public synchronized void unload() {
        cancelled.set(true);
        LlamaContext old;
        boolean stillRunning;
        synchronized (lock) {
            old = this.context;
            if (old != null) {
                try { old.stopCompletion(); } catch (Throwable ignored) {}
            }
            long waitEnd = System.currentTimeMillis() + 3000L;
            while (generating.get() && System.currentTimeMillis() < waitEnd) {
                try { lock.wait(100L); } catch (InterruptedException e) { break; }
            }
            stillRunning = generating.get();
            if (stillRunning && old != null) {
                // Defer native release to the generating thread's finally block (prevents native UAF!)
                pendingRelease = old;
            }
            this.context = null;
            this.modelPath = null;
        }
        if (old != null && !stillRunning) {
            try { old.release(); } catch (Throwable ignored) {}
        }
    }
}
