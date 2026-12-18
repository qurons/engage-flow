package uz.engageflow.api.v1;

import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.v1.EngagementDtos.UsageEntryDto;
import uz.engageflow.api.v1.EngagementDtos.UsageSummaryDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.billing.BillingService;
import uz.engageflow.platform.support.Validation;

@RestController
class UsageController {

    private final BillingService billing;

    UsageController(BillingService billing) {
        this.billing = billing;
    }

    /** Usage summary for the current billing period, or for {@code from}..{@code to}. */
    @GetMapping("/v1/usage")
    ApiEnvelope.Success<UsageSummaryDto> summary(TenantPrincipal principal,
                                                 @RequestParam(required = false) Instant from,
                                                 @RequestParam(required = false) Instant to) {
        return ApiEnvelope.of(UsageSummaryDto.of(billing.summary(principal, from, to)));
    }

    @GetMapping("/v1/usage/entries")
    ApiEnvelope.Success<List<UsageEntryDto>> entries(TenantPrincipal principal,
                                                     @RequestParam(required = false) String cursor,
                                                     @RequestParam(required = false) Integer limit) {
        return ApiEnvelope.page(billing.entries(principal, cursor, Validation.limit(limit)), UsageEntryDto::of);
    }
}
