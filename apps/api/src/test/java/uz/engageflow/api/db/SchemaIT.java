package uz.engageflow.api.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import uz.engageflow.kernel.PublicIds;

/** Verifies database-level guarantees that application code relies on. */
@SpringBootTest
@ActiveProfiles("test")
class SchemaIT {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PublicIds ids;

    UUID tenantA;
    UUID tenantB;

    @BeforeEach
    void createTenants() {
        tenantA = org("a");
        tenantB = org("b");
    }

    private UUID org(String label) {
        UUID id = ids.newUuid();
        jdbc.update("INSERT INTO organizations (id, name, slug) VALUES (?, ?, ?)",
                id, "Org " + label, "org-" + label + "-" + id.toString().substring(24));
        return id;
    }

    private UUID customer(UUID tenant, String externalId) {
        UUID id = ids.newUuid();
        jdbc.update("INSERT INTO customers (id, tenant_id, external_id, phone_e164) VALUES (?, ?, ?, ?)",
                id, tenant, externalId, "+998901234567");
        return id;
    }

    @Test
    void coreTablesExist() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
        assertThat(tables).contains("organizations", "users", "memberships", "api_keys", "customers",
                "customer_identifiers", "customer_tags", "consent_records", "suppressions", "events",
                "idempotency_records", "outbox_events", "audit_logs");
    }

    @Test
    void externalIdIsUniquePerTenantOnly() {
        customer(tenantA, "c-1");
        customer(tenantB, "c-1");
        assertThatThrownBy(() -> customer(tenantA, "c-1")).isInstanceOf(DataAccessException.class);
    }

    @Test
    void childRowsCannotReferenceAnotherTenantsCustomer() {
        UUID customerOfA = customer(tenantA, "c-2");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO consent_records (id, tenant_id, customer_id, channel, purpose, status, source, recorded_at) "
                        + "VALUES (?, ?, ?, 'sms', 'marketing', 'granted', 'api', now())",
                ids.newUuid(), tenantB, customerOfA))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void eventKeyIsDeduplicatedPerTenant() {
        String insert = "INSERT INTO events (id, tenant_id, event_key, event_name, occurred_at) VALUES (?, ?, ?, 'order.created', now())";
        jdbc.update(insert, ids.newUuid(), tenantA, "evt-1");
        jdbc.update(insert, ids.newUuid(), tenantB, "evt-1");
        assertThatThrownBy(() -> jdbc.update(insert, ids.newUuid(), tenantA, "evt-1"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void consentHistoryIsAppendOnly() {
        UUID c = customer(tenantA, "c-3");
        UUID consentId = ids.newUuid();
        jdbc.update("INSERT INTO consent_records (id, tenant_id, customer_id, channel, purpose, status, source, recorded_at) "
                + "VALUES (?, ?, ?, 'sms', 'marketing', 'granted', 'api', now())", consentId, tenantA, c);

        assertThatThrownBy(() -> jdbc.update("UPDATE consent_records SET status = 'revoked' WHERE id = ?", consentId))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM consent_records WHERE id = ?", consentId))
                .hasMessageContaining("append-only");
    }

    @Test
    void auditLogIsAppendOnly() {
        UUID auditId = ids.newUuid();
        jdbc.update("INSERT INTO audit_logs (id, tenant_id, actor_type, action) VALUES (?, ?, 'system', 'test.action')",
                auditId, tenantA);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_logs WHERE id = ?", auditId))
                .hasMessageContaining("append-only");
    }

    @Test
    void phoneNumbersMustBeE164() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO customers (id, tenant_id, phone_e164) VALUES (?, ?, '90 123 45 67')",
                ids.newUuid(), tenantA))
                .isInstanceOf(DataAccessException.class);
    }
}
