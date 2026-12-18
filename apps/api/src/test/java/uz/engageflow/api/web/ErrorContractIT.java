package uz.engageflow.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ErrorContractIT {

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> get(String path, String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (headers.length > 0) {
            b.headers(headers);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String path, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void successUsesDataAndMetaEnvelope() throws Exception {
        HttpResponse<String> res = postJson("/test/probe", "{\"event_name\":\"order.created\"}");
        assertThat(res.statusCode()).isEqualTo(200);
        String requestId = res.headers().firstValue(RequestIds.HEADER).orElseThrow();
        assertThat(requestId).startsWith("req_");
        assertThat(res.body())
                .contains("\"data\":{\"event_name\":\"order.created\"}")
                .contains("\"request_id\":\"" + requestId + "\"");
    }

    @Test
    void validationErrorsListFieldsWithStableCode() throws Exception {
        HttpResponse<String> res = postJson("/test/probe", "{\"note\":\"far too long\"}");
        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(res.body())
                .contains("\"code\":\"VALIDATION_ERROR\"")
                .contains("{\"field\":\"event_name\",\"reason\":\"required\"}")
                .contains("{\"field\":\"note\",\"reason\":\"invalid_length\"}");
    }

    @Test
    void malformedJsonIsValidationError() throws Exception {
        HttpResponse<String> res = postJson("/test/probe", "{not json");
        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(res.body()).contains("\"code\":\"VALIDATION_ERROR\"");
    }

    @Test
    void unknownRouteIsResourceNotFound() throws Exception {
        HttpResponse<String> res = get("/v1/does-not-exist");
        assertThat(res.statusCode()).isEqualTo(404);
        assertThat(res.body()).contains("\"code\":\"RESOURCE_NOT_FOUND\"");
    }

    @Test
    void applicationErrorsMapToTheirStatus() throws Exception {
        HttpResponse<String> res = get("/test/conflict");
        assertThat(res.statusCode()).isEqualTo(409);
        assertThat(res.body()).contains("\"code\":\"IDEMPOTENCY_CONFLICT\"");
    }

    @Test
    void unexpectedErrorsDoNotLeakDetails() throws Exception {
        HttpResponse<String> res = get("/test/boom");
        assertThat(res.statusCode()).isEqualTo(500);
        assertThat(res.body()).contains("\"code\":\"INTERNAL_ERROR\"").doesNotContain("hunter2");
    }

    @Test
    void wellFormedClientRequestIdIsEchoedAndForgedOneReplaced() throws Exception {
        HttpResponse<String> echoed = get("/v1/nope", RequestIds.HEADER, "client-retry-0001");
        assertThat(echoed.headers().firstValue(RequestIds.HEADER)).hasValue("client-retry-0001");

        HttpResponse<String> replaced = get("/v1/nope", RequestIds.HEADER, "bad id\" injected");
        assertThat(replaced.headers().firstValue(RequestIds.HEADER).orElseThrow()).startsWith("req_");
    }

    @Test
    void healthEndpointIsUp() throws Exception {
        HttpResponse<String> res = get("/actuator/health");
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"status\":\"UP\"");
    }
}
