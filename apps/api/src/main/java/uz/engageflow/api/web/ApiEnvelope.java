package uz.engageflow.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import uz.engageflow.platform.support.Page;
import uz.engageflow.kernel.ApplicationException.FieldIssue;

/** Standard response envelopes (API spec sections 2 and 3). */
public final class ApiEnvelope {

    private ApiEnvelope() {
    }

    public record Meta(String requestId, @JsonInclude(JsonInclude.Include.NON_NULL) String nextCursor) {
        static Meta current() {
            return new Meta(RequestIds.current(), null);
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

    public static <T, R> Success<List<R>> page(Page<T> page, java.util.function.Function<T, R> mapper) {
        return new Success<>(page.items().stream().map(mapper).toList(), new Meta(RequestIds.current(), page.nextCursor()));
    }

    public static Failure error(String code, String message, List<FieldIssue> details) {
        return new Failure(new ErrorBody(code, message, details), Meta.current());
    }
}
