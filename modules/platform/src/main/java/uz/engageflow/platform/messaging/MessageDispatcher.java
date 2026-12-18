package uz.engageflow.platform.messaging;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.messaging.provider.ChannelProvider;
import uz.engageflow.platform.messaging.provider.DeliveryConfirmation;
import uz.engageflow.platform.messaging.provider.OutboundMessage;
import uz.engageflow.platform.messaging.provider.ProviderAccount;
import uz.engageflow.platform.messaging.provider.ProviderRegistry;
import uz.engageflow.platform.messaging.provider.SubmissionResult;
import uz.engageflow.platform.support.Times;

/**
 * Sends due messages (QUEUED / RETRY_SCHEDULED with next_attempt_at reached). Three steps so no
 * database transaction is held open during a provider call:
 * <ol>
 *   <li>claim: lock due rows with SKIP LOCKED, re-check expiry and consent, move to PROCESSING and
 *       record an in-flight attempt (commit);</li>
 *   <li>submit through the channel adapter (no transaction);</li>
 *   <li>record the classified outcome as the next state (commit).</li>
 * </ol>
 * If the worker dies between 1 and 3 the row stays PROCESSING and {@link MessageSweeper} moves it
 * to DELIVERY_UNKNOWN, never back to the queue, so a message is submitted at most once per attempt
 * and never silently re-sent (FR-046).
 */
@Component
public class MessageDispatcher {

    private static final Logger log = LoggerFactory.getLogger(MessageDispatcher.class);
    private static final String NO_PROVIDER = "none";

    private final JdbcClient jdbc;
    private final MessageStore store;
    private final DispatchPolicy policy;
    private final ProviderRegistry registry;
    private final RetryPolicy retry;
    private final PublicIds ids;
    private final TransactionTemplate tx;

    public MessageDispatcher(JdbcClient jdbc, MessageStore store, DispatchPolicy policy, ProviderRegistry registry,
                             RetryPolicy retry, PublicIds ids, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.store = store;
        this.policy = policy;
        this.registry = registry;
        this.retry = retry;
        this.ids = ids;
        this.tx = new TransactionTemplate(txManager);
    }

    record Claim(Message message, int attemptNo, UUID attemptId, ProviderAccount account, ChannelProvider provider) {
    }

    /** Dispatches up to {@code limit} due messages; returns how many provider submissions ran. */
    public int dispatchDue(int limit) {
        List<Claim> claims = tx.execute(s -> claim(limit));
        if (claims == null) {
            return 0;
        }
        for (Claim claim : claims) {
            if (claim.message().correlationId() != null) {
                MDC.put("request_id", claim.message().correlationId());
            }
            try {
                SubmissionResult result = submit(claim);
                tx.executeWithoutResult(s -> record(claim, result));
            } finally {
                MDC.remove("request_id");
            }
        }
        return claims.size();
    }

    private List<Claim> claim(int limit) {
        List<Message> due = jdbc.sql("""
                SELECT * FROM messages
                WHERE status IN ('QUEUED', 'RETRY_SCHEDULED') AND next_attempt_at <= :now
                ORDER BY next_attempt_at
                LIMIT :limit
                FOR UPDATE SKIP LOCKED
                """)
                .param("now", Times.utc(store.now())).param("limit", limit)
                .query(MessageStore.MAPPER).list();
        List<Claim> claims = new ArrayList<>();
        for (Message m : due) {
            if (m.expiresAt() != null && !m.expiresAt().isAfter(store.now())) {
                store.transition(m.tenantId(), m.id(), m.status(), MessageStatus.EXPIRED, "expired_before_dispatch");
                continue;
            }
            PolicyDecision decision = policy.evaluate(m.tenantId(), m.customerId(), m.channel(), m.purpose());
            if (!decision.allowed()) {
                store.transition(m.tenantId(), m.id(), m.status(), MessageStatus.REJECTED_POLICY, decision.reason());
                continue;
            }
            Optional<ProviderAccount> account = registry.accountFor(m.tenantId(), m.channel());
            ChannelProvider provider = account.flatMap(a -> registry.provider(a.provider()))
                    .filter(p -> p.channel() == m.channel())
                    .orElse(null);
            int attemptNo = m.attemptCount() + 1;
            String providerName = provider == null ? NO_PROVIDER : provider.name();
            UUID accountId = account.map(ProviderAccount::id).orElse(null);
            Map<String, Object> cols = new HashMap<>();
            cols.put("attempt_count", attemptNo);
            cols.put("processing_started_at", store.now());
            cols.put("provider", providerName);
            cols.put("provider_account_id", accountId);
            if (!store.transition(m.tenantId(), m.id(), m.status(), MessageStatus.PROCESSING, null, cols)) {
                continue;
            }
            UUID attemptId = ids.newUuid();
            jdbc.sql("""
                    INSERT INTO message_attempts (id, tenant_id, message_id, attempt_no, provider_account_id, provider,
                                                  outcome, started_at)
                    VALUES (:id, :tenant, :message, :no, :account, :provider, 'in_flight', :now)
                    """)
                    .param("id", attemptId).param("tenant", m.tenantId()).param("message", m.id())
                    .param("no", attemptNo).param("account", accountId).param("provider", providerName)
                    .param("now", Times.utc(store.now()))
                    .update();
            claims.add(new Claim(m, attemptNo, attemptId, account.orElse(null), provider));
        }
        return claims;
    }

    private SubmissionResult submit(Claim claim) {
        if (claim.provider() == null) {
            return SubmissionResult.retryable("no_provider_configured", null, null);
        }
        Message m = claim.message();
        OutboundMessage out = new OutboundMessage(m.id(), m.tenantId(), claim.attemptNo(), m.recipient(), m.body(),
                m.publicId() + "-" + claim.attemptNo());
        try {
            return claim.provider().submit(out, claim.account());
        } catch (RuntimeException e) {
            // An adapter bug after the request may have left: treat as unknown, never resend blindly.
            log.error("Adapter {} threw for message {}", claim.provider().name(), m.publicId(), e);
            return SubmissionResult.unknown("adapter_error", e.getClass().getSimpleName());
        }
    }

    private void record(Claim claim, SubmissionResult result) {
        Message m = claim.message();
        String outcome = switch (result.outcome()) {
            case ACCEPTED -> "accepted";
            case RETRYABLE -> "retryable_failure";
            case PERMANENT -> "permanent_failure";
            case UNKNOWN -> "unknown";
        };
        jdbc.sql("""
                UPDATE message_attempts
                SET outcome = :outcome, provider_message_id = :pmid, error_code = :code, error_detail = :detail,
                    finished_at = :now
                WHERE id = :id
                """)
                .param("outcome", outcome).param("pmid", result.providerMessageId())
                .param("code", result.errorCode()).param("detail", truncate(result.errorDetail()))
                .param("now", Times.utc(store.now())).param("id", claim.attemptId())
                .update();

        UUID tenant = m.tenantId();
        boolean moved = switch (result.outcome()) {
            case ACCEPTED -> {
                Map<String, Object> cols = new HashMap<>();
                cols.put("provider_message_id", result.providerMessageId());
                cols.put("accepted_at", store.now());
                boolean ok = store.transition(tenant, m.id(), MessageStatus.PROCESSING,
                        MessageStatus.ACCEPTED_BY_PROVIDER, null, cols);
                if (ok && claim.provider().deliveryConfirmation() == DeliveryConfirmation.ON_SUBMIT) {
                    store.transition(tenant, m.id(), MessageStatus.ACCEPTED_BY_PROVIDER, MessageStatus.DELIVERED,
                            "confirmed_on_submit", Map.of("delivered_at", store.now()));
                }
                yield ok;
            }
            case RETRYABLE -> retry.exhausted(claim.attemptNo())
                    ? store.transition(tenant, m.id(), MessageStatus.PROCESSING, MessageStatus.FAILED_PERMANENT,
                    "retries_exhausted:" + result.errorCode())
                    : store.transition(tenant, m.id(), MessageStatus.PROCESSING, MessageStatus.RETRY_SCHEDULED,
                    result.errorCode(),
                    Map.of("next_attempt_at", store.now().plus(retry.delayAfter(claim.attemptNo(), result.retryAfter()))));
            case PERMANENT -> store.transition(tenant, m.id(), MessageStatus.PROCESSING,
                    MessageStatus.FAILED_PERMANENT, result.errorCode());
            case UNKNOWN -> store.transition(tenant, m.id(), MessageStatus.PROCESSING,
                    MessageStatus.DELIVERY_UNKNOWN, result.errorCode());
        };
        if (!moved) {
            log.warn("Message {} left PROCESSING before its outcome ({}) was recorded", m.publicId(), outcome);
        }
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 500 ? s : s.substring(0, 500);
    }
}
