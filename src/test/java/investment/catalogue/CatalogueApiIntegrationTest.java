package investment.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

@Tag("postgres")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CatalogueApiIntegrationTest {
    private static final String PORTAL_HEADER = "X-Investment-Portal";
    private static final UUID EQUIPMENT_ID = UUID.fromString("3a77859a-d165-46b8-a847-5c8d3022d4c5");
    private static final UUID TECHNOLOGY_ID = UUID.fromString("a62d5d21-3f03-45e6-b812-a51526d57495");
    private static final UUID ENGINEERING_ID = UUID.fromString("6ee4e320-6c73-45b5-8586-b79a946004e2");
    private static final UUID OPERATIONS_ID = UUID.fromString("a20690a3-dfa3-4a26-8efc-9153d199ddb0");

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private Catalogue catalogue;

    @Autowired
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @CsvSource({"requester, requester-demo", "approver, approver-demo", "approver2, approver2-demo"})
    void bothRolesReadTheSameCatalogueAndObtainAWriteToken(String username, String password) throws Exception {
        var authorization = basic(username, password);
        var categoriesResponse = send(request("/api/v1/categories").header("Authorization", authorization).GET());
        assertThat(categoriesResponse.statusCode()).isEqualTo(200);
        assertThat(json.readTree(categoriesResponse.body())).isEqualTo(json.readTree("""
                [
                  {
                    "id": "%s",
                    "name": "Equipment",
                    "costCenters": [
                      {"id": "29f32cf6-4714-4657-a5bd-2ace0b076e72", "name": "Facilities"},
                      {"id": "%s", "name": "Operations"}
                    ]
                  },
                  {
                    "id": "%s",
                    "name": "Technology",
                    "costCenters": [
                      {"id": "%s", "name": "Engineering"},
                      {"id": "%s", "name": "Operations"}
                    ]
                  }
                ]
                """.formatted(EQUIPMENT_ID, OPERATIONS_ID, TECHNOLOGY_ID, ENGINEERING_ID, OPERATIONS_ID)));

        var csrfResponse = send(request("/api/v1/csrf").header("Authorization", authorization)
                .header(PORTAL_HEADER, "1").GET());
        assertThat(csrfResponse.statusCode()).isEqualTo(200);
        assertNoStore(csrfResponse);
        var payload = json.readTree(csrfResponse.body());
        assertThat(payload.size()).isEqualTo(2);
        var token = payload.get("token").asString();
        var headerName = payload.get("headerName").asString();
        assertThat(token).isNotBlank();
        assertThat(headerName).isEqualTo("X-XSRF-TOKEN");
        var cookie = csrfResponse.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(cookie).startsWith("XSRF-TOKEN=").contains("Path=/", "HttpOnly");

        var testWrite = request("/api/v1/test-write").header("Authorization", authorization);
        var cookiePair = cookie.split(";", 2)[0];
        assertThat(token).isNotEqualTo(cookiePair.substring("XSRF-TOKEN=".length()));

        assertCsrfRejected(send(testWrite.copy().header("Cookie", cookiePair).POST(HttpRequest.BodyPublishers.noBody())));
        assertCsrfRejected(send(testWrite.copy().header(headerName, token).POST(HttpRequest.BodyPublishers.noBody())));
        assertCsrfRejected(send(testWrite.copy().header(PORTAL_HEADER, "1")
                .header("Cookie", cookiePair).header(headerName, "invalid")
                .POST(HttpRequest.BodyPublishers.noBody())));

        var validWrite = send(testWrite.header("Cookie", cookiePair).header(headerName, token)
                .POST(HttpRequest.BodyPublishers.noBody()));
        assertThat(validWrite.statusCode()).isEqualTo(204);
    }

    @ParameterizedTest
    @CsvSource({"requester, requester-demo, REQUESTER", "approver, approver-demo, APPROVER"})
    void portalSignInReturnsOnlyTheAssignedRole(String username, String password, String role) throws Exception {
        var response = send(request("/api/v1/me").header(PORTAL_HEADER, "1")
                .header("Authorization", basic(username, password)).GET());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body())).isEqualTo(json.readTree("{\"role\":\"" + role + "\"}"));
        assertNoStore(response);
    }

    @Test
    void portalAuthenticationFailuresDoNotChallenge() throws Exception {
        assertPortalUnauthorized(send(request("/api/v1/me").header(PORTAL_HEADER, "1").GET()));
        assertPortalUnauthorized(send(request("/api/v1/me").header(PORTAL_HEADER, "1")
                .header("Authorization", basic("requester", "incorrect")).GET()));
        assertPortalUnauthorized(send(request("/api/v1/test-write").header(PORTAL_HEADER, "1")
                .POST(HttpRequest.BodyPublishers.noBody())));
    }

    @Test
    void anonymousAndInvalidCredentialsReceiveABasicChallenge() throws Exception {
        assertBasicChallenge(send(request("/api/v1/me").GET()));
        assertBasicChallenge(send(request("/api/v1/me").header(PORTAL_HEADER, "0")
                .header("Authorization", basic("requester", "incorrect")).GET()));
        assertBasicChallenge(send(request("/api/v1/categories").GET()));
        assertBasicChallenge(send(request("/api/v1/csrf").GET()));
        assertBasicChallenge(send(request("/api/v1/test-write").POST(HttpRequest.BodyPublishers.noBody())));
        assertBasicChallenge(send(request("/api/v1/categories")
                .header("Authorization", basic("requester", "incorrect")).GET()));
    }

    @Test
    void selectionLookupReturnsNamesOnlyForPermittedPairs() {
        assertThat(catalogue.findSelection(EQUIPMENT_ID, OPERATIONS_ID))
                .contains(new Catalogue.Selection("Equipment", "Operations"));
        assertThat(catalogue.findSelection(TECHNOLOGY_ID, OPERATIONS_ID))
                .contains(new Catalogue.Selection("Technology", "Operations"));
        assertThat(catalogue.findSelection(EQUIPMENT_ID, ENGINEERING_ID)).isEmpty();
    }

    @ParameterizedTest(name = "{0} rejects {1}")
    @MethodSource("blankNames")
    @Transactional
    void databaseRejectsBlankCatalogueNames(String table, String caseName, String name) {
        String sql = "INSERT INTO " + table + " (id, name) VALUES (?, ?)";
        assertThatThrownBy(() -> jdbc.update(sql, UUID.randomUUID(), name))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("23514"));
    }

    private static Stream<Arguments> blankNames() {
        return Stream.of("categories", "cost_centers").flatMap(table -> Stream.of(
                Arguments.of(table, "an empty name", ""),
                Arguments.of(table, "a whitespace-only name", " \t\n")));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertCsrfRejected(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo("CSRF_INVALID");
        assertNoStore(response);
    }

    private void assertPortalUnauthorized(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
        assertNoStore(response);
    }

    private void assertNoStore(HttpResponse<?> response) {
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(
                value -> assertThat(value).contains("no-store"));
    }

    private void assertBasicChallenge(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate").orElseThrow())
                .startsWith("Basic realm=\"investment-application-service\"");
        assertNoStore(response);
    }

    private static String basic(String username, String password) {
        var credentials = (username + ":" + password).getBytes(StandardCharsets.UTF_8);
        return "Basic " + Base64.getEncoder().encodeToString(credentials);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestWriteConfiguration {
        @Bean
        TestWriteController testWriteController() {
            return new TestWriteController();
        }
    }

    @TestComponent
    @RestController
    static class TestWriteController {
        @PostMapping("/api/v1/test-write")
        ResponseEntity<Void> write() {
            return ResponseEntity.noContent().build();
        }
    }
}
