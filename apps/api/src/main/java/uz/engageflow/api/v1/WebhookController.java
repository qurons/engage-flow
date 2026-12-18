package uz.engageflow.api.v1;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.v1.EngagementDtos.WebhookDeliveryDto;
import uz.engageflow.api.v1.EngagementDtos.WebhookEndpointDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.support.Validation;
import uz.engageflow.platform.webhook.WebhookEndpoint;
import uz.engageflow.platform.webhook.WebhookService;

@RestController
class WebhookController {

    private final WebhookService webhooks;

    WebhookController(WebhookService webhooks) {
        this.webhooks = webhooks;
    }

    record EndpointBody(String url, String description, List<String> events, String status) {
    }

    /** The signing secret is in the response exactly once. */
    @PostMapping("/v1/webhook-endpoints")
    @ResponseStatus(HttpStatus.CREATED)
    ApiEnvelope.Success<WebhookEndpointDto> create(TenantPrincipal principal, @RequestBody EndpointBody body) {
        WebhookEndpoint.WithSecret created = webhooks.create(principal, body.url(), body.description(), body.events());
        return ApiEnvelope.of(WebhookEndpointDto.of(created.endpoint(), created.secret()));
    }

    @GetMapping("/v1/webhook-endpoints")
    ApiEnvelope.Success<List<WebhookEndpointDto>> list(TenantPrincipal principal,
                                                       @RequestParam(required = false) String cursor,
                                                       @RequestParam(required = false) Integer limit) {
        return ApiEnvelope.page(webhooks.list(principal, cursor, Validation.limit(limit)), WebhookEndpointDto::of);
    }

    @GetMapping("/v1/webhook-endpoints/{id}")
    ApiEnvelope.Success<WebhookEndpointDto> get(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(WebhookEndpointDto.of(webhooks.get(principal, PublicIds.parse("whe", id))));
    }

    @PatchMapping("/v1/webhook-endpoints/{id}")
    ApiEnvelope.Success<WebhookEndpointDto> update(TenantPrincipal principal, @PathVariable String id,
                                                   @RequestBody EndpointBody body) {
        return ApiEnvelope.of(WebhookEndpointDto.of(webhooks.update(principal, PublicIds.parse("whe", id), body.url(),
                body.description(), body.events(), body.status())));
    }

    @PostMapping("/v1/webhook-endpoints/{id}/rotate-secret")
    ApiEnvelope.Success<WebhookEndpointDto> rotate(TenantPrincipal principal, @PathVariable String id) {
        WebhookEndpoint.WithSecret rotated = webhooks.rotateSecret(principal, PublicIds.parse("whe", id));
        return ApiEnvelope.of(WebhookEndpointDto.of(rotated.endpoint(), rotated.secret()));
    }

    @GetMapping("/v1/webhook-endpoints/{id}/deliveries")
    ApiEnvelope.Success<List<WebhookDeliveryDto>> deliveries(TenantPrincipal principal, @PathVariable String id,
                                                             @RequestParam(required = false) String cursor,
                                                             @RequestParam(required = false) Integer limit) {
        return ApiEnvelope.page(webhooks.deliveries(principal, PublicIds.parse("whe", id), cursor,
                Validation.limit(limit)), WebhookDeliveryDto::of);
    }

    @GetMapping("/v1/webhook-endpoints/{id}/deliveries/{deliveryId}/attempts")
    ApiEnvelope.Success<List<WebhookEndpoint.Attempt>> attempts(TenantPrincipal principal, @PathVariable String id,
                                                                @PathVariable String deliveryId) {
        return ApiEnvelope.of(webhooks.attempts(principal, PublicIds.parse("whe", id),
                PublicIds.parse("whd", deliveryId)));
    }

    @PostMapping("/v1/webhook-endpoints/{id}/deliveries/{deliveryId}/replay")
    ApiEnvelope.Success<WebhookDeliveryDto> replay(TenantPrincipal principal, @PathVariable String id,
                                                   @PathVariable String deliveryId) {
        return ApiEnvelope.of(WebhookDeliveryDto.of(webhooks.replay(principal, PublicIds.parse("whe", id),
                PublicIds.parse("whd", deliveryId))));
    }
}
