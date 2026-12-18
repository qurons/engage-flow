package uz.engageflow.api.web;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ApplicationException.FieldIssue;
import uz.engageflow.kernel.ErrorCode;

/**
 * Maps typed errors to the stable error envelope. Unexpected exceptions are logged with the
 * request id and returned as INTERNAL_ERROR without internal details (SDD section 9).
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    static HttpStatus statusFor(ErrorCode code) {
        return switch (code) {
            case VALIDATION_ERROR -> HttpStatus.BAD_REQUEST;
            case AUTHENTICATION_REQUIRED -> HttpStatus.UNAUTHORIZED;
            case PERMISSION_DENIED -> HttpStatus.FORBIDDEN;
            case TENANT_NOT_FOUND, RESOURCE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case IDEMPOTENCY_CONFLICT -> HttpStatus.CONFLICT;
            case RATE_LIMITED, QUOTA_EXCEEDED -> HttpStatus.TOO_MANY_REQUESTS;
            case CONSENT_REQUIRED -> HttpStatus.UNPROCESSABLE_CONTENT;
            case PROVIDER_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    @ExceptionHandler(ApplicationException.class)
    ResponseEntity<ApiEnvelope.Failure> handleApplication(ApplicationException ex) {
        return respond(ex.code(), ex.getMessage(), ex.details());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiEnvelope.Failure> handleInvalid(MethodArgumentNotValidException ex) {
        List<FieldIssue> details = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> new FieldIssue(fe.getField(), reasonOf(fe.getCode())))
                .toList();
        return respond(ErrorCode.VALIDATION_ERROR, "Request validation failed", details);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiEnvelope.Failure> handleUnreadable(HttpMessageNotReadableException ex) {
        return respond(ErrorCode.VALIDATION_ERROR, "Request body is missing or not valid JSON", List.of());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ApiEnvelope.Failure> handleMissingHeader(MissingRequestHeaderException ex) {
        return respond(ErrorCode.VALIDATION_ERROR, "Request validation failed",
                List.of(new FieldIssue(ex.getHeaderName(), "required")));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiEnvelope.Failure> handleMediaType(HttpMediaTypeNotSupportedException ex) {
        return respond(ErrorCode.VALIDATION_ERROR, "Content-Type must be application/json", List.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiEnvelope.Failure> handleNoRoute(NoResourceFoundException ex) {
        return respond(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found", List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiEnvelope.Failure> handleMethod(HttpRequestMethodNotSupportedException ex) {
        ResponseEntity<ApiEnvelope.Failure> base =
                respond(ErrorCode.RESOURCE_NOT_FOUND, "Method not allowed for this resource", List.of());
        HttpHeaders headers = new HttpHeaders();
        if (ex.getSupportedHttpMethods() != null) {
            headers.setAllow(ex.getSupportedHttpMethods());
        }
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).headers(headers).body(base.getBody());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiEnvelope.Failure> handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return respond(ErrorCode.INTERNAL_ERROR, "Internal error", List.of());
    }

    private static ResponseEntity<ApiEnvelope.Failure> respond(ErrorCode code, String message, List<FieldIssue> details) {
        return ResponseEntity.status(statusFor(code)).body(ApiEnvelope.error(code.name(), message, details));
    }

    private static String reasonOf(String constraintCode) {
        if (constraintCode == null) {
            return "invalid";
        }
        return switch (constraintCode) {
            case "NotNull", "NotBlank", "NotEmpty" -> "required";
            case "Size", "Length" -> "invalid_length";
            case "Pattern", "Email" -> "invalid_format";
            default -> "invalid";
        };
    }
}
