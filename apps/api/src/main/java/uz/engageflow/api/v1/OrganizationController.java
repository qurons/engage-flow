package uz.engageflow.api.v1;

import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.security.SignedInUser;
import uz.engageflow.api.v1.Dtos.OrganizationDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.platform.access.Role;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.tenancy.OrganizationService;

@RestController
class OrganizationController {

    private final OrganizationService organizations;

    OrganizationController(OrganizationService organizations) {
        this.organizations = organizations;
    }

    record CreateOrganization(@NotBlank String name, @NotBlank String slug) {
    }

    /** Organizations the signed-in user belongs to (dashboard org switcher). */
    @GetMapping("/v1/organizations")
    ApiEnvelope.Success<List<OrganizationDto>> mine(SignedInUser user) {
        return ApiEnvelope.of(organizations.listForUser(user.userId()).stream()
                .map(o -> OrganizationDto.of(o.organization(), o.role().dbValue())).toList());
    }

    @PostMapping("/v1/organizations")
    @ResponseStatus(HttpStatus.CREATED)
    ApiEnvelope.Success<OrganizationDto> create(SignedInUser user,
                                                @jakarta.validation.Valid @RequestBody CreateOrganization body) {
        return ApiEnvelope.of(OrganizationDto.of(organizations.create(user.userId(), body.name(), body.slug()),
                Role.OWNER.dbValue()));
    }

    @GetMapping("/v1/organization")
    ApiEnvelope.Success<OrganizationDto> current(TenantPrincipal principal) {
        return ApiEnvelope.of(OrganizationDto.of(organizations.current(principal),
                principal.role() == null ? null : principal.role().dbValue()));
    }
}
