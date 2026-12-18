package uz.engageflow.platform.messaging.provider;

import java.util.Optional;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Resolves a provider account's secret_ref. Default: the Spring property / environment variable
 * {@code engageflow.secrets.<ref>} (e.g. ENGAGEFLOW_SECRETS_TELEGRAM_MAIN), so secrets come from
 * the deployment's secret manager, never from the database or source (NFR-006).
 */
@Component
public class SecretResolver {

    private final Environment environment;

    public SecretResolver(Environment environment) {
        this.environment = environment;
    }

    public Optional<String> resolve(String secretRef) {
        if (secretRef == null || !secretRef.matches("[a-z0-9_-]{1,64}")) {
            return Optional.empty();
        }
        String value = environment.getProperty("engageflow.secrets." + secretRef);
        return value == null || value.isBlank() ? Optional.empty() : Optional.of(value);
    }
}
