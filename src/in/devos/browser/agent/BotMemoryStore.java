package in.devos.browser.agent;

import java.util.*;

/**
 * Pure-Java per-bot isolated memory & Mission Board data models
 * (inspired by suparagent, DeepSeekBot/Tobs, duskbot, kwant, and 5dive).
 *
 * Persistence is strictly controlled by the Android host (disabled in Private Mode,
 * Zero History, and whenever bot.persistMemory == false).
 */
public final class BotMemoryStore {
    public static final int MAX_NOTES_PER_BOT = 30;
    public static final int MAX_NOTE_CHARS = 280;
    public static final int MAX_MISSIONS = 60;

    public static final class Note {
        public final String id;
        public final String botId;
        public final String text;
        public final long createdAtMs;

        public Note(String id, String botId, String text, long createdAtMs) {
            this.id = id == null ? "" : id.trim();
            this.botId = AgentStudio.normalizeHandle(botId);
            String clean = text == null ? "" : text.trim();
            this.text = clean.length() > MAX_NOTE_CHARS ? clean.substring(0, MAX_NOTE_CHARS) : clean;
            this.createdAtMs = createdAtMs;
        }
    }

    public static final class Mission {
        public final String id;
        public final String botId;
        public final String botName;
        public final String goal;
        public final String status; // queued, running, awaiting_approval, completed, failed, cancelled, handoff
        public final String handoffFromBotId;
        public final String summary;
        public final long updatedAtMs;

        public Mission(String id, String botId, String botName, String goal, String status,
                       String handoffFromBotId, String summary, long updatedAtMs) {
            this.id = id == null ? "" : id.trim();
            this.botId = AgentStudio.normalizeHandle(botId);
            this.botName = botName == null ? "" : botName.trim();
            this.goal = goal == null ? "" : goal.trim();
            this.status = status == null ? "queued" : status.trim().toLowerCase(Locale.ROOT);
            this.handoffFromBotId = AgentStudio.normalizeHandle(handoffFromBotId);
            String sum = summary == null ? "" : summary.trim();
            this.summary = sum.length() > 360 ? sum.substring(0, 360) : sum;
            this.updatedAtMs = updatedAtMs;
        }
    }

    private final LinkedHashMap<String, List<Note>> notesByBot = new LinkedHashMap<>();
    private final List<Mission> missions = new ArrayList<>();

    public synchronized Note addNote(String botId, String rawText, long nowMs) {
        String key = AgentStudio.normalizeHandle(botId);
        if (key.isEmpty() || rawText == null || rawText.trim().isEmpty()) return null;
        String safe = AgentMemory.sanitizeUntrustedText(rawText.trim(), MAX_NOTE_CHARS);
        Note note = new Note("bn-" + nowMs + "-" + (Math.abs(safe.hashCode()) % 10000), key, safe, nowMs);
        List<Note> list = notesByBot.computeIfAbsent(key, k -> new ArrayList<>());
        list.add(0, note);
        while (list.size() > MAX_NOTES_PER_BOT) list.remove(list.size() - 1);
        return note;
    }

    public synchronized List<Note> listNotes(String botId) {
        String key = AgentStudio.normalizeHandle(botId);
        List<Note> list = notesByBot.get(key);
        return list == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(list));
    }

    public synchronized boolean removeNote(String botId, String noteId) {
        List<Note> list = notesByBot.get(AgentStudio.normalizeHandle(botId));
        if (list == null) return false;
        return list.removeIf(n -> n.id.equals(noteId));
    }

    public synchronized void clearBot(String botId) {
        notesByBot.remove(AgentStudio.normalizeHandle(botId));
    }

    public synchronized void clearAll() {
        notesByBot.clear();
        missions.clear();
    }

    public synchronized String formatForPrompt(String botId, int maxChars) {
        List<Note> list = notesByBot.get(AgentStudio.normalizeHandle(botId));
        if (list == null || list.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("Bot-scoped memory (user-approved preferences for @")
            .append(AgentStudio.normalizeHandle(botId)).append("):\n");
        for (Note n : list) {
            String line = "- " + n.text + "\n";
            if (sb.length() + line.length() > maxChars) break;
            sb.append(line);
        }
        return sb.toString().trim();
    }

    public synchronized void upsertMission(Mission m) {
        if (m == null || m.id.isEmpty()) return;
        missions.removeIf(old -> old.id.equals(m.id));
        missions.add(0, m);
        missions.sort((a, b) -> Long.compare(b.updatedAtMs, a.updatedAtMs));
        while (missions.size() > MAX_MISSIONS) missions.remove(missions.size() - 1);
    }

    public synchronized List<Mission> listMissions() {
        return Collections.unmodifiableList(new ArrayList<>(missions));
    }

    /**
     * Pure-Java privacy-synchronized coordinator so bot notes/missions cannot be recreated
     * after Zero History is enabled, and concurrent writes cannot overwrite each other.
     */
    public static final class MemoryCoordinator {
        private final Object lock = new Object();

        public interface PrivacyCheck {
            boolean isHistoryAllowed();
        }

        public interface NoteBackend {
            List<Note> loadNotes();
            void saveNotes(List<Note> notes);
        }

        public interface MissionBackend {
            List<Mission> loadMissions();
            void saveMissions(List<Mission> missions);
        }

        public Note addNote(NoteBackend backend, PrivacyCheck privacy, String botId, String text, long nowMs) {
            synchronized (lock) {
                if (!privacy.isHistoryAllowed()) return null;
                List<Note> current = new ArrayList<>(backend.loadNotes());
                BotMemoryStore temp = new BotMemoryStore();
                Note note = temp.addNote(botId, text, nowMs);
                if (note == null) return null;
                current.add(0, note);
                Map<String, List<Note>> byBot = new LinkedHashMap<>();
                for (Note n : current) {
                    byBot.computeIfAbsent(n.botId, k -> new ArrayList<>()).add(n);
                }
                List<Note> trimmed = new ArrayList<>();
                for (List<Note> group : byBot.values()) {
                    group.sort((a, b) -> Long.compare(b.createdAtMs, a.createdAtMs));
                    for (int i = 0; i < Math.min(group.size(), MAX_NOTES_PER_BOT); i++) {
                        trimmed.add(group.get(i));
                    }
                }
                backend.saveNotes(trimmed);
                return note;
            }
        }

        public boolean removeNote(NoteBackend backend, String botId, String noteId) {
            synchronized (lock) {
                String key = AgentStudio.normalizeHandle(botId);
                List<Note> current = new ArrayList<>(backend.loadNotes());
                boolean removed = current.removeIf(n -> n.botId.equals(key) && n.id.equals(noteId));
                if (removed) backend.saveNotes(current);
                return removed;
            }
        }

        public void clearBotNotes(NoteBackend backend, String botId) {
            synchronized (lock) {
                String key = AgentStudio.normalizeHandle(botId);
                List<Note> current = new ArrayList<>(backend.loadNotes());
                current.removeIf(n -> n.botId.equals(key));
                backend.saveNotes(current);
            }
        }

        public boolean recordMission(MissionBackend backend, PrivacyCheck privacy, Mission mission) {
            synchronized (lock) {
                if (!privacy.isHistoryAllowed() || mission == null || mission.id.isEmpty()) return false;
                List<Mission> current = new ArrayList<>(backend.loadMissions());
                current.removeIf(old -> old.id.equals(mission.id));
                current.add(0, mission);
                current.sort((a, b) -> Long.compare(b.updatedAtMs, a.updatedAtMs));
                if (current.size() > MAX_MISSIONS) {
                    current = new ArrayList<>(current.subList(0, MAX_MISSIONS));
                }
                backend.saveMissions(current);
                return true;
            }
        }

        public void applyZeroHistoryToggle(Runnable persistSettingSync, Runnable clearNotesAndMissions, boolean enabled) {
            synchronized (lock) {
                if (persistSettingSync != null) persistSettingSync.run();
                if (enabled && clearNotesAndMissions != null) clearNotesAndMissions.run();
            }
        }

        public void runExclusive(Runnable action) {
            synchronized (lock) {
                if (action != null) action.run();
            }
        }
    }

    public static String serializeNote(Note n) {
        return esc(n.id) + "\t" + esc(n.botId) + "\t" + esc(n.text) + "\t" + n.createdAtMs;
    }

    public static Note deserializeNote(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String[] p = raw.split("\t", -1);
        if (p.length < 4) return null;
        try {
            return new Note(unesc(p[0]), unesc(p[1]), unesc(p[2]), Long.parseLong(p[3]));
        } catch (Exception e) {
            return null;
        }
    }

    public static String serializeMission(Mission m) {
        return esc(m.id) + "\t" + esc(m.botId) + "\t" + esc(m.botName) + "\t" + esc(m.goal) + "\t"
            + esc(m.status) + "\t" + esc(m.handoffFromBotId) + "\t" + esc(m.summary) + "\t" + m.updatedAtMs;
    }

    public static Mission deserializeMission(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String[] p = raw.split("\t", -1);
        if (p.length < 8) return null;
        try {
            return new Mission(unesc(p[0]), unesc(p[1]), unesc(p[2]), unesc(p[3]),
                unesc(p[4]), unesc(p[5]), unesc(p[6]), Long.parseLong(p[7]));
        } catch (Exception e) {
            return null;
        }
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n");
    }

    private static String unesc(String s) {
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
}
