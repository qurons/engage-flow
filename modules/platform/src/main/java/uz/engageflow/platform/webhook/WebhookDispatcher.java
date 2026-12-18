package uz.engageflow.platform.webhook;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.support.Times;

/**
 * Delivers due webhook deliveries. Rows are claimed with {@code FOR UPDATE SKIP LOCKED} and a short
 * lease (next_attempt_at pushed forward), so several worker instances can run this concurrently and
 * no transaction is held open during HTTP calls. 2xx is success; anything else, a timeout or a
 * blocked URL is retried with bounded exponential backoff and jitter, then marked failed.
 */
@Component
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);

    public static final int MAX_ATTEMPTS = 10;
    static final Duration LEASE = Duration.ofMinutes(2);
    static final Duration BASE_BACKOFF = Duration.ofSeconds(30);
    static final Duration MAX_BACKOFF = Duration.ofHours(6);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final JdbcClient jdbc;
    private final WebhookService webhooks;
    private final UrlGuard urlGuard;
    private final PublicIds ids;
    private final Clock clock;
    private final HttpClient http;

    public WebhookDispatcher(JdbcClient jdbc, WebhookService webhooks, UrlGuard urlGuard, PublicIds ids, Clock clock) {
        this.jdbc = jdbc;
        this.webhooks = webhooks;
        this.urlGuard = urlGuard;
        this.ids = ids;
        this.clock = clock;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    record Claimed(UUID id, UUID tenantId, UUID endpointId, String url, String endpointStatus, String payload,
                   int attempts) {
    }

    /** Delivers up to {@code batchSize} due deliveries; returns how many were attempted. */
    public int dispatchDue(int batchSize) {
        List<Claimed> claimed = claim(batchSize);
        for (Claimed c : claimed) {
            deliver(c);
        }
        return claimed.size();
    }

    private List<Claimed> claim(int batchSize) {
        Instant now = clock.instant();
        return jdbc.sql("""
                        WITH due AS (
                            SELECT id FROM webhook_deliveries
                            WHERE status = 'pending' AND next_attempt_at <= :now
                            ORDER BY next_attempt_at
                            LIMIT :batch
                            FOR UPDATE SKIP LOCKED
                        )
                        UPDATE webhook_deliveries d SET next_attempt_at = :lease
                        FROM due, webhook_endpoints e
                        WHERE d.id = due.id AND e.tenant_id = d.tenant_id AND e.id = d.endpoint_id
                        RETURNING d.id, d.tenant_id, d.endpoint_id, e.url, e.status AS endpoint_status,
                                  d.payload::text AS payload, d.attempts
                        """)
                .param("now", Times.utc(now)).param("lease", Times.utc(now.plus(LEASE))).param("batch", batchSize)
                .query((rs, n) -> new Claimed(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                        rs.getObject("endpoint_id", UUID.class), rs.getString("url"), rs.getString("endpoint_status"),
                        rs.getString("payload"), rs.getInt("attempts")))
                .list();
    }

    private void deliver(Claimed c) {
        int attemptNo = c.attempts() + 1;
        Instant started = clock.instant();
        Integer status = null;
        String error = null;
        try {
            URI uri = URI.create(c.url());
            if (!c.endpointStatus().equals("active")) {
                error = "endpoint_disabled";
            } else if (!urlGuard.isAllowed(uri)) {
                error = "url_blocked";
            } else {
                List<String> secrets = webhooks.liveSecrets(c.tenantId(), c.endpointId());
                if (secrets.isEmpty()) {
                    error = "no_active_secret";
                } else {
                    String webhookId = PublicIds.format("whd", c.id());
                    long timestamp = clock.instant().getEpochSecond();
                    HttpRequest request = HttpRequest.newBuilder(uri)
                            .timeout(TIMEOUT)
                            .header("Content-Type", "application/json")
                            .header("User-Agent", "EngageFlow-Webhooks/1")
                            .header(WebhookSigner.HEADER_ID, webhookId)
                            .header(WebhookSigner.HEADER_TIMESTAMP, Long.toString(timestamp))
                            .header(WebhookSigner.HEADER_SIGNATURE,
                                    WebhookSigner.signatureHeader(secrets, webhookId, timestamp, c.payload()))
                            .POST(HttpRequest.BodyPublishers.ofString(c.payload()))
                            .build();
                    HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
                    status = response.statusCode();
                    if (status < 200 || status >= 300) {
                        error = "http_" + status;
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            error = "interrupted";
        } catch (Exception e) {
            error = e.getClass().getSimpleName();
        }
        int duration = (int) Duration.between(started, clock.instant()).toMillis();
        record(c, attemptNo, status, error, Math.max(duration, 0));
    }

    private void record(Claimed c, int attemptNo, Integer status, String error, int durationMs) {
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO webhook_delivery_attempts (id, tenant_id, delivery_id, attempt_no, status_code, error,
                                                       duration_ms, attempted_at)
                VALUES (:id, :tenant, :delivery, :n, :status, :error, :duration, :now)
                ON CONFLICT (delivery_id, attempt_no) DO NOTHING
                """)
                .param("id", ids.newUuid()).param("tenant", c.tenantId()).param("delivery", c.id())
                .param("n", attemptNo).param("status", status).param("error", error).param("duration", durationMs)
                .param("now", Times.utc(now))
                .update();
        String newStatus;
        Instant next = now;
        if (error == null) {
            newStatus = "succeeded";
        } else if (attemptNo >= MAX_ATTEMPTS) {
            newStatus = "failed";
            log.warn("Webhook delivery {} failed permanently after {} attempts", c.id(), attemptNo);
        } else {
            newStatus = "pending";
            next = now.plus(backoff(attemptNo));
        }
        jdbc.sql("""
                UPDATE webhook_deliveries
                SET status = :status, attempts = :n, next_attempt_at = :next, last_status_code = :code,
                    last_error = :error, delivered_at = CASE WHEN :status = 'succeeded' THEN :now ELSE delivered_at END
                WHERE id = :id
                """)
                .param("status", newStatus).param("n", attemptNo).param("next", Times.utc(next))
                .param("code", status).param("error", error).param("now", Times.utc(now)).param("id", c.id())
                .update();
    }

    /** 30s, 1m, 2m, ... capped at 6h, with +/-20% jitter so retries from an outage spread out. */
    static Duration backoff(int attemptNo) {
        long base = BASE_BACKOFF.toMillis() << Math.min(attemptNo - 1, 20);
        long capped = Math.min(base, MAX_BACKOFF.toMillis());
        double jitter = 0.8 + ThreadLocalRandom.current().nextDouble() * 0.4;
        return Duration.ofMillis((long) (capped * jitter));
    }
}
