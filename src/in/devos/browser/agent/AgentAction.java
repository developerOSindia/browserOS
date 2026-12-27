package in.devos.browser.agent;

import java.util.*;

/**
 * Validated, structured action produced by a TaskPlanner.
 */
public final class AgentAction {
    public final String tool;
    public final Map<String, String> args;
    public final String thought;
    public final boolean complete;
    public final String finalAnswer;

    public AgentAction(String tool, Map<String, String> args, String thought, boolean complete, String finalAnswer) {
        this.tool = tool == null ? "" : tool.trim();
        this.args = args == null ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(args));
        this.thought = thought == null ? "" : thought.trim();
        this.complete = complete;
        this.finalAnswer = finalAnswer == null ? "" : finalAnswer.trim();
    }

    public static AgentAction call(String tool, Map<String, String> args, String thought) {
        return new AgentAction(tool, args, thought, false, "");
    }

    public static AgentAction finish(String answer, String thought) {
        return new AgentAction("", Collections.emptyMap(), thought, true, answer);
    }

    public String signature() {
        TreeMap<String, String> sorted = new TreeMap<>(args);
        return tool + ":" + sorted.toString();
    }
}
