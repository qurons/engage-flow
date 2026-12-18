package uz.engageflow.platform.messaging;

import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import uz.engageflow.platform.messaging.provider.ChannelProvider;
import uz.engageflow.platform.messaging.provider.ProviderRegistry;
import uz.engageflow.platform.support.Times;

/**
 * Time-based transitions that no provider call or receipt triggers:
 * <ul>
 *   <li>PROCESSING longer than the lease (worker died mid-send) -> DELIVERY_UNKNOWN;</li>
 *   <li>ACCEPTED_BY_PROVIDER without a receipt within the receipt timeout, for channels that send
 *       receipts -> DELIVERY_UNKNOWN (never DELIVERED, SRS section 4);</li>
 *   <li>QUEUED / RETRY_SCHEDULED past expires_at -> EXPIRED.</li>
 * </ul>
 */
@Component
public class MessageSweeper {

    private final JdbcClient jdbc;
    private final MessageStore store;
    private final ProviderRegistry registry;
    private final Duration processingLease;
    private final Duration receiptTimeout;

    public MessageSweeper(JdbcClient jdbc, MessageStore store, ProviderRegistry registry,
                          @Value("${engageflow.messaging.processing-lease:PT5M}") Duration processingLease,
                          @Value("${engageflow.messaging.receipt-timeout:PT72H}") Duration receiptTimeout) {
        this.jdbc = jdbc;
        this.store = store;
        this.registry = registry;
        this.processingLease = processingLease;
        this.receiptTimeout = receiptTimeout;
    }

    /** Runs one sweep of each rule over at most {@code limit} rows per rule; returns rows changed. */
    @Transactional
    public int sweep(int limit) {
        int changed = 0;
        for (Message m : due("status = 'PROCESSING' AND processing_started_at < :cutoff",
                store.now().minus(processingLease), limit)) {
            if (store.transition(m.tenantId(), m.id(), MessageStatus.PROCESSING, MessageStatus.DELIVERY_UNKNOWN,
                    "processing_lease_expired")) {
                jdbc.sql("""
                        UPDATE message_attempts SET outcome = 'unknown', error_code = 'processing_lease_expired',
                               finished_at = :now
                        WHERE message_id = :id AND outcome = 'in_flight'
                        """)
                        .param("now", Times.utc(store.now())).param("id", m.id()).update();
                changed++;
            }
        }
        for (Message m : due("status = 'ACCEPTED_BY_PROVIDER' AND accepted_at < :cutoff",
                store.now().minus(receiptTimeout), limit)) {
            boolean expectsReceipt = registry.provider(m.provider()).map(ChannelProvider::supportsReceipts).orElse(true);
            if (expectsReceipt && store.transition(m.tenantId(), m.id(), MessageStatus.ACCEPTED_BY_PROVIDER,
                    MessageStatus.DELIVERY_UNKNOWN, "receipt_timeout")) {
                changed++;
            }
        }
        for (Message m : due("status IN ('QUEUED', 'RETRY_SCHEDULED') AND expires_at < :cutoff",
                store.now(), limit)) {
            if (store.transition(m.tenantId(), m.id(), m.status(), MessageStatus.EXPIRED, "expired_before_dispatch")) {
                changed++;
            }
        }
        return changed;
    }

    private List<Message> due(String condition, java.time.Instant cutoff, int limit) {
        return jdbc.sql("SELECT * FROM messages WHERE " + condition + " ORDER BY updated_at LIMIT :limit FOR UPDATE SKIP LOCKED")
                .param("cutoff", Times.utc(cutoff)).param("limit", limit)
                .query(MessageStore.MAPPER).list();
    }
}
