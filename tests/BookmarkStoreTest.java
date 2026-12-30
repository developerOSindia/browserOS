package in.devos.browser;

import in.devos.browser.engine.BookmarkStore;
import java.util.*;

/**
 * JVM tests for BookmarkStore nested folders, HTML entity decoding, Netscape HTML
 * import/export round-trip, JSON backup/restore, duplicate detection, and URL safety.
 */
public final class BookmarkStoreTest {
    public static void main(String[] args) {
        testFolderAndUrlValidation();
        testHtmlImportNestedAndSafety();
        testHtmlRoundTripExport();
        testJsonBackupRestore();
        testLargeJsonRoundTripAndSymmetricBounds();
        System.out.println("BookmarkStoreTest passed");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void testFolderAndUrlValidation() {
        check("Work/Docs/API".equals(BookmarkStore.normalizeFolder(" /Work//Docs\\API/ ")), "nested folder normalized");
        check("".equals(BookmarkStore.normalizeFolder("///")), "empty slashes normalized");
        check(BookmarkStore.normalizeFolder("a/b/c/d/e/f/g").split("/").length == BookmarkStore.MAX_FOLDER_DEPTH, "depth capped");
        check(BookmarkStore.isValidBookmarkUrl("https://example.org/docs"), "public https valid");
        check(!BookmarkStore.isValidBookmarkUrl("http://example.org"), "http rejected");
        check(!BookmarkStore.isValidBookmarkUrl("javascript:alert(1)"), "js rejected");
        check(!BookmarkStore.isValidBookmarkUrl("https://127.0.0.1/secret"), "loopback rejected");
        check(!BookmarkStore.isValidBookmarkUrl("https://10.0.0.1/"), "private ip rejected");
        check(BookmarkStore.canonicalKey("HTTPS://Example.ORG:443/").equals(BookmarkStore.canonicalKey("https://example.org")),
            "canonicalKey normalizes scheme, host case, default port, and root slash");
        check(!BookmarkStore.canonicalKey("https://example.org/Docs").equals(BookmarkStore.canonicalKey("https://example.org/docs")),
            "canonicalKey preserves path case");
    }

    private static void testHtmlImportNestedAndSafety() {
        String html = "<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><p>\n"
            + "<DT><A HREF=\"https://root.example.org/\">Root &amp; Home</A>\n"
            + "<DT><H3>Work</H3><DL><p>\n"
            + "  <DT><A HREF=\"https://docs.example.org/?a=1&amp;b=2\">Docs &lt;v2&gt;</A>\n"
            + "  <DT><H3>Reading</H3><DL><p>\n"
            + "    <DT><A HREF=\"https://news.example.org/story\">Story &#39;One&#39;</A>\n"
            + "    <DT><A HREF=\"https://root.example.org\">Duplicate Root</A>\n"
            + "    <DT><A HREF=\"javascript:alert(1)\">Bad JS</A>\n"
            + "    <DT><A HREF=\"http://insecure.example.org/\">Bad HTTP</A>\n"
            + "  </DL><p>\n"
            + "</DL><p>\n"
            + "<DT><A HREF=\"https://existing.example.org/\">Existing</A>\n"
            + "</DL><p>";
        Set<String> existing = Collections.singleton("https://existing.example.org");
        BookmarkStore.ImportResult res = BookmarkStore.parseNetscapeHtml(html, existing);
        check(res.entries.size() == 3, "expected 3 valid unique entries, got " + res.entries.size());
        check(res.skippedDuplicates == 2, "expected 2 duplicates skipped, got " + res.skippedDuplicates);
        check(res.skippedInvalid == 2, "expected 2 invalid URLs skipped, got " + res.skippedInvalid);
        check("Root & Home".equals(res.entries.get(0).title), "decoded &amp;");
        check("".equals(res.entries.get(0).folder), "root folder empty");
        check("Work".equals(res.entries.get(1).folder), "first-level folder");
        check("Docs <v2>".equals(res.entries.get(1).title), "decoded &lt;&gt;");
        check("https://docs.example.org/?a=1&b=2".equals(res.entries.get(1).url), "decoded href &amp;");
        check(res.entries.get(2).folder.equals("Work/Reading"), "nested folder path");
        check("Story 'One'".equals(res.entries.get(2).title), "decoded numeric entity");

        String dangling = "<DL><p><DT><H3>EmptyNoDl</H3><DT><A HREF=\"https://dangling.example.org/\">Direct</A>"
            + "<DT><H3>Real</H3><DL><p><DT><A HREF=\"https://inside.example.org/\">Inside</A></DL><p></DL><p>";
        BookmarkStore.ImportResult dRes = BookmarkStore.parseNetscapeHtml(dangling, Collections.emptySet());
        check(dRes.entries.size() == 2, "dangling H3 keeps both links");
        check("".equals(dRes.entries.get(0).folder), "link directly after H3 without DL stays at root");
        check("Real".equals(dRes.entries.get(1).folder), "subsequent real folder unaffected");
    }

    private static void testHtmlRoundTripExport() {
        List<BookmarkStore.Entry> source = Arrays.asList(
            new BookmarkStore.Entry("https://alpha.example.org", "Alpha & Beta", "", true, 0, 1700000000000L),
            new BookmarkStore.Entry("https://dev.example.org/guide", "Dev Guide", "Tech/Guides", false, 1, 1700000001000L),
            new BookmarkStore.Entry("javascript:void(0)", "Blocked", "Tech", false, 2, 0L)
        );
        String html = BookmarkStore.exportNetscapeHtml(source);
        check(!html.contains("javascript:"), "export omits unsafe URL");
        BookmarkStore.ImportResult reimported = BookmarkStore.parseNetscapeHtml(html, Collections.emptySet());
        check(reimported.entries.size() == 2, "round-trip count matches valid entries");
        check("Alpha & Beta".equals(reimported.entries.get(0).title), "round-trip title preserved");
        check("Tech/Guides".equals(reimported.entries.get(1).folder), "round-trip nested folder preserved");

        List<BookmarkStore.Entry> siblingFolders = Arrays.asList(
            new BookmarkStore.Entry("https://a.example.org", "A", "A", false, 0, 1L),
            new BookmarkStore.Entry("https://a1.example.org", "A1", "A-1", false, 1, 1L),
            new BookmarkStore.Entry("https://ab.example.org", "AB", "A/B", false, 2, 1L)
        );
        String sibHtml = BookmarkStore.exportNetscapeHtml(siblingFolders);
        int first = sibHtml.indexOf("<H3>A</H3>");
        int second = sibHtml.indexOf("<H3>A</H3>", first + 1);
        check(first >= 0 && second < 0, "export must not split folder A around A-1: " + sibHtml);
        BookmarkStore.ImportResult sibRoundTrip = BookmarkStore.parseNetscapeHtml(sibHtml, Collections.emptySet());
        check(sibRoundTrip.entries.size() == 3, "sibling folder export round-trips 3 entries");
    }

    private static void testJsonBackupRestore() {
        List<BookmarkStore.Entry> source = Arrays.asList(
            new BookmarkStore.Entry("https://fav.example.org", "Favorite Site", "Daily", true, 0, 1700000000000L),
            new BookmarkStore.Entry("https://ref.example.org/a", "Ref", "Work/Ref", false, 1, 1700000005000L)
        );
        String json = BookmarkStore.toJson(source);
        BookmarkStore.ImportResult res = BookmarkStore.parseJson(json, Collections.singleton("https://fav.example.org"));
        check(res.entries.size() == 1, "JSON restore skips existing duplicate");
        check(res.skippedDuplicates == 1, "duplicate counted");
        check("Work/Ref".equals(res.entries.get(0).folder), "JSON folder preserved");
        check(BookmarkStore.parseJson("{not-json", Collections.emptySet()).skippedInvalid >= 1, "malformed JSON counted safely");
        check(BookmarkStore.parseJson("{\"format\":\"v1\"}", Collections.emptySet()).skippedInvalid >= 1, "missing bookmarks array rejected");
    }

    private static void testLargeJsonRoundTripAndSymmetricBounds() {
        List<BookmarkStore.Entry> many = new ArrayList<>();
        String longTitle = "Research Note \"Quoted\" & Line\\Slash — " + repeat("TitleToken ", 10);
        for (int i = 0; i < 2400; i++) {
            String url = "https://archive" + (i % 50) + ".example.org/items/section-" + i + "?ref=backup";
            String folder = "Work/Topic" + (i % 12) + "/Sub" + (i % 4);
            many.add(new BookmarkStore.Entry(url, longTitle + i, folder, i % 5 == 0, i, 1700000000000L + i));
        }
        String bigJson = BookmarkStore.toJson(many);
        check(bigJson.length() > 512 * 1024, "expected >512 KB JSON backup, got " + bigJson.length() + " chars");
        check(bigJson.length() <= BookmarkStore.MAX_JSON_CHARS, "backup within MAX_JSON_CHARS");

        BookmarkStore.ImportResult res = BookmarkStore.parseJson(bigJson, Collections.emptySet());
        check(res.skippedInvalid == 0, "large backup had zero invalid items, got " + res.skippedInvalid);
        check(res.skippedDuplicates == 0, "large backup had zero duplicates, got " + res.skippedDuplicates);
        check(res.entries.size() == many.size(), "expected " + many.size() + " round-tripped entries, got " + res.entries.size());
        check(res.entries.get(2399).url.equals(many.get(2399).url), "last entry URL preserved");
        check(res.entries.get(2399).folder.equals(many.get(2399).folder), "last entry folder preserved");
        check(res.entries.get(0).favorite, "first entry favorite preserved");

        // Verify symmetric upper bound rejection on BOTH import and export.
        StringBuilder oversized = new StringBuilder(BookmarkStore.MAX_JSON_CHARS + 32);
        oversized.append("{\"bookmarks\":[");
        while (oversized.length() <= BookmarkStore.MAX_JSON_CHARS) oversized.append(' ');
        oversized.append("]}");
        BookmarkStore.ImportResult overRes = BookmarkStore.parseJson(oversized.toString(), Collections.emptySet());
        check(overRes.entries.isEmpty() && overRes.skippedInvalid == 1, "oversized JSON rejected on import");

        List<BookmarkStore.Entry> tooMany = new ArrayList<>();
        for (int i = 0; i <= BookmarkStore.MAX_BOOKMARKS; i++) {
            tooMany.add(new BookmarkStore.Entry("https://example.org/bm/" + i, "BM " + i, "", false, i, 1L));
        }
        boolean threwExport = false;
        try {
            BookmarkStore.toJson(tooMany);
        } catch (IllegalArgumentException expected) {
            threwExport = true;
        }
        check(threwExport, "export enforces MAX_BOOKMARKS symmetrically");

        // Verify parseJson rejects >MAX_BOOKMARKS symmetrically (no silent partial import).
        StringBuilder tooManyJson = new StringBuilder("{\"bookmarks\":[");
        for (int i = 0; i <= BookmarkStore.MAX_BOOKMARKS; i++) {
            if (i > 0) tooManyJson.append(',');
            tooManyJson.append("{\"url\":\"https://x.org/").append(i).append("\"}");
        }
        tooManyJson.append("]}");
        BookmarkStore.ImportResult tooManyRes = BookmarkStore.parseJson(tooManyJson.toString(), Collections.emptySet());
        check(tooManyRes.entries.isEmpty() && tooManyRes.skippedInvalid == 1, "import enforces MAX_BOOKMARKS symmetrically");

        // Verify 3-byte UTF-8 Devanagari titles enforce MAX_FILE_BYTES symmetrically on export (even when < MAX_JSON_CHARS).
        List<BookmarkStore.Entry> hindiHeavy = new ArrayList<>();
        String hiTitle = repeat("अ", 195); // 195 chars = 585 UTF-8 bytes
        String hiFolder = repeat("क", 40) + "/" + repeat("ख", 40); // 81 chars = 241 UTF-8 bytes
        for (int i = 0; i < 10_000; i++) {
            hindiHeavy.add(new BookmarkStore.Entry("https://hi.example.org/" + i, hiTitle, hiFolder, false, i, 1L));
        }
        boolean threwBytes = false;
        try {
            String out = BookmarkStore.toJson(hindiHeavy);
            check(out.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= BookmarkStore.MAX_FILE_BYTES,
                "exported UTF-8 bytes must never exceed MAX_FILE_BYTES");
        } catch (IllegalArgumentException expected) {
            threwBytes = expected.getMessage() != null && expected.getMessage().contains("bytes");
        }
        check(threwBytes, "export enforces UTF-8 MAX_FILE_BYTES symmetrically for multi-byte titles");

        // Verify malformed signed unicode escape (\\u-001) rejected and huge integer token handled safely.
        BookmarkStore.ImportResult badUnicode = BookmarkStore.parseJson(
            "{\"bookmarks\":[{\"url\":\"https://example.org/u\",\"title\":\"\\u-001\"}]}", Collections.emptySet());
        check(badUnicode.entries.isEmpty() && badUnicode.skippedInvalid == 1, "signed \\u-001 escape rejected");
        BookmarkStore.ImportResult hugeNum = BookmarkStore.parseJson(
            "{\"bookmarks\":[{\"url\":\"https://example.org/n\",\"title\":\"Num\",\"sortOrder\":99999999999999999999999}]}",
            Collections.emptySet());
        check(hugeNum.entries.size() == 1 && hugeNum.skippedInvalid == 0, "huge integer token does not abort valid import");
    }

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder(s.length() * n);
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }
}
