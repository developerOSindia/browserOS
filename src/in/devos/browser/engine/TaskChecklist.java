package in.devos.browser.engine;

import java.util.*;

/**
 * Pure-Java everyday goal checklist manager.
 * Explicitly distinguishes generated suggestions from user-completed actions.
 */
public final class TaskChecklist {
    public static final class Item {
        public final String id;
        public final String text;
        public final boolean completed;
        public final boolean suggested;
        public final String sourceUrl;

        public Item(String id, String text, boolean completed, boolean suggested, String sourceUrl) {
            this.id = id == null ? "" : id;
            this.text = text == null ? "" : text.trim();
            this.completed = completed;
            this.suggested = suggested;
            this.sourceUrl = sourceUrl == null ? "" : sourceUrl.trim();
        }

        public Item toggleCompleted() {
            return new Item(id, text, !completed, suggested, sourceUrl);
        }
    }

    public static final class Checklist {
        public final String id;
        public final String title;
        public final List<Item> items;
        public final long createdAtMs;

        public Checklist(String id, String title, List<Item> items, long createdAtMs) {
            this.id = id == null ? "" : id;
            this.title = title == null ? "" : title.trim();
            this.items = Collections.unmodifiableList(new ArrayList<>(items == null ? Collections.emptyList() : items));
            this.createdAtMs = createdAtMs;
        }

        public int completedCount() {
            int n = 0;
            for (Item it : items) if (it.completed) n++;
            return n;
        }

        public int progressPercent() {
            if (items.isEmpty()) return 0;
            return Math.round((completedCount() * 100f) / items.size());
        }
    }

    private TaskChecklist() {}

    /**
     * Breaks an everyday goal into starter steps marked suggested=true, completed=false.
     * Generated suggestions are never marked completed automatically.
     */
    public static Checklist breakDownGoal(String rawGoal, long nowMs) {
        String goal = rawGoal == null ? "" : rawGoal.trim();
        String low = goal.toLowerCase(Locale.ROOT);
        String id = "chk-" + nowMs;
        List<String> steps = new ArrayList<>();

        if (containsAny(low, "passport", "license", "renew", "visa", "form", "application", "apply", "tax")) {
            steps.add("Verify the official government/organization website URL before entering data.");
            steps.add("Check required documents, eligibility rules, and exact fees.");
            steps.add("Note the deadline or appointment date.");
            steps.add("Save a copy of the page or checklist notes offline.");
            steps.add("Review everything carefully and submit manually yourself.");
        } else if (containsAny(low, "buy", "compare", "phone", "laptop", "product", "price")) {
            steps.add("Save 2 or more candidate pages to your Knowledge Library.");
            steps.add("Compare prices, warranties, dates, and return policies.");
            steps.add("Check reviews from independent sources.");
            steps.add("Verify the store URL and payment safety before purchasing.");
        } else if (containsAny(low, "study", "learn", "exam", "course", "research", "topic")) {
            steps.add("Save key articles into a project collection.");
            steps.add("Use Read Aloud or Explain Simply on dense sections.");
            steps.add("Run Learning Mode for hints and practice questions.");
            steps.add("Compare claims across at least two public sources.");
        } else if (containsAny(low, "trip", "travel", "flight", "hotel", "train")) {
            steps.add("Check travel dates, cancellation rules, and total fees.");
            steps.add("Save confirmation numbers or directions offline (avoid storing passwords).");
            steps.add("Check official baggage, ID, or entry requirements.");
        } else {
            steps.add("Clarify what information or outcome you need for: " + (goal.isEmpty() ? "your goal" : goal));
            steps.add("Collect at least one verified public source page.");
            steps.add("Review key dates, costs, or requirements.");
            steps.add("Save useful passages to a collection and confirm next action.");
        }

        List<Item> items = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            items.add(new Item(id + "-" + i, steps.get(i), false, true, ""));
        }
        return new Checklist(id, goal.isEmpty() ? "Everyday Checklist" : goal, items, nowMs);
    }

    public static Checklist toggleItem(Checklist list, String itemId) {
        List<Item> next = new ArrayList<>(list.items.size());
        for (Item it : list.items) {
            next.add(it.id.equals(itemId) ? it.toggleCompleted() : it);
        }
        return new Checklist(list.id, list.title, next, list.createdAtMs);
    }

    public static Checklist addItem(Checklist list, String text, boolean suggested, String sourceUrl) {
        String clean = text == null ? "" : text.trim();
        if (clean.isEmpty()) return list;
        List<Item> next = new ArrayList<>(list.items);
        next.add(new Item(list.id + "-" + next.size() + "-" + clean.hashCode(), clean, false, suggested, sourceUrl));
        return new Checklist(list.id, list.title, next, list.createdAtMs);
    }

    public static String serialize(Checklist list) {
        StringBuilder sb = new StringBuilder();
        sb.append(escape(list.id)).append('\t')
          .append(escape(list.title)).append('\t')
          .append(list.createdAtMs).append('\n');
        for (Item it : list.items) {
            sb.append(escape(it.id)).append('\t')
              .append(it.completed ? '1' : '0').append('\t')
              .append(it.suggested ? '1' : '0').append('\t')
              .append(escape(it.sourceUrl)).append('\t')
              .append(escape(it.text)).append('\n');
        }
        return sb.toString();
    }

    public static Checklist deserialize(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String[] lines = raw.split("\\n");
        if (lines.length == 0) return null;
        String[] hdr = lines[0].split("\\t", -1);
        if (hdr.length < 3) return null;
        long ts = 0L;
        try { ts = Long.parseLong(hdr[2]); } catch (NumberFormatException ignored) {}
        List<Item> items = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isEmpty()) continue;
            String[] cols = lines[i].split("\\t", 5);
            if (cols.length < 5) continue;
            items.add(new Item(unescape(cols[0]), unescape(cols[4]), "1".equals(cols[1]), "1".equals(cols[2]), unescape(cols[3])));
        }
        return new Checklist(unescape(hdr[0]), unescape(hdr[1]), items, ts);
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n");
    }

    private static String unescape(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                if (n == 't') out.append('\t');
                else if (n == 'n') out.append('\n');
                else out.append(n);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static boolean containsAny(String hay, String... needles) {
        for (String n : needles) if (hay.contains(n)) return true;
        return false;
    }
}
