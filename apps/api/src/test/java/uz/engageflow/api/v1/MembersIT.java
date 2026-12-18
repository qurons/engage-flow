package uz.engageflow.api.v1;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import uz.engageflow.api.support.ApiTestBase;

class MembersIT extends ApiTestBase {

    @Test
    void ownerCreatesOrganizationAndSeesItWithOwnerRole() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);

        Res mine = call("GET", "/v1/organizations", owner.noOrg());
        assertThat(mine.status()).isEqualTo(200);
        assertThat(mine.data().toString()).contains(org).contains("\"role\":\"owner\"");

        Res current = call("GET", "/v1/organization", owner.in(org));
        assertThat(current.data().get("id").asString()).isEqualTo(org);
        assertThat(current.data().get("country_code").asString()).isEqualTo("UZ");
    }

    @Test
    void duplicateSlugIsRejected() {
        TestUser owner = newUser("o");
        Map<String, String> body = Map.of("name", "Same", "slug", "same-slug-" + owner.subject().substring(6));
        assertThat(call("POST", "/v1/organizations", owner.noOrg(), body).status()).isEqualTo(201);
        Res dup = call("POST", "/v1/organizations", owner.noOrg(), body);
        assertThat(dup.status()).isEqualTo(400);
        assertThat(dup.body().toString()).contains("already_taken");
    }

    @Test
    void invitedUserJoinsOnFirstRequestWithTheirRole() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);
        TestUser invitee = newUser("m");

        Res invited = call("POST", "/v1/members", owner.in(org), Map.of("email", invitee.email(), "role", "marketer"));
        assertThat(invited.status()).isEqualTo(201);
        assertThat(invited.data().get("status").asString()).isEqualTo("invited");

        Res asInvitee = call("GET", "/v1/organization", invitee.in(org));
        assertThat(asInvitee.status()).isEqualTo(200);
        assertThat(asInvitee.data().get("role").asString()).isEqualTo("marketer");

        Res members = call("GET", "/v1/members", owner.in(org));
        assertThat(members.data().toString()).contains(invitee.email()).doesNotContain("\"status\":\"invited\"");
    }

    @Test
    void roleMatrixIsEnforcedByTheApi() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);
        TestUser marketer = newUser("mk");
        call("POST", "/v1/members", owner.in(org), Map.of("email", marketer.email(), "role", "marketer"));

        Res createKey = call("POST", "/v1/api-keys", marketer.in(org),
                Map.of("name", "k", "scopes", List.of("customers:read")));
        assertThat(createKey.status()).isEqualTo(403);
        assertThat(createKey.errorCode()).isEqualTo("PERMISSION_DENIED");

        Res invite = call("POST", "/v1/members", marketer.in(org), Map.of("email", "x@example.test", "role", "admin"));
        assertThat(invite.status()).isEqualTo(403);

        assertThat(call("GET", "/v1/audit-logs", marketer.in(org)).status()).isEqualTo(403);
    }

    @Test
    void onlyOwnersManageOwnersAndTheLastOwnerStays() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);
        TestUser admin = newUser("a");
        call("POST", "/v1/members", owner.in(org), Map.of("email", admin.email(), "role", "admin"));

        Res adminMakesOwner = call("POST", "/v1/members", admin.in(org), Map.of("email", "new@example.test", "role", "owner"));
        assertThat(adminMakesOwner.status()).isEqualTo(403);

        String ownerMembership = memberId(owner, org, owner.email());
        Res adminDemotesOwner = call("PATCH", "/v1/members/" + ownerMembership, admin.in(org), Map.of("role", "admin"));
        assertThat(adminDemotesOwner.status()).isEqualTo(403);

        Res selfDemote = call("PATCH", "/v1/members/" + ownerMembership, owner.in(org), Map.of("role", "admin"));
        assertThat(selfDemote.status()).isEqualTo(400);
        assertThat(selfDemote.body().toString()).contains("last_owner");

        Res removeLastOwner = call("DELETE", "/v1/members/" + ownerMembership, owner.in(org));
        assertThat(removeLastOwner.status()).isEqualTo(400);
    }

    @Test
    void removedMemberLosesAccess() {
        TestUser owner = newUser("o");
        String org = newOrganization(owner);
        TestUser analyst = newUser("an");
        call("POST", "/v1/members", owner.in(org), Map.of("email", analyst.email(), "role", "analyst"));
        assertThat(call("GET", "/v1/customers", analyst.in(org)).status()).isEqualTo(200);

        assertThat(call("DELETE", "/v1/members/" + memberId(owner, org, analyst.email()), owner.in(org)).status())
                .isEqualTo(204);
        assertThat(call("GET", "/v1/customers", analyst.in(org)).status()).isEqualTo(404);
    }

    private String memberId(TestUser admin, String org, String email) {
        for (var m : call("GET", "/v1/members", admin.in(org)).data()) {
            if (m.get("email").asString().equals(email)) {
                return m.get("id").asString();
            }
        }
        throw new AssertionError("member not found: " + email);
    }
}
