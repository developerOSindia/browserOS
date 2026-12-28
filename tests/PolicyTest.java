package in.devos.browser;

public class PolicyTest {
    public static void main(String[] args) {
        assert Policy.blocked("Ad.Doubleclick.NET.");
        assert Policy.blocked("popads.net");
        assert Policy.blocked("cdn.propellerads.com");
        assert Policy.blocked("sub.exoclick.com");
        assert Policy.blocked("adsterra.com");
        assert !Policy.blocked("notdoubleclick.net");
        assert !Policy.blocked("doubleclick.net.example.org");
        Policy.addUserBlockDomain("spamtracker.example");
        assert Policy.blocked("sub.spamtracker.example");
        Policy.removeUserBlockDomain("spamtracker.example");
        assert !Policy.blocked("sub.spamtracker.example");
        assert !Policy.blocked(null);
        assert Policy.secure("http://example.org/a?x=1").equals("https://example.org/a?x=1");
        assert Policy.secure("javascript:alert(1)") == null;
        assert Policy.secure("file:///data/example") == null;
        assert Policy.secure("https://example.org@attacker.invalid/") == null;
        assert Policy.secure("https://") == null;
        System.out.println("Policy checks passed");
    }
}
