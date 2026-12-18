package uz.engageflow.platform.outbox;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import uz.engageflow.platform.support.Times;

/**
 * Publishes outbox rows to in-process handlers (the "DB queue first" option of ADR-003; a broker
 * relay can replace the handler dispatch later without changing writers). Rows are claimed with
 * {@code FOR UPDATE SKIP LOCKED}, so several worker replicas can run this concurrently. A failing
 * row is retried with exponential backoff and dead-lettered after {@code maxAttempts}.
 */
@Component
public class OutboxProcessor {

    private static final Logger log = LoggerFactory.getLogger(OutboxProcessor.class);
    private static final Duration BASE_DELAY = Duration.ofSeconds(5);
    private static final Duration MAX_DELAY = Duration.ofMinutes(30);

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Map<String, OutboxHandler> handlers;
    private final TransactionTemplate rowTx;
    private final TransactionTemplate handlerTx;
    private final int maxAttempts;

    public OutboxProcessor(JdbcClient jdbc, Clock clock, List<OutboxHandler> handlers,
                           PlatformTransactionManager txManager,
                           @Value("${engageflow.outbox.max-attempts:10}") int maxAttempts) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.handlers = handlers.stream().collect(Collectors.toMap(OutboxHandler::eventType, Function.identity()));
        this.rowTx = new TransactionTemplate(txManager);
        this.handlerTx = new TransactionTemplate(txManager);
        this.handlerTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        this.maxAttempts = maxAttempts;
    }

    /** Processes up to {@code limit} due rows; returns how many were handled (published or failed). */
    public int processBatch(int limit) {
        int done = 0;
        while (done < limit && Boolean.TRUE.equals(rowTx.execute(status -> processOne()))) {
            done++;
        }
        return done;
    }

    private boolean processOne() {
        Instant now = clock.instant();
        Optional<OutboxRecord> claimed = jdbc.sql("""
                SELECT id, tenant_id, aggregate_type, aggregate_id, event_type, payload::text AS payload,
                       correlation_id, attempts, created_at
                FROM outbox_events
                WHERE published_at IS NULL AND dead_lettered_at IS NULL AND available_at <= :now
                ORDER BY available_at, created_at
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """)
                .param("now", Times.utc(now))
                .query((rs, n) -> new OutboxRecord(
                        rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                        rs.getString("aggregate_type"), rs.getObject("aggregate_id", UUID.class),
                        rs.getString("event_type"), rs.getString("payload"), rs.getString("correlation_id"),
                        rs.getInt("attempts"), Times.instant(rs, "created_at")))
                .optional();
        if (claimed.isEmpty()) {
            return false;
        }
        OutboxRecord row = claimed.get();
        if (row.correlationId() != null) {
            MDC.put("request_id", row.correlationId());
        }
        try {
            OutboxHandler handler = handlers.get(row.eventType());
            if (handler != null) {
                handlerTx.executeWithoutResult(s -> handler.handle(row));
            }
            jdbc.sql("UPDATE outbox_events SET published_at = :now, attempts = attempts + 1, last_error = NULL WHERE id = :id")
                    .param("now", Times.utc(now)).param("id", row.id()).update();
        } catch (RuntimeException e) {
            fail(row, now, e);
        } finally {
            MDC.remove("request_id");
        }
        return true;
    }

    private void fail(OutboxRecord row, Instant now, RuntimeException e) {
        int attempts = row.attempts() + 1;
        String error = e.getClass().getSimpleName();
        if (attempts >= maxAttempts) {
            log.error("Outbox event {} ({}) dead-lettered after {} attempts", row.id(), row.eventType(), attempts, e);
            jdbc.sql("UPDATE outbox_events SET attempts = :a, last_error = :err, dead_lettered_at = :now WHERE id = :id")
                    .param("a", attempts).param("err", error).param("now", Times.utc(now)).param("id", row.id())
                    .update();
            return;
        }
        log.warn("Outbox event {} ({}) failed, attempt {}", row.id(), row.eventType(), attempts, e);
        long factor = 1L << Math.min(attempts - 1, 20);
        Duration delay = BASE_DELAY.multipliedBy(factor);
        if (delay.compareTo(MAX_DELAY) > 0) {
            delay = MAX_DELAY;
        }
        jdbc.sql("UPDATE outbox_events SET attempts = :a, last_error = :err, available_at = :at WHERE id = :id")
                .param("a", attempts).param("err", error).param("at", Times.utc(now.plus(delay)))
                .param("id", row.id()).update();
    }

    /** Controlled replay of dead-lettered rows (runbook): makes them due again. */
    public int replayDeadLettered(UUID tenantId) {
        return jdbc.sql("""
                UPDATE outbox_events SET dead_lettered_at = NULL, attempts = 0, available_at = :now
                WHERE dead_lettered_at IS NOT NULL AND tenant_id = :tenant
                """)
                .param("now", Times.utc(clock.instant())).param("tenant", tenantId).update();
    }
}
