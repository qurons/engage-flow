package uz.engageflow.api.v1;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import uz.engageflow.api.support.ApiTestBase;

/** Test strategy scenario 1: tenant A cannot read or mutate tenant B data, by any credential. */
class TenantIsolationIT extends ApiTestBase {

    TestUser ownerA;
    TestUser ownerB;
    String orgA;
    String orgB;
    String keyA;
    String keyB;
    String customerOfB;

    @BeforeEach
    void setUp() {
        ownerA = newUser("a");
        ownerB = newUser("b");
        orgA = newOrganization(ownerA);
        orgB = newOrganization(ownerB);
        keyA = newApiKey(ownerA.in(orgA), "customers:read", "customers:write", "consent:write");
        keyB = newApiKey(ownerB.in(orgB), "customers:read", "customers:write", "consent:write");
        customerOfB = call("POST", "/v1/customers", As.key(keyB), Map.of("external_id", "shared-ext-id"))
                .data().get("id").asString();
    }

    @Test
    void apiKeyOfTenantACannotReachTenantBCustomer() {
        assertThat(call("GET", "/v1/customers/" + customerOfB, As.key(keyA)).status()).isEqualTo(404);
        assertThat(call("PATCH", "/v1/customers/" + customerOfB, As.key(keyA), Map.of("locale", "ru")).status())
                .isEqualTo(404);
        assertThat(call("POST", "/v1/customers/" + customerOfB + "/consents", As.key(keyA),
                Map.of("channel", "sms", "purpose", "marketing", "status", "granted", "source", "x")).status())
                .isEqualTo(404);
        assertThat(call("GET", "/v1/customers/" + customerOfB + "/consents", As.key(keyA)).status()).isEqualTo(404);
    }

    @Test
    void sameExternalIdInTenantACreatesASeparateCustomer() {
        Res res = call("POST", "/v1/customers", As.key(keyA), Map.of("external_id", "shared-ext-id"));
        assertThat(res.status()).isEqualTo(201);
        assertThat(res.data().get("id").asString()).isNotEqualTo(customerOfB);
    }

    @Test
    void listsOnlyContainOwnTenantData() {
        assertThat(call("GET", "/v1/customers", As.key(keyA)).raw().body()).doesNotContain(customerOfB);
        assertThat(call("GET", "/v1/audit-logs", ownerA.in(orgA)).raw().body()).doesNotContain(orgB.substring(4));
    }

    @Test
    void dashboardUserOfTenantACannotReachTenantB() {
        assertThat(call("GET", "/v1/customers/" + customerOfB, ownerA.in(orgA)).status()).isEqualTo(404);
        assertThat(call("GET", "/v1/customers", ownerA.in(orgB)).status()).isEqualTo(404);
    }

    @Test
    void tenantBApiKeyCannotBeRevokedByTenantA() {
        String keyIdOfB = call("GET", "/v1/api-keys", ownerB.in(orgB)).data().get(0).get("id").asString();
        assertThat(call("DELETE", "/v1/api-keys/" + keyIdOfB, ownerA.in(orgA)).status()).isEqualTo(404);
        assertThat(call("GET", "/v1/customers", As.key(keyB)).status()).isEqualTo(200);
    }

    @Test
    void membersOfTenantBAreInvisibleToTenantA() {
        String memberOfB = call("GET", "/v1/members", ownerB.in(orgB)).data().get(0).get("id").asString();
        assertThat(call("PATCH", "/v1/members/" + memberOfB, ownerA.in(orgA), Map.of("role", "analyst")).status())
                .isEqualTo(404);
        assertThat(call("DELETE", "/v1/members/" + memberOfB, ownerA.in(orgA)).status()).isEqualTo(404);
    }
}
