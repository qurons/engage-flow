package uz.engageflow.api.v1;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.v1.Dtos.AuditDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.audit.AuditService;
import uz.engageflow.platform.support.Validation;

/** FR-072: audit trail for authorized organization admins (paginate to export). */
@RestController
class AuditController {

    private final AuditService audit;

    AuditController(AuditService audit) {
        this.audit = audit;
    }

    @GetMapping("/v1/audit-logs")
    ApiEnvelope.Success<List<AuditDto>> list(TenantPrincipal principal,
                                             @RequestParam(required = false) String cursor,
                                             @RequestParam(required = false) Integer limit) {
        return ApiEnvelope.page(audit.list(principal, cursor, Validation.limit(limit)), AuditDto::of);
    }
}
