package uz.engageflow.api.v1;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.v1.Dtos.ApiKeyDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.ActorType;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.apikey.ApiKey;
import uz.engageflow.platform.apikey.ApiKeyService;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;

@RestController
class ApiKeyController {

    private final ApiKeyService apiKeys;

    ApiKeyController(ApiKeyService apiKeys) {
        this.apiKeys = apiKeys;
    }

    record CreateApiKey(@NotBlank String name, @NotEmpty List<String> scopes, Instant expiresAt) {
    }

    @GetMapping("/v1/api-keys")
    ApiEnvelope.Success<List<ApiKeyDto>> list(TenantPrincipal principal) {
        return ApiEnvelope.of(apiKeys.list(principal).stream().map(ApiKeyDto::of).toList());
    }

    /** The response contains {@code secret} exactly once; it cannot be retrieved later. */
    @PostMapping("/v1/api-keys")
    @ResponseStatus(HttpStatus.CREATED)
    ApiEnvelope.Success<ApiKeyDto> create(TenantPrincipal principal, @Valid @RequestBody CreateApiKey body) {
        requireUser(principal);
        ApiKey.Created created = apiKeys.create(principal, body.name(), body.scopes(), body.expiresAt());
        return ApiEnvelope.of(ApiKeyDto.of(created.key(), created.secret()));
    }

    @DeleteMapping("/v1/api-keys/{id}")
    ApiEnvelope.Success<ApiKeyDto> revoke(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(ApiKeyDto.of(apiKeys.revoke(principal, PublicIds.parse("key", id))));
    }

    private static void requireUser(TenantPrincipal principal) {
        // Defense in depth: API keys never hold API_KEYS_MANAGE, but be explicit that keys cannot mint keys.
        if (principal.actorType() != ActorType.USER) {
            throw new ApplicationException(ErrorCode.PERMISSION_DENIED, "API keys cannot create API keys");
        }
    }
}
