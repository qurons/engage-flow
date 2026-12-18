package uz.engageflow.api.engagement;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import uz.engageflow.api.support.ApiTestBase;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.kernel.TenantId;

/** Shared fixtures for templates, segments, campaigns, billing and webhooks. */
abstract class EngagementTestBase extends ApiTestBase {

    @Autowired
    protected JdbcClient jdbc;

    /** An organization with its owner and an integration key for customers and consent. */
    record Org(String id, As owner, String customersKey) {
        TenantId tenant() {
            return new TenantId(PublicIds.parse("org", id));
        }
    }

    protected Org newOrg() {
        TestUser user = newUser("owner");
        String org = newOrganization(user);
        As owner = user.in(org);
        return new Org(org, owner, newApiKey(owner, "customers:read", "customers:write", "consent:write"));
    }

    protected String customer(Org org, String externalId, String phone, String locale, Map<String, Object> attributes,
                              List<String> tags) {
        java.util.Map<String, Object> body = new java.util.HashMap<>();
        body.put("external_id", externalId);
        if (phone != null) {
            body.put("phone", phone);
        }
        body.put("locale", locale);
        body.put("attributes", attributes);
        body.put("tags", tags);
        Res res = call("POST", "/v1/customers", As.key(org.customersKey()), body);
        assertThat(res.status()).as(res.raw().body()).isEqualTo(201);
        return res.data().get("id").asString();
    }

    protected void consent(Org org, String customerId, String channel, String purpose, String status) {
        Res res = call("POST", "/v1/customers/" + customerId + "/consents", As.key(org.customersKey()),
                Map.of("channel", channel, "purpose", purpose, "status", status, "source", "test"));
        assertThat(res.status()).as(res.raw().body()).isEqualTo(201);
    }

    protected String template(Org org, String name, String channel, String purpose, Map<String, String> contents) {
        Res res = call("POST", "/v1/templates", org.owner(), Map.of("name", name, "channel", channel,
                "purpose", purpose, "default_locale", contents.keySet().iterator().next(), "contents", contents));
        assertThat(res.status()).as(res.raw().body()).isEqualTo(201);
        return res.data().get("id").asString();
    }

    protected String segment(Org org, String name, Map<String, Object> definition) {
        Res res = call("POST", "/v1/segments", org.owner(), Map.of("name", name, "definition", definition));
        assertThat(res.status()).as(res.raw().body()).isEqualTo(201);
        return res.data().get("id").asString();
    }

    protected String campaign(Org org, String name, String channel, String purpose, String template, String segment) {
        Res res = call("POST", "/v1/campaigns", org.owner(), Map.of("name", name, "channel", channel,
                "purpose", purpose, "template_id", template, "segment_id", segment));
        assertThat(res.status()).as(res.raw().body()).isEqualTo(201);
        return res.data().get("id").asString();
    }

    protected Res launch(As as, String campaignId, String idempotencyKey) {
        return callWithHeaders("POST", "/v1/campaigns/" + campaignId + "/launch", as,
                idempotencyKey == null ? new String[0] : new String[] {"Idempotency-Key", idempotencyKey});
    }

    protected Res callWithHeaders(String method, String path, As as, String... extraHeaders) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .method(method, HttpRequest.BodyPublishers.noBody());
            if (as.bearer() != null) {
                b.header("Authorization", "Bearer " + as.bearer());
            }
            if (as.orgId() != null) {
                b.header("X-Organization-Id", as.orgId());
            }
            for (int i = 0; i < extraHeaders.length; i += 2) {
                b.header(extraHeaders[i], extraHeaders[i + 1]);
            }
            HttpResponse<String> response = HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode node = response.body().isBlank() ? json.createObjectNode() : json.readTree(response.body());
            return new Res(response.statusCode(), node, response);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
