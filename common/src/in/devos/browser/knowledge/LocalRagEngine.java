package in.devos.browser.knowledge;

import java.util.*;

/**
 * Pure-Java, local-only lexical RAG index (TF-IDF/BM25-inspired scoring) over saved
 * articles, notes, and extracted documents. Never calls external embedding APIs.
 */
public final class LocalRagEngine {

    public static final class Chunk {
        public final String docId;
        public final String title;
        public final String sourceUrl;
        public final String text;
        public final int index;

        public Chunk(String docId, String title, String sourceUrl, String text, int index) {
            this.docId = docId;
            this.title = title == null ? "" : title;
            this.sourceUrl = sourceUrl == null ? "" : sourceUrl;
            this.text = text == null ? "" : text;
            this.index = index;
        }
    }

    public static final class Hit {
        public final Chunk chunk;
        public final double score;

        public Hit(Chunk chunk, double score) {
            this.chunk = chunk;
            this.score = score;
        }

        public String citation() {
            String loc = chunk.sourceUrl.isEmpty() ? chunk.docId : chunk.sourceUrl;
            return "[" + (chunk.title.isEmpty() ? loc : chunk.title) + "] (" + loc + " #" + (chunk.index + 1) + ")";
        }
    }

    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "the", "and", "for", "with", "that", "this", "from", "are", "was", "were",
            "have", "has", "had", "not", "but", "you", "your", "into", "about", "what",
            "when", "where", "which", "who", "how", "can", "will", "just", "than", "then"
    ));

    private final List<Chunk> chunks = new ArrayList<>();
    private final List<Map<String, Integer>> termFreqs = new ArrayList<>();
    private final Map<String, Integer> docFreq = new HashMap<>();
    private final int chunkSizeChars;

    public LocalRagEngine() {
        this(480);
    }

    public LocalRagEngine(int chunkSizeChars) {
        this.chunkSizeChars = Math.max(120, chunkSizeChars);
    }

    public synchronized int indexDocument(String docId, String title, String sourceUrl, String text) {
        if (docId == null || text == null || text.trim().isEmpty()) return 0;
        removeDocument(docId);
        List<String> parts = chunkText(text.trim(), chunkSizeChars);
        int idx = 0;
        for (String part : parts) {
            Chunk c = new Chunk(docId, title, sourceUrl, part, idx++);
            Map<String, Integer> tf = tokenizeFreq(title + " " + part);
            chunks.add(c);
            termFreqs.add(tf);
            for (String term : tf.keySet()) {
                docFreq.put(term, docFreq.getOrDefault(term, 0) + 1);
            }
        }
        return idx;
    }

    public synchronized void removeDocument(String docId) {
        for (int i = chunks.size() - 1; i >= 0; i--) {
            if (chunks.get(i).docId.equals(docId)) {
                Map<String, Integer> tf = termFreqs.remove(i);
                chunks.remove(i);
                for (String term : tf.keySet()) {
                    int n = docFreq.getOrDefault(term, 0) - 1;
                    if (n <= 0) docFreq.remove(term);
                    else docFreq.put(term, n);
                }
            }
        }
    }

    public synchronized int chunkCount() {
        return chunks.size();
    }

    public synchronized List<Hit> search(String query, int limit) {
        if (query == null || query.trim().isEmpty() || chunks.isEmpty() || limit <= 0) {
            return Collections.emptyList();
        }
        Set<String> qTerms = tokenizeFreq(query).keySet();
        if (qTerms.isEmpty()) return Collections.emptyList();

        int totalDocs = chunks.size();
        double avgLen = 0.0;
        for (Map<String, Integer> tf : termFreqs) {
            for (int v : tf.values()) avgLen += v;
        }
        avgLen = avgLen / totalDocs;
        if (avgLen <= 0.0) avgLen = 1.0;

        List<Hit> hits = new ArrayList<>();
        final double k1 = 1.2, b = 0.75;
        for (int i = 0; i < totalDocs; i++) {
            Map<String, Integer> tf = termFreqs.get(i);
            int docLen = 0;
            for (int v : tf.values()) docLen += v;
            double score = 0.0;
            for (String term : qTerms) {
                int f = tf.getOrDefault(term, 0);
                if (f == 0) continue;
                int df = docFreq.getOrDefault(term, 1);
                double idf = Math.log(1.0 + ((totalDocs - df + 0.5) / (df + 0.5)));
                double denom = f + k1 * (1.0 - b + b * (docLen / avgLen));
                score += idf * ((f * (k1 + 1.0)) / denom);
            }
            if (score > 0.0) hits.add(new Hit(chunks.get(i), score));
        }
        hits.sort((a, c) -> Double.compare(c.score, a.score));
        return hits.size() > limit ? hits.subList(0, limit) : hits;
    }

    public synchronized String buildGroundedContext(String query, int maxChunks) {
        List<Hit> hits = search(query, maxChunks);
        if (hits.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < hits.size(); i++) {
            Hit h = hits.get(i);
            if (i > 0) sb.append("\n\n");
            sb.append("Source ").append(i + 1).append(": ").append(h.citation()).append('\n');
            sb.append(h.chunk.text);
        }
        return sb.toString();
    }

    private static List<String> chunkText(String text, int maxChars) {
        List<String> out = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxChars);
            if (end < text.length()) {
                int ws = text.lastIndexOf(' ', end);
                if (ws > start + maxChars / 2) end = ws;
            }
            String part = text.substring(start, end).trim();
            if (!part.isEmpty()) out.add(part);
            start = end;
        }
        return out;
    }

    private static Map<String, Integer> tokenizeFreq(String text) {
        Map<String, Integer> tf = new HashMap<>();
        if (text == null) return tf;
        StringBuilder tok = new StringBuilder();
        for (int i = 0; i <= text.length(); i++) {
            char c = i < text.length() ? Character.toLowerCase(text.charAt(i)) : ' ';
            if (Character.isLetterOrDigit(c)) {
                tok.append(c);
            } else if (tok.length() > 0) {
                String w = tok.toString();
                tok.setLength(0);
                if (w.length() >= 2 && !STOP_WORDS.contains(w)) {
                    tf.put(w, tf.getOrDefault(w, 0) + 1);
                }
            }
        }
        return tf;
    }
}
