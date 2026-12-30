package in.devos.browser.engine;

import in.devos.browser.extensions.api.SimpleJson;
import in.devos.browser.privacy.PrivacyEngine;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java bookmark management, nested folder normalization, Netscape HTML
 * import/export, JSON backup/restore, URL validation, and duplicate detection.
 */
public final class BookmarkStore {
    public static final int MAX_FOLDER_DEPTH = 5;
    public static final int MAX_FOLDER_LEN = 120;
    public static final int MAX_TITLE_LEN = 200;
    public static final int MAX_JSON_CHARS = 4 * 1024 * 1024;
    public static final int MAX_FILE_BYTES = 8 * 1024 * 1024;
    public static final int MAX_BOOKMARKS = 25_000;
    private static final int MAX_JSON_DEPTH = 4;

    private static final Comparator<String> FOLDER_TREE_COMPARATOR = (a, b) -> {
        String fa = a == null ? "" : a;
        String fb = b == null ? "" : b;
        if (fa.isEmpty() && fb.isEmpty()) return 0;
        if (fa.isEmpty()) return -1;
        if (fb.isEmpty()) return 1;
        String[] pa = fa.split("/");
        String[] pb = fb.split("/");
        int min = Math.min(pa.length, pb.length);
        for (int i = 0; i < min; i++) {
            int cmp = pa[i].compareToIgnoreCase(pb[i]);
            if (cmp != 0) return cmp;
        }
        return Integer.compare(pa.length, pb.length);
    };

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
        "(?is)<(/?)(dl|h3|a)\\b([^>]*)>(.*?)(?=<(?:/?(?:dl|h3|a))\\b|$)"
    );
    private static final Pattern HREF_PATTERN = Pattern.compile(
        "(?i)\\bhref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))"
    );
    private static final Pattern ENTITY_PATTERN = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos|nbsp);");

    private BookmarkStore() {}

    public static final class Entry {
        public final String url;
        public final String title;
        public final String folder;
        public final boolean favorite;
        public final int sortOrder;
        public final long createdAt;

        public Entry(String url, String title, String folder, boolean favorite, int sortOrder, long createdAt) {
            this.url = url;
            this.title = normalizeTitle(title, url);
            this.folder = normalizeFolder(folder);
            this.favorite = favorite;
            this.sortOrder = sortOrder;
            this.createdAt = createdAt;
        }
    }

    public static final class ImportResult {
        public final List<Entry> entries;
        public final int skippedDuplicates;
        public final int skippedInvalid;

        public ImportResult(List<Entry> entries, int skippedDuplicates, int skippedInvalid) {
            this.entries = Collections.unmodifiableList(entries);
            this.skippedDuplicates = skippedDuplicates;
            this.skippedInvalid = skippedInvalid;
        }
    }

    public static String normalizeFolder(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replace('\\', '/').replaceAll("[\\p{Cntrl}]", "").trim();
        if (cleaned.isEmpty()) return "";
        String[] parts = cleaned.split("/+");
        List<String> out = new ArrayList<>();
        for (String part : parts) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            if (p.length() > 40) p = p.substring(0, 40).trim();
            if (!p.isEmpty()) out.add(p);
            if (out.size() >= MAX_FOLDER_DEPTH) break;
        }
        String joined = String.join("/", out);
        return joined.length() > MAX_FOLDER_LEN ? joined.substring(0, MAX_FOLDER_LEN) : joined;
    }

    public static String normalizeTitle(String rawTitle, String fallbackUrl) {
        String title = rawTitle == null ? "" : rawTitle.replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        if (title.isEmpty() && fallbackUrl != null) {
            String host = PrivacyEngine.hostOf(fallbackUrl);
            title = host.isEmpty() ? fallbackUrl : host;
        }
        if (title.length() > MAX_TITLE_LEN) title = title.substring(0, MAX_TITLE_LEN);
        return title;
    }

    public static boolean isValidBookmarkUrl(String rawUrl) {
        if (rawUrl == null) return false;
        String trimmed = rawUrl.trim();
        return !trimmed.isEmpty() && PrivacyEngine.isPublicHttpsUrl(trimmed);
    }

    public static String canonicalKey(String rawUrl) {
        if (rawUrl == null) return "";
        String s = rawUrl.trim();
        if (s.isEmpty()) return "";
        try {
            java.net.URI u = java.net.URI.create(s);
            String scheme = u.getScheme();
            String host = u.getHost();
            if (scheme != null && host != null) {
                String normScheme = scheme.toLowerCase(Locale.ROOT);
                String normHost = host.toLowerCase(Locale.ROOT);
                if (normHost.endsWith(".")) normHost = normHost.substring(0, normHost.length() - 1);
                int port = u.getPort();
                String portPart = (port == -1 || ("https".equals(normScheme) && port == 443)
                    || ("http".equals(normScheme) && port == 80)) ? "" : (":" + port);
                String path = u.getRawPath();
                if (path == null || path.equals("/")) path = "";
                String query = u.getRawQuery() == null ? "" : ("?" + u.getRawQuery());
                String frag = u.getRawFragment() == null ? "" : ("#" + u.getRawFragment());
                return normScheme + "://" + normHost + portPart + path + query + frag;
            }
        } catch (IllegalArgumentException ignored) {}
        if (s.endsWith("/") && s.indexOf('/', 8) == s.length() - 1) {
            return s.substring(0, s.length() - 1);
        }
        return s;
    }

    public static String decodeHtmlEntities(String input) {
        if (input == null || input.isEmpty() || input.indexOf('&') < 0) {
            return input == null ? "" : input;
        }
        Matcher m = ENTITY_PATTERN.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String code = m.group(1);
            String rep = m.group(0);
            if ("amp".equalsIgnoreCase(code)) rep = "&";
            else if ("lt".equalsIgnoreCase(code)) rep = "<";
            else if ("gt".equalsIgnoreCase(code)) rep = ">";
            else if ("quot".equalsIgnoreCase(code)) rep = "\"";
            else if ("apos".equalsIgnoreCase(code)) rep = "'";
            else if ("nbsp".equalsIgnoreCase(code)) rep = " ";
            else if (code.startsWith("#x") || code.startsWith("#X")) {
                try {
                    int cp = Integer.parseInt(code.substring(2), 16);
                    if (cp > 0 && cp <= 0x10FFFF) rep = new String(Character.toChars(cp));
                } catch (Exception ignored) {}
            } else if (code.startsWith("#")) {
                try {
                    int cp = Integer.parseInt(code.substring(1), 10);
                    if (cp > 0 && cp <= 0x10FFFF) rep = new String(Character.toChars(cp));
                } catch (Exception ignored) {}
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;");
    }

    private static String stripTags(String s) {
        if (s == null) return "";
        return s.replaceAll("(?s)<[^>]*>", "").trim();
    }

    public static ImportResult parseNetscapeHtml(String html, Set<String> existingUrls) {
        List<Entry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (existingUrls != null) {
            for (String u : existingUrls) {
                if (u != null && !u.trim().isEmpty()) seen.add(canonicalKey(u));
            }
        }
        if (html == null || html.trim().isEmpty()) {
            return new ImportResult(out, 0, 0);
        }

        int skippedDup = 0;
        int skippedInv = 0;
        ArrayDeque<String> folderStack = new ArrayDeque<>();
        String pendingFolder = null;
        int order = 0;
        long now = System.currentTimeMillis();

        Matcher m = TOKEN_PATTERN.matcher(html);
        while (m.find()) {
            boolean closing = "/".equals(m.group(1));
            String tag = m.group(2).toLowerCase(Locale.ROOT);
            String attrs = m.group(3) == null ? "" : m.group(3);
            String trailing = m.group(4) == null ? "" : m.group(4);

            if ("dl".equals(tag)) {
                if (closing) {
                    if (!folderStack.isEmpty()) folderStack.pop();
                    pendingFolder = null;
                } else if (pendingFolder != null) {
                    folderStack.push(pendingFolder);
                    pendingFolder = null;
                } else {
                    // Root or unlabelled DL keeps current folder level
                    folderStack.push("");
                }
            } else if ("h3".equals(tag) && !closing) {
                String folderName = decodeHtmlEntities(stripTags(trailing));
                folderName = normalizeFolder(folderName.replace('/', ' '));
                pendingFolder = folderName.isEmpty() ? null : folderName;
            } else if ("a".equals(tag) && !closing) {
                // An <A> directly following an <H3> without a <DL> means the heading had no submenu.
                pendingFolder = null;
                Matcher hm = HREF_PATTERN.matcher(attrs);
                String rawHref = null;
                if (hm.find()) {
                    rawHref = hm.group(1) != null ? hm.group(1)
                        : (hm.group(2) != null ? hm.group(2) : hm.group(3));
                }
                String url = rawHref == null ? "" : decodeHtmlEntities(rawHref).trim();
                if (!isValidBookmarkUrl(url)) {
                    skippedInv++;
                    continue;
                }
                String key = canonicalKey(url);
                if (!seen.add(key)) {
                    skippedDup++;
                    continue;
                }
                String title = decodeHtmlEntities(stripTags(trailing));
                String folder = currentFolderPath(folderStack);
                out.add(new Entry(url, title, folder, false, order++, now));
            }
        }
        return new ImportResult(out, skippedDup, skippedInv);
    }

    private static String currentFolderPath(ArrayDeque<String> stack) {
        if (stack.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        Iterator<String> it = stack.descendingIterator();
        while (it.hasNext()) {
            String p = it.next();
            if (p != null && !p.isEmpty()) parts.add(p);
        }
        return normalizeFolder(String.join("/", parts));
    }

    public static String exportNetscapeHtml(List<Entry> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
            .append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
            .append("<TITLE>browserOS Bookmarks</TITLE>\n")
            .append("<H1>browserOS Bookmarks</H1>\n")
            .append("<DL><p>\n");

        Map<String, List<Entry>> byFolder = new TreeMap<>(FOLDER_TREE_COMPARATOR);
        if (entries != null) {
            for (Entry e : entries) {
                if (e == null || !isValidBookmarkUrl(e.url)) continue;
                byFolder.computeIfAbsent(normalizeFolder(e.folder), k -> new ArrayList<>()).add(e);
            }
        }

        // Write root bookmarks first
        List<Entry> root = byFolder.remove("");
        if (root != null) {
            for (Entry e : root) appendLink(sb, "    ", e);
        }

        // Emit nested folder tree cleanly
        List<String> openFolders = new ArrayList<>();
        for (Map.Entry<String, List<Entry>> fe : byFolder.entrySet()) {
            String[] segments = fe.getKey().split("/");
            int common = 0;
            while (common < openFolders.size() && common < segments.length
                    && openFolders.get(common).equalsIgnoreCase(segments[common])) {
                common++;
            }
            while (openFolders.size() > common) {
                openFolders.remove(openFolders.size() - 1);
                appendIndent(sb, openFolders.size() + 1);
                sb.append("</DL><p>\n");
            }
            for (int i = common; i < segments.length; i++) {
                appendIndent(sb, openFolders.size() + 1);
                sb.append("<DT><H3>").append(escapeHtml(segments[i])).append("</H3>\n");
                appendIndent(sb, openFolders.size() + 1);
                sb.append("<DL><p>\n");
                openFolders.add(segments[i]);
            }
            String indent = repeatIndent(openFolders.size() + 1);
            for (Entry e : fe.getValue()) appendLink(sb, indent, e);
        }
        while (!openFolders.isEmpty()) {
            openFolders.remove(openFolders.size() - 1);
            appendIndent(sb, openFolders.size() + 1);
            sb.append("</DL><p>\n");
        }
        sb.append("</DL><p>\n");
        if (utf8ByteLength(sb) > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("HTML bookmark export exceeds max file size (" + MAX_FILE_BYTES + " bytes)");
        }
        return sb.toString();
    }

    private static void appendLink(StringBuilder sb, String indent, Entry e) {
        sb.append(indent)
            .append("<DT><A HREF=\"").append(escapeHtml(e.url)).append("\"");
        if (e.createdAt > 0L) {
            sb.append(" ADD_DATE=\"").append(e.createdAt / 1000L).append("\"");
        }
        sb.append(">").append(escapeHtml(normalizeTitle(e.title, e.url))).append("</A>\n");
    }

    private static void appendIndent(StringBuilder sb, int level) {
        for (int i = 0; i < level; i++) sb.append("    ");
    }

    private static String repeatIndent(int level) {
        StringBuilder sb = new StringBuilder(level * 4);
        appendIndent(sb, level);
        return sb.toString();
    }

    private static int utf8ByteLength(CharSequence cs) {
        int bytes = 0;
        int len = cs.length();
        for (int i = 0; i < len; i++) {
            char c = cs.charAt(i);
            if (c <= 0x7F) {
                bytes += 1;
            } else if (c <= 0x7FF) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(cs.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    private static boolean isHexDigit(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    public static String toJson(List<Entry> entries) {
        StringBuilder sb = new StringBuilder(entries == null ? 64 : Math.min(MAX_JSON_CHARS, Math.max(128, entries.size() * 128)));
        sb.append("{\"format\":\"browseros-bookmarks-v1\",\"exportedAt\":")
            .append(System.currentTimeMillis())
            .append(",\"bookmarks\":[");
        int totalUtf8Bytes = utf8ByteLength(sb);
        int written = 0;
        StringBuilder itemBuf = new StringBuilder(256);
        if (entries != null) {
            for (Entry e : entries) {
                if (e == null || !isValidBookmarkUrl(e.url)) continue;
                if (written >= MAX_BOOKMARKS) {
                    throw new IllegalArgumentException("Bookmark backup exceeds max count (" + MAX_BOOKMARKS + ")");
                }
                itemBuf.setLength(0);
                if (written > 0) itemBuf.append(',');
                itemBuf.append("{\"url\":");
                SimpleJson.writeString(e.url, itemBuf);
                itemBuf.append(",\"title\":");
                SimpleJson.writeString(normalizeTitle(e.title, e.url), itemBuf);
                itemBuf.append(",\"folder\":");
                SimpleJson.writeString(normalizeFolder(e.folder), itemBuf);
                itemBuf.append(",\"favorite\":").append(e.favorite)
                    .append(",\"sortOrder\":").append(e.sortOrder)
                    .append(",\"createdAt\":").append(e.createdAt)
                    .append('}');
                // Reserve 2 chars / 2 bytes for closing "]}"
                int itemBytes = utf8ByteLength(itemBuf);
                if (sb.length() + itemBuf.length() + 2 > MAX_JSON_CHARS) {
                    throw new IllegalArgumentException("Bookmark backup exceeds max size (" + MAX_JSON_CHARS + " chars)");
                }
                if (totalUtf8Bytes + itemBytes + 2 > MAX_FILE_BYTES) {
                    throw new IllegalArgumentException("Bookmark backup exceeds max file size (" + MAX_FILE_BYTES + " bytes)");
                }
                sb.append(itemBuf);
                totalUtf8Bytes += itemBytes;
                written++;
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    public static ImportResult parseJson(String json, Set<String> existingUrls) {
        List<Entry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (existingUrls != null) {
            for (String u : existingUrls) {
                if (u != null && !u.trim().isEmpty()) seen.add(canonicalKey(u));
            }
        }
        if (json == null || json.trim().isEmpty()) {
            return new ImportResult(out, 0, 0);
        }
        if (json.length() > MAX_JSON_CHARS || utf8ByteLength(json) > MAX_FILE_BYTES) {
            return new ImportResult(out, 0, 1);
        }
        int skippedDup = 0;
        int skippedInv = 0;
        try {
            StreamingJsonReader r = new StreamingJsonReader(json);
            r.skipWs();
            if (!r.consume('{')) return new ImportResult(out, 0, 1);
            boolean sawBookmarks = false;
            int totalItems = 0;
            r.skipWs();
            if (!r.peek('}')) {
                while (true) {
                    String key = r.readString();
                    r.skipWs();
                    if (!r.consume(':')) return new ImportResult(out, skippedDup, skippedInv + 1);
                    r.skipWs();
                    if ("bookmarks".equals(key)) {
                        sawBookmarks = true;
                        if (!r.consume('[')) return new ImportResult(out, skippedDup, skippedInv + 1);
                        r.skipWs();
                        if (!r.peek(']')) {
                            while (true) {
                                if (totalItems >= MAX_BOOKMARKS) {
                                    // Match toJson()'s symmetric MAX_BOOKMARKS rejection cleanly.
                                    return new ImportResult(Collections.emptyList(), 0, 1);
                                }
                                totalItems++;
                                r.skipWs();
                                if (!r.peek('{')) {
                                    r.skipValue(1);
                                    skippedInv++;
                                } else {
                                    EntryParsed ep = r.readBookmarkObject(totalItems - 1);
                                    String url = ep.url == null ? "" : ep.url.trim();
                                    if (!isValidBookmarkUrl(url)) {
                                        skippedInv++;
                                    } else if (!seen.add(canonicalKey(url))) {
                                        skippedDup++;
                                    } else {
                                        out.add(new Entry(url, ep.title, ep.folder, ep.favorite, ep.sortOrder, ep.createdAt));
                                    }
                                }
                                r.skipWs();
                                if (r.consume(']')) break;
                                if (!r.consume(',')) return new ImportResult(out, skippedDup, skippedInv + 1);
                            }
                        } else {
                            r.consume(']');
                        }
                    } else {
                        r.skipValue(1);
                    }
                    r.skipWs();
                    if (r.consume('}')) break;
                    if (!r.consume(',')) return new ImportResult(out, skippedDup, skippedInv + 1);
                    r.skipWs();
                }
            } else {
                r.consume('}');
            }
            r.skipWs();
            if (r.pos != r.src.length() || !sawBookmarks) {
                return new ImportResult(out, skippedDup, skippedInv + 1);
            }
        } catch (Exception e) {
            return new ImportResult(out, skippedDup, skippedInv + 1);
        }
        return new ImportResult(out, skippedDup, skippedInv);
    }

    private static final class EntryParsed {
        String url = "";
        String title = "";
        String folder = "";
        boolean favorite;
        int sortOrder;
        long createdAt = System.currentTimeMillis();
    }

    /**
     * Bounded single-pass streaming JSON reader for bookmark backups. Avoids
     * SimpleJson's 512 KB extension-manifest cap and avoids building an
     * intermediate Map/List DOM for multi-megabyte backups.
     */
    private static final class StreamingJsonReader {
        final String src;
        int pos;

        StreamingJsonReader(String src) { this.src = src; }

        void skipWs() {
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
                else break;
            }
        }

        boolean peek(char expected) {
            return pos < src.length() && src.charAt(pos) == expected;
        }

        boolean consume(char expected) {
            if (peek(expected)) { pos++; return true; }
            return false;
        }

        EntryParsed readBookmarkObject(int fallbackOrder) {
            if (!consume('{')) throw new IllegalArgumentException("Expected '{'");
            EntryParsed e = new EntryParsed();
            e.sortOrder = fallbackOrder;
            skipWs();
            if (consume('}')) return e;
            while (true) {
                skipWs();
                String k = readString();
                skipWs();
                if (!consume(':')) throw new IllegalArgumentException("Expected ':'");
                skipWs();
                switch (k) {
                    case "url": e.url = readNullableString(); break;
                    case "title": e.title = readNullableString(); break;
                    case "folder": e.folder = readNullableString(); break;
                    case "favorite": {
                        Object b = readPrimitiveOrNull();
                        e.favorite = Boolean.TRUE.equals(b);
                        break;
                    }
                    case "sortOrder": {
                        Object n = readPrimitiveOrNull();
                        if (n instanceof Number) e.sortOrder = ((Number) n).intValue();
                        break;
                    }
                    case "createdAt": {
                        Object n = readPrimitiveOrNull();
                        if (n instanceof Number) e.createdAt = ((Number) n).longValue();
                        break;
                    }
                    default: skipValue(2); break;
                }
                skipWs();
                if (consume('}')) return e;
                if (!consume(',')) throw new IllegalArgumentException("Expected ',' or '}'");
            }
        }

        String readNullableString() {
            if (src.startsWith("null", pos)) { pos += 4; return ""; }
            if (!peek('"')) { skipValue(2); return ""; }
            return readString();
        }

        Object readPrimitiveOrNull() {
            if (src.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (src.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (src.startsWith("null", pos)) { pos += 4; return null; }
            if (peek('-') || (pos < src.length() && Character.isDigit(src.charAt(pos)))) {
                return readNumber();
            }
            skipValue(2);
            return null;
        }

        String readString() {
            if (!consume('"')) throw new IllegalArgumentException("Expected string at " + pos);
            StringBuilder sb = new StringBuilder();
            while (pos < src.length()) {
                char c = src.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c < 0x20) throw new IllegalArgumentException("Control char in string");
                if (c == '\\') {
                    if (pos >= src.length()) throw new IllegalArgumentException("Unterminated escape");
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 > src.length()) throw new IllegalArgumentException("Short unicode escape");
                            for (int h = 0; h < 4; h++) {
                                if (!isHexDigit(src.charAt(pos + h))) {
                                    throw new IllegalArgumentException("Invalid unicode escape");
                                }
                            }
                            sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                            pos += 4;
                            break;
                        default: throw new IllegalArgumentException("Invalid escape");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string");
        }

        Number readNumber() {
            int start = pos;
            if (peek('-')) pos++;
            if (pos >= src.length() || !Character.isDigit(src.charAt(pos))) {
                throw new IllegalArgumentException("Invalid number");
            }
            if (src.charAt(pos) == '0') pos++;
            else while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
            boolean isFloat = false;
            if (peek('.')) {
                isFloat = true; pos++;
                if (pos >= src.length() || !Character.isDigit(src.charAt(pos))) {
                    throw new IllegalArgumentException("Invalid fraction");
                }
                while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
            }
            if (peek('e') || peek('E')) {
                isFloat = true; pos++;
                if (peek('+') || peek('-')) pos++;
                if (pos >= src.length() || !Character.isDigit(src.charAt(pos))) {
                    throw new IllegalArgumentException("Invalid exponent");
                }
                while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
            }
            String token = src.substring(start, pos);
            if (isFloat) return Double.parseDouble(token);
            try {
                return Long.parseLong(token);
            } catch (NumberFormatException overflow) {
                return Double.parseDouble(token);
            }
        }

        void skipValue(int depth) {
            if (depth > MAX_JSON_DEPTH) throw new IllegalArgumentException("JSON nesting too deep");
            skipWs();
            if (pos >= src.length()) throw new IllegalArgumentException("Unexpected end");
            char c = src.charAt(pos);
            if (c == '"') { readString(); return; }
            if (c == 't') {
                if (!src.startsWith("true", pos)) throw new IllegalArgumentException("Expected true");
                pos += 4; return;
            }
            if (c == 'f') {
                if (!src.startsWith("false", pos)) throw new IllegalArgumentException("Expected false");
                pos += 5; return;
            }
            if (c == 'n') {
                if (!src.startsWith("null", pos)) throw new IllegalArgumentException("Expected null");
                pos += 4; return;
            }
            if (c == '-' || (c >= '0' && c <= '9')) { readNumber(); return; }
            if (c == '{') {
                pos++; skipWs();
                if (consume('}')) return;
                while (true) {
                    skipWs(); readString(); skipWs();
                    if (!consume(':')) throw new IllegalArgumentException("Expected ':'");
                    skipValue(depth + 1);
                    skipWs();
                    if (consume('}')) return;
                    if (!consume(',')) throw new IllegalArgumentException("Expected ',' or '}'");
                }
            }
            if (c == '[') {
                pos++; skipWs();
                if (consume(']')) return;
                while (true) {
                    skipValue(depth + 1);
                    skipWs();
                    if (consume(']')) return;
                    if (!consume(',')) throw new IllegalArgumentException("Expected ',' or ']'");
                }
            }
            throw new IllegalArgumentException("Unexpected char '" + c + "'");
        }
    }

    public static List<String> extractFolders(List<Entry> entries) {
        TreeSet<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (entries != null) {
            for (Entry e : entries) {
                String f = normalizeFolder(e.folder);
                if (!f.isEmpty()) set.add(f);
            }
        }
        return new ArrayList<>(set);
    }
}
