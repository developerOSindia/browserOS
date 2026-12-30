package in.devos.browser.knowledge;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local, zero-dependency text extractor for TXT, Markdown, CSV, JSON, and HTML documents.
 */
public final class DocumentExtractor {

    public static final class ExtractedDoc {
        public final String title;
        public final String format;
        public final String text;
        public final int wordCount;

        public ExtractedDoc(String title, String format, String text) {
            this.title = title == null ? "" : title.trim();
            this.format = format == null ? "text" : format;
            this.text = text == null ? "" : text.trim();
            this.wordCount = this.text.isEmpty() ? 0 : this.text.split("\\s+").length;
        }
    }

    private static final Pattern TITLE_PAT = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SCRIPT_STYLE = Pattern.compile("<(script|style|noscript)[^>]*>.*?</\\1>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");

    private DocumentExtractor() {}

    public static ExtractedDoc extract(String fileName, String rawContent) {
        if (rawContent == null) return new ExtractedDoc(fileName, "text", "");
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html") || lower.endsWith(".htm")) {
            return extractHtml(fileName, rawContent);
        }
        if (lower.endsWith(".csv")) {
            return extractCsv(fileName, rawContent);
        }
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) {
            return extractMarkdown(fileName, rawContent);
        }
        if (lower.endsWith(".json")) {
            return new ExtractedDoc(fileName, "json", normalizeWhitespace(rawContent));
        }
        return new ExtractedDoc(fileName, "text", normalizeWhitespace(rawContent));
    }

    public static ExtractedDoc extractHtml(String fallbackTitle, String html) {
        String title = fallbackTitle == null ? "Webpage" : fallbackTitle;
        Matcher m = TITLE_PAT.matcher(html);
        if (m.find()) {
            String t = decodeEntities(HTML_TAG.matcher(m.group(1)).replaceAll("")).trim();
            if (!t.isEmpty()) title = t;
        }
        String stripped = SCRIPT_STYLE.matcher(html).replaceAll(" ");
        stripped = stripped.replaceAll("(?i)<(br|/p|/div|/li|/h[1-6]|/tr)[^>]*>", "\n");
        stripped = HTML_TAG.matcher(stripped).replaceAll(" ");
        stripped = decodeEntities(stripped);
        return new ExtractedDoc(title, "html", normalizeLines(stripped));
    }

    public static ExtractedDoc extractCsv(String title, String csv) {
        StringBuilder sb = new StringBuilder();
        String[] lines = csv.split("\\r?\\n");
        String[] headers = lines.length > 0 ? splitCsvLine(lines[0]) : new String[0];
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].trim().isEmpty()) continue;
            String[] cols = splitCsvLine(lines[i]);
            if (i > 1) sb.append('\n');
            for (int c = 0; c < cols.length; c++) {
                if (c > 0) sb.append(" | ");
                String h = c < headers.length && !headers[c].isEmpty() ? headers[c] : ("col" + (c + 1));
                sb.append(h).append(": ").append(cols[c]);
            }
        }
        return new ExtractedDoc(title, "csv", sb.toString());
    }

    public static ExtractedDoc extractMarkdown(String fallbackTitle, String md) {
        String title = fallbackTitle == null ? "Note" : fallbackTitle;
        for (String line : md.split("\\r?\\n")) {
            String t = line.trim();
            if (t.startsWith("# ")) {
                title = t.substring(2).trim();
                break;
            }
        }
        String plain = md.replaceAll("(?m)^#{1,6}\\s*", "")
                .replaceAll("`{1,3}", "")
                .replaceAll("\\*\\*|__|~~", "");
        return new ExtractedDoc(title, "markdown", normalizeLines(plain));
    }

    private static String[] splitCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                inQuotes = !inQuotes;
            } else if (ch == ',' && !inQuotes) {
                out.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        out.add(cur.toString().trim());
        return out.toArray(new String[0]);
    }

    private static String decodeEntities(String s) {
        return s.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ");
    }

    private static String normalizeWhitespace(String s) {
        return s.replace('\r', '\n').replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").trim();
    }

    private static String normalizeLines(String s) {
        StringBuilder sb = new StringBuilder();
        for (String line : s.split("\\r?\\n")) {
            String t = line.replaceAll("[ \\t]+", " ").trim();
            if (!t.isEmpty()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(t);
            }
        }
        return sb.toString();
    }
}
