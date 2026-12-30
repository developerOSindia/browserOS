package in.devos.browser.agent;

public enum RiskLevel {
    LOW,    // Read-only, local inspection, non-destructive analysis
    MEDIUM, // Navigation, saving notes/articles, non-sensitive local organization
    HIGH    // External writes, form submission, downloads, deletion, purchases
}
