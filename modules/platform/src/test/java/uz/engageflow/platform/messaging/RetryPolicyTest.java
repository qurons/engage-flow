package uz.engageflow.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class RetryPolicyTest {

    /** Always returns the upper bound, so the ceiling of the jitter window is observable. */
    private static final RandomGenerator MAX = new RandomGenerator() {
        @Override
        public long nextLong() {
            return 0;
        }

        @Override
        public long nextLong(long bound) {
            return bound - 1;
        }
    };

    @Test
    void ceilingDoublesAndIsCapped() {
        RetryPolicy p = new RetryPolicy(Duration.ofSeconds(30), Duration.ofMinutes(5), 5, MAX);
        assertThat(p.delayAfter(1, null)).isEqualTo(Duration.ofSeconds(30));
        assertThat(p.delayAfter(2, null)).isEqualTo(Duration.ofSeconds(60));
        assertThat(p.delayAfter(3, null)).isEqualTo(Duration.ofSeconds(120));
        assertThat(p.delayAfter(10, null)).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void jitterStaysWithinWindow() {
        RetryPolicy p = new RetryPolicy(Duration.ofSeconds(30), Duration.ofHours(1), 5, RandomGenerator.getDefault());
        for (int i = 0; i < 200; i++) {
            Duration d = p.delayAfter(3, null);
            assertThat(d).isBetween(Duration.ZERO, Duration.ofSeconds(120));
        }
    }

    @Test
    void providerRetryAfterIsAFloor() {
        RetryPolicy p = new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(2), 5, MAX);
        assertThat(p.delayAfter(1, Duration.ofSeconds(40))).isEqualTo(Duration.ofSeconds(40));
    }

    @Test
    void exhaustedAfterMaxAttempts() {
        RetryPolicy p = new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(2), 3, MAX);
        assertThat(p.exhausted(2)).isFalse();
        assertThat(p.exhausted(3)).isTrue();
    }
}
