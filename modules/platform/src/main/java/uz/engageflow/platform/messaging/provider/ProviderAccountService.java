package uz.engageflow.platform.messaging.provider;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.support.Times;

/** Lists the provider connections a tenant sends through (its own plus platform defaults). No secrets. */
@Service
public class ProviderAccountService {

    public record Summary(UUID id, String channel, String provider, String displayName, String status,
                          boolean platformDefault, Instant createdAt) {
    }

    private final JdbcClient jdbc;

    public ProviderAccountService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Summary> list(TenantPrincipal principal) {
        principal.require(Permission.MESSAGES_READ);
        return jdbc.sql("""
                SELECT id, channel, provider, COALESCE(config->>'display_name', provider) AS display_name, status,
                       tenant_id IS NULL AS platform_default, created_at
                FROM provider_accounts
                WHERE tenant_id = :tenant OR tenant_id IS NULL
                ORDER BY channel, tenant_id NULLS LAST, created_at
                """)
                .param("tenant", principal.tenant())
                .query((rs, n) -> new Summary(rs.getObject("id", UUID.class), rs.getString("channel"),
                        rs.getString("provider"), rs.getString("display_name"), rs.getString("status"),
                        rs.getBoolean("platform_default"), Times.instant(rs, "created_at")))
                .list();
    }
}
