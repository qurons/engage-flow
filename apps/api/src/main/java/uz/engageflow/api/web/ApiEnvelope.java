package uz.engageflow.api.web;

import java.util.List;
import uz.engageflow.kernel.ApplicationException.FieldIssue;

/** Standard response envelopes (API spec sections 2 and 3). */
public final class ApiEnvelope {

    private ApiEnvelope() {
    }

    public record Meta(String request_id) {
        static Meta current() {
            return new Meta(RequestIds.current());
        }
    }

    public record Success<T>(T data, Meta meta) {
    }

    public record ErrorBody(String code, String message, List<FieldIssue> details) {
    }

    public record Failure(ErrorBody error, Meta meta) {
    }

    public static <T> Success<T> of(T data) {
        return new Success<>(data, Meta.current());
    }

    public static Failure error(String code, String message, List<FieldIssue> details) {
        return new Failure(new ErrorBody(code, message, details), Meta.current());
    }
}
