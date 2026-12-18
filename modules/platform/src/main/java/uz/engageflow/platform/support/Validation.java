package uz.engageflow.platform.support;

import java.util.List;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ApplicationException.FieldIssue;
import uz.engageflow.kernel.ErrorCode;

public final class Validation {

    private Validation() {
    }

    public static ApplicationException invalid(String field, String reason) {
        return new ApplicationException(ErrorCode.VALIDATION_ERROR, "Request validation failed",
                List.of(new FieldIssue(field, reason)));
    }

    public static int limit(Integer requested) {
        if (requested == null) {
            return 50;
        }
        if (requested < 1 || requested > 100) {
            throw invalid("limit", "out_of_range");
        }
        return requested;
    }
}
