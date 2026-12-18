package uz.engageflow.api.engagement;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.consent.Channel;
import uz.engageflow.platform.consent.ConsentService;

/** Draft -> preview -> launch with audience snapshot, idempotency, quota, permissions and isolation. */
class CampaignFlowIT extends EngagementTestBase {

    @Autowired
    ConsentService consents;

    Org org;
    String template;
    String segment;

    @BeforeEach
    void setUp() {
        org = newOrg();
        String a = customer(org, "a", "+998901000001", "uz", Map.of("city", "Tashkent", "first_name", "Aziz"), List.of("vip"));
        String b = customer(org, "b", "+998901000002", "ru", Map.of("city", "Tashkent", "first_name", "Olga"), List.of());
        customer(org, "c-no-phone", null, "uz", Map.of("city", "Tashkent"), List.of());
        customer(org, "d-no-consent", "+998901000004", "uz", Map.of("city", "Tashkent"), List.of());
        String e = customer(org, "e-other-city", "+998901000005", "uz", Map.of("city", "Samarkand"), List.of());
        String f = customer(org, "f-suppressed", "+998901000006", "uz", Map.of("city", "Tashkent"), List.of());
        for (String c : List.of(a, b, e, f)) {
            consent(org, c, "sms", "marketing", "granted");
        }
        consents.suppress(org.tenant(), Channel.SMS, "+998901000006", "opt_out");

        template = template(org, "Promo", "sms", "marketing", Map.of(
                "uz", "Salom {{ attributes.first_name | default: \"mijoz\" }}! Chegirma 20%",
                "ru", "Привет {{attributes.first_name}}!"));
        segment = segment(org, "Tashkent", Map.of("match", "all", "conditions", List.of(
                Map.of("field", "attributes.city", "op", "eq", "value", "Tashkent"))));
    }

    @Test
    void previewThenLaunchSnapshotsEligibleAudienceOnce() {
        String campaign = campaign(org, "December promo", "sms", "marketing", template, segment);

        Res preview = call("POST", "/v1/campaigns/" + campaign + "/preview", org.owner());
        assertThat(preview.status()).as(preview.raw().body()).isEqualTo(200);
        JsonNode p = preview.data();
        assertThat(p.get("matched_count").asLong()).isEqualTo(5);
        assertThat(p.get("excluded_no_address").asLong()).isEqualTo(1);
        assertThat(p.get("excluded_suppressed").asLong()).isEqualTo(1);
        assertThat(p.get("excluded_no_consent").asLong()).isEqualTo(1);
        assertThat(p.get("recipient_count").asLong()).isEqualTo(2);
        assertThat(p.get("sample").findValuesAsString("rendered"))
                .containsExactlyInAnyOrder("Salom Aziz! Chegirma 20%", "Привет Olga!");
        assertThat(p.get("sample").findValuesAsString("recipient_masked"))
                .containsExactlyInAnyOrder("+99890*****01", "+99890*****02");
        assertThat(p.get("estimated_messages").asLong()).isEqualTo(2);
        assertThat(p.get("estimated_cost").get("amount_minor").asLong()).isEqualTo(22000);
        JsonNode estimate = preview.data().get("estimate");
        assertThat(estimate.get("units").asLong()).isEqualTo(2);
        assertThat(estimate.get("total_minor").asLong()).isEqualTo(2 * (2000 + 9000));
        assertThat(estimate.get("currency").asString()).isEqualTo("UZS");
        assertThat(preview.data().get("quota").get("allowed").asBoolean()).isTrue();

        Res noKey = launch(org.owner(), campaign, null);
        assertThat(noKey.status()).isEqualTo(400);

        Res launched = launch(org.owner(), campaign, "launch-1");
        assertThat(launched.status()).as(launched.raw().body()).isEqualTo(202);
        assertThat(launched.data().get("status").asString()).isEqualTo("running");
        JsonNode execution = launched.data().get("execution");
        String executionId = execution.get("id").asString();
        assertThat(executionId).startsWith("exe_");
        assertThat(execution.get("recipient_count").asInt()).isEqualTo(2);
        assertThat(launched.data().get("execution_id").asString()).isEqualTo(executionId);
        assertThat(execution.get("estimated_amount_minor").asLong()).isEqualTo(22000);

        Res retry = launch(org.owner(), campaign, "launch-1");
        assertThat(retry.status()).isEqualTo(202);
        assertThat(retry.data().get("execution").get("id").asString()).isEqualTo(executionId);

        Res again = launch(org.owner(), campaign, "launch-2");
        assertThat(again.status()).isEqualTo(400);
        assertThat(again.raw().body()).contains("must_be_draft");

        UUID tenant = org.tenant().value();
        UUID exe = PublicIds.parse("exe", executionId);
        assertThat(jdbc.sql("SELECT count(*) FROM campaign_recipients WHERE tenant_id = :t AND audience_id = :a")
                .param("t", tenant).param("a", exe).query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_events WHERE tenant_id = :t AND event_type = 'campaign.launched'"
                        + " AND payload ->> 'execution_id' = :a")
                .param("t", tenant).param("a", exe.toString()).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_logs WHERE tenant_id = :t AND action = 'campaign.launched'")
                .param("t", tenant).query(Long.class).single()).isEqualTo(1);

        // Reserved quota counts the launched audience until messaging bills it.
        Res usage = call("GET", "/v1/usage", org.owner());
        assertThat(usage.status()).as(usage.raw().body()).isEqualTo(200);
        assertThat(usage.data().get("messages_used").asLong()).isEqualTo(2);
        assertThat(usage.data().get("plan").get("code").asString()).isEqualTo("pilot");
    }

    @Test
    void launchedCampaignKeepsItsTemplateVersion() {
        String campaign = campaign(org, "Pinned", "sms", "marketing", template, segment);
        String pinned = launch(org.owner(), campaign, "k").data().get("execution").get("template_version_id").asString();

        Res v2 = call("POST", "/v1/templates/" + template + "/versions", org.owner(),
                Map.of("default_locale", "uz", "contents", Map.of("uz", "Yangi matn")));
        assertThat(v2.status()).as(v2.raw().body()).isEqualTo(201);
        assertThat(v2.data().get("latest_version").asInt()).isEqualTo(2);
        assertThat(v2.data().get("current").get("id").asString()).isNotEqualTo(pinned);

        Res got = call("GET", "/v1/campaigns/" + campaign, org.owner());
        assertThat(got.data().get("execution").get("template_version_id").asString()).isEqualTo(pinned);
    }

    @Test
    void sameIdempotencyKeyOnAnotherCampaignConflicts() {
        String first = campaign(org, "First", "sms", "marketing", template, segment);
        String second = campaign(org, "Second", "sms", "marketing", template, segment);
        assertThat(launch(org.owner(), first, "shared-key").status()).isEqualTo(202);
        Res conflict = launch(org.owner(), second, "shared-key");
        assertThat(conflict.status()).isEqualTo(409);
        assertThat(conflict.errorCode()).isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void scheduledCampaignCanBeCancelledBeforeDispatch() {
        Res created = call("POST", "/v1/campaigns", org.owner(), Map.of("name", "Later", "channel", "sms",
                "purpose", "marketing", "template_id", template, "segment_id", segment,
                "scheduled_at", java.time.Instant.now().plusSeconds(3600).toString()));
        String campaign = created.data().get("id").asString();
        Res launched = launch(org.owner(), campaign, "sched");
        assertThat(launched.data().get("status").asString()).isEqualTo("scheduled");

        Res cancelled = call("POST", "/v1/campaigns/" + campaign + "/cancel", org.owner());
        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.data().get("status").asString()).isEqualTo("cancelled");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_events WHERE tenant_id = :t AND event_type = 'campaign.cancelled'")
                .param("t", org.tenant().value()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void apiKeysCanDraftButNeverLaunch() {
        String key = newApiKey(org.owner(), "campaigns:read", "campaigns:write", "templates:read", "segments:read");
        Res created = call("POST", "/v1/campaigns", As.key(key), Map.of("name", "Via key", "channel", "sms",
                "purpose", "marketing", "template_id", template, "segment_id", segment));
        assertThat(created.status()).as(created.raw().body()).isEqualTo(201);
        Res launch = launch(As.key(key), created.data().get("id").asString(), "k");
        assertThat(launch.status()).isEqualTo(403);
        assertThat(launch.errorCode()).isEqualTo("PERMISSION_DENIED");
    }

    @Test
    void planLimitsBlockLaunch() {
        UUID plan = UUID.randomUUID();
        jdbc.sql("INSERT INTO plans (id, code, name, currency, limits, rates) VALUES (:id, :code, 'Tiny', 'UZS',"
                        + " '{\"recipients_per_campaign\": 1}', '{\"sms.segment\": {\"platform_fee_minor\": 1}}')")
                .param("id", plan).param("code", "tiny-" + plan.toString().substring(0, 8)).update();
        call("GET", "/v1/usage", org.owner()); // creates the default subscription
        jdbc.sql("UPDATE subscriptions SET plan_id = :p WHERE tenant_id = :t")
                .param("p", plan).param("t", org.tenant().value()).update();

        String campaign = campaign(org, "Too big", "sms", "marketing", template, segment);
        Res preview = call("POST", "/v1/campaigns/" + campaign + "/preview", org.owner());
        assertThat(preview.data().get("quota").get("allowed").asBoolean()).isFalse();
        assertThat(preview.data().get("quota").get("reason").asString()).isEqualTo("recipients_per_campaign");

        Res launch = launch(org.owner(), campaign, "big");
        assertThat(launch.status()).isEqualTo(429);
        assertThat(launch.errorCode()).isEqualTo("QUOTA_EXCEEDED");
        assertThat(call("GET", "/v1/campaigns/" + campaign, org.owner()).data().get("status").asString())
                .isEqualTo("draft");
    }

    @Test
    void tenantsCannotSeeOrReferenceEachOthersObjects() {
        String campaign = campaign(org, "Mine", "sms", "marketing", template, segment);
        Org other = newOrg();

        assertThat(call("GET", "/v1/campaigns/" + campaign, other.owner()).status()).isEqualTo(404);
        assertThat(call("GET", "/v1/templates/" + template, other.owner()).status()).isEqualTo(404);
        assertThat(call("GET", "/v1/segments/" + segment, other.owner()).status()).isEqualTo(404);
        assertThat(launch(other.owner(), campaign, "x").status()).isEqualTo(404);

        String theirSegment = segment(other, "All", Map.of());
        Res steal = call("POST", "/v1/campaigns", other.owner(), Map.of("name", "Steal", "channel", "sms",
                "purpose", "marketing", "template_id", template, "segment_id", theirSegment));
        assertThat(steal.status()).isEqualTo(400);
        assertThat(steal.raw().body()).contains("\"field\":\"template_id\"");
    }

    @Test
    void invalidTemplatesAndSegmentsAreRejectedPerField() {
        Res badTemplate = call("POST", "/v1/templates", org.owner(), Map.of("name", "Bad", "channel", "sms",
                "purpose", "marketing", "default_locale", "uz", "contents", Map.of("uz", "Hi {{ first_name }}")));
        assertThat(badTemplate.status()).isEqualTo(400);
        assertThat(badTemplate.raw().body()).contains("{\"field\":\"contents.uz\",\"reason\":\"malformed_placeholder\"}");

        Res wrongChannel = call("POST", "/v1/campaigns", org.owner(), Map.of("name", "X", "channel", "telegram",
                "purpose", "marketing", "template_id", template, "segment_id", segment));
        assertThat(wrongChannel.raw().body()).contains("channel_mismatch");

        Res badSegment = call("POST", "/v1/segments", org.owner(), Map.of("name", "Bad", "definition",
                Map.of("conditions", List.of(Map.of("field", "attributes.city", "op", "like", "value", "%")))));
        assertThat(badSegment.status()).isEqualTo(400);
        assertThat(badSegment.raw().body()).contains("definition.conditions[0].op");

        Res counted = call("GET", "/v1/segments/" + segment + "?count=true", org.owner());
        assertThat(counted.data().get("customer_count").asLong()).isEqualTo(5);
    }
}
