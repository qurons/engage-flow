package uz.engageflow.platform.event;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.support.Cursor;
import uz.engageflow.platform.support.Page;
import uz.engageflow.platform.support.Times;

/** Reads ingested events (dashboard customer timeline / developer debugging). */
@Service
public class EventQueryService {

    private final JdbcClient jdbc;

    public EventQueryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Events carry customer data, so reading them needs the customers:read permission. */
    public Page<EventRecord> list(TenantPrincipal principal, UUID customerId, String eventName, String cursor, int limit) {
        principal.require(Permission.CUSTOMERS_READ);
        UUID after = Cursor.decode(cursor);
        List<EventRecord> rows = jdbc.sql("""
                SELECT id, event_key, event_name, customer_id, external_customer_id, occurred_at, received_at,
                       properties::text AS properties
                FROM events
                WHERE tenant_id = :tenant
                  AND (CAST(:customer AS uuid) IS NULL OR customer_id = :customer)
                  AND (CAST(:name AS text) IS NULL OR event_name = :name)
                  AND (CAST(:after AS uuid) IS NULL OR id < :after)
                ORDER BY id DESC
                LIMIT :limit
                """)
                .param("tenant", principal.tenant()).param("customer", customerId).param("name", eventName)
                .param("after", after).param("limit", limit + 1)
                .query((rs, n) -> new EventRecord(rs.getObject("id", UUID.class), rs.getString("event_key"),
                        rs.getString("event_name"), rs.getObject("customer_id", UUID.class),
                        rs.getString("external_customer_id"), Times.instant(rs, "occurred_at"),
                        Times.instant(rs, "received_at"), rs.getString("properties")))
                .list();
        return Page.of(rows, limit, EventRecord::id);
    }
}
