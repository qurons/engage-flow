package uz.engageflow.platform.consent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import uz.engageflow.platform.consent.ConsentRecord.Status;

class ConsentRulesTest {

    @Test
    void marketingRequiresExplicitGrant() {
        assertThat(ConsentRules.decide(MessagePurpose.MARKETING, Optional.empty(), false))
                .isEqualTo(PolicyDecision.deny(PolicyDecision.CONSENT_MISSING));
        assertThat(ConsentRules.decide(MessagePurpose.MARKETING, Optional.of(Status.GRANTED), false).allowed()).isTrue();
        assertThat(ConsentRules.decide(MessagePurpose.MARKETING, Optional.of(Status.REVOKED), false))
                .isEqualTo(PolicyDecision.deny(PolicyDecision.CONSENT_REVOKED));
    }

    @Test
    void transactionalAllowedUnlessRevoked() {
        assertThat(ConsentRules.decide(MessagePurpose.TRANSACTIONAL, Optional.empty(), false).allowed()).isTrue();
        assertThat(ConsentRules.decide(MessagePurpose.TRANSACTIONAL, Optional.of(Status.GRANTED), false).allowed()).isTrue();
        assertThat(ConsentRules.decide(MessagePurpose.TRANSACTIONAL, Optional.of(Status.REVOKED), false).allowed()).isFalse();
    }

    @Test
    void suppressionWinsOverEverything() {
        for (MessagePurpose purpose : MessagePurpose.values()) {
            assertThat(ConsentRules.decide(purpose, Optional.of(Status.GRANTED), true))
                    .isEqualTo(PolicyDecision.deny(PolicyDecision.SUPPRESSED));
        }
    }
}
