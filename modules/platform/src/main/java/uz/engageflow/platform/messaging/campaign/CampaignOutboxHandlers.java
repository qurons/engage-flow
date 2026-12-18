package uz.engageflow.platform.messaging.campaign;

import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.platform.campaign.CampaignService;
import uz.engageflow.platform.outbox.OutboxHandler;
import uz.engageflow.platform.outbox.OutboxRecord;

/** Outbox consumers for campaign events produced by the campaign module. */
@Configuration(proxyBeanMethods = false)
public class CampaignOutboxHandlers {

    @Bean
    OutboxHandler campaignLaunchedHandler(CampaignDispatcher dispatcher) {
        return handler(CampaignService.OUTBOX_LAUNCHED, r -> dispatcher.dispatchBatch(r.tenantId(), r.payloadJson()));
    }

    @Bean
    OutboxHandler campaignBatchHandler(CampaignDispatcher dispatcher) {
        return handler(CampaignDispatcher.OUTBOX_BATCH, r -> dispatcher.dispatchBatch(r.tenantId(), r.payloadJson()));
    }

    @Bean
    OutboxHandler campaignCancelledHandler(CampaignDispatcher dispatcher, JsonMapper json) {
        return handler(CampaignService.OUTBOX_CANCELLED, r -> {
            Map<String, Object> p = json.readValue(r.payloadJson(), new TypeReference<Map<String, Object>>() {
            });
            dispatcher.cancel(r.tenantId(), UUID.fromString((String) p.get("campaign_id")));
        });
    }

    private static OutboxHandler handler(String type, java.util.function.Consumer<OutboxRecord> body) {
        return new OutboxHandler() {
            @Override
            public String eventType() {
                return type;
            }

            @Override
            public void handle(OutboxRecord record) {
                body.accept(record);
            }
        };
    }
}
