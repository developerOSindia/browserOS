package in.devos.browser.ui;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import in.devos.browser.engine.AccessibilityPrefs;
import in.devos.browser.engine.PageActionHelper;
import java.util.*;

/**
 * Reusable Android TextToSpeech controller with play, pause (true sentence resume),
 * stop, speed control (0.5x-2.0x), installed voice/language selection, and live sentence callbacks.
 * Reports missing TTS engines or unsupported voices honestly.
 */
public final class ReadAloudController {
    public interface Listener {
        void onReady(boolean available, String message);
        void onSentenceChanged(int index, int total, String sentence);
        void onStateChanged(boolean playing, boolean paused);
        void onError(String message);
    }

    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private TextToSpeech tts;
    private boolean ready;
    private boolean playing;
    private boolean paused;
    private float rate = 1.0f;
    private Locale language = Locale.getDefault();
    private List<String> sentences = Collections.emptyList();
    private int currentIndex = 0;

    public ReadAloudController(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        initTts();
    }

    private void initTts() {
        try {
            tts = new TextToSpeech(appContext, status -> {
                if (status != TextToSpeech.SUCCESS) {
                    ready = false;
                    main.post(() -> {
                        if (listener != null) listener.onReady(false, "Text-to-Speech engine unavailable on this device.");
                    });
                    return;
                }
                ready = true;
                tts.setSpeechRate(rate);
                int langRes = tts.setLanguage(language);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {
                        int idx = parseIdx(utteranceId);
                        if (idx >= 0 && idx < sentences.size()) {
                            currentIndex = idx;
                            String s = sentences.get(idx);
                            main.post(() -> {
                                if (listener != null) listener.onSentenceChanged(idx, sentences.size(), s);
                            });
                        }
                    }

                    @Override public void onDone(String utteranceId) {
                        main.post(() -> {
                            if (!playing || paused) return;
                            int next = parseIdx(utteranceId) + 1;
                            if (next < sentences.size()) {
                                speakFrom(next);
                            } else {
                                playing = false;
                                paused = false;
                                currentIndex = 0;
                                if (listener != null) {
                                    listener.onSentenceChanged(-1, sentences.size(), "");
                                    listener.onStateChanged(false, false);
                                }
                            }
                        });
                    }

                    @Override public void onError(String utteranceId) {
                        main.post(() -> {
                            playing = false;
                            paused = false;
                            if (listener != null) {
                                listener.onError("Could not speak this passage with the selected voice.");
                                listener.onStateChanged(false, false);
                            }
                        });
                    }
                });
                String msg = (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED)
                    ? "Selected language voice is missing — install speech data in Android Settings."
                    : "Read Aloud ready";
                main.post(() -> {
                    if (listener != null) listener.onReady(true, msg);
                });
            });
        } catch (Throwable t) {
            ready = false;
            main.post(() -> {
                if (listener != null) listener.onReady(false, "Text-to-Speech unavailable: " + t.getClass().getSimpleName());
            });
        }
    }

    public boolean isReady() { return ready; }
    public boolean isPlaying() { return playing && !paused; }
    public boolean isPaused() { return paused; }

    public void setRate(float newRate) {
        this.rate = AccessibilityPrefs.clampTtsRate(newRate);
        if (ready && tts != null) {
            tts.setSpeechRate(this.rate);
        }
    }

    public String setLanguage(Locale locale) {
        this.language = locale == null ? Locale.getDefault() : locale;
        if (!ready || tts == null) return "TTS engine not ready.";
        int res = tts.setLanguage(this.language);
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            return "Voice for " + this.language.getDisplayLanguage() + " is not installed on this device.";
        }
        return "";
    }

    public List<Voice> listInstalledVoices() {
        if (!ready || tts == null) return Collections.emptyList();
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null) return Collections.emptyList();
            List<Voice> out = new ArrayList<>();
            for (Voice v : voices) {
                if (!v.isNetworkConnectionRequired()) out.add(v);
            }
            out.sort(Comparator.comparing(v -> v.getLocale().toLanguageTag() + " " + v.getName()));
            return out;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public void setVoice(Voice voice) {
        if (ready && tts != null && voice != null) {
            try { tts.setVoice(voice); } catch (Exception ignored) {}
        }
    }

    public void playText(String text) {
        if (!ready || tts == null) {
            if (listener != null) listener.onError("Text-to-Speech is not available on this device.");
            return;
        }
        List<String> split = PageActionHelper.splitIntoSentences(text);
        if (split.isEmpty()) {
            if (listener != null) listener.onError("No readable text available to read aloud.");
            return;
        }
        sentences = split;
        currentIndex = 0;
        playing = true;
        paused = false;
        if (listener != null) listener.onStateChanged(true, false);
        speakFrom(0);
    }

    public void pause() {
        if (!playing || paused) return;
        paused = true;
        if (tts != null) tts.stop();
        if (listener != null) listener.onStateChanged(false, true);
    }

    public void resume() {
        if (!ready || sentences.isEmpty()) return;
        playing = true;
        paused = false;
        if (listener != null) listener.onStateChanged(true, false);
        speakFrom(Math.max(0, Math.min(currentIndex, sentences.size() - 1)));
    }

    public void stop() {
        playing = false;
        paused = false;
        currentIndex = 0;
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) {}
        }
        if (listener != null) {
            listener.onSentenceChanged(-1, sentences.size(), "");
            listener.onStateChanged(false, false);
        }
    }

    public void shutdown() {
        stop();
        if (tts != null) {
            try { tts.shutdown(); } catch (Exception ignored) {}
            tts = null;
        }
        ready = false;
    }

    private void speakFrom(int index) {
        if (tts == null || !ready || index < 0 || index >= sentences.size()) return;
        currentIndex = index;
        Bundle params = new Bundle();
        tts.speak(sentences.get(index), TextToSpeech.QUEUE_FLUSH, params, "utt-" + index);
    }

    private static int parseIdx(String id) {
        if (id == null || !id.startsWith("utt-")) return -1;
        try { return Integer.parseInt(id.substring(4)); } catch (NumberFormatException ignored) { return -1; }
    }
}
