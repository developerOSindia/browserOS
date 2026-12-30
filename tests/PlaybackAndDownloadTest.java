package in.devos.browser;

import in.devos.browser.engine.DownloadQueuePolicy;
import in.devos.browser.engine.PlaybackPrefs;
import java.util.*;

/**
 * JVM tests for PlaybackPrefs (seek/speed clamping, SRT/VTT parsing, subtitle delay)
 * and DownloadQueuePolicy (classification, filename safety, duplicates, ETA, storage).
 */
public final class PlaybackAndDownloadTest {
    public static void main(String[] args) {
        testPlaybackClampingAndSeek();
        testSubtitleParsingAndDelay();
        testDownloadPolicy();
        System.out.println("PlaybackAndDownloadTest passed");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void testPlaybackClampingAndSeek() {
        check(PlaybackPrefs.clampSeekStepSeconds(12) == 10, "snap 12->10");
        check(PlaybackPrefs.clampSeekStepSeconds(600) == 60, "cap 600->60");
        check(PlaybackPrefs.clampSeekStepSeconds(1) == 5, "floor 1->5");
        check(PlaybackPrefs.clampSpeed(0.1f) == 0.25f, "floor speed 0.25");
        check(PlaybackPrefs.clampSpeed(9f) == 4f, "cap speed 4.0");
        check(PlaybackPrefs.clampSpeed(Float.NaN) == 1f, "NaN speed -> 1.0");
        check(PlaybackPrefs.accumulateDoubleTapSeek(10, 1, 10) == 20, "accumulate forward");
        check(PlaybackPrefs.accumulateDoubleTapSeek(20, -1, 15) == -15, "switch direction resets");
        check(PlaybackPrefs.accumulateDoubleTapSeek(290, 1, 30) == 300, "capped at +300s");
        check("1×".equals(PlaybackPrefs.formatSpeedLabel(1f)), "format 1x");
        check("1.5×".equals(PlaybackPrefs.formatSpeedLabel(1.5f)), "format 1.5x");
        check("0.25×".equals(PlaybackPrefs.formatSpeedLabel(0.25f)), "format 0.25x");
        check("2×".equals(PlaybackPrefs.formatSpeedLabel(2f)), "format 2x");
    }

    private static void testSubtitleParsingAndDelay() {
        String srt = "1\n00:00:01,500 --> 00:00:04,000\nHello world\nLine two\n\n"
            + "2\n00:00:05,000 --> 00:00:07,250\nSecond cue\n";
        List<PlaybackPrefs.SubtitleCue> cues = PlaybackPrefs.parseSrtOrVtt(srt);
        check(cues.size() == 2, "parsed 2 SRT cues");
        check(cues.get(0).startMs == 1500L && cues.get(0).endMs == 4000L, "SRT timing parsed");
        check(cues.get(0).text.equals("Hello world\nLine two"), "multiline SRT cue preserved");

        String vtt = "WEBVTT\n\nNOTE header comment\n\n00:02.500 --> 00:04.500\nShort VTT\n";
        List<PlaybackPrefs.SubtitleCue> vttCues = PlaybackPrefs.parseSrtOrVtt(vtt);
        check(vttCues.size() == 1 && vttCues.get(0).startMs == 2500L, "VTT mm:ss.mmm parsed");

        List<PlaybackPrefs.SubtitleCue> delayed = PlaybackPrefs.applyDelay(cues, -4500L);
        check(delayed.size() == 1 && delayed.get(0).startMs == 500L && delayed.get(0).endMs == 2750L,
            "negative delay drops expired cue and shifts remaining");
        check(PlaybackPrefs.toSrt(cues).contains("00:00:01,500 --> 00:00:04,000"), "SRT export round-trip");
        check(PlaybackPrefs.parseSrtOrVtt("1\n00:99:99,000 --> 01:00:00,000\nBad\n").isEmpty(), "invalid minute/second cue rejected");
    }

    private static void testDownloadPolicy() {
        check(DownloadQueuePolicy.classify("movie.mkv", "") == DownloadQueuePolicy.Category.VIDEOS, "mkv->videos");
        check(DownloadQueuePolicy.classify("song.opus", "") == DownloadQueuePolicy.Category.MUSIC, "opus->music");
        check(DownloadQueuePolicy.classify("notes.pdf", "") == DownloadQueuePolicy.Category.DOCUMENTS, "pdf->docs");
        check(DownloadQueuePolicy.classify("photo", "image/webp") == DownloadQueuePolicy.Category.IMAGES, "mime->images");
        check(DownloadQueuePolicy.classify("app.apk", "") == DownloadQueuePolicy.Category.APK, "apk->apk");
        check(DownloadQueuePolicy.classify("bundle.tar.gz", "") == DownloadQueuePolicy.Category.ARCHIVES, "gz->archives");
        check(DownloadQueuePolicy.classify("unknown.xyz", "") == DownloadQueuePolicy.Category.OTHER, "xyz->other");

        check("video_1.mp4".equals(DownloadQueuePolicy.sanitizeFilename("../../dir/video 1.mp4")), "path traversal sanitized");
        check("download.bin".equals(DownloadQueuePolicy.sanitizeFilename("job.json")), "reserved filename blocked");
        String unique = DownloadQueuePolicy.suggestUniqueFilename("clip.mp4", Arrays.asList("clip.mp4", "CLIP_1.mp4"));
        check("clip_2.mp4".equals(unique), "case-insensitive duplicate numbering: " + unique);
        check(!DownloadQueuePolicy.hasEnoughStorage(10L * 1024 * 1024, 0L), "low storage rejected");
        check(DownloadQueuePolicy.hasEnoughStorage(200L * 1024 * 1024, 50L * 1024 * 1024), "sufficient storage accepted");
        check(!DownloadQueuePolicy.hasEnoughStorage(1_000_000_000L, Long.MAX_VALUE), "expectedBytes overflow rejected");
        check("2m 0s".equals(DownloadQueuePolicy.formatEta(120_000L, 1_000L)), "ETA formatted");
        check("".equals(DownloadQueuePolicy.formatEta(1000L, 0L)), "zero speed returns empty ETA");
        check("1.5 MB".equals(DownloadQueuePolicy.formatBytes(1536L * 1024L)), "byte size formatted");
    }
}
