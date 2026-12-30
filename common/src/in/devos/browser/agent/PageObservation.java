package in.devos.browser.agent;

import java.util.*;

/**
 * Bounded structured snapshot of a webpage produced by observation tools.
 * Element IDs are explicitly bound to {@link #observationId} and {@link #url} so stale
 * references from earlier pages or DOM states are rejected before clicking or typing.
 */
public final class PageObservation {
    public static final class InteractiveElement {
        public final int id;
        public final String tag;
        public final String role;
        public final String inputType;
        public final String label;
        public final String href;

        public InteractiveElement(int id, String tag, String role, String inputType, String label, String href) {
            this.id = id;
            this.tag = tag == null ? "" : tag;
            this.role = role == null ? "" : role;
            this.inputType = inputType == null ? "" : inputType;
            this.label = label == null ? "" : label;
            this.href = href == null ? "" : href;
        }
    }

    public static final class LinkRef {
        public final String label;
        public final String url;

        public LinkRef(String label, String url) {
            this.label = label == null ? "" : label;
            this.url = url == null ? "" : url;
        }
    }

    public final String observationId;
    public final String url;
    public final String title;
    public final boolean loading;
    public final boolean canGoBack;
    public final boolean canGoForward;
    public final String visibleText;
    public final List<InteractiveElement> elements;
    public final List<LinkRef> links;
    public final String tables;
    public final AgentPageGuard.Blocker blocker;
    public final String source;
    public final String limitationsNote;
    public final long timestampMs;

    public PageObservation(
            String observationId,
            String url,
            String title,
            boolean loading,
            boolean canGoBack,
            boolean canGoForward,
            String visibleText,
            List<InteractiveElement> elements,
            List<LinkRef> links,
            String tables,
            AgentPageGuard.Blocker blocker,
            String source,
            String limitationsNote,
            long timestampMs
    ) {
        this.observationId = observationId == null ? "" : observationId;
        this.url = url == null ? "" : url;
        this.title = title == null ? "" : title;
        this.loading = loading;
        this.canGoBack = canGoBack;
        this.canGoForward = canGoForward;
        this.visibleText = visibleText == null ? "" : visibleText;
        this.elements = elements == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(elements));
        this.links = links == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(links));
        this.tables = tables == null ? "" : tables;
        this.blocker = blocker == null ? AgentPageGuard.Blocker.NONE : blocker;
        this.source = (source == null || source.isEmpty()) ? "dom" : source;
        this.limitationsNote = limitationsNote == null ? "" : limitationsNote;
        this.timestampMs = timestampMs;
    }

    public boolean matchesReference(String expectedObsId, String currentUrl) {
        if (observationId.isEmpty() || expectedObsId == null || expectedObsId.trim().isEmpty()) return false;
        if (!observationId.equals(expectedObsId.trim())) return false;
        String nowUrl = currentUrl == null ? "" : currentUrl.trim();
        return url.equals(nowUrl);
    }

    public boolean containsElement(int id) {
        for (InteractiveElement el : elements) {
            if (el.id == id) return true;
        }
        return false;
    }

    public String formatElementsBounded(int maxChars) {
        StringBuilder sb = new StringBuilder();
        if (!observationId.isEmpty()) {
            sb.append("obs=").append(observationId)
              .append(" url=").append(url)
              .append(" nav=").append(canGoBack ? "back" : "no-back").append('/').append(canGoForward ? "fwd" : "no-fwd")
              .append('\n');
        }
        for (InteractiveElement el : elements) {
            String line = "[" + el.id + "] " + el.tag
                    + (el.role.isEmpty() ? "" : "(" + el.role + ")")
                    + (el.label.isEmpty() ? "" : " \"" + AgentMemory.sanitizeUntrustedText(el.label, 60) + "\"")
                    + (el.href.isEmpty() ? "" : " -> " + AgentMemory.sanitizeUntrustedText(el.href, 80))
                    + '\n';
            if (sb.length() + line.length() > maxChars) break;
            sb.append(line);
        }
        if (!limitationsNote.isEmpty() && sb.length() + limitationsNote.length() + 12 <= maxChars) {
            sb.append("Note: ").append(limitationsNote).append('\n');
        }
        return sb.toString().trim();
    }
}
