package uz.engageflow.api.security;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;

/** Writes the standard error envelope from servlet filters, where controller advice does not apply. */
@Component
public class ErrorWriter {

    private final JsonMapper json;

    public ErrorWriter(JsonMapper json) {
        this.json = json;
    }

    public void write(HttpServletResponse response, ErrorCode code, String message) throws IOException {
        write(response, new ApplicationException(code, message));
    }

    public void write(HttpServletResponse response, ApplicationException ex) throws IOException {
        int status = switch (ex.code()) {
            case AUTHENTICATION_REQUIRED -> 401;
            case PERMISSION_DENIED -> 403;
            case TENANT_NOT_FOUND, RESOURCE_NOT_FOUND -> 404;
            case VALIDATION_ERROR -> 400;
            default -> 500;
        };
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (status == 401) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }
        json.writeValue(response.getOutputStream(), ApiEnvelope.error(ex.code().name(), ex.getMessage(),
                ex.details().isEmpty() ? List.of() : ex.details()));
    }
}
