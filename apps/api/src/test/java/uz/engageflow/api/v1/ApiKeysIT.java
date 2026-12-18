package uz.engageflow.api.v1;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import uz.engageflow.api.support.ApiTestBase;

class ApiKeysIT extends ApiTestBase {

    @Autowired
    JdbcClient jdbc;

    @Test
    void secretIsShownOnceAndOnlyItsHashIsStored() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);

        Res created = call("POST", "/v1/api-keys", owner.in(org),
                Map.of("name", "Backend", "scopes", List.of("customers:write", "customers:read")));
        assertThat(created.status()).isEqualTo(201);
        String secret = created.data().get("secret").asString();
        assertThat(secret).startsWith("ef_live_");
        assertThat(created.data().get("key_prefix").asString()).isEqualTo(secret.substring(0, 14));

        Res list = call("GET", "/v1/api-keys", owner.in(org));
        assertThat(list.raw().body()).doesNotContain(secret.substring(14));
        assertThat(list.data().get(0).get("secret").isNull()).isTrue();

        long plaintextRows = jdbc.sql("SELECT count(*) FROM api_keys WHERE position(convert_to(:s, 'UTF8') IN key_hash) > 0 OR key_prefix = :full")
                .param("s", secret.substring(14)).param("full", secret).query(Long.class).single();
        assertThat(plaintextRows).isZero();
    }

    @Test
    void scopesLimitWhatAKeyCanDo() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);
        String readOnly = newApiKey(owner.in(org), "customers:read");

        assertThat(call("GET", "/v1/customers", As.key(readOnly)).status()).isEqualTo(200);
        Res write = call("POST", "/v1/customers", As.key(readOnly), Map.of("external_id", "c1"));
        assertThat(write.status()).isEqualTo(403);
        assertThat(write.errorCode()).isEqualTo("PERMISSION_DENIED");
    }

    @Test
    void revokedKeyIsRejectedImmediately() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);
        Res created = call("POST", "/v1/api-keys", owner.in(org), Map.of("name", "k", "scopes", List.of("customers:read")));
        String secret = created.data().get("secret").asString();
        String id = created.data().get("id").asString();
        assertThat(call("GET", "/v1/customers", As.key(secret)).status()).isEqualTo(200);

        Res revoked = call("DELETE", "/v1/api-keys/" + id, owner.in(org));
        assertThat(revoked.status()).isEqualTo(200);
        assertThat(revoked.data().get("revoked_at").isNull()).isFalse();

        assertThat(call("GET", "/v1/customers", As.key(secret)).status()).isEqualTo(401);
    }

    @Test
    void expiredKeyIsRejected() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);
        Res created = call("POST", "/v1/api-keys", owner.in(org), Map.of("name", "k", "scopes", List.of("customers:read"),
                "expires_at", Instant.now().plusSeconds(3600).toString()));
        String secret = created.data().get("secret").asString();
        jdbc.sql("UPDATE api_keys SET expires_at = now() - interval '1 second' WHERE key_prefix = :p")
                .param("p", secret.substring(0, 14)).update();
        assertThat(call("GET", "/v1/customers", As.key(secret)).status()).isEqualTo(401);
    }

    @Test
    void keysCannotExceedCreatorPermissionsOrUseUnknownScopes() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);
        TestUser dev = newUser("d");
        call("POST", "/v1/members", owner.in(org), Map.of("email", dev.email(), "role", "developer"));

        Res unknown = call("POST", "/v1/api-keys", dev.in(org), Map.of("name", "k", "scopes", List.of("members:manage")));
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(unknown.body().toString()).contains("unknown_scope");

        Res ok = call("POST", "/v1/api-keys", dev.in(org), Map.of("name", "k", "scopes", List.of("events:write")));
        assertThat(ok.status()).isEqualTo(201);
    }

    @Test
    void keyManagementIsAudited() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);
        Res created = call("POST", "/v1/api-keys", owner.in(org), Map.of("name", "k", "scopes", List.of("customers:read")));
        call("DELETE", "/v1/api-keys/" + created.data().get("id").asString(), owner.in(org));

        String audit = call("GET", "/v1/audit-logs", owner.in(org)).data().toString();
        assertThat(audit).contains("api_key.created").contains("api_key.revoked").contains("organization.created");
    }
}
