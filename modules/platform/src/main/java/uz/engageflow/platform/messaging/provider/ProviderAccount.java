package uz.engageflow.platform.messaging.provider;

import java.util.Map;
import java.util.UUID;
import uz.engageflow.platform.messaging.Channel;

/**
 * A configured provider connection. {@code id} is null for the built-in default taken from
 * configuration. {@code secretRef} names a secret resolved by {@link SecretResolver}; the
 * secret itself is never stored in the database.
 */
public record ProviderAccount(UUID id, UUID tenantId, Channel channel, String provider, String secretRef,
                              Map<String, Object> config) {
}
