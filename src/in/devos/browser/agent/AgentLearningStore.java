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
 */
public final class AgentLearningStore {
    private static final String PREFS = "browseros_agent_learning";
    private static final String KEY_PROFILE = "job_profile";
    private static final String KEY_FACTS = "learned_facts";
    private static final String KEY_PLAYBOOKS = "playbooks";
    private static final String KEY_SCHEDULES = "cron_schedules";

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
        public final String id;
        public final String name;
        public final String goal;
        public final int intervalMinutes;
        public final boolean enabled;
        public CronTask(String id, String name, String goal, int intervalMinutes, boolean enabled) {
            this.id = id;
            this.name = name;
            this.goal = goal;
            this.intervalMinutes = intervalMinutes;
            this.enabled = enabled;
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
        List<CronTask> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_SCHEDULES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new CronTask(o.optString("id"), o.optString("name"),
                    o.optString("goal"), o.optInt("interval", 360), o.optBoolean("enabled", true)));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void addSchedule(String name, String goal, int intervalMinutes) {
        if (name == null || name.trim().isEmpty() || goal == null || goal.trim().isEmpty()) return;
        List<CronTask> list = listSchedules();
        list.add(0, new CronTask(UUID.randomUUID().toString(), name.trim(), goal.trim(),
            Math.max(15, intervalMinutes), true));
        try {
            JSONArray arr = new JSONArray();
            for (CronTask t : list) {
                arr.put(new JSONObject().put("id", t.id).put("name", t.name)
                    .put("goal", t.goal).put("interval", t.intervalMinutes).put("enabled", t.enabled));
            }
            prefs.edit().putString(KEY_SCHEDULES, arr.toString()).apply();
        } catch (Exception ignored) {}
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
        prefs.edit().clear().apply();
    }
}
