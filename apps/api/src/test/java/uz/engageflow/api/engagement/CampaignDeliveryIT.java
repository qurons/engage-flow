package uz.engageflow.api.engagement;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.messaging.MessageDispatcher;
import uz.engageflow.platform.messaging.campaign.CampaignDispatcher;
import uz.engageflow.platform.outbox.OutboxProcessor;

/**
 * Step 3 x step 4 integration: launch -> outbox -> messages (rendered, consent-checked) -> sandbox
 * SMS -> usage ledger -> campaign completed, plus cancellation of a scheduled campaign. The worker
 * loops are driven directly so the test is deterministic.
 */
@TestPropertySource(properties = {
        "engageflow.channels.sandbox-sms.webhook-secret=it-hook-secret",
        "engageflow.messaging.default-provider.sms=sandbox_sms"})
class CampaignDeliveryIT extends EngagementTestBase {

    @Autowired OutboxProcessor outbox;
    @Autowired MessageDispatcher dispatcher;
    @Autowired CampaignDispatcher campaignDispatcher;

    Org org;
    String template;
    String segment;

    @BeforeEach
    void setUp() {
        org = newOrg();
        String a = customer(org, "a", "+998901000011", "uz", Map.of("city", "Tashkent", "first_name", "Aziz"), List.of());
        String b = customer(org, "b", "+998901000012", "ru", Map.of("city", "Tashkent", "first_name", "Olga"), List.of());
        for (String c : List.of(a, b)) {
            consent(org, c, "sms", "marketing", "granted");
        }
        template = template(org, "Promo", "sms", "marketing", Map.of(
                "uz", "Salom {{ attributes.first_name | default: \"mijoz\" }}! Chegirma 20%",
                "ru", "Привет {{attributes.first_name}}!"));
        segment = segment(org, "Tashkent", Map.of("match", "all", "conditions", List.of(
                Map.of("field", "attributes.city", "op", "eq", "value", "Tashkent"))));
    }

    private void drainOutbox() {
        while (outbox.processBatch(200) == 200) {
            // keep going
        }
    }

    private UUID campaignUuid(String publicId) {
        return PublicIds.parse("cmp", publicId);
    }

    private long count(String sql, Object campaignId) {
        return jdbc.sql(sql).param("c", campaignId).query(Long.class).single();
    }

    @Test
    void launchedCampaignIsSentBilledAndCompleted() {
        String campaign = campaign(org, "December promo", "sms", "marketing", template, segment);
        assertThat(launch(org.owner(), campaign, "go").status()).isEqualTo(202);
        UUID cid = campaignUuid(campaign);

        drainOutbox();
        assertThat(jdbc.sql("SELECT body FROM messages WHERE campaign_id = :c ORDER BY body").param("c", cid)
                .query(String.class).list())
                .containsExactly("Salom Aziz! Chegirma 20%", "Привет Olga!");
        Res stats = call("GET", "/v1/campaigns/" + campaign + "/stats", org.owner());
        assertThat(stats.data().get("total").asLong()).isEqualTo(2);
        assertThat(stats.data().get("queued").asLong()).isEqualTo(2);

        // A replayed launch event creates nothing new.
        String payload = jdbc.sql("SELECT payload::text FROM outbox_events WHERE aggregate_id = :c AND event_type = 'campaign.launched'")
                .param("c", cid).query(String.class).single();
        jdbc.sql("UPDATE campaign_dispatches SET creation_done_at = NULL, last_customer_id = NULL WHERE campaign_id = :c")
                .param("c", cid).update();
        campaignDispatcher.dispatchBatch(org.tenant().value(), payload);
        assertThat(count("SELECT count(*) FROM messages WHERE campaign_id = :c", cid)).isEqualTo(2);

        dispatcher.dispatchDue(500);
        drainOutbox();
        drainOutbox();

        Res messages = call("GET", "/v1/campaigns/" + campaign + "/messages", org.owner());
        assertThat(messages.status()).as(messages.raw().body()).isEqualTo(200);
        assertThat(messages.data().size()).isEqualTo(2);
        assertThat(messages.data().findValuesAsString("status")).containsOnly("ACCEPTED_BY_PROVIDER");
        assertThat(messages.data().findValuesAsString("recipient_masked"))
                .containsExactlyInAnyOrder("+99890*****11", "+99890*****12");

        JsonNode after = call("GET", "/v1/campaigns/" + campaign + "/stats", org.owner()).data();
        assertThat(after.get("accepted").asLong()).isEqualTo(2);
        assertThat(after.get("delivered").asLong()).isZero();

        // One ledger source per accepted message (two components each), never duplicated by replays.
        assertThat(count("SELECT count(DISTINCT source_reference) FROM usage_ledger WHERE campaign_id = :c", cid)).isEqualTo(2);
        long rows = count("SELECT count(*) FROM usage_ledger WHERE campaign_id = :c", cid);
        jdbc.sql("UPDATE outbox_events SET published_at = NULL, available_at = now() WHERE aggregate_type = 'message' "
                + "AND event_type = 'message.status_changed' AND aggregate_id IN (SELECT id FROM messages WHERE campaign_id = :c)")
                .param("c", cid).update();
        drainOutbox();
        assertThat(count("SELECT count(*) FROM usage_ledger WHERE campaign_id = :c", cid)).isEqualTo(rows);

        Res c = call("GET", "/v1/campaigns/" + campaign, org.owner());
        assertThat(c.data().get("status").asString()).isEqualTo("completed");
    }

    @Test
    void cancellingAScheduledCampaignCancelsItsQueuedMessages() {
        Res created = call("POST", "/v1/campaigns", org.owner(), Map.of("name", "Later", "channel", "sms",
                "purpose", "marketing", "template_id", template, "segment_id", segment,
                "scheduled_at", Instant.now().plusSeconds(3600).toString()));
        String campaign = created.data().get("id").asString();
        UUID cid = campaignUuid(campaign);
        assertThat(launch(org.owner(), campaign, "sched").data().get("status").asString()).isEqualTo("scheduled");

        drainOutbox();
        assertThat(count("SELECT count(*) FROM messages WHERE campaign_id = :c AND status = 'QUEUED' "
                + "AND next_attempt_at > now() + interval '30 minutes'", cid)).isEqualTo(2);
        dispatcher.dispatchDue(500);
        assertThat(count("SELECT count(*) FROM message_attempts a JOIN messages m ON m.id = a.message_id "
                + "WHERE m.campaign_id = :c", cid)).isZero();

        assertThat(call("POST", "/v1/campaigns/" + campaign + "/cancel", org.owner()).status()).isEqualTo(200);
        drainOutbox();
        assertThat(count("SELECT count(*) FROM messages WHERE campaign_id = :c AND status = 'CANCELLED'", cid)).isEqualTo(2);
    }

    @Test
    void campaignViewsAreTenantScoped() {
        String campaign = campaign(org, "Mine", "sms", "marketing", template, segment);
        Org other = newOrg();
        assertThat(call("GET", "/v1/campaigns/" + campaign + "/messages", other.owner()).status()).isEqualTo(404);
        assertThat(call("GET", "/v1/campaigns/" + campaign + "/stats", other.owner()).status()).isEqualTo(404);
    }
}
