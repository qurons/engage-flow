package uz.engageflow.api.engagement;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.webhook.WebhookDispatcher;
import uz.engageflow.platform.webhook.WebhookSigner;

/** Signed delivery, retry on failure, delivery history, manual replay and zero-downtime secret rotation. */
class WebhookDeliveryIT extends EngagementTestBase {

    @Autowired
    WebhookDispatcher dispatcher;

    record Received(String id, String timestamp, String signature, String body) {
    }

    HttpServer server;
    final List<Received> received = new CopyOnWriteArrayList<>();
    final AtomicInteger failNext = new AtomicInteger();
    Org org;

    @BeforeEach
    void startReceiver() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(new Received(exchange.getRequestHeaders().getFirst(WebhookSigner.HEADER_ID),
                    exchange.getRequestHeaders().getFirst(WebhookSigner.HEADER_TIMESTAMP),
                    exchange.getRequestHeaders().getFirst(WebhookSigner.HEADER_SIGNATURE), body));
            int status = failNext.getAndUpdate(n -> Math.max(0, n - 1)) > 0 ? 500 : 204;
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        org = newOrg();
        // Drain deliveries left by other tests so this test only sees its own.
        jdbc.sql("UPDATE webhook_deliveries SET status = 'failed' WHERE status = 'pending'").update();
    }

    @AfterEach
    void stopReceiver() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
    }

    private String launchCampaign() {
        String c = customer(org, "w1", "+998901000101", "uz", Map.of("city", "Tashkent"), List.of());
        consent(org, c, "sms", "marketing", "granted");
        String template = template(org, "T", "sms", "marketing", Map.of("uz", "Salom"));
        String segment = segment(org, "All", Map.of());
        String campaign = campaign(org, "Hooked", "sms", "marketing", template, segment);
        Res launched = launch(org.owner(), campaign, "k1");
        assertThat(launched.status()).as(launched.raw().body()).isEqualTo(202);
        return campaign;
    }

    @Test
    void deliversSignedEventsRetriesAndReplays() {
        Res created = call("POST", "/v1/webhook-endpoints", org.owner(),
                Map.of("url", url(), "events", List.of("campaign.launched"), "description", "test"));
        assertThat(created.status()).as(created.raw().body()).isEqualTo(201);
        String endpoint = created.data().get("id").asString();
        String secret = created.data().get("signing_secret").asString();
        assertThat(secret).startsWith("whsec_");
        assertThat(call("GET", "/v1/webhook-endpoints/" + endpoint, org.owner()).data().has("signing_secret")).isFalse();

        String campaign = launchCampaign();

        failNext.set(1);
        assertThat(dispatcher.dispatchDue(10)).isEqualTo(1);
        assertThat(received).hasSize(1);
        Res deliveries = call("GET", "/v1/webhook-endpoints/" + endpoint + "/deliveries", org.owner());
        JsonNode d = deliveries.data().get(0);
        assertThat(d.get("status").asString()).isEqualTo("pending");
        assertThat(d.get("attempts").asInt()).isEqualTo(1);
        assertThat(d.get("last_status_code").asInt()).isEqualTo(500);
        String deliveryId = d.get("id").asString();

        // Not due yet (backoff), so nothing is sent; then make it due and it succeeds.
        assertThat(dispatcher.dispatchDue(10)).isZero();
        jdbc.sql("UPDATE webhook_deliveries SET next_attempt_at = now() WHERE id = :id")
                .param("id", PublicIds.parse("whd", deliveryId)).update();
        assertThat(dispatcher.dispatchDue(10)).isEqualTo(1);
        assertThat(received).hasSize(2);

        Received r = received.get(1);
        assertThat(r.id()).isEqualTo(deliveryId).isEqualTo(received.get(0).id());
        assertThat(WebhookSigner.verify(secret, r.id(), r.timestamp(), r.signature(), r.body(), Instant.now(),
                Duration.ofMinutes(5))).isTrue();
        JsonNode payload = json.readTree(r.body());
        assertThat(payload.get("type").asString()).isEqualTo("campaign.launched");
        assertThat(payload.get("data").get("campaign_id").asString()).isEqualTo(campaign);
        assertThat(payload.get("data").get("recipient_count").asInt()).isEqualTo(1);

        Res attempts = call("GET", "/v1/webhook-endpoints/" + endpoint + "/deliveries/" + deliveryId + "/attempts",
                org.owner());
        assertThat(attempts.data().findValues("status_code")).extracting(JsonNode::asInt).containsExactly(500, 204);
        assertThat(call("GET", "/v1/webhook-endpoints/" + endpoint + "/deliveries", org.owner())
                .data().get(0).get("status").asString()).isEqualTo("succeeded");

        Res replay = call("POST", "/v1/webhook-endpoints/" + endpoint + "/deliveries/" + deliveryId + "/replay",
                org.owner());
        assertThat(replay.status()).isEqualTo(200);
        assertThat(dispatcher.dispatchDue(10)).isEqualTo(1);
        assertThat(received).hasSize(3);
        assertThat(received.get(2).id()).isEqualTo(deliveryId);
    }

    @Test
    void rotationSignsWithOldAndNewSecretDuringOverlap() {
        Res created = call("POST", "/v1/webhook-endpoints", org.owner(),
                Map.of("url", url(), "events", List.of("campaign.launched")));
        String endpoint = created.data().get("id").asString();
        String oldSecret = created.data().get("signing_secret").asString();
        Res rotated = call("POST", "/v1/webhook-endpoints/" + endpoint + "/rotate-secret", org.owner());
        String newSecret = rotated.data().get("signing_secret").asString();
        assertThat(newSecret).isNotEqualTo(oldSecret);

        launchCampaign();
        dispatcher.dispatchDue(10);
        Received r = received.get(0);
        assertThat(r.signature().split(" ")).hasSize(2);
        for (String s : List.of(oldSecret, newSecret)) {
            assertThat(WebhookSigner.verify(s, r.id(), r.timestamp(), r.signature(), r.body(), Instant.now(),
                    Duration.ofMinutes(5))).isTrue();
        }
    }

    @Test
    void endpointsAreTenantScopedAndValidated() {
        Res bad = call("POST", "/v1/webhook-endpoints", org.owner(),
                Map.of("url", url(), "events", List.of("everything")));
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.raw().body()).contains("unknown_event_type");

        String endpoint = call("POST", "/v1/webhook-endpoints", org.owner(),
                Map.of("url", url(), "events", List.of("campaign.launched"))).data().get("id").asString();
        Org other = newOrg();
        assertThat(call("GET", "/v1/webhook-endpoints/" + endpoint, other.owner()).status()).isEqualTo(404);

        // Disabled endpoints get no new deliveries.
        call("PATCH", "/v1/webhook-endpoints/" + endpoint, org.owner(), Map.of("status", "disabled"));
        launchCampaign();
        assertThat(call("GET", "/v1/webhook-endpoints/" + endpoint + "/deliveries", org.owner()).data().size()).isZero();
    }
}
