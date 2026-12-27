# DevOS Browser 0.7

Experimental Android 10+ browser based on Android System WebView. The browser UI and compass artwork are original. No UC or Brave binaries or services are bundled. Android provides rendering, codecs and the system download manager.

## Build and verify

Use JDK 17, Gradle 8.13, Android SDK Platform 36 and Build Tools 35.0.1. Set ANDROID_HOME to the SDK directory.

    sh test.sh
    sh build.sh
    adb install -r build/DevOS.apk

The app ID is in.devos.browser. The build script creates a local test key with a known password. Keep build/ private. Use a separate secure release signing setup before distribution.

## Browsing

Choose Language (भाषा) on Home or in the bottom menu to switch between English and Hindi. The choice persists across regular and private sessions. Websites, Android system screens and filenames retain their own language. Select the search box to enter a URL or search DuckDuckGo. Tap the tab count to switch tabs or start another. Home offers bookmarks, Android Downloads, private browsing, language selection and direct links to YouTube, Wikipedia and Google News India. Browser controls use Hindi or English. Website content and system dialogs use their own languages. Tabs are in memory.

## Video

Tap Save over a visible HTML5 video or use Menu → Download video. Exit fullscreen to use the menu. When several sources are present, choose a URL and confirm the host and file. Android DownloadManager handles ordinary HTTPS files, including public MP4s. No session cookies are attached. Authentication, expired links or server restrictions can cause a failed or incorrect download.

Direct .m3u8 URLs exposed by the page can be saved as .ts files for unencrypted on-demand MPEG-TS playlists. The in-app transfer picks the highest advertised bandwidth, requires same-authority HTTPS segments and rejects redirects. Keep the activity open. Limits include 4,000 segments and 2 GiB. Failures attempt to delete the pending output. Live streams, encryption, separate audio, fMP4, DASH, blob video, embedded cross-origin frames and protected players are unsupported. The YouTube shortcut is for browsing. The overlay relies on JavaScript and can miss some layouts.

## Privacy and scope

The only requested permission is INTERNET. Search queries go to DuckDuckGo. Sites receive WebView requests. Regular tabs share cookies and site data. Bookmarks persist locally. Android receives direct file URLs and stores downloads in shared storage. No analytics SDK is included.

The app upgrades ordinary HTTP navigation to HTTPS and disables mixed content and third-party cookies. Tap the top-left button for filtering and optional script blocking. These settings apply to all tabs in that mode and reload them. Disabling scripts reduces script-based tracking but can break video and interactive pages. There is no comprehensive fingerprint randomization. The request count is per activity. WebView interception only covers certain subrequests. First-party ads, redirects and other traffic may evade it. A small CSS rule hides common ad containers. Filtering may break sites.

Private browsing uses a separate process with a unique WebView data directory and screenshot blocking. Exit from Private Home or its menu. Android may retain files on disk until the next private session, when old guest directories are removed on a best-effort basis. Leaving the app in the background does not close the session. Private settings and downloaded files persist. This does not anonymize network traffic. No VPN, device sync, wallet, rewards or cloud service is included.

## Licensing

Original DevOS code is MIT licensed. assets/light.txt is the separate, unmodified HaGeZi Multi LIGHT list, version 2026.1227.1509.36, distributed under GPLv3 with its license in assets/FILTER-LICENSE.txt. The static snapshot has 100,899 entries. There is no automatic update. To refresh, review the upstream license and replace the data file before rebuilding and testing.

Upstream https://github.com/hagezi/dns-blocklists
Source https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/wildcard/light-onlydomains.txt

## Test record

Android 14 ARM emulator. Installed over the local 0.1 test build, checked Hindi and English home, opened private mode and verified the private process exited, opened a news page and observed 11 blocked requests in the privacy panel. This count is not an independent audit of traffic. Played the public flower MP4, confirmed the fullscreen Save dialog and downloaded from the inline overlay twice across development and final builds. Android Downloads contained 1,128,375 bytes per file, matching the prior test SHA-256 0cd83d944a6ca7822b4a8306cecc60a36e859b041f6702c6a1ad9ead78924451.

Sample https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4

Signature, alignment and manifest checks passed. JVM tests covered policy boundaries, loaded filter matching, synthetic HLS variant selection, TS assembly and rejection of several unsupported playlists. No end-to-end HLS transfer, private storage forensic audit, physical phone, complete site compatibility matrix or production security audit was performed.

## Version 0.4 player and assistant

Choose Player on Home to paste a public HTTPS video link, or tap Player
over a compatible web video. The native player provides seeking, speed,
fullscreen rotation and swipe adjustment. Quality choices depend on the
source. Save downloads the selected source. You can pause and resume while
the download dialog is open. A connection timeout may require starting again.

Ask DevOS offers offline page search and extracts, a local OpenAI-compatible
model server on the phone at 127.0.0.1:8080, Gemini and Cloudflare Workers AI.
The app does not install a local model. Cloud providers require your own
credentials and model ID. Keys are held in memory. Page text is included
only when selected. Recent chat messages are sent with follow-up requests.

Android 14 emulator checks covered MP4 playback and saving from Mozilla and
W3Schools. A separate fixture build with loopback-only test certificate trust
verified HLS 180p/360p selection and download pause/resume. The 360p file matched
the source segments byte for byte. The distributed APK excludes the test
certificate. Landscape rotation was checked on the final APK. The local chat
connection was checked against a mock server. Live provider credentials,
on-device model inference, and all speed and swipe combinations were untested.

### Public HLS checks

The distributed APK played Mux's Big Buck Bunny demonstration stream on the
Android 14 emulator. Its quality menu listed 184p, 288p, 480p, 720p and 1080p.
Selecting 184p worked. The playback clock advanced from 0:23 to 0:28 in
roughly 2.5 seconds at 2×. A horizontal swipe moved playback to 1:22.
Left and right vertical swipes displayed brightness and volume feedback.

The Mux download held at 15 of 64 segments while paused and advanced after
resuming. That attempt did not publish a file. A retry completed with a
22,418,060-byte MPEG-TS file. FFprobe reported H.264 at 320×184, AAC audio
and a duration of 634.633 seconds. FFmpeg decoded the entire file without errors.

Apple's advanced HLS example played in Auto. Its separate audio renditions
are outside the current manual-quality and download implementation.

Mux https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8
Apple https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_ts/master.m3u8

## Version 0.5 HLS changes

A master playlist can expose variants paired with a separate default audio
rendition. For those variants, the quality chooser sets the download resolution
while Android playback stays on Auto. Save from Auto also opens a download
quality picker when separate audio is available. The new download path combines
same-origin MPEG-TS video and AAC audio into an MP4. External audio in other
codecs, fMP4, encrypted streams, and alternate-language selection are outside
the current implementation.

Each HLS segment is read and validated before the transfer waits at a pause
point. A failed segment gets up to three attempts before the download fails.
Pausing is supported during an active session.

Android 14 retest on v0.5. Apple's 270p download paused at 18% and completed
after resuming. FFmpeg decoded the resulting 39,651,621-byte MP4 through the
end. It contained 480×270 H.264 video and AAC audio, both about 600 seconds.
Mux 184p paused at 3 of 64 segments and completed after resuming. Its
22,418,060-byte file matched the previously decoded Mux file byte for byte.
These runs verify the tested transfers, without guaranteeing completion
for every server or network condition.

## Version 0.6 Android playback

DevOS bundles AndroidX Media3 1.11.2 ExoPlayer, HLS and UI artifacts through
Gradle. Playback Quality sets an override on the video track in the existing
session. Auto clears that override. Separate audio remains managed by Media3.
Download quality is chosen from Save. I-frame preview tracks are hidden.

Final APK tested on Android 14. Apple's separate-audio example switched to
270p around 3:24 and advanced to 3:37. Mux switched to 184p around 3:31 and
advanced to 3:39. Both retained AAC and resumed audio output according to
Android audio diagnostics. Switching can briefly buffer. These tests did
not measure uninterrupted audible output during the transition.

## Version 0.7 Android download library

Open Downloads on Home or in the bottom menu. Save from the player adds
supported videos to the library. Two transfers run concurrently. Pause,
Resume and Remove are available on individual jobs. Saved Videos shows
completed files and opens them in the same media player offline.

The library records each job in app-private storage and checkpoints completed
HLS segments. After a process restart, unfinished jobs open paused. Tap Resume
to reuse the saved segments. Regular video files resume by byte range when the
server offers a strong ETag and accepts a matching range request. Other servers
may restart the file. A force-stop stops active transfers and no background
service keeps them running. The library and its files are removed when app data
is cleared or the app is uninstalled. Earlier files saved by Android's system
download manager are available via the Android Downloads shortcut.

The native Downloads screen adapts the Stitch design in .stitch/designs.

Android 14 ARM emulator test. Apple 270p with separate AAC audio and Mux 184p
ran concurrently. Both were paused, force-stopped, shown as paused after
relaunch at 13% and 68%, then manually resumed to completion. The Mux output
matched the previous verified download byte for byte. FFmpeg decoded the
Apple MP4 to the end and reported 480×270 H.264 and AAC, about 600 seconds.
Both played from Saved Videos with Wi-Fi and mobile data disabled on the final
Stitch-styled build. The restart transfer test used the preceding UI build
with the same checkpoint format. Direct file range support was not tested
against every server.
