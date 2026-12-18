package uz.engageflow.platform.messaging.provider;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.platform.messaging.Channel;

/**
 * Looks up adapters by name and picks the provider account for a tenant and channel:
 * the tenant's active account, else the platform default account (tenant_id NULL), else the
 * provider named by {@code engageflow.messaging.default-provider.<channel>}.
 */
@Component
public class ProviderRegistry {

    private final Map<String, ChannelProvider> providers;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Environment environment;

    public ProviderRegistry(List<ChannelProvider> providers, JdbcClient jdbc, JsonMapper json, Environment environment) {
        this.providers = providers.stream().collect(Collectors.toMap(ChannelProvider::name, Function.identity()));
        this.jdbc = jdbc;
        this.json = json;
        this.environment = environment;
    }

    public Optional<ChannelProvider> provider(String name) {
        return Optional.ofNullable(providers.get(name));
    }

    public Optional<ProviderAccount> accountFor(UUID tenantId, Channel channel) {
        Optional<ProviderAccount> stored = jdbc.sql("""
                SELECT id, tenant_id, channel, provider, secret_ref, config::text AS config
                FROM provider_accounts
                WHERE status = 'active' AND channel = :channel AND (tenant_id = :tenant OR tenant_id IS NULL)
                ORDER BY tenant_id NULLS LAST
                LIMIT 1
                """)
                .param("channel", channel.dbValue()).param("tenant", tenantId)
                .query((rs, n) -> new ProviderAccount(rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class), Channel.fromDb(rs.getString("channel")),
                        rs.getString("provider"), rs.getString("secret_ref"),
                        json.readValue(rs.getString("config"), new TypeReference<Map<String, Object>>() {
                        })))
                .optional();
        if (stored.isPresent()) {
            return stored;
        }
        String fallback = environment.getProperty("engageflow.messaging.default-provider." + channel.dbValue());
        if (fallback == null || fallback.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new ProviderAccount(null, null, channel, fallback, null, Map.of()));
    }
}
