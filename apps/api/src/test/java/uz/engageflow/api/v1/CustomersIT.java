package uz.engageflow.api.v1;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import uz.engageflow.api.support.ApiTestBase;

class CustomersIT extends ApiTestBase {

    String org;
    As owner;
    String key;

    @BeforeEach
    void setUp() {
        TestUser user = newUser("o");
        org = newOrganization(user);
        owner = user.in(org);
        key = newApiKey(owner, "customers:read", "customers:write", "consent:write");
    }

    @Test
    void upsertByExternalIdCreatesThenUpdates() {
        Res created = call("POST", "/v1/customers", As.key(key), Map.of(
                "external_id", "customer-1001", "phone", "90 123 45 67", "locale", "uz",
                "attributes", Map.of("city", "Tashkent", "plan", "gold"), "tags", List.of("vip")));
        assertThat(created.status()).isEqualTo(201);
        String id = created.data().get("id").asString();
        assertThat(id).startsWith("cus_");
        assertThat(created.data().get("phone").asString()).isEqualTo("+998901234567");
        assertThat(created.data().get("tags").toString()).isEqualTo("[\"vip\"]");

        Map<String, Object> attrs = new HashMap<>();
        attrs.put("plan", null);
        attrs.put("orders", 3);
        Res updated = call("POST", "/v1/customers", As.key(key), Map.of("external_id", "customer-1001", "attributes", attrs));
        assertThat(updated.status()).isEqualTo(200);
        assertThat(updated.data().get("id").asString()).isEqualTo(id);
        assertThat(updated.data().get("attributes").toString()).isEqualTo("{\"city\":\"Tashkent\",\"orders\":3}");
        assertThat(updated.data().get("phone").asString()).isEqualTo("+998901234567");
    }

    @Test
    void invalidInputIsReportedPerField() {
        Res phone = call("POST", "/v1/customers", As.key(key), Map.of("external_id", "c", "phone", "12"));
        assertThat(phone.status()).isEqualTo(400);
        assertThat(phone.body().toString()).contains("\"field\":\"phone\"");

        Res attr = call("POST", "/v1/customers", As.key(key), Map.of("attributes", Map.of("bad key!", 1)));
        assertThat(attr.status()).isEqualTo(400);
        assertThat(attr.body().toString()).contains("invalid_key");
    }

    @Test
    void listIsPaginatedWithCursor() {
        for (int i = 0; i < 3; i++) {
            call("POST", "/v1/customers", As.key(key), Map.of("external_id", "p-" + i));
        }
        Res first = call("GET", "/v1/customers?limit=2", As.key(key));
        assertThat(first.data().size()).isEqualTo(2);
        String cursor = first.body().get("meta").get("next_cursor").asString();
        Res second = call("GET", "/v1/customers?limit=2&cursor=" + cursor, As.key(key));
        assertThat(second.data().size()).isEqualTo(1);
        assertThat(second.body().get("meta").has("next_cursor")).isFalse();
    }

    @Test
    void consentHistoryIsAppendOnlyAndAudited() {
        String id = call("POST", "/v1/customers", As.key(key), Map.of("external_id", "c-consent")).data().get("id").asString();

        Res granted = call("POST", "/v1/customers/" + id + "/consents", As.key(key), Map.of(
                "channel", "sms", "purpose", "marketing", "status", "granted", "source", "checkout_form",
                "evidence_ref", "form-v3", "recorded_at", "2026-12-01T10:00:00Z"));
        assertThat(granted.status()).isEqualTo(201);
        Res revoked = call("POST", "/v1/customers/" + id + "/consents", As.key(key), Map.of(
                "channel", "sms", "purpose", "marketing", "status", "revoked", "source", "sms_stop_reply"));
        assertThat(revoked.status()).isEqualTo(201);

        Res history = call("GET", "/v1/customers/" + id + "/consents", As.key(key));
        assertThat(history.data().size()).isEqualTo(2);
        assertThat(history.data().get(0).get("status").asString()).isEqualTo("revoked");
        assertThat(history.data().get(1).get("evidence_ref").asString()).isEqualTo("form-v3");

        assertThat(call("GET", "/v1/audit-logs", owner).data().toString()).contains("consent.revoked");
    }

    @Test
    void consentInputIsValidated() {
        String id = call("POST", "/v1/customers", As.key(key), Map.of("external_id", "c-v")).data().get("id").asString();
        Res bad = call("POST", "/v1/customers/" + id + "/consents", As.key(key),
                Map.of("channel", "fax", "purpose", "marketing", "status", "granted", "source", "x"));
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.body().toString()).contains("\"field\":\"channel\"");
    }
}
