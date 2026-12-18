package uz.engageflow.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static uz.engageflow.platform.messaging.MessageStatus.*;

import java.util.EnumSet;
import org.junit.jupiter.api.Test;

class MessageStatusTest {

    @Test
    void happyPathFollowsSrsOrder() {
        MessageStatus[] path = {CREATED, VALIDATED, POLICY_APPROVED, QUEUED, PROCESSING, ACCEPTED_BY_PROVIDER, DELIVERED};
        for (int i = 0; i < path.length - 1; i++) {
            assertThat(path[i].canMoveTo(path[i + 1])).as(path[i] + " -> " + path[i + 1]).isTrue();
        }
    }

    @Test
    void acceptedIsNeverDeliveredWithoutPassingThroughAcceptance() {
        assertThat(PROCESSING.canMoveTo(DELIVERED)).isFalse();
        assertThat(QUEUED.canMoveTo(DELIVERED)).isFalse();
    }

    @Test
    void unknownOutcomeIsNeverRequeued() {
        assertThat(DELIVERY_UNKNOWN.canMoveTo(QUEUED)).isFalse();
        assertThat(DELIVERY_UNKNOWN.canMoveTo(RETRY_SCHEDULED)).isFalse();
        assertThat(DELIVERY_UNKNOWN.canMoveTo(PROCESSING)).isFalse();
        assertThat(DELIVERY_UNKNOWN.canMoveTo(DELIVERED)).isTrue();
    }

    @Test
    void terminalStatesHaveNoExits() {
        for (MessageStatus terminal : EnumSet.of(DELIVERED, FAILED_PERMANENT, REJECTED_POLICY, EXPIRED, CANCELLED)) {
            assertThat(terminal.isTerminal()).isTrue();
            for (MessageStatus any : values()) {
                assertThat(terminal.canMoveTo(any)).isFalse();
            }
        }
    }

    @Test
    void lateFailureCannotOverrideDelivery() {
        assertThat(DELIVERED.canMoveTo(FAILED_PERMANENT)).isFalse();
    }
}
