package uz.engageflow.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import uz.engageflow.api.support.ApiTestBase;

class ErrorContractIT extends ApiTestBase {

    As key;

    @BeforeEach
    void setUp() {
        TestUser owner = newUser("err");
        key = As.key(newApiKey(owner.in(newOrganization(owner)), "customers:read"));
    }

    @Test
    void successUsesDataAndMetaEnvelope() {
        Res res = call("POST", "/test/probe", key, Map.of("event_name", "order.created"));
        assertThat(res.status()).isEqualTo(200);
        String requestId = res.raw().headers().firstValue(RequestIds.HEADER).orElseThrow();
        assertThat(requestId).startsWith("req_");
        assertThat(res.data().get("event_name").asString()).isEqualTo("order.created");
        assertThat(res.body().get("meta").get("request_id").asString()).isEqualTo(requestId);
    }

    @Test
    void validationErrorsListFieldsWithStableCode() {
        Res res = call("POST", "/test/probe", key, Map.of("note", "far too long"));
        assertThat(res.status()).isEqualTo(400);
        assertThat(res.errorCode()).isEqualTo("VALIDATION_ERROR");
        assertThat(res.raw().body())
                .contains("{\"field\":\"event_name\",\"reason\":\"required\"}")
                .contains("{\"field\":\"note\",\"reason\":\"invalid_length\"}");
    }

    @Test
    void malformedJsonIsValidationError() {
        Res res = call("POST", "/test/probe", key, "{not json");
        assertThat(res.status()).isEqualTo(400);
        assertThat(res.errorCode()).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void unknownRouteIsResourceNotFound() {
        Res res = call("GET", "/v1/does-not-exist", key);
        assertThat(res.status()).isEqualTo(404);
        assertThat(res.errorCode()).isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    void applicationErrorsMapToTheirStatus() {
        Res res = call("GET", "/test/conflict", key);
        assertThat(res.status()).isEqualTo(409);
        assertThat(res.errorCode()).isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void unexpectedErrorsDoNotLeakDetails() {
        Res res = call("GET", "/test/boom", key);
        assertThat(res.status()).isEqualTo(500);
        assertThat(res.errorCode()).isEqualTo("INTERNAL_ERROR");
        assertThat(res.raw().body()).doesNotContain("hunter2");
    }

    @Test
    void wellFormedClientRequestIdIsEchoedAndForgedOneReplaced() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<String> echoed = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
                .header(RequestIds.HEADER, "client-retry-0001").build(), HttpResponse.BodyHandlers.ofString());
        assertThat(echoed.headers().firstValue(RequestIds.HEADER)).hasValue("client-retry-0001");

        HttpResponse<String> replaced = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
                .header(RequestIds.HEADER, "bad id\" injected").build(), HttpResponse.BodyHandlers.ofString());
        assertThat(replaced.headers().firstValue(RequestIds.HEADER).orElseThrow()).startsWith("req_");
    }
}
