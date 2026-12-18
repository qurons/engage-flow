package uz.engageflow.worker.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import uz.engageflow.platform.messaging.MessageDispatcher;
import uz.engageflow.platform.messaging.MessageSweeper;
import uz.engageflow.platform.messaging.ReceiptService;
import uz.engageflow.platform.outbox.OutboxProcessor;

/**
 * Polling loops of the worker process. Every loop claims rows with SKIP LOCKED, so any number of
 * worker replicas can run them at once. Each loop drains until a batch comes back short.
 * Disable with {@code engageflow.worker.jobs.enabled=false} (tests drive the services directly).
 */
@Component
@ConditionalOnProperty(name = "engageflow.worker.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class DeliveryJobs {

    private static final Logger log = LoggerFactory.getLogger(DeliveryJobs.class);
    private static final int MAX_ROUNDS = 20;

    private final OutboxProcessor outbox;
    private final MessageDispatcher dispatcher;
    private final MessageSweeper sweeper;
    private final ReceiptService receipts;
    private final int batchSize;

    public DeliveryJobs(OutboxProcessor outbox, MessageDispatcher dispatcher, MessageSweeper sweeper,
                        ReceiptService receipts, @Value("${engageflow.worker.batch-size:100}") int batchSize) {
        this.outbox = outbox;
        this.dispatcher = dispatcher;
        this.sweeper = sweeper;
        this.receipts = receipts;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${engageflow.worker.outbox-interval:PT1S}")
    public void publishOutbox() {
        drain("outbox", () -> outbox.processBatch(batchSize));
    }

    @Scheduled(fixedDelayString = "${engageflow.worker.dispatch-interval:PT1S}")
    public void dispatchMessages() {
        drain("dispatch", () -> dispatcher.dispatchDue(batchSize));
    }

    @Scheduled(fixedDelayString = "${engageflow.worker.sweep-interval:PT30S}")
    public void sweep() {
        drain("sweep", () -> sweeper.sweep(batchSize));
        drain("receipts", () -> receipts.retryUnmatched(batchSize));
    }

    private void drain(String name, java.util.function.IntSupplier batch) {
        try {
            for (int round = 0; round < MAX_ROUNDS; round++) {
                if (batch.getAsInt() < batchSize) {
                    return;
                }
            }
        } catch (RuntimeException e) {
            log.error("Worker loop {} failed; will retry on next tick", name, e);
        }
    }
}
