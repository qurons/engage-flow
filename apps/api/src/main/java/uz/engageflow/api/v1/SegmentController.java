package uz.engageflow.api.v1;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.v1.EngagementDtos.SegmentDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.audience.SegmentService;
import uz.engageflow.platform.support.Validation;

@RestController
class SegmentController {

    private final SegmentService segments;

    SegmentController(SegmentService segments) {
        this.segments = segments;
    }

    record SegmentBody(String name, Map<String, Object> definition) {
    }

    @PostMapping("/v1/segments")
    @ResponseStatus(HttpStatus.CREATED)
    ApiEnvelope.Success<SegmentDto> create(TenantPrincipal principal, @RequestBody SegmentBody body) {
        return ApiEnvelope.of(SegmentDto.of(segments.create(principal, body.name(), body.definition())));
    }

    @GetMapping("/v1/segments")
    ApiEnvelope.Success<List<SegmentDto>> list(TenantPrincipal principal,
                                               @RequestParam(required = false) String cursor,
                                               @RequestParam(required = false) Integer limit) {
        return ApiEnvelope.page(segments.list(principal, cursor, Validation.limit(limit)), SegmentDto::of);
    }

    /** {@code ?count=true} adds the number of customers the segment matches now. */
    @GetMapping("/v1/segments/{id}")
    ApiEnvelope.Success<SegmentDto> get(TenantPrincipal principal, @PathVariable String id,
                                        @RequestParam(defaultValue = "false") boolean count) {
        var uuid = PublicIds.parse("seg", id);
        var segment = segments.get(principal, uuid);
        return ApiEnvelope.of(SegmentDto.of(segment, count ? segments.count(principal, uuid) : null));
    }

    @PatchMapping("/v1/segments/{id}")
    ApiEnvelope.Success<SegmentDto> update(TenantPrincipal principal, @PathVariable String id,
                                           @RequestBody SegmentBody body) {
        return ApiEnvelope.of(SegmentDto.of(segments.update(principal, PublicIds.parse("seg", id), body.name(),
                body.definition())));
    }

    @PostMapping("/v1/segments/{id}/archive")
    ApiEnvelope.Success<SegmentDto> archive(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(SegmentDto.of(segments.archive(principal, PublicIds.parse("seg", id))));
    }
}
