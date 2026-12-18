package uz.engageflow.api.v1;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.v1.EngagementDtos.CampaignDto;
import uz.engageflow.api.v1.EngagementDtos.PreviewDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.campaign.CampaignService;
import uz.engageflow.platform.support.Validation;

@RestController
class CampaignController {

    private final CampaignService campaigns;

    CampaignController(CampaignService campaigns) {
        this.campaigns = campaigns;
    }

    record CampaignBody(String name, String channel, String purpose, String templateId, String segmentId,
                        Instant scheduledAt) {
        CampaignService.Draft toDraft() {
            return new CampaignService.Draft(name, channel, purpose, ref("tpl", templateId, "template_id"),
                    ref("seg", segmentId, "segment_id"), scheduledAt);
        }
    }

    /** A referenced id in a body that does not parse is a validation error on that field, not a 404. */
    static UUID ref(String prefix, String publicId, String field) {
        if (publicId == null) {
            return null;
        }
        try {
            return PublicIds.parse(prefix, publicId);
        } catch (RuntimeException e) {
            throw Validation.invalid(field, "not_found");
        }
    }

    @PostMapping("/v1/campaigns")
    @ResponseStatus(HttpStatus.CREATED)
    ApiEnvelope.Success<CampaignDto> create(TenantPrincipal principal, @RequestBody CampaignBody body) {
        return ApiEnvelope.of(CampaignDto.of(campaigns.create(principal, body.toDraft())));
    }

    @GetMapping("/v1/campaigns")
    ApiEnvelope.Success<List<CampaignDto>> list(TenantPrincipal principal,
                                                @RequestParam(required = false) String status,
                                                @RequestParam(required = false) String cursor,
                                                @RequestParam(required = false) Integer limit) {
        return ApiEnvelope.page(campaigns.list(principal, status, cursor, Validation.limit(limit)), CampaignDto::of);
    }

    @GetMapping("/v1/campaigns/{id}")
    ApiEnvelope.Success<CampaignDto> get(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(CampaignDto.of(campaigns.get(principal, PublicIds.parse("cmp", id))));
    }

    @PatchMapping("/v1/campaigns/{id}")
    ApiEnvelope.Success<CampaignDto> update(TenantPrincipal principal, @PathVariable String id,
                                            @RequestBody CampaignBody body) {
        return ApiEnvelope.of(CampaignDto.of(campaigns.update(principal, PublicIds.parse("cmp", id), body.toDraft())));
    }

    @PostMapping("/v1/campaigns/{id}/preview")
    ApiEnvelope.Success<PreviewDto> preview(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(PreviewDto.of(campaigns.preview(principal, PublicIds.parse("cmp", id))));
    }

    /** 202: the audience snapshot is taken and dispatch is queued; delivery happens asynchronously. */
    @PostMapping("/v1/campaigns/{id}/launch")
    ResponseEntity<ApiEnvelope.Success<CampaignDto>> launch(TenantPrincipal principal, @PathVariable String id,
                                                            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiEnvelope.of(CampaignDto.of(
                campaigns.launch(principal, PublicIds.parse("cmp", id), idempotencyKey))));
    }

    @PostMapping("/v1/campaigns/{id}/cancel")
    ApiEnvelope.Success<CampaignDto> cancel(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(CampaignDto.of(campaigns.cancel(principal, PublicIds.parse("cmp", id))));
    }
}
