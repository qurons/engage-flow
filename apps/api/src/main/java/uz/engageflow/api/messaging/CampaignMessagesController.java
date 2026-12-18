package uz.engageflow.api.messaging;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.campaign.CampaignService;
import uz.engageflow.platform.messaging.MessageService;
import uz.engageflow.platform.support.Validation;

/** Campaign delivery views used by the dashboard: the campaign's messages and its delivery counts. */
@RestController
public class CampaignMessagesController {

    private final MessageService messages;
    private final CampaignService campaigns;

    public CampaignMessagesController(MessageService messages, CampaignService campaigns) {
        this.messages = messages;
        this.campaigns = campaigns;
    }

    @GetMapping("/v1/campaigns/{id}/messages")
    public ApiEnvelope.Success<List<Map<String, Object>>> list(TenantPrincipal principal, @PathVariable String id,
                                                                @RequestParam(required = false) String cursor,
                                                                @RequestParam(required = false) Integer limit) {
        UUID campaignId = requireCampaign(principal, id);
        return ApiEnvelope.page(messages.list(principal, campaignId, null, null, cursor, Validation.limit(limit)),
                MessagesController::summary);
    }

    /** {total, queued, accepted, delivered, failed, unknown}; accepted is never counted as delivered. */
    @GetMapping("/v1/campaigns/{id}/stats")
    public ApiEnvelope.Success<MessageService.MessageStats> stats(TenantPrincipal principal, @PathVariable String id) {
        principal.require(Permission.CAMPAIGNS_READ);
        return ApiEnvelope.of(messages.campaignStats(principal.tenant(), requireCampaign(principal, id)));
    }

    private UUID requireCampaign(TenantPrincipal principal, String publicId) {
        UUID campaignId = PublicIds.parse("cmp", publicId);
        campaigns.find(principal.tenantId(), campaignId).orElseThrow(() -> ApplicationException.notFound("Campaign"));
        return campaignId;
    }
}
