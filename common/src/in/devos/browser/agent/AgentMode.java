package in.devos.browser.agent;

public enum AgentMode {
    ASSISTANT("Assistant", "सहायक"),
    COPILOT("Copilot", "कोपायलट"),
    RESEARCH("Autonomous Research", "स्वायत्त शोध"),
    SCHEDULED("Scheduled", "निर्धारित");

    public final String labelEn;
    public final String labelHi;

    AgentMode(String labelEn, String labelHi) {
        this.labelEn = labelEn;
        this.labelHi = labelHi;
    }

    public String label(boolean hindi) {
        return hindi ? labelHi : labelEn;
    }
}
