package uz.engageflow.platform.consent;

import java.util.Optional;

/**
 * Pure consent rules, kept free of I/O so they can be unit tested exhaustively.
 * <ul>
 *   <li>Suppressed address: never send, whatever the purpose.</li>
 *   <li>Marketing: requires the latest consent record for (channel, marketing) to be GRANTED.</li>
 *   <li>Transactional: allowed unless the latest record for (channel, transactional) is REVOKED.</li>
 * </ul>
 */
public final class ConsentRules {

    private ConsentRules() {
    }

    public static PolicyDecision decide(MessagePurpose purpose, Optional<ConsentRecord.Status> latest, boolean suppressed) {
        if (suppressed) {
            return PolicyDecision.deny(PolicyDecision.SUPPRESSED);
        }
        return switch (purpose) {
            case MARKETING -> latest.map(s -> s == ConsentRecord.Status.GRANTED
                            ? PolicyDecision.allow()
                            : PolicyDecision.deny(PolicyDecision.CONSENT_REVOKED))
                    .orElse(PolicyDecision.deny(PolicyDecision.CONSENT_MISSING));
            case TRANSACTIONAL -> latest.filter(s -> s == ConsentRecord.Status.REVOKED)
                    .map(s -> PolicyDecision.deny(PolicyDecision.CONSENT_REVOKED))
                    .orElse(PolicyDecision.allow());
        };
    }
}
