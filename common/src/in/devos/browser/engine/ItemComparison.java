package in.devos.browser.engine;

import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Pure-Java comparison builder for 2+ user-selected saved pages, notes, or sources.
 * Explicitly flags missing, unverified, or uncertain fields rather than guessing.
 */
public final class ItemComparison {
    public static final class Entry {
        public final String title;
        public final String url;
        public final String body;
        public final String collection;
        public final long updatedAtMs;

        public Entry(String title, String url, String body, String collection, long updatedAtMs) {
            this.title = title == null ? "" : title.trim();
            this.url = url == null ? "" : url.trim();
            this.body = body == null ? "" : body;
            this.collection = collection == null ? "" : collection.trim();
            this.updatedAtMs = updatedAtMs;
        }
    }

    public static final class Summary {
        public final String markdown;
        public final int itemCount;
        public final boolean hasMissingFields;

        public Summary(String markdown, int itemCount, boolean hasMissingFields) {
            this.markdown = markdown;
            this.itemCount = itemCount;
            this.hasMissingFields = hasMissingFields;
        }
    }

    private ItemComparison() {}

    public static Summary compare(List<Entry> entries) {
        if (entries == null || entries.size() < 2) {
            return new Summary("Select at least 2 items to compare.", entries == null ? 0 : entries.size(), true);
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        boolean anyMissing = false;
        StringBuilder sb = new StringBuilder("# Comparison (" + entries.size() + " items)\n\n");

        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            PageActionHelper.KeyDetails details = PageActionHelper.extractKeyDetails(e.body);
            int words = e.body.trim().isEmpty() ? 0 : e.body.trim().split("\\s+").length;
            String savedDate = e.updatedAtMs > 0 ? fmt.format(new Date(e.updatedAtMs)) : "Date unknown";
            if (e.url.isEmpty() || details.dates.isEmpty() || details.fees.isEmpty()) anyMissing = true;

            sb.append("## ").append(i + 1).append(". ")
              .append(e.title.isEmpty() ? "Untitled item" : e.title).append('\n');
            sb.append("- **Source**: ").append(e.url.isEmpty() ? "Not recorded (missing link)" : e.url).append('\n');
            sb.append("- **Saved**: ").append(savedDate).append(" · **Words**: ").append(words);
            if (!e.collection.isEmpty()) sb.append(" · **Collection**: ").append(e.collection);
            sb.append('\n');
            sb.append("- **Dates found**: ").append(details.dates.isEmpty() ? "None detected" : String.join(", ", details.dates)).append('\n');
            sb.append("- **Fees/Amounts**: ").append(details.fees.isEmpty() ? "None detected" : String.join(", ", details.fees)).append('\n');
            sb.append("- **Contacts**: ");
            List<String> contacts = new ArrayList<>();
            contacts.addAll(details.emails);
            contacts.addAll(details.phones);
            sb.append(contacts.isEmpty() ? "None detected" : String.join(", ", contacts)).append('\n');
            if (!details.uncertainties.isEmpty()) {
                sb.append("- **Uncertainty**: ").append(String.join("; ", details.uncertainties)).append('\n');
            }
            sb.append('\n');
        }
        if (anyMissing) {
            sb.append("> Missing or unrecorded fields are labeled honestly above. Open original links to confirm before deciding.\n");
        }
        return new Summary(sb.toString().trim(), entries.size(), anyMissing);
    }
}
