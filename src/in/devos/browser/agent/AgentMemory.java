package in.devos.browser.agent;

import java.util.*;

/**
 * Bounded task memory tracking visited URLs, extracted evidence, citations, and repeated action counts.
 */
public final class AgentMemory {
    public static final class Citation {
        public final String url;
        public final String title;
        public final String excerpt;
        public final long timestampMs;

        public Citation(String url, String title, String excerpt, long timestampMs) {
            this.url = url == null ? "" : url;
            this.title = title == null ? "" : title;
            this.excerpt = excerpt == null ? "" : excerpt;
            this.timestampMs = timestampMs;
        }
    }

    private final List<String> stepHistory = new ArrayList<>();
    private final Map<String, Integer> actionCounts = new HashMap<>();
    private final LinkedHashMap<String, Citation> citations = new LinkedHashMap<>();
    private final List<String> visitedUrls = new ArrayList<>();

    public void recordAction(AgentAction action, String resultSummary) {
        String sig = action.signature();
        actionCounts.put(sig, actionCounts.getOrDefault(sig, 0) + 1);
        String trimmed = resultSummary == null ? "" : resultSummary.substring(0, Math.min(400, resultSummary.length()));
        stepHistory.add(action.tool + "(" + action.args + ") -> " + trimmed);
        if (stepHistory.size() > 30) stepHistory.remove(0);
    }

    public int countFor(AgentAction action) {
        return actionCounts.getOrDefault(action.signature(), 0);
    }

    public void addVisited(String url) {
        if (url != null && !url.isEmpty() && !visitedUrls.contains(url)) {
            visitedUrls.add(url);
        }
    }

    public void addCitation(String url, String title, String excerpt) {
        if (url == null || url.isEmpty()) return;
        String safeExcerpt = excerpt == null ? "" : excerpt.substring(0, Math.min(600, excerpt.length()));
        citations.put(url, new Citation(url, title, safeExcerpt, System.currentTimeMillis()));
    }

    public List<String> stepHistory() {
        return Collections.unmodifiableList(stepHistory);
    }

    public List<String> visitedUrls() {
        return Collections.unmodifiableList(visitedUrls);
    }

    public Collection<Citation> citations() {
        return Collections.unmodifiableCollection(citations.values());
    }

    public String formatCitationsMarkdown() {
        if (citations.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\n\n## Sources\n");
        int i = 1;
        for (Citation c : citations.values()) {
            sb.append(i++).append(". [")
                .append(c.title.isEmpty() ? c.url : c.title)
                .append("](").append(c.url).append(")\n");
        }
        return sb.toString();
    }
}
