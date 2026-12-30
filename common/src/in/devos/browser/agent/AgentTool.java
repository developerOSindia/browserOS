package in.devos.browser.agent;

import java.util.*;

public final class AgentTool {
    public final String name;
    public final String description;
    public final RiskLevel riskLevel;
    public final List<String> requiredParams;

    public AgentTool(String name, String description, RiskLevel riskLevel, String... requiredParams) {
        this.name = name;
        this.description = description;
        this.riskLevel = riskLevel;
        this.requiredParams = Collections.unmodifiableList(Arrays.asList(requiredParams));
    }

    public boolean hasRequiredParams(Map<String, String> args) {
        for (String req : requiredParams) {
            String val = args.get(req);
            if (val == null || val.trim().isEmpty()) return false;
        }
        return true;
    }
}
