package uz.engageflow.api.web;

import org.slf4j.MDC;

/** Access to the current request id, which is set by {@link RequestIdFilter}. */
public final class RequestIds {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "request_id";

    private RequestIds() {
    }

    public static String current() {
        String id = MDC.get(MDC_KEY);
        return id != null ? id : "req_unknown";
    }
}
