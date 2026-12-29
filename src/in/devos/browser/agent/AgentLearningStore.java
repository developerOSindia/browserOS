package in.devos.browser.agent;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

/**
 * Local-first, zero-history Personal Learning Store for browserOS Agent.
 * Stores ONLY user-approved facts, optional Job Application profile,
 * reusable playbooks, and scheduled watch tasks (cron-style metadata).
 * Never stores browsing history, passwords, OTPs, or payment details.
 *
 * <p>Single-process only: schedule coordination relies on the in-process
 * {@code SCHEDULE_LOCK} and is not intended for the {@code :private} process
 * (private mode disables scheduled bots).
 */
public final class AgentLearningStore {
    private static final String PREFS = "browseros_agent_learning";
    private static final String KEY_PROFILE = "job_profile";
    private static final String KEY_FACTS = "learned_facts";
    private static final String KEY_PLAYBOOKS = "playbooks";
    private static final String KEY_SCHEDULES = "cron_schedules";
    private static final Object SCHEDULE_LOCK = new Object();

    public static final class JobProfile {
        public String fullName = "";
        public String email = "";
        public String phone = "";
        public String targetRole = "";
        public String skills = "";
        public String experience = "";
        public String portfolioUrl = "";

        public boolean isEmpty() {
            return fullName.isEmpty() && targetRole.isEmpty() && skills.isEmpty() && experience.isEmpty();
        }

        public String toPromptContext() {
            if (isEmpty()) return "";
            StringBuilder sb = new StringBuilder("User Job Profile (user-approved, local-only):\n");
            if (!fullName.isEmpty()) sb.append("- Name: ").append(fullName).append("\n");
            if (!email.isEmpty()) sb.append("- Email: ").append(email).append("\n");
            if (!phone.isEmpty()) sb.append("- Phone: ").append(phone).append("\n");
            if (!targetRole.isEmpty()) sb.append("- Target Role: ").append(targetRole).append("\n");
            if (!skills.isEmpty()) sb.append("- Skills: ").append(skills).append("\n");
            if (!experience.isEmpty()) sb.append("- Experience: ").append(experience).append("\n");
            if (!portfolioUrl.isEmpty()) sb.append("- Portfolio: ").append(portfolioUrl).append("\n");
            return sb.toString();
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                .put("fullName", fullName)
                .put("email", email)
                .put("phone", phone)
                .put("targetRole", targetRole)
                .put("skills", skills)
                .put("experience", experience)
                .put("portfolioUrl", portfolioUrl);
        }

        static JobProfile fromJson(String raw) {
            JobProfile p = new JobProfile();
            if (raw == null || raw.isEmpty()) return p;
            try {
                JSONObject o = new JSONObject(raw);
                p.fullName = o.optString("fullName", "");
                p.email = o.optString("email", "");
                p.phone = o.optString("phone", "");
                p.targetRole = o.optString("targetRole", "");
                p.skills = o.optString("skills", "");
                p.experience = o.optString("experience", "");
                p.portfolioUrl = o.optString("portfolioUrl", "");
            } catch (Exception ignored) {}
            return p;
        }
    }

    public static final class Playbook {
        public final String id;
        public final String name;
        public final String goal;
        public Playbook(String id, String name, String goal) {
            this.id = id;
            this.name = name;
            this.goal = goal;
        }
    }

    public static final class CronTask {
        public static final String STATE_SCHEDULED = "SCHEDULED";
        public static final String STATE_FAILED = "FAILED";
        public static final String STATE_DISABLED = "DISABLED";
        public static final String STATE_REMINDER_ONLY = "REMINDER_ONLY";
        public static final String STATE_PAUSED_ZERO_HISTORY = "PAUSED_ZERO_HISTORY";

        public final String id;
        public final String name;
        public final String goal;
        public final int intervalMinutes;
        public final boolean enabled;
        /** Stable unique JobScheduler ID allocated from the dedicated cron range (0 = unassigned legacy). */
        public final int jobId;
        public final String scheduleState;
        public final String statusNote;

        public CronTask(String id, String name, String goal, int intervalMinutes, boolean enabled) {
            this(id, name, goal, intervalMinutes, enabled, 0,
                enabled ? STATE_SCHEDULED : STATE_DISABLED, "");
        }

        public CronTask(String id, String name, String goal, int intervalMinutes, boolean enabled,
                        int jobId, String scheduleState, String statusNote) {
            this.id = id == null ? "" : id.trim();
            this.name = name == null ? "" : name.trim();
            this.goal = goal == null ? "" : goal.trim();
            this.intervalMinutes = Math.max(15, intervalMinutes);
            this.enabled = enabled;
            this.jobId = Math.max(0, jobId);
            this.scheduleState = (scheduleState == null || scheduleState.trim().isEmpty())
                ? (enabled ? STATE_SCHEDULED : STATE_DISABLED)
                : scheduleState.trim();
            this.statusNote = statusNote == null ? "" : statusNote.trim();
        }
    }

    private final SharedPreferences prefs;

    public AgentLearningStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public JobProfile loadProfile() {
        return JobProfile.fromJson(prefs.getString(KEY_PROFILE, ""));
    }

    public void saveProfile(JobProfile profile) {
        try {
            prefs.edit().putString(KEY_PROFILE, profile.toJson().toString()).apply();
        } catch (Exception ignored) {}
    }

    public List<String> listFacts() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_FACTS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String f = arr.optString(i, "").trim();
                if (!f.isEmpty()) out.add(f);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void learnFact(String fact) {
        if (fact == null || fact.trim().isEmpty()) return;
        String clean = fact.trim();
        if (clean.length() > 400) clean = clean.substring(0, 400);
        // Never persist obvious secrets/OTPs/passwords
        String low = clean.toLowerCase(Locale.ROOT);
        if (low.contains("password=") || low.contains("otp:") || low.contains("sk-")) return;
        List<String> facts = listFacts();
        if (!facts.contains(clean)) {
            facts.add(0, clean);
            while (facts.size() > 40) facts.remove(facts.size() - 1);
            JSONArray arr = new JSONArray();
            for (String f : facts) arr.put(f);
            prefs.edit().putString(KEY_FACTS, arr.toString()).apply();
        }
    }

    public void removeFact(int idx) {
        List<String> facts = listFacts();
        if (idx < 0 || idx >= facts.size()) return;
        facts.remove(idx);
        JSONArray arr = new JSONArray();
        for (String f : facts) arr.put(f);
        prefs.edit().putString(KEY_FACTS, arr.toString()).apply();
    }

    public List<Playbook> listPlaybooks() {
        List<Playbook> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_PLAYBOOKS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Playbook(o.optString("id"), o.optString("name"), o.optString("goal")));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void savePlaybook(String name, String goal) {
        if (name == null || name.trim().isEmpty() || goal == null || goal.trim().isEmpty()) return;
        List<Playbook> list = listPlaybooks();
        list.add(0, new Playbook(UUID.randomUUID().toString(), name.trim(), goal.trim()));
        try {
            JSONArray arr = new JSONArray();
            for (Playbook p : list) {
                arr.put(new JSONObject().put("id", p.id).put("name", p.name).put("goal", p.goal));
            }
            prefs.edit().putString(KEY_PLAYBOOKS, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    public List<CronTask> listSchedules() {
        synchronized (SCHEDULE_LOCK) {
            return listSchedulesLocked();
        }
    }

    private List<CronTask> listSchedulesLocked() {
        List<CronTask> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_SCHEDULES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new CronTask(
                    o.optString("id"),
                    o.optString("name"),
                    o.optString("goal"),
                    o.optInt("interval", 360),
                    o.optBoolean("enabled", true),
                    o.optInt("jobId", 0),
                    o.optString("scheduleState", o.optBoolean("enabled", true)
                        ? CronTask.STATE_SCHEDULED : CronTask.STATE_DISABLED),
                    o.optString("statusNote", "")
                ));
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void saveSchedulesCommit(List<CronTask> list) {
        try {
            JSONArray arr = new JSONArray();
            for (CronTask t : list) {
                arr.put(new JSONObject()
                    .put("id", t.id)
                    .put("name", t.name)
                    .put("goal", t.goal)
                    .put("interval", t.intervalMinutes)
                    .put("enabled", t.enabled)
                    .put("jobId", t.jobId)
                    .put("scheduleState", t.scheduleState)
                    .put("statusNote", t.statusNote));
            }
            prefs.edit().putString(KEY_SCHEDULES, arr.toString()).commit();
        } catch (Exception ignored) {}
    }

    /** Allocates the lowest unused JobScheduler ID in [base, max] avoiding all existing persisted tasks. */
    public static int allocateUniqueJobId(Collection<Integer> usedIds, int base, int max) {
        Set<Integer> used = new HashSet<>();
        if (usedIds != null) {
            for (Integer id : usedIds) {
                if (id != null && id >= base && id <= max) used.add(id);
            }
        }
        for (int candidate = base; candidate <= max; candidate++) {
            if (!used.contains(candidate)) return candidate;
        }
        return -1;
    }

    public void addSchedule(String name, String goal, int intervalMinutes) {
        addScheduleWithState(name, goal, intervalMinutes, 0, CronTask.STATE_DISABLED, "Pending schedule");
    }

    public CronTask addScheduleWithState(String name, String goal, int intervalMinutes,
                                         int jobId, String scheduleState, String statusNote) {
        if (name == null || name.trim().isEmpty() || goal == null || goal.trim().isEmpty()) return null;
        synchronized (SCHEDULE_LOCK) {
            List<CronTask> list = listSchedulesLocked();
            CronTask created = new CronTask(
                UUID.randomUUID().toString(),
                name.trim(),
                goal.trim(),
                Math.max(15, intervalMinutes),
                true,
                jobId,
                scheduleState,
                statusNote
            );
            list.add(0, created);
            saveSchedulesCommit(list);
            return created;
        }
    }

    public CronTask allocateAndAddSchedule(String name, String goal, int intervalMinutes,
                                           int base, int max) {
        if (name == null || name.trim().isEmpty() || goal == null || goal.trim().isEmpty()) return null;
        synchronized (SCHEDULE_LOCK) {
            List<CronTask> list = listSchedulesLocked();
            Set<Integer> used = new HashSet<>();
            for (CronTask t : list) if (t.jobId > 0) used.add(t.jobId);
            int jobId = allocateUniqueJobId(used, base, max);
            String state = jobId > 0 ? CronTask.STATE_DISABLED : CronTask.STATE_FAILED;
            String note = jobId > 0 ? "" : "Scheduled bot ID range exhausted.";
            CronTask created = new CronTask(
                UUID.randomUUID().toString(),
                name.trim(),
                goal.trim(),
                Math.max(15, intervalMinutes),
                true,
                Math.max(0, jobId),
                state,
                note
            );
            list.add(0, created);
            saveSchedulesCommit(list);
            return created;
        }
    }

    /**
     * Atomically migrates legacy entries, looks up an existing schedule matching {@code id} or
     * ({@code name}, {@code goal}), or allocates and persists a new schedule with a unique jobId.
     */
    public CronTask findOrAllocateSchedule(String id, String name, String goal, int intervalMinutes,
                                           int base, int max) {
        String cleanId = id == null ? "" : id.trim();
        String cleanName = name == null ? "" : name.trim();
        String cleanGoal = goal == null ? "" : goal.trim();
        if (cleanName.isEmpty() || cleanGoal.isEmpty()) return null;
        synchronized (SCHEDULE_LOCK) {
            List<CronTask> list = new ArrayList<>(migrateMissingJobIdsLocked(base, max));
            for (CronTask t : list) {
                boolean matchesId = !cleanId.isEmpty() && cleanId.equals(t.id);
                boolean matchesContent = cleanName.equals(t.name) && cleanGoal.equals(t.goal);
                if (matchesId || matchesContent) {
                    return t;
                }
            }
            Set<Integer> used = new HashSet<>();
            for (CronTask t : list) {
                if (t.jobId >= base && t.jobId <= max) used.add(t.jobId);
            }
            int jobId = allocateUniqueJobId(used, base, max);
            String state = jobId > 0 ? CronTask.STATE_DISABLED : CronTask.STATE_FAILED;
            String note = jobId > 0 ? "" : "Scheduled bot ID range exhausted.";
            CronTask created = new CronTask(
                cleanId.isEmpty() ? UUID.randomUUID().toString() : cleanId,
                cleanName,
                cleanGoal,
                Math.max(15, intervalMinutes),
                true,
                Math.max(0, jobId),
                state,
                note
            );
            list.add(0, created);
            saveSchedulesCommit(list);
            return created;
        }
    }

    /** Migrates any legacy schedules lacking a unique jobId and persists the assigned IDs. */
    public List<CronTask> migrateMissingJobIds(int base, int max) {
        synchronized (SCHEDULE_LOCK) {
            return migrateMissingJobIdsLocked(base, max);
        }
    }

    private List<CronTask> migrateMissingJobIdsLocked(int base, int max) {
        List<CronTask> list = listSchedulesLocked();
        Set<Integer> used = new HashSet<>();
        for (CronTask t : list) {
            if (t.jobId >= base && t.jobId <= max && !used.contains(t.jobId)) {
                used.add(t.jobId);
            }
        }
        boolean changed = false;
        Set<Integer> seen = new HashSet<>();
        List<CronTask> migrated = new ArrayList<>(list.size());
        for (CronTask t : list) {
            int jid = t.jobId;
            if (jid < base || jid > max || !seen.add(jid)) {
                int next = allocateUniqueJobId(used, base, max);
                if (next > 0) {
                    jid = next;
                    used.add(next);
                    seen.add(next);
                    changed = true;
                } else {
                    jid = 0;
                    changed = true;
                }
            }
            migrated.add(jid == t.jobId ? t : new CronTask(
                t.id, t.name, t.goal, t.intervalMinutes, t.enabled, jid, t.scheduleState, t.statusNote));
        }
        if (changed) saveSchedulesCommit(migrated);
        return migrated;
    }

    public CronTask updateScheduleState(String taskId, int jobId, String scheduleState, String statusNote) {
        if (taskId == null || taskId.isEmpty()) return null;
        synchronized (SCHEDULE_LOCK) {
            List<CronTask> list = listSchedulesLocked();
            for (int i = 0; i < list.size(); i++) {
                CronTask t = list.get(i);
                if (taskId.equals(t.id)) {
                    CronTask next = new CronTask(
                        t.id, t.name, t.goal, t.intervalMinutes, t.enabled,
                        jobId > 0 ? jobId : t.jobId, scheduleState, statusNote);
                    list.set(i, next);
                    saveSchedulesCommit(list);
                    return next;
                }
            }
            return null;
        }
    }

    public CronTask setScheduleEnabled(String taskId, boolean enabled) {
        if (taskId == null || taskId.isEmpty()) return null;
        synchronized (SCHEDULE_LOCK) {
            List<CronTask> list = listSchedulesLocked();
            for (int i = 0; i < list.size(); i++) {
                CronTask t = list.get(i);
                if (taskId.equals(t.id)) {
                    // Stay DISABLED until CronBotScheduler actually schedules the job.
                    String nextState = CronTask.STATE_DISABLED;
                    CronTask next = new CronTask(
                        t.id, t.name, t.goal, t.intervalMinutes, enabled, t.jobId, nextState, enabled ? "" : "Disabled by user");
                    list.set(i, next);
                    saveSchedulesCommit(list);
                    return next;
                }
            }
            return null;
        }
    }

    public CronTask removeSchedule(String taskId) {
        if (taskId == null || taskId.isEmpty()) return null;
        synchronized (SCHEDULE_LOCK) {
            List<CronTask> list = listSchedulesLocked();
            CronTask removed = null;
            for (Iterator<CronTask> it = list.iterator(); it.hasNext(); ) {
                CronTask t = it.next();
                if (taskId.equals(t.id)) {
                    removed = t;
                    it.remove();
                    break;
                }
            }
            if (removed != null) saveSchedulesCommit(list);
            return removed;
        }
    }

    public void clearSchedules() {
        synchronized (SCHEDULE_LOCK) {
            prefs.edit().remove(KEY_SCHEDULES).commit();
        }
    }

    public String buildAgentMemoryPrompt() {
        StringBuilder sb = new StringBuilder();
        String prof = loadProfile().toPromptContext();
        if (!prof.isEmpty()) sb.append(prof).append("\n");
        List<String> facts = listFacts();
        if (!facts.isEmpty()) {
            sb.append("User-approved learned facts:\n");
            for (int i = 0; i < Math.min(12, facts.size()); i++) {
                sb.append("- ").append(facts.get(i)).append("\n");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    public void wipeAll() {
        synchronized (SCHEDULE_LOCK) {
            prefs.edit().clear().commit();
        }
    }
}
