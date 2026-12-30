package in.devos.browser.engine;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java video playback preference helpers and SRT/VTT subtitle parsing & delay shifting.
 */
public final class PlaybackPrefs {
    public static final int[] SEEK_STEPS_SECONDS = {5, 10, 15, 30, 60};
    public static final float[] SPEED_RATES = {
        0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 3.5f, 4f
    };
    public static final String[] SPEED_LABELS = {
        "0.25×", "0.5×", "0.75×", "1×", "1.25×", "1.5×", "1.75×", "2×", "2.5×", "3×", "3.5×", "4×"
    };
    public static final int MAX_DOUBLE_TAP_ACCUM_SEC = 300;
    public static final long MIN_SUBTITLE_DELAY_MS = -30_000L;
    public static final long MAX_SUBTITLE_DELAY_MS = 30_000L;

    private static final Pattern TIMING_PATTERN = Pattern.compile(
        "(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[,.](\\d{3})"
    );

    private PlaybackPrefs() {}

    public static final class SubtitleCue {
        public final long startMs;
        public final long endMs;
        public final String text;

        public SubtitleCue(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
        }
    }

    public static int clampSeekStepSeconds(int raw) {
        int best = 10;
        int bestDist = Integer.MAX_VALUE;
        for (int candidate : SEEK_STEPS_SECONDS) {
            int d = Math.abs(raw - candidate);
            if (d < bestDist) {
                bestDist = d;
                best = candidate;
            }
        }
        return best;
    }

    public static float clampSpeed(float raw) {
        if (Float.isNaN(raw) || Float.isInfinite(raw)) return 1f;
        return Math.max(0.25f, Math.min(4f, Math.round(raw * 100f) / 100f));
    }

    public static String formatSpeedLabel(float raw) {
        float rate = clampSpeed(raw);
        for (int i = 0; i < SPEED_RATES.length; i++) {
            if (Math.abs(rate - SPEED_RATES[i]) < 0.01f) return SPEED_LABELS[i];
        }
        if (Math.abs(rate - Math.rint(rate)) < 0.005f) {
            return Math.round(rate) + "×";
        }
        return String.format(Locale.ROOT, "%.2f", rate).replaceAll("0+$", "").replaceAll("\\.$", "") + "×";
    }

    public static long clampSubtitleDelayMs(long raw) {
        return Math.max(MIN_SUBTITLE_DELAY_MS, Math.min(MAX_SUBTITLE_DELAY_MS, raw));
    }

    public static int accumulateDoubleTapSeek(int prevDeltaSec, int direction, int stepSec) {
        int step = clampSeekStepSeconds(stepSec);
        int dir = direction < 0 ? -1 : 1;
        int next = ((prevDeltaSec * dir) > 0 ? prevDeltaSec : 0) + dir * step;
        return Math.max(-MAX_DOUBLE_TAP_ACCUM_SEC, Math.min(MAX_DOUBLE_TAP_ACCUM_SEC, next));
    }

    public static List<SubtitleCue> parseSrtOrVtt(String rawContent) {
        if (rawContent == null || rawContent.trim().isEmpty()) return Collections.emptyList();
        String cleaned = rawContent.replace("\uFEFF", "").replace("\r\n", "\n").replace("\r", "\n");
        String[] blocks = cleaned.split("\\n\\s*\\n+");
        List<SubtitleCue> cues = new ArrayList<>();
        for (String block : blocks) {
            String trimmed = block.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("WEBVTT") || trimmed.startsWith("NOTE ")
                    || trimmed.equals("NOTE") || trimmed.startsWith("STYLE")) {
                continue;
            }
            String[] lines = trimmed.split("\\n");
            int timingIdx = -1;
            Matcher timing = null;
            for (int i = 0; i < Math.min(lines.length, 3); i++) {
                Matcher m = TIMING_PATTERN.matcher(lines[i]);
                if (m.find()) {
                    timingIdx = i;
                    timing = m;
                    break;
                }
            }
            if (timingIdx < 0 || timing == null) continue;
            long start = toMillis(timing.group(1), timing.group(2), timing.group(3), timing.group(4));
            long end = toMillis(timing.group(5), timing.group(6), timing.group(7), timing.group(8));
            if (start < 0L || end <= start) continue;
            StringBuilder text = new StringBuilder();
            for (int i = timingIdx + 1; i < lines.length; i++) {
                if (text.length() > 0) text.append('\n');
                text.append(lines[i].trim());
            }
            if (text.length() > 0) {
                cues.add(new SubtitleCue(start, end, text.toString()));
            }
        }
        return cues;
    }

    public static List<SubtitleCue> applyDelay(List<SubtitleCue> cues, long delayMs) {
        if (cues == null || cues.isEmpty()) return Collections.emptyList();
        long clamped = clampSubtitleDelayMs(delayMs);
        List<SubtitleCue> shifted = new ArrayList<>(cues.size());
        for (SubtitleCue cue : cues) {
            long s = cue.startMs + clamped;
            long e = cue.endMs + clamped;
            if (e <= 0) continue;
            shifted.add(new SubtitleCue(Math.max(0L, s), e, cue.text));
        }
        return shifted;
    }

    public static String toSrt(List<SubtitleCue> cues) {
        if (cues == null || cues.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int idx = 1;
        for (SubtitleCue cue : cues) {
            sb.append(idx++).append('\n')
                .append(formatSrtTimestamp(cue.startMs)).append(" --> ")
                .append(formatSrtTimestamp(cue.endMs)).append('\n')
                .append(cue.text).append("\n\n");
        }
        return sb.toString();
    }

    public static String formatSrtTimestamp(long ms) {
        long clamped = Math.max(0L, ms);
        long hrs = clamped / 3_600_000L;
        long mins = (clamped % 3_600_000L) / 60_000L;
        long secs = (clamped % 60_000L) / 1000L;
        long millis = clamped % 1000L;
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", hrs, mins, secs, millis);
    }

    private static long toMillis(String hrs, String mins, String secs, String millis) {
        long h = (hrs == null || hrs.isEmpty()) ? 0L : Long.parseLong(hrs);
        long m = Long.parseLong(mins);
        long s = Long.parseLong(secs);
        long ms = Long.parseLong(millis);
        if (m >= 60L || s >= 60L) return -1L;
        return h * 3_600_000L + m * 60_000L + s * 1000L + ms;
    }
}
