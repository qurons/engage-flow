package uz.engageflow.api.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;

/** Test-only endpoints that exercise the error contract. */
@RestController
class ProbeController {

    record ProbeRequest(@NotBlank String event_name, @Size(max = 5) String note) {
    }

    @PostMapping("/test/probe")
    ApiEnvelope.Success<Map<String, String>> probe(@Valid @RequestBody ProbeRequest request) {
        return ApiEnvelope.of(Map.of("event_name", request.event_name()));
    }

    @GetMapping("/test/conflict")
    void conflict() {
        throw new ApplicationException(ErrorCode.IDEMPOTENCY_CONFLICT, "Idempotency key reused with a different body");
    }

    @GetMapping("/test/boom")
    void boom() {
        throw new IllegalStateException("secret internal detail: db password=hunter2");
    }
}
