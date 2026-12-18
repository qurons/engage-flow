package uz.engageflow.platform.messaging;

import java.time.Duration;
import java.util.random.RandomGenerator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Exponential backoff with full jitter (SDD section 6): delay = random(0, min(cap, base * 2^(n-1))),
 * never less than a provider's Retry-After. After {@code maxAttempts} the message fails permanently.
 */
@Component
public class RetryPolicy {

    private final Duration base;
    private final Duration cap;
    private final int maxAttempts;
    private final RandomGenerator random;

    @Autowired
    public RetryPolicy(@Value("${engageflow.messaging.retry.base:PT30S}") Duration base,
                       @Value("${engageflow.messaging.retry.cap:PT1H}") Duration cap,
                       @Value("${engageflow.messaging.retry.max-attempts:5}") int maxAttempts) {
        this(base, cap, maxAttempts, RandomGenerator.getDefault());
    }

    RetryPolicy(Duration base, Duration cap, int maxAttempts, RandomGenerator random) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }
        this.base = base;
        this.cap = cap;
        this.maxAttempts = maxAttempts;
        this.random = random;
    }

    public boolean exhausted(int attemptsSoFar) {
        return attemptsSoFar >= maxAttempts;
    }

    /** Delay before attempt {@code attemptsSoFar + 1}. */
    public Duration delayAfter(int attemptsSoFar, Duration retryAfter) {
        int exponent = Math.max(0, Math.min(attemptsSoFar - 1, 30));
        long ceiling = Math.min(cap.toMillis(), base.toMillis() * (1L << exponent));
        long jittered = ceiling <= 0 ? 0 : random.nextLong(ceiling + 1);
        Duration delay = Duration.ofMillis(jittered);
        if (retryAfter != null && delay.compareTo(retryAfter) < 0) {
            delay = retryAfter;
        }
        return delay;
    }

    public int maxAttempts() {
        return maxAttempts;
    }
}
