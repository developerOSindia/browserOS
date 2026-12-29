package in.devos.browser.ai;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;
import in.devos.browser.privacy.PinnedHttpsClient;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Manages optional on-device GGUF model files (pinned HTTPS download with validated HTTP Range
 * resume, SHA-256 verification before atomic replacement, honest integrity tracking, user local
 * imports, storage accounting, delete, and localhost server health checking).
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
        public final String expectedSha256;
        public final long expectedSizeBytes;

        public DownloadableModel(String id, String name, String filename, String url,
                                 long sizeMb, long minRamBudgetMb, String license,
                                 String descriptionEn, String descriptionHi) {
            this(id, name, filename, url, sizeMb, minRamBudgetMb, license,
                descriptionEn, descriptionHi, "", 0L);
        }

        public DownloadableModel(String id, String name, String filename, String url,
                                 long sizeMb, long minRamBudgetMb, String license,
                                 String descriptionEn, String descriptionHi,
                                 String expectedSha256, long expectedSizeBytes) {
            this.id = id;
            this.name = name;
            this.filename = filename;
            this.url = url;
            this.sizeMb = sizeMb;
            this.minRamBudgetMb = minRamBudgetMb;
            this.license = license;
            this.descriptionEn = descriptionEn;
            this.descriptionHi = descriptionHi;
            this.expectedSha256 = expectedSha256 == null ? "" : expectedSha256;
            this.expectedSizeBytes = Math.max(0L, expectedSizeBytes);
        }

        public boolean hasExpectedSha256() {
            return ModelDownloadVerifier.isValidSha256Hex(expectedSha256);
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
            "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/50968a4468ef4233ed78cd7c3de230dd1d61a56b/Qwen3-0.6B-Q4_K_M.gguf",
            378, 650, "Apache-2.0",
            "Newest ultra-compact Qwen3 for fast agent & chat (EN/HI).",
            "नया हल्का Qwen3 — तेज़ एजेंट और चैट (EN/HI)।",
            "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a",
            396705472L
        ),
        new DownloadableModel(
            "qwen2.5-0.5b",
            "Qwen2.5 0.5B Instruct (Q4_K_M)",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            469, 650, "Apache-2.0",
            "Best starter model for most phones (English & Hindi).",
            "अधिकांश फ़ोन के लिए सबसे हल्का और तेज़ मॉडल (EN/HI)।",
            "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
            491400032L
        ),
        // HuggingFaceTB/SmolLM2-360M-Instruct-GGUF only publishes smollm2-360m-instruct-q8_0.gguf
        // (no q4_k_m file upstream), so expectedSha256 is intentionally empty (unverified).
        new DownloadableModel(
            "smollm2-360m",
            "SmolLM2 360M Instruct (Q4_K_M)",
            "smollm2-360m-instruct-q4_k_m.gguf",
            "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct-GGUF/resolve/main/smollm2-360m-instruct-q4_k_m.gguf",
            270, 500, "Apache-2.0",
            "Ultra-lightweight model for older or low-RAM phones.",
            "कम RAM वाले फ़ोन के लिए सबसे छोटा मॉडल।",
            "",
            0L
        ),
        new DownloadableModel(
            "qwen3-1.7b",
            "Qwen3 1.7B Instruct (Q4_K_M)",
            "Qwen3-1.7B-Q4_K_M.gguf",
            "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/d7f544eead698dbd1f15126ef60b45a1e1933222/Qwen3-1.7B-Q4_K_M.gguf",
            1056, 1600, "Apache-2.0",
            "Top compact open-source agentic & tool-calling model (6GB+ RAM).",
            "6GB+ RAM फ़ोन के लिए सर्वश्रेष्ठ एजेंटिक Qwen3 मॉडल।",
            "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897",
            1107409472L
        ),
        new DownloadableModel(
            "qwen2.5-1.5b",
            "Qwen2.5 1.5B Instruct (Q4_K_M)",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            1066, 1600, "Apache-2.0",
            "Strong reasoning & tool calling for 6GB+ RAM phones.",
            "6GB+ RAM फ़ोन के लिए बेहतर समझ और शोध।",
            "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
            1117320736L
        ),
        new DownloadableModel(
            "llama-3.2-1b",
            "Llama 3.2 1B Instruct (Q4_K_M)",
            "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/067b946cf014b7c697f3654f621d577a3e3afd1c/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            770, 1300, "Llama 3.2 Community",
            "Balanced speed and quality for summaries and Q&A.",
            "सारांश और प्रश्न-उत्तर के लिए संतुलित मॉडल।",
            "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83",
            807694464L
        ),
        new DownloadableModel(
            "smollm2-1.7b",
            "SmolLM2 1.7B Instruct (Q4_K_M)",
            "smollm2-1.7b-instruct-q4_k_m.gguf",
            "https://huggingface.co/HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF/resolve/2d4a76a30b4af41ecd395c35725ac11688d4cfe4/smollm2-1.7b-instruct-q4_k_m.gguf",
            1007, 1550, "Apache-2.0",
            "Fast, capable on-device writing & chat (HuggingFaceTB).",
            "लेखन और तेज़ चैट के लिए सक्षम मॉडल।",
            "decd2598bc2c8ed08c19adc3c8fdd461ee19ed5708679d1c54ef54a5a30d4f33",
            1055609536L
        ),
        new DownloadableModel(
            "qwen2.5-coder-1.5b",
            "Qwen2.5 Coder 1.5B (Q4_K_M)",
            "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/f86cb2c1fa58255f8052cc32aeede1b7482d4361/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            1066, 1650, "Apache-2.0",
            "Offline coding, debugging, JSON & shell helper.",
            "ऑफ़लाइन कोडिंग, डिबगिंग और JSON सहायक।",
            "cc324af070c2ecbfd324a30884d2f951a7ff756aba85cb811a6ec436933bb046",
            1117320768L
        ),
        new DownloadableModel(
            "deepseek-r1-1.5b",
            "DeepSeek-R1 Distill 1.5B (Q4_K_M)",
            "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/9cc28b17e86fa2415fcb070f8ee5ec27c965aa61/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            1066, 1650, "MIT",
            "Step-by-step reasoning & math distilled from DeepSeek-R1.",
            "गहरी सोच, तर्क और गणित के लिए DeepSeek-R1।",
            "1741e5b2d062b07acf048bf0d2c514dadf2a48f94e2b4aa0cfe069af3838ee2f",
            1117320800L
        ),
        new DownloadableModel(
            "gemma-2-2b",
            "Gemma 2 2B Instruct (Q4_K_M)",
            "gemma-2-2b-it-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/855f67caed130e1befc571b52bd181be2e858883/gemma-2-2b-it-Q4_K_M.gguf",
            1629, 2300, "Gemma Terms",
            "Google Gemma 2 — sharp local reasoning & answers.",
            "Google Gemma 2 — सटीक उत्तर और बेहतर समझ।",
            "e0aee85060f168f0f2d8473d7ea41ce2f3230c1bc1374847505ea599288a7787",
            1708582752L
        ),
        new DownloadableModel(
            "llama-3.2-3b",
            "Llama 3.2 3B Instruct (Q4_K_M)",
            "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/5ab33fa94d1d04e903623ae72c95d1696f09f9e8/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            1926, 2700, "Llama 3.2 Community",
            "Flagship mobile model for 8GB+ RAM devices.",
            "8GB+ RAM फ़ोन के लिए शक्तिशाली Llama 3.2 मॉडल।",
            "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff",
            2019377696L
        ),
        new DownloadableModel(
            "qwen2.5-3b",
            "Qwen2.5 3B Instruct (Q4_K_M)",
            "qwen2.5-3b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/7dabda4d13d513e3e842b20f0d435c732f172cbe/qwen2.5-3b-instruct-q4_k_m.gguf",
            2007, 2800, "Apache-2.0",
            "High-quality multilingual (EN/HI) chat & synthesis.",
            "उच्च-गुणवत्ता बहुभाषी (EN/HI) चैट और शोध।",
            "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d",
            2104932768L
        ),
        new DownloadableModel(
            "qwen3-4b",
            "Qwen3 4B Instruct (Q4_K_M)",
            "Qwen3-4B-Q4_K_M.gguf",
            "https://huggingface.co/unsloth/Qwen3-4B-GGUF/resolve/22c9fc8a8c7700b76a1789366280a6a5a1ad1120/Qwen3-4B-Q4_K_M.gguf",
            2382, 3400, "Apache-2.0",
            "Flagship open-source mobile reasoning & agentic tool calling (8GB+ RAM).",
            "8GB+ RAM फ़ोन के लिए शक्तिशाली Qwen3 4B एजेंट मॉडल।",
            "f6f851777709861056efcdad3af01da38b31223a3ba26e61a4f8bf3a2195813a",
            2497281312L
        ),
        new DownloadableModel(
            "phi-3.5-mini",
            "Phi-3.5 Mini 3.8B (Q4_K_M)",
            "Phi-3.5-mini-instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Phi-3.5-mini-instruct-GGUF/resolve/6d70da17e749a471ccb62ade694486011a75cda3/Phi-3.5-mini-instruct-Q4_K_M.gguf",
            2282, 3200, "MIT",
            "Microsoft Phi-3.5 — strong coding & research synthesis.",
            "Microsoft Phi-3.5 — कोडिंग और गहन शोध।",
            "e4165e3a71af97f1b4820da61079826d8752a2088e313af0c7d346796c38eff5",
            2393232672L
        )
    ));

    public interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes, int percent);
        void onComplete(File file);
        default void onCompleteWithStatus(File file, ModelDownloadVerifier.IntegrityResult result) {
            onComplete(file);
        }
        void onError(String message);
    }

    private final File modelsDir;
    private final Context appContext;
    private final PinnedHttpsClient.DnsResolver dnsResolver;
    private final PinnedHttpsClient.ConnectionOpener connectionOpener;

    public LocalModelManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.modelsDir = new File(this.appContext.getFilesDir(), "local-models");
        this.modelsDir.mkdirs();
        this.dnsResolver = null;
        this.connectionOpener = null;
    }

    /** Testing seam allowing deterministic DNS/connection injection without weakening production defaults. */
    LocalModelManager(Context context, File modelsDir,
                      PinnedHttpsClient.DnsResolver dnsResolver,
                      PinnedHttpsClient.ConnectionOpener connectionOpener) {
        this.appContext = context.getApplicationContext();
        this.modelsDir = modelsDir;
        this.modelsDir.mkdirs();
        this.dnsResolver = dnsResolver;
        this.connectionOpener = connectionOpener;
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

    public ModelDownloadVerifier.IntegrityRecord integrityRecord(DownloadableModel model) {
        if (model == null) return null;
        File f = fileFor(model.filename);
        if (!f.isFile()) return null;
        return ModelDownloadVerifier.IntegrityRecord.load(ModelDownloadVerifier.integrityFileFor(f));
    }

    public boolean isVerified(DownloadableModel model) {
        if (model == null || !model.hasExpectedSha256()) return false;
        File f = fileFor(model.filename);
        if (!f.isFile()) return false;
        ModelDownloadVerifier.IntegrityRecord rec =
            ModelDownloadVerifier.IntegrityRecord.load(ModelDownloadVerifier.integrityFileFor(f));
        return rec != null && rec.status == ModelDownloadVerifier.IntegrityStatus.VERIFIED
            && rec.matchesTarget(f, model.expectedSha256);
    }

    public String integritySummary(DownloadableModel model) {
        if (model == null) return "Unknown";
        File f = fileFor(model.filename);
        if (!f.isFile()) {
            return model.hasExpectedSha256() ? "SHA-256 pinned" : "No trusted SHA-256";
        }
        ModelDownloadVerifier.IntegrityRecord rec =
            ModelDownloadVerifier.IntegrityRecord.load(ModelDownloadVerifier.integrityFileFor(f));
        if (rec == null) return "Unverified (legacy file)";
        if (rec.status == ModelDownloadVerifier.IntegrityStatus.VERIFIED
                && rec.matchesTarget(f, model.expectedSha256)) {
            return "Verified (SHA-256)";
        }
        if (rec.status == ModelDownloadVerifier.IntegrityStatus.USER_IMPORTED) {
            return "User-imported (not catalog-verified)";
        }
        return "Unverified";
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
        File target = fileFor(filename);
        File part = partFor(filename);
        boolean a = target.delete();
        boolean b = part.delete();
        ModelDownloadVerifier.deleteQuietly(ModelDownloadVerifier.metaFileFor(part));
        ModelDownloadVerifier.deleteQuietly(ModelDownloadVerifier.integrityFileFor(target));
        ModelDownloadVerifier.deleteQuietly(ModelDownloadVerifier.backupFileFor(target));
        ModelDownloadVerifier.deleteQuietly(
            new File(target.getParentFile(), ModelDownloadVerifier.integrityFileFor(target).getName() + ".bak"));
        return a || b;
    }

    /**
     * Imports a user-selected local model file cleanly via a temp copy and {@link ModelDownloadVerifier}.
     * Labeled USER_IMPORTED when no catalog SHA-256 is supplied; never overwrites a verified target
     * with an unverified or mismatched file.
     */
    public ModelDownloadVerifier.IntegrityResult importLocalFile(
            File sourceFile, String targetFilename, String expectedSha256) {
        if (sourceFile == null || !sourceFile.isFile()) {
            return new ModelDownloadVerifier.IntegrityResult(
                ModelDownloadVerifier.IntegrityStatus.FAILED, "", "", 0L, false, false,
                "Selected file does not exist");
        }
        File target = fileFor(targetFilename);
        File staging = partFor(targetFilename + ".import");
        File meta = ModelDownloadVerifier.metaFileFor(staging);
        try (InputStream in = new BufferedInputStream(new FileInputStream(sourceFile), 65536);
             FileOutputStream out = new FileOutputStream(staging)) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) != -1;) {
                out.write(buf, 0, n);
            }
            out.flush();
            out.getFD().sync();
        } catch (IOException e) {
            ModelDownloadVerifier.deleteQuietly(staging);
            return new ModelDownloadVerifier.IntegrityResult(
                ModelDownloadVerifier.IntegrityStatus.FAILED, "", "", 0L, false, false,
                "Could not copy selected file: " + e.getMessage());
        }
        return ModelDownloadVerifier.finalizeDownload(
            staging, target, meta, expectedSha256, 0L, "local-import", false, true);
    }

    public void download(DownloadableModel model, AtomicBoolean cancelFlag, ProgressListener listener) {
        download(model, false, cancelFlag, listener);
    }

    public void download(DownloadableModel model, boolean allowUnverified,
                         AtomicBoolean cancelFlag, ProgressListener listener) {
        new Thread(() -> {
            long estTotal = model.expectedSizeBytes > 0L ? model.expectedSizeBytes : model.sizeMb * 1024L * 1024L;
            long reqMb = Math.max(model.sizeMb, estTotal / (1024L * 1024L));
            long freeMb = freeStorageMb();
            if (freeMb > 0 && freeMb < reqMb + 300) {
                listener.onError("Not enough storage (" + freeMb + " MB free, need ~" + (reqMb + 300) + " MB).");
                return;
            }
            File part = partFor(model.filename);
            File target = fileFor(model.filename);
            int[] lastPct = new int[]{-1};
            ModelDownloadVerifier.IntegrityResult result = ModelDownloadVerifier.downloadAndVerify(
                model.url,
                model.expectedSha256,
                model.expectedSizeBytes,
                part,
                target,
                allowUnverified,
                ModelDownloadVerifier.DEFAULT_CONNECT_TIMEOUT_MS,
                ModelDownloadVerifier.DEFAULT_READ_TIMEOUT_MS,
                ModelDownloadVerifier.MAX_REDIRECTS,
                dnsResolver,
                null,
                connectionOpener,
                new ModelDownloadVerifier.ProgressCallback() {
                    @Override
                    public void onProgress(long downloadedBytes, long totalBytes) {
                        long effective = totalBytes > 0L ? totalBytes : estTotal;
                        int pct = effective > 0L ? (int) Math.min(99, (downloadedBytes * 100L) / effective) : 0;
                        if (pct != lastPct[0]) {
                            lastPct[0] = pct;
                            listener.onProgress(downloadedBytes, effective, pct);
                        }
                    }

                    @Override
                    public boolean isCancelled() {
                        return cancelFlag != null && cancelFlag.get();
                    }
                }
            );
            if (result.cancelled) {
                listener.onError("Paused. Tap Resume to continue.");
                return;
            }
            if (result.promoted) {
                listener.onProgress(result.actualBytes, result.actualBytes, 100);
                listener.onCompleteWithStatus(target, result);
            } else {
                listener.onError(result.message.isEmpty() ? "Download failed" : result.message);
            }
        }).start();
    }

    public static String sha256Short(File file) {
        return ModelDownloadVerifier.computeSha256Short(file);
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
