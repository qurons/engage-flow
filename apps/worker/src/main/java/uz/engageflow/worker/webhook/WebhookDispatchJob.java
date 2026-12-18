package uz.engageflow.worker.webhook;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import uz.engageflow.platform.webhook.WebhookDispatcher;

/** Polls for due webhook deliveries. Safe to run on several worker instances (SKIP LOCKED claims). */
@Component
@ConditionalOnProperty(name = "engageflow.webhooks.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
class WebhookDispatchJob {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatchJob.class);

    private final WebhookDispatcher dispatcher;
    private final int batchSize;

    WebhookDispatchJob(WebhookDispatcher dispatcher,
                       @Value("${engageflow.webhooks.dispatcher.batch-size:50}") int batchSize) {
        this.dispatcher = dispatcher;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${engageflow.webhooks.dispatcher.interval-ms:1000}")
    void run() {
        try {
            int n;
            do {
                n = dispatcher.dispatchDue(batchSize);
            } while (n == batchSize && !Thread.currentThread().isInterrupted());
        } catch (RuntimeException e) {
            log.error("Webhook dispatch run failed", e);
        }
    }
}
