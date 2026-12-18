package uz.engageflow.platform.messaging;

/** Outcome of a dispatch policy check; {@code reason} is a stable code such as consent_revoked. */
public record PolicyDecision(boolean allowed, String reason) {

    public static PolicyDecision allow() {
        return new PolicyDecision(true, null);
    }

    public static PolicyDecision deny(String reason) {
        return new PolicyDecision(false, reason);
    }
}
