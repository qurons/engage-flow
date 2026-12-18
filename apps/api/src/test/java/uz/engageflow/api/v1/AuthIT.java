package uz.engageflow.api.v1;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import uz.engageflow.api.support.ApiTestBase;
import uz.engageflow.api.support.TestJwt;

class AuthIT extends ApiTestBase {

    @Test
    void requestsWithoutCredentialsAreRejectedWithEnvelope() {
        Res res = call("GET", "/v1/customers", As.anonymous());
        assertThat(res.status()).isEqualTo(401);
        assertThat(res.errorCode()).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(res.body().path("meta").path("request_id").asString()).startsWith("req_");
    }

    @Test
    void unknownApiKeyIsRejected() {
        Res res = call("GET", "/v1/customers", As.key("ef_live_not-a-real-key"));
        assertThat(res.status()).isEqualTo(401);
        assertThat(res.errorCode()).isEqualTo("AUTHENTICATION_REQUIRED");
    }

    @Test
    void jwtSignedByUntrustedKeyIsRejected() {
        Res res = call("GET", "/v1/organizations", new As(TestJwt.forgedToken("sub-x", "x@example.test"), null));
        assertThat(res.status()).isEqualTo(401);
        assertThat(res.errorCode()).isEqualTo("AUTHENTICATION_REQUIRED");
    }

    @Test
    void healthIsPublic() {
        assertThat(call("GET", "/actuator/health", As.anonymous()).status()).isEqualTo(200);
    }

    @Test
    void tenantEndpointsNeedOrganizationHeaderForUsers() {
        TestUser user = newUser("hdr");
        Res res = call("GET", "/v1/customers", user.noOrg());
        assertThat(res.status()).isEqualTo(400);
        assertThat(res.body().toString()).contains("X-Organization-Id");
    }

    @Test
    void userCannotActInAnOrganizationTheyDoNotBelongTo() {
        TestUser alice = newUser("alice");
        TestUser mallory = newUser("mallory");
        String aliceOrg = newOrganization(alice);

        Res res = call("GET", "/v1/customers", mallory.in(aliceOrg));
        assertThat(res.status()).isEqualTo(404);
        assertThat(res.errorCode()).isEqualTo("TENANT_NOT_FOUND");

        Res garbage = call("GET", "/v1/customers", mallory.in("not-an-org-id"));
        assertThat(garbage.status()).isEqualTo(404);
    }

    @Test
    void apiKeysCannotUseUserOnlyEndpoints() {
        TestUser owner = newUser("own");
        String org = newOrganization(owner);
        String key = newApiKey(owner.in(org), "customers:read");

        assertThat(call("GET", "/v1/organizations", As.key(key)).status()).isEqualTo(403);
        assertThat(call("GET", "/v1/members", As.key(key)).status()).isEqualTo(403);
        assertThat(call("POST", "/v1/api-keys", As.key(key),
                java.util.Map.of("name", "x", "scopes", java.util.List.of("customers:read"))).status()).isEqualTo(403);
    }
}
