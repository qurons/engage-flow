package uz.engageflow.api.v1;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.v1.Dtos.MemberDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.Role;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.tenancy.MemberService;

@RestController
class MemberController {

    private final MemberService members;

    MemberController(MemberService members) {
        this.members = members;
    }

    record Invite(@NotBlank String email, @NotBlank String role) {
    }

    record ChangeRole(@NotBlank String role) {
    }

    @GetMapping("/v1/members")
    ApiEnvelope.Success<List<MemberDto>> list(TenantPrincipal principal) {
        return ApiEnvelope.of(members.list(principal).stream().map(MemberDto::of).toList());
    }

    @PostMapping("/v1/members")
    @ResponseStatus(HttpStatus.CREATED)
    ApiEnvelope.Success<MemberDto> invite(TenantPrincipal principal, @Valid @RequestBody Invite body) {
        return ApiEnvelope.of(MemberDto.of(members.invite(principal, body.email(), Role.parse(body.role(), "role"))));
    }

    @PatchMapping("/v1/members/{id}")
    ApiEnvelope.Success<MemberDto> changeRole(TenantPrincipal principal, @PathVariable String id,
                                              @Valid @RequestBody ChangeRole body) {
        return ApiEnvelope.of(MemberDto.of(
                members.changeRole(principal, PublicIds.parse("mem", id), Role.parse(body.role(), "role"))));
    }

    @DeleteMapping("/v1/members/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(TenantPrincipal principal, @PathVariable String id) {
        members.remove(principal, PublicIds.parse("mem", id));
    }
}
