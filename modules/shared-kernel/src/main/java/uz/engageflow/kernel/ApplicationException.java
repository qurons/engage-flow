package uz.engageflow.kernel;

import java.util.List;
import java.util.Objects;

/**
 * Typed application error. The message must be safe to show to API clients:
 * never put secrets, credentials or personal data in it.
 */
public class ApplicationException extends RuntimeException {

    private final ErrorCode code;
    private final List<FieldIssue> details;

    public ApplicationException(ErrorCode code, String safeMessage) {
        this(code, safeMessage, List.of());
    }

    public ApplicationException(ErrorCode code, String safeMessage, List<FieldIssue> details) {
        super(safeMessage);
        this.code = Objects.requireNonNull(code, "code");
        this.details = List.copyOf(details);
    }

    public ErrorCode code() {
        return code;
    }

    public List<FieldIssue> details() {
        return details;
    }

    public static ApplicationException notFound(String resource) {
        return new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, resource + " not found");
    }

    /** One field-level validation problem. */
    public record FieldIssue(String field, String reason) {
        public FieldIssue {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
