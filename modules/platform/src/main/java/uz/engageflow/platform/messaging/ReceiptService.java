package uz.engageflow.platform.messaging;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.messaging.provider.ChannelProvider;
import uz.engageflow.platform.messaging.provider.ProviderReceipt;
import uz.engageflow.platform.messaging.provider.ReceiptRequest;
import uz.engageflow.platform.messaging.provider.ProviderRegistry;
import uz.engageflow.platform.support.Times;

/**
 * Delivery receipt ingestion (FR-043). Each receipt is stored once per (provider, receipt_key), so a
 * replayed webhook changes nothing (SRS acceptance test). Receipts are matched to messages through
 * the attempt's provider_message_id and applied only when the state model allows it, so an
 * out-of-order "failed" after "delivered" is recorded but ignored. A receipt that arrives before
 * its submission was recorded is kept as unmatched and retried by {@link #retryUnmatched}.
 */
@Service
public class ReceiptService {

    private static final Duration UNMATCHED_RETRY_WINDOW = Duration.ofHours(24);

    private final JdbcClient jdbc;
    private final MessageStore store;
    private final ProviderRegistry registry;
    private final PublicIds ids;
    private final TransactionTemplate tx;

    public ReceiptService(JdbcClient jdbc, MessageStore store, ProviderRegistry registry, PublicIds ids,
                          PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.store = store;
        this.registry = registry;
        this.ids = ids;
        this.tx = new TransactionTemplate(txManager);
    }

    public record IngestResult(int received, int applied, int duplicates, int ignored, int unmatched) {
    }

    public IngestResult ingest(String providerName, ReceiptRequest request) {
        ChannelProvider provider = registry.provider(providerName)
                .filter(ChannelProvider::supportsReceipts)
                .orElseThrow(() -> ApplicationException.notFound("Provider"));
        List<ProviderReceipt> receipts = provider.parseReceipts(request);
        int applied = 0;
        int duplicates = 0;
        int ignored = 0;
        int unmatched = 0;
        for (ProviderReceipt receipt : receipts) {
            String outcome = tx.execute(s -> store(provider.name(), receipt).map(this::apply).orElse("duplicate"));
            switch (outcome) {
                case "applied" -> applied++;
                case "duplicate" -> duplicates++;
                case "unmatched" -> unmatched++;
                default -> ignored++;
            }
        }
        return new IngestResult(receipts.size(), applied, duplicates, ignored, unmatched);
    }

    /** Re-tries unmatched receipts from the last 24 hours; returns how many were applied now. */
    public int retryUnmatched(int limit) {
        Integer applied = tx.execute(s -> {
            List<UUID> pending = jdbc.sql("""
                    SELECT id FROM provider_receipts
                    WHERE outcome = 'unmatched' AND received_at > :since
                    ORDER BY received_at LIMIT :limit
                    FOR UPDATE SKIP LOCKED
                    """)
                    .param("since", Times.utc(store.now().minus(UNMATCHED_RETRY_WINDOW))).param("limit", limit)
                    .query(UUID.class).list();
            int n = 0;
            for (UUID id : pending) {
                if ("applied".equals(apply(id))) {
                    n++;
                }
            }
            return n;
        });
        return applied == null ? 0 : applied;
    }

    private Optional<UUID> store(String provider, ProviderReceipt r) {
        return jdbc.sql("""
                INSERT INTO provider_receipts (id, provider, receipt_key, provider_message_id, status, error_code,
                                               occurred_at, received_at)
                VALUES (:id, :provider, :key, :pmid, :status, :code, :occurred, :now)
                ON CONFLICT (provider, receipt_key) DO NOTHING
                RETURNING id
                """)
                .param("id", ids.newUuid()).param("provider", provider).param("key", r.receiptKey())
                .param("pmid", r.providerMessageId()).param("status", r.status().dbValue())
                .param("code", r.errorCode()).param("occurred", Times.utc(r.occurredAt()))
                .param("now", Times.utc(store.now()))
                .query(UUID.class).optional();
    }

    private String apply(UUID receiptId) {
        record Row(String provider, String pmid, String status, String errorCode) {
        }
        Row r = jdbc.sql("SELECT provider, provider_message_id, status, error_code FROM provider_receipts WHERE id = :id")
                .param("id", receiptId)
                .query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .single();
        record Target(UUID tenant, UUID message) {
        }
        Optional<Target> target = jdbc.sql("""
                SELECT tenant_id, message_id FROM message_attempts
                WHERE provider = :provider AND provider_message_id = :pmid
                """)
                .param("provider", r.provider()).param("pmid", r.pmid())
                .query((rs, n) -> new Target(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
                .optional();
        if (target.isEmpty()) {
            mark(receiptId, "unmatched", null, null);
            return "unmatched";
        }
        UUID tenant = target.get().tenant();
        UUID messageId = target.get().message();
        Message m = store.find(tenant, messageId).orElseThrow();
        MessageStatus next;
        String reason;
        Map<String, Object> cols = new HashMap<>();
        switch (r.status()) {
            case "delivered" -> {
                next = MessageStatus.DELIVERED;
                reason = "receipt_delivered";
                cols.put("delivered_at", store.now());
            }
            case "failed" -> {
                next = MessageStatus.FAILED_PERMANENT;
                reason = "receipt_failed" + (r.errorCode() == null ? "" : ":" + r.errorCode());
            }
            case "expired" -> {
                next = MessageStatus.FAILED_PERMANENT;
                reason = "receipt_expired";
            }
            default -> {
                next = MessageStatus.DELIVERY_UNKNOWN;
                reason = "receipt_unknown";
            }
        }
        boolean applied = m.status().canMoveTo(next)
                && store.transition(tenant, messageId, m.status(), next, reason, cols);
        String outcome = applied ? "applied" : "ignored";
        mark(receiptId, outcome, tenant, messageId);
        return outcome;
    }

    private void mark(UUID receiptId, String outcome, UUID tenant, UUID messageId) {
        jdbc.sql("""
                UPDATE provider_receipts SET outcome = :outcome, tenant_id = :tenant, message_id = :message,
                       processed_at = :now
                WHERE id = :id
                """)
                .param("outcome", outcome).param("tenant", tenant).param("message", messageId)
                .param("now", Times.utc(store.now())).param("id", receiptId)
                .update();
    }
}
