package uz.engageflow.api.v1;

import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.v1.Dtos.ConsentDto;
import uz.engageflow.api.v1.Dtos.CustomerDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.consent.Channel;
import uz.engageflow.platform.consent.ConsentRecord;
import uz.engageflow.platform.consent.ConsentService;
import uz.engageflow.platform.consent.MessagePurpose;
import uz.engageflow.platform.customer.CustomerInput;
import uz.engageflow.platform.customer.CustomerService;
import uz.engageflow.platform.support.Validation;

@RestController
class CustomerController {

    private final CustomerService customers;
    private final ConsentService consents;

    CustomerController(CustomerService customers, ConsentService consents) {
        this.customers = customers;
        this.consents = consents;
    }

    record CustomerBody(String externalId, String phone, String locale, Map<String, Object> attributes,
                        List<String> tags) {
        CustomerInput toInput() {
            return new CustomerInput(externalId, phone, locale, attributes, tags);
        }
    }

    record ConsentBody(@jakarta.validation.constraints.NotBlank String channel,
                       @jakarta.validation.constraints.NotBlank String purpose,
                       @jakarta.validation.constraints.NotBlank String status,
                       @jakarta.validation.constraints.NotBlank String source,
                       String evidenceRef, Instant recordedAt) {
    }

    /** Creates a customer, or updates the one with the same external_id: 201 vs 200. */
    @PostMapping("/v1/customers")
    ResponseEntity<ApiEnvelope.Success<CustomerDto>> upsert(TenantPrincipal principal, @RequestBody CustomerBody body) {
        CustomerService.Upserted result = customers.upsert(principal, body.toInput());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiEnvelope.of(CustomerDto.of(result.customer())));
    }

    @GetMapping("/v1/customers")
    ApiEnvelope.Success<List<CustomerDto>> list(TenantPrincipal principal,
                                                @RequestParam(required = false) String cursor,
                                                @RequestParam(required = false) Integer limit) {
        return ApiEnvelope.page(customers.list(principal, cursor, Validation.limit(limit)), CustomerDto::of);
    }

    @GetMapping("/v1/customers/{id}")
    ApiEnvelope.Success<CustomerDto> get(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(CustomerDto.of(customers.get(principal, PublicIds.parse("cus", id))));
    }

    @PatchMapping("/v1/customers/{id}")
    ApiEnvelope.Success<CustomerDto> update(TenantPrincipal principal, @PathVariable String id,
                                            @RequestBody CustomerBody body) {
        return ApiEnvelope.of(CustomerDto.of(customers.update(principal, PublicIds.parse("cus", id), body.toInput())));
    }

    @PostMapping("/v1/customers/{id}/consents")
    @ResponseStatus(HttpStatus.CREATED)
    ApiEnvelope.Success<ConsentDto> recordConsent(TenantPrincipal principal, @PathVariable String id,
                                                  @Valid @RequestBody ConsentBody body) {
        ConsentRecord.Status status = switch (body.status()) {
            case "granted" -> ConsentRecord.Status.GRANTED;
            case "revoked" -> ConsentRecord.Status.REVOKED;
            default -> throw Validation.invalid("status", "invalid_value");
        };
        return ApiEnvelope.of(ConsentDto.of(consents.record(principal, PublicIds.parse("cus", id),
                Channel.parse(body.channel(), "channel"), MessagePurpose.parse(body.purpose(), "purpose"), status,
                body.source(), body.evidenceRef(), body.recordedAt())));
    }

    @GetMapping("/v1/customers/{id}/consents")
    ApiEnvelope.Success<List<ConsentDto>> consentHistory(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(consents.history(principal, PublicIds.parse("cus", id)).stream().map(ConsentDto::of).toList());
    }
}
