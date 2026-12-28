package in.devos.browser.ai;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Manages optional on-device GGUF model files (download with HTTP Range resume,
 * import metadata, storage accounting, SHA-256 verification, delete, and
 * localhost server health checking for llama.cpp / Ollama / LM Studio).
 */
public final class LocalModelManager {
    public static final class DownloadableModel {
        public final String id;
        public final String name;
        public final String filename;
        public final String url;
        public final long sizeMb;
        public final long minRamBudgetMb;
        public final String license;
        public final String descriptionEn;
        public final String descriptionHi;

        public DownloadableModel(String id, String name, String filename, String url,
                                 long sizeMb, long minRamBudgetMb, String license,
                                 String descriptionEn, String descriptionHi) {
            this.id = id;
            this.name = name;
            this.filename = filename;
            this.url = url;
            this.sizeMb = sizeMb;
            this.minRamBudgetMb = minRamBudgetMb;
            this.license = license;
            this.descriptionEn = descriptionEn;
            this.descriptionHi = descriptionHi;
        }

        public String description(boolean hindi) {
            return hindi ? descriptionHi : descriptionEn;
        }
    }

    public static final List<DownloadableModel> CATALOG = Collections.unmodifiableList(Arrays.asList(
        new DownloadableModel(
            "qwen3-0.6b",
            "Qwen3 0.6B Instruct (Q4_K_M)",
            "Qwen3-0.6B-Q4_K_M.gguf",
            "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
            378, 650, "Apache-2.0",
            "Newest ultra-compact Qwen3 for fast agent & chat (EN/HI).",
            "नया हल्का Qwen3 — तेज़ एजेंट और चैट (EN/HI)।"
        ),
        new DownloadableModel(
            "qwen2.5-0.5b",
            "Qwen2.5 0.5B Instruct (Q4_K_M)",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            400, 650, "Apache-2.0",
            "Best starter model for most phones (English & Hindi).",
            "अधिकांश फ़ोन के लिए सबसे हल्का और तेज़ मॉडल (EN/HI)।"
        ),
        new DownloadableModel(
            "smollm2-360m",
            "SmolLM2 360M Instruct (Q4_K_M)",
            "smollm2-360m-instruct-q4_k_m.gguf",
            "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct-GGUF/resolve/main/smollm2-360m-instruct-q4_k_m.gguf",
            270, 500, "Apache-2.0",
            "Ultra-lightweight model for older or low-RAM phones.",
            "कम RAM वाले फ़ोन के लिए सबसे छोटा मॉडल।"
        ),
        new DownloadableModel(
            "qwen3-1.7b",
            "Qwen3 1.7B Instruct (Q4_K_M)",
            "Qwen3-1.7B-Q4_K_M.gguf",
            "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
            1056, 1600, "Apache-2.0",
            "Top compact open-source agentic & tool-calling model (6GB+ RAM).",
            "6GB+ RAM फ़ोन के लिए सर्वश्रेष्ठ एजेंटिक Qwen3 मॉडल।"
        ),
        new DownloadableModel(
            "qwen2.5-1.5b",
            "Qwen2.5 1.5B Instruct (Q4_K_M)",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            1120, 1600, "Apache-2.0",
            "Strong reasoning & tool calling for 6GB+ RAM phones.",
            "6GB+ RAM फ़ोन के लिए बेहतर समझ और शोध।"
        ),
        new DownloadableModel(
            "llama-3.2-1b",
            "Llama 3.2 1B Instruct (Q4_K_M)",
            "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            810, 1300, "Llama 3.2 Community",
            "Balanced speed and quality for summaries and Q&A.",
            "सारांश और प्रश्न-उत्तर के लिए संतुलित मॉडल।"
        ),
        new DownloadableModel(
            "smollm2-1.7b",
            "SmolLM2 1.7B Instruct (Q4_K_M)",
            "smollm2-1.7b-instruct-q4_k_m.gguf",
            "https://huggingface.co/HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF/resolve/main/smollm2-1.7b-instruct-q4_k_m.gguf",
            1007, 1550, "Apache-2.0",
            "Fast, capable on-device writing & chat (HuggingFaceTB).",
            "लेखन और तेज़ चैट के लिए सक्षम मॉडल।"
        ),
        new DownloadableModel(
            "qwen2.5-coder-1.5b",
            "Qwen2.5 Coder 1.5B (Q4_K_M)",
            "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            1066, 1650, "Apache-2.0",
            "Offline coding, debugging, JSON & shell helper.",
            "ऑफ़लाइन कोडिंग, डिबगिंग और JSON सहायक।"
        ),
        new DownloadableModel(
            "deepseek-r1-1.5b",
            "DeepSeek-R1 Distill 1.5B (Q4_K_M)",
            "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            1066, 1650, "MIT",
            "Step-by-step reasoning & math distilled from DeepSeek-R1.",
            "गहरी सोच, तर्क और गणित के लिए DeepSeek-R1।"
        ),
        new DownloadableModel(
            "gemma-2-2b",
            "Gemma 2 2B Instruct (Q4_K_M)",
            "gemma-2-2b-it-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf",
            1629, 2300, "Gemma Terms",
            "Google Gemma 2 — sharp local reasoning & answers.",
            "Google Gemma 2 — सटीक उत्तर और बेहतर समझ।"
        ),
        new DownloadableModel(
            "llama-3.2-3b",
            "Llama 3.2 3B Instruct (Q4_K_M)",
            "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            1926, 2700, "Llama 3.2 Community",
            "Flagship mobile model for 8GB+ RAM devices.",
            "8GB+ RAM फ़ोन के लिए शक्तिशाली Llama 3.2 मॉडल।"
        ),
        new DownloadableModel(
            "qwen2.5-3b",
            "Qwen2.5 3B Instruct (Q4_K_M)",
            "qwen2.5-3b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            2007, 2800, "Apache-2.0",
            "High-quality multilingual (EN/HI) chat & synthesis.",
            "उच्च-गुणवत्ता बहुभाषी (EN/HI) चैट और शोध।"
        ),
        new DownloadableModel(
            "qwen3-4b",
            "Qwen3 4B Instruct (Q4_K_M)",
            "Qwen3-4B-Q4_K_M.gguf",
            "https://huggingface.co/unsloth/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            2382, 3400, "Apache-2.0",
            "Flagship open-source mobile reasoning & agentic tool calling (8GB+ RAM).",
            "8GB+ RAM फ़ोन के लिए शक्तिशाली Qwen3 4B एजेंट मॉडल।"
        ),
        new DownloadableModel(
            "phi-3.5-mini",
            "Phi-3.5 Mini 3.8B (Q4_K_M)",
            "Phi-3.5-mini-instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Phi-3.5-mini-instruct-GGUF/resolve/main/Phi-3.5-mini-instruct-Q4_K_M.gguf",
            2282, 3200, "MIT",
            "Microsoft Phi-3.5 — strong coding & research synthesis.",
            "Microsoft Phi-3.5 — कोडिंग और गहन शोध।"
        )
    ));

    public interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes, int percent);
        void onComplete(File file);
        void onError(String message);
    }

    private final File modelsDir;
    private final Context appContext;

    public LocalModelManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.modelsDir = new File(this.appContext.getFilesDir(), "local-models");
        this.modelsDir.mkdirs();
    }

    public static DownloadableModel findById(String id) {
        if (id == null) return null;
        for (DownloadableModel m : CATALOG) {
            if (m.id.equals(id)) return m;
        }
        return null;
    }

    public String getActiveModelId() {
        return appContext.getSharedPreferences("devos_local_models", Context.MODE_PRIVATE)
                .getString("active_model_id", "");
    }

    public void setActiveModelId(String id) {
        appContext.getSharedPreferences("devos_local_models", Context.MODE_PRIVATE)
                .edit().putString("active_model_id", id == null ? "" : id).apply();
    }

    public DownloadableModel getActiveModel() {
        DownloadableModel m = findById(getActiveModelId());
        return (m != null && isDownloaded(m)) ? m : null;
    }

    public File getModelsDir() {
        return modelsDir;
    }

    public File fileFor(String filename) {
        String safe = filename.replaceAll("[^A-Za-z0-9._-]", "_");
        return new File(modelsDir, safe);
    }

    public File partFor(String filename) {
        return new File(modelsDir, filename.replaceAll("[^A-Za-z0-9._-]", "_") + ".part");
    }

    public boolean isDownloaded(DownloadableModel model) {
        File f = fileFor(model.filename);
        return f.isFile() && f.length() > 1024 * 1024;
    }

    public long partialBytes(DownloadableModel model) {
        File p = partFor(model.filename);
        return p.isFile() ? p.length() : 0L;
    }

    public long totalUsedBytes() {
        long sum = 0;
        File[] files = modelsDir.listFiles();
        if (files != null) {
            for (File f : files) if (f.isFile()) sum += f.length();
        }
        return sum;
    }

    public long freeStorageMb() {
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            return (stat.getAvailableBlocksLong() * stat.getBlockSizeLong()) / (1024L * 1024L);
        } catch (Exception e) {
            return 0;
        }
    }

    public List<File> listInstalledFiles() {
        List<File> out = new ArrayList<>();
        File[] files = modelsDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().endsWith(".gguf")) out.add(f);
            }
        }
        out.sort(Comparator.comparing(File::getName));
        return out;
    }

    public boolean deleteModel(String filename) {
        boolean a = fileFor(filename).delete();
        boolean b = partFor(filename).delete();
        return a || b;
    }

    public void download(DownloadableModel model, AtomicBoolean cancelFlag, ProgressListener listener) {
        new Thread(() -> {
            long freeMb = freeStorageMb();
            if (freeMb > 0 && freeMb < model.sizeMb + 300) {
                listener.onError("Not enough storage (" + freeMb + " MB free, need ~" + (model.sizeMb + 300) + " MB).");
                return;
            }
            File part = partFor(model.filename);
            File target = fileFor(model.filename);
            long existing = part.isFile() ? part.length() : 0L;
            HttpURLConnection conn = null;
            try {
                URL url = new URL(model.url);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(30_000);
                conn.setInstanceFollowRedirects(true);
                if (existing > 0) {
                    conn.setRequestProperty("Range", "bytes=" + existing + "-");
                }
                int code = conn.getResponseCode();
                if (!"https".equalsIgnoreCase(conn.getURL().getProtocol())) {
                    listener.onError("Download blocked: non-HTTPS redirect.");
                    return;
                }
                if (code == 200) {
                    existing = 0;
                } else if (code != 206) {
                    listener.onError("Server returned HTTP " + code);
                    return;
                }
                long contentLen = conn.getContentLengthLong();
                long total = contentLen > 0 ? existing + contentLen : model.sizeMb * 1024L * 1024L;
                long done = existing;
                int lastPct = -1;

                try (InputStream in = conn.getInputStream();
                     RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
                    if (existing == 0) raf.setLength(0);
                    else raf.seek(existing);
                    byte[] buf = new byte[65536];
                    for (int n; (n = in.read(buf)) != -1;) {
                        if (cancelFlag.get()) {
                            listener.onError("Paused. Tap Resume to continue.");
                            return;
                        }
                        raf.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) Math.min(99, (done * 100L) / total) : 0;
                        if (pct != lastPct) {
                            lastPct = pct;
                            listener.onProgress(done, total, pct);
                        }
                    }
                    raf.getFD().sync();
                }
                if (target.exists()) target.delete();
                if (!part.renameTo(target)) {
                    listener.onError("Could not finalize model file.");
                    return;
                }
                listener.onProgress(done, done, 100);
                listener.onComplete(target);
            } catch (Exception e) {
                listener.onError(e.getMessage() == null ? "Download failed" : e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    public static String sha256Short(File file) {
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) != -1;) md.update(buf, 0, n);
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format(Locale.ROOT, "%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return "error";
        }
    }

    /**
     * Tests whether a local llama.cpp / Ollama / LM Studio server is reachable on 127.0.0.1.
     */
    public static String testLocalServer(String baseUrl) {
        HttpURLConnection c = null;
        try {
            String probe = baseUrl.endsWith("/") ? baseUrl + "v1/models" : baseUrl + "/v1/models";
            if (baseUrl.contains("/v1/chat/completions")) {
                probe = baseUrl.replace("/v1/chat/completions", "/v1/models");
            }
            c = (HttpURLConnection) new URL(probe).openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            int code = c.getResponseCode();
            if (code == 200) {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = r.readLine()) != null && sb.length() < 300) sb.append(line);
                    return "ONLINE (HTTP 200)";
                }
            }
            return "HTTP " + code;
        } catch (Exception e) {
            return "Offline (" + (e.getMessage() == null ? "no server" : e.getMessage()) + ")";
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
