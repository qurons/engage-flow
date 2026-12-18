package uz.engageflow.platform.access;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RoleTest {

    @Test
    void onlyOwnersAndAdminsManageMembersAndAudit() {
        for (Role role : Role.values()) {
            boolean admin = role == Role.OWNER || role == Role.ADMIN;
            assertThat(role.permissions().contains(Permission.MEMBERS_MANAGE)).isEqualTo(admin);
            assertThat(role.permissions().contains(Permission.AUDIT_READ)).isEqualTo(admin);
        }
    }

    @Test
    void marketersCannotManageApiKeys() {
        assertThat(Role.MARKETER.permissions()).doesNotContain(Permission.API_KEYS_MANAGE);
        assertThat(Role.DEVELOPER.permissions()).contains(Permission.API_KEYS_MANAGE);
    }

    @Test
    void readOnlyCannotWrite() {
        assertThat(Role.READ_ONLY.permissions()).contains(Permission.CUSTOMERS_READ)
                .allSatisfy(p -> assertThat(p.name()).endsWith("_READ"));
    }

    @Test
    void onlyAuthorizedRolesCanLaunchCampaigns() {
        assertThat(Role.MARKETER.permissions()).contains(Permission.CAMPAIGNS_LAUNCH);
        assertThat(Role.DEVELOPER.permissions()).doesNotContain(Permission.CAMPAIGNS_LAUNCH);
        assertThat(Role.ANALYST.permissions()).doesNotContain(Permission.CAMPAIGNS_LAUNCH, Permission.CAMPAIGNS_WRITE);
        // Launch is a human decision: API keys can never hold it.
        assertThat(Permission.CAMPAIGNS_LAUNCH.scope()).isEmpty();
    }

    @Test
    void dashboardOnlyPermissionsHaveNoScope() {
        assertThat(Permission.MEMBERS_MANAGE.scope()).isEmpty();
        assertThat(Permission.fromScope("customers:write")).hasValue(Permission.CUSTOMERS_WRITE);
        assertThat(Permission.fromScope("members:manage")).isEmpty();
    }
}
