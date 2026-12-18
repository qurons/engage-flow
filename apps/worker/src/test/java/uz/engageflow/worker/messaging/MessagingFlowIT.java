package uz.engageflow.worker.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.channel.sms.SandboxSmsProvider;
import uz.engageflow.platform.event.EventIngestionService;
import uz.engageflow.platform.event.EventRequest;
import uz.engageflow.platform.messaging.Channel;
import uz.engageflow.platform.messaging.CreateMessageCommand;
import uz.engageflow.platform.messaging.Message;
import uz.engageflow.platform.messaging.MessageDispatcher;
import uz.engageflow.platform.messaging.MessagePurpose;
import uz.engageflow.platform.messaging.MessageService;
import uz.engageflow.platform.messaging.MessageStatus;
import uz.engageflow.platform.messaging.MessageSweeper;
import uz.engageflow.platform.messaging.ReceiptService;
import uz.engageflow.platform.messaging.provider.ReceiptRequest;
import uz.engageflow.platform.outbox.OutboxHandler;
import uz.engageflow.platform.outbox.OutboxProcessor;
import uz.engageflow.platform.outbox.OutboxRecord;
import uz.engageflow.platform.outbox.OutboxWriter;

/**
 * Step 3 exit gate (docs/PLAN.md): duplicate event/send, webhook replay and provider-timeout
 * scenarios, plus retry classification, consent at dispatch and crash recovery. Uses the sandbox
 * SMS provider, whose scripted numbers drive each provider outcome.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(MessagingFlowIT.FailingHandlerConfig.class)
class MessagingFlowIT {

    @TestConfiguration
    static class FailingHandlerConfig {
        @Bean
        OutboxHandler alwaysFails() {
            return new OutboxHandler() {
                @Override
                public String eventType() {
                    return "test.always_fails";
                }

                @Override
                public void handle(OutboxRecord record) {
                    throw new IllegalStateException("boom");
                }
            };
        }
    }

    @Autowired JdbcClient jdbc;
    @Autowired PublicIds ids;
    @Autowired EventIngestionService events;
    @Autowired OutboxProcessor outbox;
    @Autowired OutboxWriter outboxWriter;
    @Autowired MessageService messages;
    @Autowired MessageDispatcher dispatcher;
    @Autowired MessageSweeper sweeper;
    @Autowired ReceiptService receipts;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    UUID tenant;

    @BeforeEach
    void setUp() {
        // Other tests' leftovers must not be dispatched by this test's dispatcher calls.
        jdbc.sql("UPDATE messages SET status = 'CANCELLED' WHERE status IN ('QUEUED', 'RETRY_SCHEDULED')").update();
        jdbc.sql("UPDATE outbox_events SET published_at = now() WHERE published_at IS NULL").update();
        tenant = ids.newUuid();
        jdbc.sql("INSERT INTO organizations (id, name, slug) VALUES (:id, 'Org', :slug)")
                .param("id", tenant).param("slug", "org-" + tenant.toString().substring(24)).update();
    }

    private UUID customer(String phone) {
        UUID id = ids.newUuid();
        jdbc.sql("INSERT INTO customers (id, tenant_id, external_id, phone_e164) VALUES (:id, :t, :ext, :phone)")
                .param("id", id).param("t", tenant).param("ext", "c-" + id).param("phone", phone).update();
        return id;
    }

    private void consent(UUID customer, String purpose, String status) {
        jdbc.sql("""
                INSERT INTO consent_records (id, tenant_id, customer_id, channel, purpose, status, source, recorded_at)
                VALUES (:id, :t, :c, 'sms', :p, :s, 'test', clock_timestamp())
                """)
                .param("id", ids.newUuid()).param("t", tenant).param("c", customer).param("p", purpose)
                .param("s", status).update();
    }

    private Message sms(UUID customer, MessagePurpose purpose, String key) {
        return messages.create(new CreateMessageCommand(tenant, customer, Channel.SMS, purpose, "Buyurtmangiz qabul qilindi",
                key, null, null, null, null));
    }

    private MessageStatus status(Message m) {
        return MessageStatus.valueOf(jdbc.sql("SELECT status FROM messages WHERE id = :id").param("id", m.id())
                .query(String.class).single());
    }

    private String reason(Message m) {
        return jdbc.sql("SELECT status_reason FROM messages WHERE id = :id").param("id", m.id())
                .query(String.class).optional().orElse(null);
    }

    private int attempts(Message m) {
        return jdbc.sql("SELECT count(*) FROM message_attempts WHERE message_id = :id").param("id", m.id())
                .query(Integer.class).single();
    }

    private ReceiptRequest receipt(String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String sig = HexFormat.of().formatHex(SandboxSmsProvider.hmac("test-hook-secret", bytes));
        return new ReceiptRequest(Map.of("x-sandbox-signature", List.of(sig)), bytes);
    }

    private String providerId(Message m) {
        return jdbc.sql("SELECT provider_message_id FROM messages WHERE id = :id").param("id", m.id())
                .query(String.class).single();
    }

    // -------------------------------------------------------------------------------------------

    @Test
    void acceptedEventIsPublishedThroughTheOutboxExactlyOnce() {
        TenantPrincipal key = TenantPrincipal.apiKey(new TenantId(tenant), ids.newUuid(), Set.of(Permission.EVENTS_WRITE));
        var accepted = events.ingest(key, "order-1", new EventRequest(null, "order.created", null,
                Instant.parse("2026-12-18T10:00:00Z"), Map.of("order_id", "ORD-1")));
        var replay = events.ingest(key, "order-1", new EventRequest(null, "order.created", null,
                Instant.parse("2026-12-18T10:00:00Z"), Map.of("order_id", "ORD-1")));
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.id()).isEqualTo(accepted.id());

        assertThat(jdbc.sql("SELECT count(*) FROM outbox_events WHERE tenant_id = :t AND event_type = 'event.accepted'")
                .param("t", tenant).query(Integer.class).single()).isEqualTo(1);
        outbox.processBatch(100);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_events WHERE tenant_id = :t AND published_at IS NULL")
                .param("t", tenant).query(Integer.class).single()).isZero();
    }

    @Test
    void failingOutboxHandlerIsRetriedThenDeadLettered() {
        UUID id = tx.execute(s -> outboxWriter.append(tenant, "test", ids.newUuid(), "test.always_fails", Map.of()));
        outbox.processBatch(10);
        record Row(int attempts, boolean dead, boolean published) {
        }
        Row first = jdbc.sql("SELECT attempts, dead_lettered_at IS NOT NULL, published_at IS NOT NULL FROM outbox_events WHERE id = :id")
                .param("id", id).query((rs, n) -> new Row(rs.getInt(1), rs.getBoolean(2), rs.getBoolean(3))).single();
        assertThat(first).isEqualTo(new Row(1, false, false));

        jdbc.sql("UPDATE outbox_events SET available_at = now() WHERE id = :id").param("id", id).update();
        outbox.processBatch(10);
        Row second = jdbc.sql("SELECT attempts, dead_lettered_at IS NOT NULL, published_at IS NOT NULL FROM outbox_events WHERE id = :id")
                .param("id", id).query((rs, n) -> new Row(rs.getInt(1), rs.getBoolean(2), rs.getBoolean(3))).single();
        assertThat(second).isEqualTo(new Row(2, true, false));

        assertThat(outbox.replayDeadLettered(tenant)).isEqualTo(1);
    }

    @Test
    void duplicateSendCreatesOneMessageAndOneSubmission() {
        UUID c = customer("+998901234567");
        Message first = sms(c, MessagePurpose.TRANSACTIONAL, "order-1001:sms");
        Message again = sms(c, MessagePurpose.TRANSACTIONAL, "order-1001:sms");
        assertThat(again.id()).isEqualTo(first.id());
        assertThat(first.status()).isEqualTo(MessageStatus.QUEUED);

        dispatcher.dispatchDue(100);
        dispatcher.dispatchDue(100);
        assertThat(status(first)).isEqualTo(MessageStatus.ACCEPTED_BY_PROVIDER);
        assertThat(attempts(first)).isEqualTo(1);
        assertThat(providerId(first)).isEqualTo("sbx-" + first.publicId() + "-1");
    }

    @Test
    void concurrentDispatchersNeverSubmitTheSameMessageTwice() throws Exception {
        UUID c = customer("+998901234568");
        Message m = sms(c, MessagePurpose.TRANSACTIONAL, "concurrent-1");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Integer>> jobs = List.of(() -> dispatcher.dispatchDue(10), () -> dispatcher.dispatchDue(10),
                    () -> dispatcher.dispatchDue(10), () -> dispatcher.dispatchDue(10));
            for (Future<Integer> f : pool.invokeAll(jobs)) {
                f.get();
            }
        } finally {
            pool.shutdown();
        }
        assertThat(attempts(m)).isEqualTo(1);
        assertThat(status(m)).isEqualTo(MessageStatus.ACCEPTED_BY_PROVIDER);
    }

    @Test
    void deliveryReceiptDeliversAndReplayChangesNothing() {
        UUID c = customer("+998901234569");
        Message m = sms(c, MessagePurpose.TRANSACTIONAL, "receipt-1");
        dispatcher.dispatchDue(100);
        String pmid = providerId(m);

        String body = "{\"receipt_id\":\"rcpt-" + m.id() + "\",\"message_id\":\"" + pmid + "\",\"status\":\"delivered\"}";
        ReceiptService.IngestResult first = receipts.ingest("sandbox_sms", receipt(body));
        assertThat(first.applied()).isEqualTo(1);
        assertThat(status(m)).isEqualTo(MessageStatus.DELIVERED);

        ReceiptService.IngestResult replay = receipts.ingest("sandbox_sms", receipt(body));
        assertThat(replay.duplicates()).isEqualTo(1);
        assertThat(replay.applied()).isZero();

        // A late, out-of-order failure receipt is recorded but cannot undo DELIVERED.
        ReceiptService.IngestResult late = receipts.ingest("sandbox_sms", receipt(
                "{\"receipt_id\":\"late-" + m.id() + "\",\"message_id\":\"" + pmid + "\",\"status\":\"failed\"}"));
        assertThat(late.ignored()).isEqualTo(1);
        assertThat(status(m)).isEqualTo(MessageStatus.DELIVERED);

        int delivered = jdbc.sql("SELECT count(*) FROM message_status_history WHERE message_id = :id AND to_status = 'DELIVERED'")
                .param("id", m.id()).query(Integer.class).single();
        assertThat(delivered).isEqualTo(1);
    }

    @Test
    void receiptArrivingBeforeSubmissionIsRecordedIsAppliedLater() {
        UUID c = customer("+998901234570");
        Message m = sms(c, MessagePurpose.TRANSACTIONAL, "early-receipt");
        String expectedPmid = "sbx-" + m.publicId() + "-1";
        ReceiptService.IngestResult early = receipts.ingest("sandbox_sms", receipt(
                "{\"message_id\":\"" + expectedPmid + "\",\"status\":\"delivered\"}"));
        assertThat(early.unmatched()).isEqualTo(1);

        dispatcher.dispatchDue(100);
        assertThat(receipts.retryUnmatched(100)).isGreaterThanOrEqualTo(1);
        assertThat(status(m)).isEqualTo(MessageStatus.DELIVERED);
    }

    @Test
    void providerTimeoutBecomesDeliveryUnknownAndIsNotRetried() {
        UUID c = customer("+998901230003");
        Message m = sms(c, MessagePurpose.TRANSACTIONAL, "timeout-1");
        dispatcher.dispatchDue(100);
        assertThat(status(m)).isEqualTo(MessageStatus.DELIVERY_UNKNOWN);
        dispatcher.dispatchDue(100);
        assertThat(attempts(m)).isEqualTo(1);
    }

    @Test
    void retryableFailureIsRetriedUntilAttemptsAreExhausted() {
        UUID c = customer("+998901230002");
        Message m = sms(c, MessagePurpose.TRANSACTIONAL, "retry-1");
        dispatcher.dispatchDue(100);
        assertThat(status(m)).isEqualTo(MessageStatus.RETRY_SCHEDULED);
        assertThat(reason(m)).isEqualTo("provider_throttled");

        // Sandbox asks for retry_after=1s; make it due now.
        jdbc.sql("UPDATE messages SET next_attempt_at = now() WHERE id = :id").param("id", m.id()).update();
        dispatcher.dispatchDue(100);
        assertThat(status(m)).isEqualTo(MessageStatus.FAILED_PERMANENT);
        assertThat(reason(m)).isEqualTo("retries_exhausted:provider_throttled");
        assertThat(attempts(m)).isEqualTo(2);
    }

    @Test
    void permanentFailureIsNotRetried() {
        UUID c = customer("+998901230001");
        Message m = sms(c, MessagePurpose.TRANSACTIONAL, "permanent-1");
        dispatcher.dispatchDue(100);
        assertThat(status(m)).isEqualTo(MessageStatus.FAILED_PERMANENT);
        assertThat(reason(m)).isEqualTo("invalid_number");
        assertThat(attempts(m)).isEqualTo(1);
    }

    @Test
    void marketingWithoutConsentIsRejectedAtCreation() {
        UUID c = customer("+998901234571");
        Message m = sms(c, MessagePurpose.MARKETING, "promo-1");
        assertThat(m.status()).isEqualTo(MessageStatus.REJECTED_POLICY);
        assertThat(m.statusReason()).isEqualTo("consent_missing");
    }

    @Test
    void consentRevokedAfterQueueingIsEnforcedAtDispatch() {
        UUID c = customer("+998901234572");
        consent(c, "marketing", "granted");
        Message m = sms(c, MessagePurpose.MARKETING, "promo-2");
        assertThat(m.status()).isEqualTo(MessageStatus.QUEUED);

        consent(c, "marketing", "revoked");
        dispatcher.dispatchDue(100);
        assertThat(status(m)).isEqualTo(MessageStatus.REJECTED_POLICY);
        assertThat(reason(m)).isEqualTo("consent_revoked");
        assertThat(attempts(m)).isZero();
    }

    @Test
    void workerCrashMidSendEndsInDeliveryUnknownNotResend() {
        UUID c = customer("+998901234573");
        Message m = sms(c, MessagePurpose.TRANSACTIONAL, "crash-1");
        // Simulate a worker that claimed the message and died before recording the outcome.
        jdbc.sql("UPDATE messages SET status = 'PROCESSING', processing_started_at = now() - interval '10 minutes' WHERE id = :id")
                .param("id", m.id()).update();
        sweeper.sweep(100);
        assertThat(status(m)).isEqualTo(MessageStatus.DELIVERY_UNKNOWN);
        assertThat(reason(m)).isEqualTo("processing_lease_expired");
    }

    @Test
    void missingReceiptTimesOutToUnknownNotDelivered() {
        UUID c = customer("+998901234574");
        Message m = sms(c, MessagePurpose.TRANSACTIONAL, "no-receipt");
        dispatcher.dispatchDue(100);
        jdbc.sql("UPDATE messages SET accepted_at = now() - interval '4 days' WHERE id = :id").param("id", m.id()).update();
        sweeper.sweep(100);
        assertThat(status(m)).isEqualTo(MessageStatus.DELIVERY_UNKNOWN);
        assertThat(reason(m)).isEqualTo("receipt_timeout");
    }

    @Test
    void expiredMessageIsNotSent() {
        UUID c = customer("+998901234575");
        Message m = messages.create(new CreateMessageCommand(tenant, c, Channel.SMS, MessagePurpose.TRANSACTIONAL,
                "OTP 1234", "otp-1", null, null, null, Instant.now().minusSeconds(1)));
        dispatcher.dispatchDue(100);
        assertThat(status(m)).isEqualTo(MessageStatus.EXPIRED);
        assertThat(attempts(m)).isZero();
    }

    @Test
    void everyTransitionIsInHistoryAndOutbox() {
        UUID c = customer("+998901234576");
        Message m = sms(c, MessagePurpose.TRANSACTIONAL, "history-1");
        dispatcher.dispatchDue(100);
        List<String> history = jdbc.sql("SELECT to_status FROM message_status_history WHERE message_id = :id ORDER BY occurred_at, id")
                .param("id", m.id()).query(String.class).list();
        assertThat(history).containsExactly("CREATED", "VALIDATED", "POLICY_APPROVED", "QUEUED", "PROCESSING",
                "ACCEPTED_BY_PROVIDER");
        int events = jdbc.sql("SELECT count(*) FROM outbox_events WHERE aggregate_id = :id AND event_type = 'message.status_changed'")
                .param("id", m.id()).query(Integer.class).single();
        assertThat(events).isEqualTo(5);
    }
}
