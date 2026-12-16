package investment.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Tag("postgres")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiDocumentationIntegrationTest {
    private static final String BASIC = "Basic "
            + Base64.getEncoder().encodeToString("requester:requester-demo".getBytes(StandardCharsets.UTF_8));
    private static final String[] COMMON = {"401", "405", "406", "500"};

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper json;

    @Test
    void openApiAndSwaggerRequireBasicAuthentication() throws Exception {
        for (String endpoint : new String[]{"/v3/api-docs", "/swagger-ui/index.html", "/v3/api-docs/swagger-config"}) {
            var anonymous = get(endpoint, false);
            assertThat(anonymous.statusCode()).isEqualTo(401);
            assertThat(anonymous.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(
                    challenge -> assertThat(challenge).startsWith("Basic "));
            assertThat(get(endpoint, true).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void specDescribesNineOperationsAndTheirSecurityAndResponses() throws Exception {
        var response = get("/v3/api-docs", true);
        assertThat(response.statusCode()).isEqualTo(200);
        var spec = json.readTree(response.body());
        var paths = spec.path("paths");
        assertThat(paths.propertyNames()).containsExactlyInAnyOrder(
                "/api/v1/categories", "/api/v1/csrf", "/api/v1/me", "/api/v1/applications", "/api/v1/applications/{id}",
                "/api/v1/applications/{id}/decisions", "/api/v1/notifications", "/api/v1/notifications/{id}");
        assertThat(spec.at("/components/securitySchemes/httpBasic/scheme").asString()).isEqualTo("basic");
        assertThat(spec.at("/components/securitySchemes/csrfToken/name").asString()).isEqualTo("X-XSRF-TOKEN");
        assertThat(spec.path("security").get(0).propertyNames()).containsExactly("httpBasic");

        assertOperation(paths, "/categories", "get", "200");
        assertOperation(paths, "/csrf", "get", "200");
        assertOperation(paths, "/me", "get", "200");
        assertOperation(paths, "/applications", "get", "200", "400");
        assertOperation(paths, "/applications", "post", "201", "400", "403", "415");
        assertOperation(paths, "/applications/{id}", "get", "200", "400", "404");
        assertOperation(paths, "/applications/{id}/decisions", "post", "200", "201", "400", "403", "404", "409", "415");
        assertOperation(paths, "/notifications", "get", "200", "400");
        assertOperation(paths, "/notifications/{id}", "patch", "204", "400", "403", "404", "415");

        var comment = spec.at("/components/schemas/DecisionRequest/properties/comment");
        assertThat(comment.path("$ref").isMissingNode()).isTrue();
        assertThat(comment.path("type").valueStream().map(JsonNode::asString).toList())
                .containsExactlyInAnyOrder("string", "null");
        var read = spec.at("/components/schemas/ReadNotificationRequest/properties/read");
        assertThat(read.path("type").asString()).isEqualTo("boolean");
        assertThat(read.at("/enum/0").isBoolean()).isTrue();
        assertThat(read.at("/enum/0").asBoolean()).isTrue();

        var decision = paths.path("/api/v1/applications/{id}/decisions").path("post");
        assertThat(decision.at("/responses/200/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/DecisionResponse");
        assertThat(decision.at("/responses/409/content/application~1json/schema/properties/code/enum/0").asString())
                .isEqualTo("DECISION_ALREADY_RECORDED");
        assertThat(decision.at("/responses/409/content/application~1json/schema/properties/code/enum/1").asString())
                .isEqualTo("APPLICATION_ALREADY_FINAL");
        assertThat(paths.path("/api/v1/notifications/{id}").path("patch").at("/responses/204/content").isMissingNode())
                .isTrue();
    }

    private static void assertOperation(JsonNode paths, String path, String method, String... routeCodes) {
        var operation = paths.path("/api/v1" + path).path(method);
        var expectedCodes = new ArrayList<>(List.of(COMMON));
        expectedCodes.addAll(List.of(routeCodes));
        assertThat(operation.path("responses").propertyNames()).containsExactlyInAnyOrderElementsOf(expectedCodes);
        assertThat(operation.at("/responses/401/headers/WWW-Authenticate").isMissingNode()).isFalse();
        assertThat(operation.at("/responses/405/headers/Allow").isMissingNode()).isFalse();
        if (method.equals("post") || method.equals("patch")) {
            assertThat(operation.path("security").size()).isEqualTo(1);
            assertThat(operation.path("security").get(0).propertyNames()).containsExactlyInAnyOrder("httpBasic", "csrfToken");
        }
    }

    private HttpResponse<String> get(String endpoint, boolean authenticated) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + endpoint))
                .timeout(Duration.ofSeconds(10));
        if (authenticated) {
            request.header("Authorization", BASIC);
        }
        return client.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
