package uz.engageflow.api.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Boots the API on a random port against the test database and talks to it over real HTTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestJwt.class)
public abstract class ApiTestBase {

    @Value("${local.server.port}")
    protected int port;

    @Autowired
    protected JsonMapper json;

    private final HttpClient http = HttpClient.newHttpClient();

    public record Res(int status, JsonNode body, HttpResponse<String> raw) {
        public JsonNode data() {
            return body.get("data");
        }

        public String errorCode() {
            return body.path("error").path("code").asString();
        }
    }

    /** Credentials for a request: a bearer token and optionally an organization header. */
    public record As(String bearer, String orgId) {
        public static As key(String secret) {
            return new As(secret, null);
        }

        public static As anonymous() {
            return new As(null, null);
        }
    }

    /** A signed-in dashboard user. */
    public record TestUser(String subject, String email, String token) {
        public As in(String orgId) {
            return new As(token, orgId);
        }

        public As noOrg() {
            return new As(token, null);
        }
    }

    protected TestUser newUser(String label) {
        String unique = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        String email = unique + "@example.test";
        return new TestUser("sub-" + unique, email, TestJwt.token("sub-" + unique, email));
    }

    protected TestUser user(String email) {
        String subject = "sub-" + email;
        return new TestUser(subject, email, TestJwt.token(subject, email));
    }

    /** Creates an organization owned by {@code owner} and returns its public id. */
    protected String newOrganization(TestUser owner) {
        String slug = "org-" + UUID.randomUUID().toString().substring(0, 12);
        Res res = call("POST", "/v1/organizations", owner.noOrg(), Map.of("name", "Org " + slug, "slug", slug));
        if (res.status() != 201) {
            throw new AssertionError("create org failed: " + res.raw().body());
        }
        return res.data().get("id").asString();
    }

    protected String newApiKey(As admin, String... scopes) {
        Res res = call("POST", "/v1/api-keys", admin, Map.of("name", "test key", "scopes", List.of(scopes)));
        if (res.status() != 201) {
            throw new AssertionError("create key failed: " + res.raw().body());
        }
        return res.data().get("secret").asString();
    }

    protected Res call(String method, String path, As as) {
        return call(method, path, as, null);
    }

    protected Res call(String method, String path, As as, Object body) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
            List<String> headers = new ArrayList<>();
            if (as.bearer() != null) {
                headers.add("Authorization");
                headers.add("Bearer " + as.bearer());
            }
            if (as.orgId() != null) {
                headers.add("X-Organization-Id");
                headers.add(as.orgId());
            }
            if (body != null) {
                headers.add("Content-Type");
                headers.add("application/json");
            }
            if (!headers.isEmpty()) {
                b.headers(headers.toArray(String[]::new));
            }
            HttpRequest.BodyPublisher publisher = body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body instanceof String s ? s : json.writeValueAsString(body));
            b.method(method, publisher);
            HttpResponse<String> response = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode node = response.body() == null || response.body().isBlank()
                    ? json.createObjectNode()
                    : json.readTree(response.body());
            return new Res(response.statusCode(), node, response);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
