package uz.engageflow.platform.consent;

/** Outcome of a deterministic consent/suppression check (ADR-005). */
public record PolicyDecision(boolean allowed, String reason) {

    public static final String CONSENT_MISSING = "consent_missing";
    public static final String CONSENT_REVOKED = "consent_revoked";
    public static final String SUPPRESSED = "suppressed";

    public static PolicyDecision allow() {
        return new PolicyDecision(true, null);
    }

    public static PolicyDecision deny(String reason) {
        return new PolicyDecision(false, reason);
    }
}
