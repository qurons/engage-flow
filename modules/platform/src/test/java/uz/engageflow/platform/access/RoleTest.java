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
        assertThat(Role.READ_ONLY.permissions()).containsExactly(Permission.CUSTOMERS_READ);
    }

    @Test
    void dashboardOnlyPermissionsHaveNoScope() {
        assertThat(Permission.MEMBERS_MANAGE.scope()).isEmpty();
        assertThat(Permission.fromScope("customers:write")).hasValue(Permission.CUSTOMERS_WRITE);
        assertThat(Permission.fromScope("members:manage")).isEmpty();
    }
}
