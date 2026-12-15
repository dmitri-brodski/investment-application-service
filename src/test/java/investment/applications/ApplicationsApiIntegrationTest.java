package investment.applications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import investment.InvestmentApplicationService;
import investment.applications.Applications.Actor;
import investment.applications.Applications.Currency;
import investment.applications.Applications.Outcome;
import investment.applications.Applications.RecordedDecision;
import investment.applications.Applications.Role;
import investment.applications.Applications.Status;
import investment.applications.Applications.Submission;
import investment.applications.Applications.Vote;
import investment.applications.persistence.ApplicationExpiryLease;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.MapPropertySource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Tag("postgres")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"investment.applications.expiry.scan-delay=1d", "investment.applications.outbox.scan-delay=1d"})
@ContextConfiguration(initializers = ApplicationsApiIntegrationTest.IsolatedSchema.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class ApplicationsApiIntegrationTest {
    private static final String PATH = "/api/v1/applications";
    private static final UUID REQUESTER_ID = UUID.fromString("440f357d-15f4-4c68-a204-272433a1d0f8");
    private static final UUID APPROVER_ID = UUID.fromString("96adb7dd-6216-425d-aa04-252ca3335a70");
    private static final UUID SECOND_APPROVER_ID = UUID.fromString("f728ed63-618e-4ac6-a9b2-440755c58979");
    private static final UUID EQUIPMENT = UUID.fromString("3a77859a-d165-46b8-a847-5c8d3022d4c5");
    private static final UUID TECHNOLOGY = UUID.fromString("a62d5d21-3f03-45e6-b812-a51526d57495");
    private static final UUID OPERATIONS = UUID.fromString("a20690a3-dfa3-4a26-8efc-9153d199ddb0");
    private static final UUID ENGINEERING = UUID.fromString("6ee4e320-6c73-45b5-8586-b79a946004e2");
    private static final Instant CLOCK_INSTANT = Instant.parse("2026-03-28T15:00:00.123456789Z");
    private static final Instant CREATED_AT = Instant.parse("2026-03-28T15:00:00.123456Z");
    private static final Instant REVIEW_DEADLINE = Instant.parse("2026-04-04T15:00:00.123456Z");
    private static final String REQUESTER = basic("requester", "requester-demo");
    private static final String APPROVER = basic("approver", "approver-demo");
    private static final String SECOND_APPROVER = basic("approver2", "approver2-demo");

    private static final String SCHEMA = "applications_test_" + UUID.randomUUID().toString().replace("-", "");
    private static TestDatabase database;

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private Applications applications;

    @Autowired
    private ApplicationExpiryLease expiryLease;

    @Autowired
    private TestClock clock;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ScheduledAnnotationBeanPostProcessor scheduledTasks;

    @Autowired
    private ApplicationContext context;

    @BeforeEach
    void resetApplications() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(SCHEMA);
        jdbc.execute("TRUNCATE application_decisions, application_outbox, applications");
        jdbc.execute("UPDATE application_expiry_lease SET owner_token = NULL, expires_at = NULL WHERE id = 1");
        clock.now = CLOCK_INSTANT;
        clock.beforeRead = () -> {};
    }

    @AfterAll
    static void removeIsolatedSchema() throws SQLException {
        if (database != null) {
            database.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        }
    }

    @ParameterizedTest
    @CsvSource({
        "EUR, 0.01, 1, 1.0000",
        "EUR, 999.99, 1, 1.0000",
        "EUR, 1000.00, 1, 1.0000",
        "EUR, 1000.01, 2, 1.0000",
        "USD, 1081.99, 1, 1.0820",
        "USD, 1082.00, 1, 1.0820",
        "USD, 1082.01, 2, 1.0820",
        "USD, 2164.01, 3, 1.0820",
        "EUR, 9223372036854775807000.01, 9223372036854775808, 1.0000"
    })
    void submitsAtExactThresholdsEvenWithTooFewApprovers(String currency, String amount, String required, String rate)
            throws Exception {
        var response = submit(REQUESTER, body("Replace test equipment", amount, currency, EQUIPMENT, OPERATIONS));
        assertThat(response.statusCode()).isEqualTo(201);
        var created = exactJson(response.body());
        UUID id = UUID.fromString(created.get("id").asString());
        assertThat(response.headers().firstValue("Location")).contains(PATH + "/" + id);
        assertThat(created.propertyNames()).containsExactlyInAnyOrder("id", "title", "description", "amount", "currency",
                "categoryId", "costCenterId", "status", "requiredApprovals", "approvalCount", "createdAt",
                "reviewDeadline", "reviewPeriodDays");
        assertThat(created.get("title").asString()).isEqualTo("Replace test equipment");
        assertThat(created.get("description").asString()).isEqualTo("Equipment for laboratory testing");
        assertThat(created.get("amount").decimalValue()).isEqualByComparingTo(amount);
        assertThat(created.get("currency").asString()).isEqualTo(currency);
        assertThat(created.get("categoryId").asString()).isEqualTo(EQUIPMENT.toString());
        assertThat(created.get("costCenterId").asString()).isEqualTo(OPERATIONS.toString());
        assertThat(created.get("status").asString()).isEqualTo("PENDING");
        assertThat(created.get("requiredApprovals").bigIntegerValue()).isEqualTo(new BigInteger(required));
        assertThat(created.get("approvalCount").asLong()).isZero();
        assertThat(created.get("createdAt").asString()).isEqualTo(CREATED_AT.toString());
        assertThat(created.get("reviewDeadline").asString()).isEqualTo(REVIEW_DEADLINE.toString());
        assertThat(created.get("reviewPeriodDays").asInt()).isEqualTo(7);

        var stored = jdbc.queryForMap("""
                SELECT amount, currency, applied_rate, required_approvals, requester_id, created_at, review_deadline
                FROM applications WHERE id = ?
                """, id);
        assertThat((BigDecimal) stored.get("amount")).isEqualByComparingTo(amount);
        assertThat(stored.get("currency")).isEqualTo(currency);
        assertThat((BigDecimal) stored.get("applied_rate")).isEqualTo(new BigDecimal(rate));
        assertThat((BigDecimal) stored.get("required_approvals")).isEqualByComparingTo(required);
        assertThat(stored.get("requester_id")).isEqualTo(REQUESTER_ID);
        assertThat(((Timestamp) stored.get("created_at")).toInstant()).isEqualTo(CREATED_AT);
        assertThat(((Timestamp) stored.get("review_deadline")).toInstant()).isEqualTo(REVIEW_DEADLINE);

        var details = getJson(PATH + "/" + id, REQUESTER);
        created.propertyNames().forEach(field -> assertThat(details.get(field)).isEqualTo(created.get(field)));
        assertThat(details.get("categoryName").asString()).isEqualTo("Equipment");
        assertThat(details.get("costCenterName").asString()).isEqualTo("Operations");
        assertThat(details.get("decisions").isArray()).isTrue();
        assertThat(details.get("decisions").size()).isZero();
        assertThat(details.has("resolutionReason")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.001", "0.010", "1e131072", "\"not money\"", "null"})
    void rejectsInvalidAmountsWithFieldDetails(String amount) throws Exception {
        var response = submit(REQUESTER, body("Valid title", amount, "EUR", EQUIPMENT, OPERATIONS));
        assertValidation(response, "amount");
        assertTablesEmpty();
    }

    @Test
    void rejectsBadFieldsAndAValidButUnlinkedCataloguePair() throws Exception {
        var response = submit(REQUESTER, """
                {"title":"  \\t","description":"  ","amount":1,"currency":"GBP","categoryId":"bad"}
                """);
        assertValidation(response, "title", "description", "currency", "categoryId", "costCenterId");
        assertValidation(submit(REQUESTER, """
                {"title":"Equipment","description":"invalid\\u0000text","amount":1,"currency":"EUR",
                 "categoryId":"%s","costCenterId":"%s"}
                """.formatted(EQUIPMENT, OPERATIONS)), "description");
        assertValidation(submit(REQUESTER, body("Wrong pair", "1", "EUR", EQUIPMENT, ENGINEERING)), "costCenterId");
        assertValidation(submit(REQUESTER, body("Unknown ID", "1", "EUR", UUID.randomUUID(), OPERATIONS)), "costCenterId");
        assertValidation(submit(REQUESTER, "{"), "body");
        assertTablesEmpty();
    }

    @Test
    void appliesOwnerScopeBeforePagingAndReturnsIdenticalHiddenAndMissingResponses() throws Exception {
        var owned = submitId("Technology monitors", TECHNOLOGY, OPERATIONS);
        var hidden = applications.submit(new Actor(UUID.randomUUID(), Role.REQUESTER),
                new Submission("Hidden for requester", "Another requester", BigDecimal.ONE, Currency.EUR,
                        EQUIPMENT, OPERATIONS)).application().id().toString();
        var ownList = getJson(PATH + "?status=PENDING&size=1", REQUESTER);
        assertThat(itemIds(ownList)).containsExactly(owned);
        assertThat(ownList.get("totalElements").asLong()).isEqualTo(1);
        assertThat(ownList.get("totalPages").asLong()).isEqualTo(1);
        var all = getJson(PATH, APPROVER);
        assertThat(itemIds(all)).containsExactlyInAnyOrder(owned, hidden);
        assertThat(all.get("totalElements").asLong()).isEqualTo(2);
        assertThat(all.get("page").asInt()).isZero();
        assertThat(all.get("size").asInt()).isEqualTo(20);
        assertThat(getJson(PATH + "/" + owned, REQUESTER).get("categoryName").asString()).isEqualTo("Technology");
        assertThat(getJson(PATH + "/" + owned, APPROVER).get("costCenterName").asString()).isEqualTo("Operations");
        assertThat(getJson(PATH + "/" + hidden, APPROVER).get("id").asString()).isEqualTo(hidden);

        var hiddenResponse = get(PATH + "/" + hidden, REQUESTER);
        var missingResponse = get(PATH + "/" + UUID.randomUUID(), REQUESTER);
        assertThat(hiddenResponse.statusCode()).isEqualTo(404);
        assertThat(missingResponse.statusCode()).isEqualTo(404);
        assertThat(hiddenResponse.body()).isEqualTo(missingResponse.body());
        assertThat(json.readTree(hiddenResponse.body())).isEqualTo(json.readTree("""
                {"code":"APPLICATION_NOT_FOUND","message":"Application not found"}
                """));
        var malformedId = get(PATH + "/0-0-0-0-0", REQUESTER);
        assertValidation(malformedId, "id");
        assertThat(json.readTree(malformedId.body()).get("fields").get("id").asString())
                .isEqualTo("Must be a valid application ID");
    }

    @Test
    void sortsByCreationDescendingThenIdAcrossPagesAndFiltersBeforeCounting() throws Exception {
        String firstTie = submitId("First tie", EQUIPMENT, OPERATIONS);
        String secondTie = submitId("Second tie", EQUIPMENT, OPERATIONS);
        clock.now = CLOCK_INSTANT.plusSeconds(5);
        String newer = submitId("Newest", EQUIPMENT, OPERATIONS);
        var tied = List.of(firstTie, secondTie).stream().sorted(Comparator.naturalOrder()).toList();

        var page0 = getJson(PATH + "?status=PENDING&size=2&page=0", APPROVER);
        var page1 = getJson(PATH + "?status=PENDING&size=2&page=1", APPROVER);
        assertThat(itemIds(page0)).containsExactly(newer, tied.getFirst());
        assertThat(itemIds(page1)).containsExactly(tied.getLast());
        assertThat(page0.get("totalElements").asLong()).isEqualTo(3);
        assertThat(page1.get("totalPages").asLong()).isEqualTo(2);
        assertThat(page1.get("page").asInt()).isEqualTo(1);
        assertThat(page0.get("items").get(0).propertyNames()).containsExactlyInAnyOrder("id", "title", "amount",
                "currency", "status", "requiredApprovals", "approvalCount", "createdAt", "reviewDeadline");

        var empty = getJson(PATH + "?status=APPROVED&size=100", APPROVER);
        assertThat(itemIds(empty)).isEmpty();
        assertThat(empty.get("totalElements").asLong()).isZero();
        assertThat(empty.get("totalPages").asLong()).isZero();
        assertThat(itemIds(getJson(PATH + "?status=REJECTED", APPROVER))).isEmpty();
        var distantPage = getJson(PATH + "?page=2147483647&size=100", APPROVER);
        assertThat(itemIds(distantPage)).isEmpty();
        assertThat(distantPage.get("totalElements").asLong()).isEqualTo(3);
    }

    @ParameterizedTest
    @CsvSource({
        "status=UNKNOWN, status",
        "page=-1, page",
        "page=abc, page",
        "size=0, size",
        "size=101, size"
    })
    void respondsWithFieldDetailsForInvalidPaging(String query, String field) throws Exception {
        assertValidation(get(PATH + "?" + query, REQUESTER), field);
    }

    @Test
    void publishesOnlyTheTypedAcceptanceFactsAndEnforcesOutboxUniqueness() throws Exception {
        String id = submitId("Private title", EQUIPMENT, OPERATIONS);
        var event = jdbc.queryForMap("""
                SELECT event_id, application_id, event_type, schema_version, occurred_at, payload::text AS payload,
                       published_at
                FROM application_outbox WHERE application_id = ?
                """, UUID.fromString(id));
        assertThat(event.get("event_type")).isEqualTo("APPLICATION_ACCEPTED");
        assertThat(event.get("schema_version")).isEqualTo(1);
        assertThat(event.get("published_at")).isNull();
        assertThat(((Timestamp) event.get("occurred_at")).toInstant()).isEqualTo(CREATED_AT);
        assertThat(json.readTree((String) event.get("payload"))).isEqualTo(json.readTree("""
                {
                    "eventId":"%s", "eventType":"APPLICATION_ACCEPTED", "schemaVersion":1, "applicationId":"%s",
                    "requesterId":"%s", "occurredAt":"%s", "reviewPeriodDays":7, "reviewDeadline":"%s",
                    "approverIds":["%s","%s"]
                }
                """.formatted(event.get("event_id"), id, REQUESTER_ID, CREATED_AT, REVIEW_DEADLINE,
                APPROVER_ID, SECOND_APPROVER_ID)));

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO application_outbox (event_id, application_id, event_type, schema_version, occurred_at, payload)
                SELECT ?, application_id, event_type, schema_version, occurred_at, payload
                FROM application_outbox WHERE application_id = ?
                """, UUID.randomUUID(), UUID.fromString(id)))
                .isInstanceOf(DataIntegrityViolationException.class).rootCause()
                .isInstanceOfSatisfying(SQLException.class, error -> {
                    assertThat(error.getSQLState()).isEqualTo("23505");
                    assertThat(error.getMessage()).contains("application_outbox_unique_type");
                });
    }

    @Test
    void rollsBackTheApplicationWhenPostgresRejectsTheOutboxInsert() throws Exception {
        jdbc.execute("""
                ALTER TABLE application_outbox ADD CONSTRAINT test_reject_acceptance
                CHECK (event_type <> 'APPLICATION_ACCEPTED') NOT VALID
                """);
        try {
            var command = new Submission("Atomic submission", "Verified by PostgreSQL", BigDecimal.ONE,
                    Currency.EUR, EQUIPMENT, OPERATIONS);
            assertThatThrownBy(() -> applications.submit(new Actor(REQUESTER_ID, Role.REQUESTER), command))
                    .rootCause().isInstanceOfSatisfying(SQLException.class, error -> {
                        assertThat(error.getSQLState()).isEqualTo("23514");
                        assertThat(error.getMessage()).contains("test_reject_acceptance");
                    });
            assertTablesEmpty();
        } finally {
            jdbc.execute("ALTER TABLE application_outbox DROP CONSTRAINT test_reject_acceptance");
        }

        submitId("Retry after rollback", EQUIPMENT, OPERATIONS);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM applications", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM application_outbox", Long.class)).isEqualTo(1L);
    }

    @Test
    void enforcesBasicRoleAndCsrfAndPreservesMvcProtocolResponses() throws Exception {
        String body = body("Security check", "1", "EUR", EQUIPMENT, OPERATIONS);
        assertBasicChallenge(send(request(PATH)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))));
        assertBasicChallenge(get(PATH, basic("requester", "incorrect")));
        assertBasicChallenge(send(request(PATH).GET()));

        var token = token(REQUESTER);
        assertCode(send(writeRequest(REQUESTER, body, "application/json").header("Cookie", token.cookie())),
                403, "CSRF_INVALID");
        assertCode(send(writeRequest(REQUESTER, body, "application/json").header(token.header(), token.value())),
                403, "CSRF_INVALID");
        assertCode(send(writeRequest(REQUESTER, body, "application/json").header("Cookie", token.cookie())
                .header(token.header(), "invalid")), 403, "CSRF_INVALID");
        assertCode(submit(APPROVER, body), 403, "FORBIDDEN");

        var unsupportedContent = send(writeRequest(REQUESTER, body, "text/plain").header("Cookie", token.cookie())
                .header(token.header(), token.value()));
        assertThat(unsupportedContent.statusCode()).isEqualTo(415);
        var unsupportedResponse = send(request(PATH).header("Authorization", REQUESTER)
                .header("Accept", "text/plain").GET());
        assertThat(unsupportedResponse.statusCode()).isEqualTo(406);
        var unsupportedMethod = send(request(PATH).header("Authorization", REQUESTER).header("Cookie", token.cookie())
                .header(token.header(), token.value()).DELETE());
        assertThat(unsupportedMethod.statusCode()).isEqualTo(405);
        assertThat(unsupportedMethod.headers().firstValue("Allow")).hasValueSatisfying(
                allow -> assertThat(allow).contains("GET", "POST"));
        assertTablesEmpty();
    }

    @Test
    void settlesOnlyAfterDistinctApprovalsAndReplaysWithTheCurrentStatus() throws Exception {
        UUID id = submitForVotes("1000.01");
        clock.now = CREATED_AT.plusSeconds(5);
        var first = assertDecision(vote(id, APPROVER, "{\"outcome\":\"APPROVE\"}"), 201, APPROVER_ID, "APPROVE",
                "PENDING", clock.now);
        assertThat(first.get("comment").isNull()).isTrue();
        assertThat(assertDecision(vote(id, APPROVER, "{\"outcome\":\"APPROVE\",\"comment\":null}"), 200, APPROVER_ID,
                "APPROVE", "PENDING", clock.now)).isEqualTo(first);
        assertCode(vote(id, APPROVER, "{\"outcome\":\"APPROVE\",\"comment\":\"\"}"), 409, "DECISION_ALREADY_RECORDED");
        assertCode(vote(id, APPROVER, "{\"outcome\":\"REJECT\"}"), 409, "DECISION_ALREADY_RECORDED");
        assertThat(finalizationCount(id)).isZero();
        assertThat(getJson(PATH + "?status=PENDING", REQUESTER).get("items").get(0).get("approvalCount").asLong())
                .isEqualTo(1);

        clock.now = CREATED_AT.plusSeconds(10);
        var second = assertDecision(vote(id, SECOND_APPROVER, "{\"outcome\":\"APPROVE\",\"comment\":\"Confirmed\"}"),
                201, SECOND_APPROVER_ID, "APPROVE", "APPROVED", clock.now);
        assertThat(second.get("comment").asString()).isEqualTo("Confirmed");
        var replay = assertDecision(vote(id, APPROVER, "{\"outcome\":\"APPROVE\"}"), 200, APPROVER_ID, "APPROVE",
                "APPROVED", CREATED_AT.plusSeconds(5));
        assertThat(replay.get("id")).isEqualTo(first.get("id"));
        assertCode(vote(id, SECOND_APPROVER, "{\"outcome\":\"APPROVE\",\"comment\":\"confirmed\"}"),
                409, "DECISION_ALREADY_RECORDED");

        var details = getJson(PATH + "/" + id, REQUESTER);
        assertThat(details.get("approvalCount").asLong()).isEqualTo(2);
        assertThat(details.get("decisions").size()).isEqualTo(2);
        assertThat(details.get("decisions").get(0).get("id")).isEqualTo(first.get("id"));
        assertThat(details.get("decisions").get(1).get("id")).isEqualTo(second.get("id"));
        assertThat(details.get("decisions").get(1).propertyNames())
                .containsExactlyInAnyOrder("id", "approverId", "outcome", "comment", "recordedAt");
        assertFinalization(id, "APPROVED", null, clock.now, 2);

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO application_decisions (id, application_id, approver_id, outcome, recorded_at)
                VALUES (?, ?, ?, 'APPROVE', ?)
                """, UUID.randomUUID(), id, APPROVER_ID, Timestamp.from(clock.now)))
                .rootCause().isInstanceOfSatisfying(SQLException.class, error -> {
                    assertThat(error.getSQLState()).isEqualTo("23505");
                    assertThat(error.getMessage()).contains("application_decisions_unique_approver");
                });
    }

    @Test
    void rejectsImmediatelyAndSortsDecisionsWithEqualRecordingTimesById() throws Exception {
        UUID id = submitForVotes("9000.01");
        clock.now = CREATED_AT.plusSeconds(5);
        var approval = assertDecision(vote(id, APPROVER, "{\"outcome\":\"APPROVE\"}"), 201, APPROVER_ID, "APPROVE",
                "PENDING", clock.now);
        var rejection = assertDecision(vote(id, SECOND_APPROVER, "{\"outcome\":\"REJECT\"}"), 201, SECOND_APPROVER_ID,
                "REJECT", "REJECTED", clock.now);
        var details = getJson(PATH + "/" + id, APPROVER);
        assertThat(details.get("approvalCount").asLong()).isEqualTo(1);
        var expectedIds = List.of(approval.get("id").asString(), rejection.get("id").asString()).stream().sorted()
                .toList();
        var historyIds = new ArrayList<String>();
        details.get("decisions").forEach(decision -> historyIds.add(decision.get("id").asString()));
        assertThat(historyIds).containsExactlyElementsOf(expectedIds);
        assertFinalization(id, "REJECTED", null, clock.now, 2);
    }

    @Test
    void lateVoteStaysPendingAndReplaysAfterScheduledExpiry() throws Exception {
        UUID id = submitForVotes("1000.01");
        clock.now = REVIEW_DEADLINE.plusSeconds(1);
        var request = voteRequest(id.toString(), APPROVER, "{\"outcome\":\"APPROVE\"}");
        var response = readCommitted().execute(transaction -> {
            jdbc.queryForObject("SELECT id FROM application_expiry_lease WHERE id = 1 FOR UPDATE", Integer.class);
            return client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).orTimeout(10, TimeUnit.SECONDS)
                    .join();
        });
        var original = assertDecision(response, 201, APPROVER_ID, "APPROVE", "PENDING", clock.now);
        var replay = vote(id, APPROVER, "{\"outcome\":\"APPROVE\"}");
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(json.readTree(replay.body())).isEqualTo(original);
        assertCode(vote(id, APPROVER, "{\"outcome\":\"REJECT\"}"), 409, "DECISION_ALREADY_RECORDED");
        assertThat(finalizationCount(id)).isZero();
        assertThat(storedStatus(id)).isEqualTo("PENDING");
        assertThat(decisionCount(id)).isEqualTo(1);

        clock.now = clock.now.plusSeconds(1);
        runExpiryScan();
        assertCode(vote(id, SECOND_APPROVER, "{\"outcome\":\"APPROVE\"}"), 409, "APPLICATION_ALREADY_FINAL");
        var expired = getJson(PATH + "/" + id, REQUESTER);
        assertThat(expired.get("status").asString()).isEqualTo("REJECTED");
        assertThat(expired.get("resolutionReason").asString()).isEqualTo("REVIEW_EXPIRED");
        assertThat(expired.get("resolutionMessage").asString())
                .isEqualTo("The review was not completed in time. You can submit a new application.");
        var finalReplay = assertDecision(vote(id, APPROVER, "{\"outcome\":\"APPROVE\"}"), 200, APPROVER_ID, "APPROVE",
                "REJECTED", REVIEW_DEADLINE.plusSeconds(1));
        assertThat(finalReplay.get("id")).isEqualTo(original.get("id"));
        assertFinalization(id, "REJECTED", "REVIEW_EXPIRED", clock.now, 1);
    }

    @Test
    void closesReviewsAtTheCutoffAndLeavesLaterReviewsPending(CapturedOutput output) throws Exception {
        UUID due = submitForVotes("1000.00");
        clock.now = CREATED_AT.plusSeconds(1);
        UUID later = submitForVotes("1000.00");

        clock.now = REVIEW_DEADLINE.minusNanos(1);
        runExpiryScan();
        assertThat(storedStatus(due)).isEqualTo("PENDING");
        assertThat(finalizationCount(due)).isZero();
        assertExpiryLogs(output);

        clock.now = REVIEW_DEADLINE;
        runExpiryScan();
        runExpiryScan();
        assertFinalization(due, "REJECTED", "REVIEW_EXPIRED", REVIEW_DEADLINE, 0);
        assertThat(storedStatus(later)).isEqualTo("PENDING");
        assertThat(finalizationCount(later)).isZero();

        var expired = getJson(PATH + "/" + due, REQUESTER);
        assertThat(expired.get("status").asString()).isEqualTo("REJECTED");
        assertThat(expired.get("resolutionReason").asString()).isEqualTo("REVIEW_EXPIRED");
        assertThat(expired.get("resolutionMessage").asString())
                .isEqualTo("The review was not completed in time. You can submit a new application.");
        assertCode(vote(due, APPROVER, "{\"outcome\":\"APPROVE\"}"), 409, "APPLICATION_ALREADY_FINAL");
        assertThat(finalizationCount(due)).isEqualTo(1);
        assertExpiryLogs(output, due);
    }

    @Test
    void runsExpiryOnSuccessiveScheduledScansAgainstAnExistingSchema() throws Exception {
        UUID existing = submitForVotes("1000.00");
        long changesets = jdbc.queryForObject("SELECT count(*) FROM databasechangelog", Long.class);
        try (var worker = startExpiryWorker("100ms")) {
            var workerClock = worker.getBean(TestClock.class);
            workerClock.now = REVIEW_DEADLINE;
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertFinalization(existing, "REJECTED", "REVIEW_EXPIRED", REVIEW_DEADLINE, 0));

            clock.now = CREATED_AT.plusSeconds(1);
            UUID later = submitForVotes("1000.00");
            Instant laterDeadline = REVIEW_DEADLINE.plusSeconds(1);
            workerClock.now = laterDeadline;
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertFinalization(later, "REJECTED", "REVIEW_EXPIRED", laterDeadline, 0));
            assertFinalization(existing, "REJECTED", "REVIEW_EXPIRED", REVIEW_DEADLINE, 0);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM databasechangelog", Long.class)).isEqualTo(changesets);
    }

    @Test
    void productionUsesPostgresWallTimeForSubmissionVotingAndExpiry() {
        try (var worker = startWorker("1d", InvestmentApplicationService.class)) {
            var service = worker.getBean(Applications.class);
            var workerTransactions = new TransactionTemplate(worker.getBean(PlatformTransactionManager.class));
            var workerJdbc = worker.getBean(JdbcTemplate.class);
            UUID id = workerTransactions.execute(transaction -> {
                var transactionTime = workerJdbc.queryForObject("SELECT transaction_timestamp()", Timestamp.class)
                        .toInstant();
                await().until(() -> postgresWallTime(workerJdbc).isAfter(transactionTime));
                Instant beforeSubmission = postgresWallTime(workerJdbc);
                var submitted = service.submit(new Actor(REQUESTER_ID, Role.REQUESTER), new Submission(
                        "Production clock", "Verify storage timestamps", new BigDecimal("1000.01"),
                        Currency.EUR, EQUIPMENT, OPERATIONS));
                assertThat(submitted.application().createdAt())
                        .isBetween(beforeSubmission, postgresWallTime(workerJdbc));
                assertThat(submitted.application().reviewDeadline())
                        .isEqualTo(submitted.application().createdAt().plus(Duration.ofDays(7)));

                Instant beforeVote = postgresWallTime(workerJdbc);
                assertThat(service.recordDecision(new Actor(APPROVER_ID, Role.APPROVER), submitted.application().id(),
                        new Vote(Outcome.APPROVE, null)))
                        .isInstanceOfSatisfying(RecordedDecision.class, recorded ->
                                assertThat(recorded.decision().recordedAt())
                                        .isBetween(beforeVote, postgresWallTime(workerJdbc)));
                return submitted.application().id();
            });
            jdbc.update("UPDATE applications SET review_deadline = clock_timestamp() - INTERVAL '1 second' WHERE id = ?",
                    id);
            Instant beforeExpiry = postgresWallTime(jdbc);
            runExpiryScan(worker.getBean(ScheduledAnnotationBeanPostProcessor.class));
            Instant expiryTime = jdbc.queryForObject("""
                    SELECT occurred_at FROM application_outbox
                    WHERE application_id = ? AND event_type = 'APPLICATION_FINALIZED'
                    """, Timestamp.class, id).toInstant();
            assertThat(expiryTime).isBetween(beforeExpiry, postgresWallTime(jdbc));
            assertFinalization(id, "REJECTED", "REVIEW_EXPIRED", expiryTime, 1);
        }
    }

    @Test
    void competingInstanceSkipsAnOverlappingScanAndCanAcquireAfterRelease() throws Exception {
        UUID due = submitForVotes("1000.00");
        try (var worker = startExpiryWorker("1d")) {
            worker.getBean(TestClock.class).now = REVIEW_DEADLINE;
            var otherTasks = worker.getBean(ScheduledAnnotationBeanPostProcessor.class);
            clock.now = REVIEW_DEADLINE;
            var scan = readCommitted().execute(transaction -> {
                holdApplicationLock(due);
                var pending = CompletableFuture.runAsync(this::runExpiryScan);
                awaitApplicationLockWait();
                UUID owner = leaseOwner();
                assertThat(owner).isNotNull();
                assertThat(jdbc.queryForList("""
                        SELECT id FROM application_expiry_lease WHERE id = 1 FOR UPDATE SKIP LOCKED
                        """, Integer.class)).isEmpty();

                CompletableFuture.runAsync(() -> runExpiryScan(otherTasks)).orTimeout(3, TimeUnit.SECONDS).join();
                assertThat(pending.isDone()).isFalse();
                assertThat(leaseOwner()).isEqualTo(owner);
                assertThat(storedStatus(due)).isEqualTo("PENDING");
                return pending;
            });
            scan.get(10, TimeUnit.SECONDS);
            assertFinalization(due, "REJECTED", "REVIEW_EXPIRED", REVIEW_DEADLINE, 0);
            assertThat(leaseOwner()).isNull();
            assertThat(leaseExpiry()).isNull();

            clock.now = CREATED_AT;
            UUID next = submitForVotes("1000.00");
            runExpiryScan(otherTasks);
            assertFinalization(next, "REJECTED", "REVIEW_EXPIRED", REVIEW_DEADLINE, 0);
            assertFinalization(due, "REJECTED", "REVIEW_EXPIRED", REVIEW_DEADLINE, 0);
            assertThat(leaseOwner()).isNull();
        }
    }

    @Test
    void processingRenewsTheLeaseAndTakeoverFencesTheOldOwner() throws Exception {
        UUID first = submitForVotes("1000.00");
        UUID next = submitForVotes("1000.00");
        clock.now = REVIEW_DEADLINE;
        UUID owner = UUID.randomUUID();
        UUID successor = UUID.randomUUID();

        assertThat(expiryLease.tryAcquire(owner)).isTrue();
        assertThat(expiryLease.tryAcquire(successor)).isFalse();
        jdbc.update("""
                UPDATE application_expiry_lease SET expires_at = clock_timestamp() + INTERVAL '30 seconds'
                WHERE id = 1
                """);
        var shortExpiry = leaseExpiry();
        processReview(first, owner);
        assertThat(leaseExpiry().toInstant()).isAfter(shortExpiry.toInstant().plusSeconds(85));
        assertFinalization(first, "REJECTED", "REVIEW_EXPIRED", REVIEW_DEADLINE, 0);

        jdbc.update("""
                UPDATE application_expiry_lease SET expires_at = clock_timestamp() - INTERVAL '1 second'
                WHERE id = 1
                """);
        processReview(next, owner);
        assertThat(storedStatus(next)).isEqualTo("PENDING");
        assertThat(finalizationCount(next)).isZero();
        readCommitted().executeWithoutResult(transaction -> {
            jdbc.queryForObject("SELECT id FROM application_expiry_lease WHERE id = 1 FOR UPDATE", Integer.class);
            assertThat(CompletableFuture.supplyAsync(() -> expiryLease.tryAcquire(successor))
                    .orTimeout(3, TimeUnit.SECONDS).join()).isFalse();
        });
        assertThat(expiryLease.tryAcquire(successor)).isTrue();
        assertThat(leaseOwner()).isEqualTo(successor);
        var successorExpiry = leaseExpiry();

        processReview(next, owner);
        expiryLease.renew(owner);
        expiryLease.release(owner);
        assertThat(leaseOwner()).isEqualTo(successor);
        assertThat(leaseExpiry()).isEqualTo(successorExpiry);
        assertThat(storedStatus(next)).isEqualTo("PENDING");
        assertThat(finalizationCount(next)).isZero();

        processReview(next, successor);
        expiryLease.release(successor);
        assertThat(leaseOwner()).isNull();
        assertThat(leaseExpiry()).isNull();
        assertFinalization(next, "REJECTED", "REVIEW_EXPIRED", REVIEW_DEADLINE, 0);
    }

    @ParameterizedTest
    @CsvSource({"1000.00, APPROVE, APPROVED", "1000.01, REJECT, REJECTED", "1000.01, APPROVE, PENDING"})
    void schedulerWaitsForLateVoteAndHonorsCommittedOutcome(String amount, Outcome outcome, Status voteStatus,
                                                           CapturedOutput output) throws Exception {
        UUID id = submitForVotes(amount);
        Instant voteTime = REVIEW_DEADLINE.plusSeconds(1);
        Instant expiryTime = voteTime.plusSeconds(1);
        clock.now = voteTime;
        var scan = readCommitted().execute(transaction -> {
            assertThat(applications.recordDecision(new Actor(APPROVER_ID, Role.APPROVER), id,
                    new Vote(outcome, null)))
                    .isInstanceOfSatisfying(RecordedDecision.class,
                            vote -> assertThat(vote.applicationStatus()).isEqualTo(voteStatus));
            var pending = CompletableFuture.runAsync(this::runExpiryScan);
            awaitApplicationLockWait();
            assertThat(pending.isDone()).isFalse();
            clock.now = expiryTime;
            return pending;
        });

        scan.get(10, TimeUnit.SECONDS);
        if (voteStatus == Status.PENDING) {
            assertFinalization(id, "REJECTED", "REVIEW_EXPIRED", expiryTime, 1);
            assertExpiryLogs(output, id);
        } else {
            assertFinalization(id, voteStatus.name(), null, voteTime, 1);
            assertExpiryLogs(output);
        }
    }

    @Test
    void rollsBackAnExpiryCommitFailureAndLogsOnlyCommittedExpiries(CapturedOutput output) throws Exception {
        UUID first = submitForVotes("1000.00");
        clock.now = CREATED_AT.plusSeconds(1);
        UUID failing = submitForVotes("1000.00");
        clock.now = CREATED_AT.plusSeconds(2);
        UUID last = submitForVotes("1000.00");
        jdbc.execute("""
                CREATE FUNCTION test_fail_expiry_at_commit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'Test: expiry commit failed';
                END;
                $$
                """);
        jdbc.execute("""
                CREATE CONSTRAINT TRIGGER test_reject_one_expiry AFTER INSERT ON application_outbox
                DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
                WHEN (NEW.event_type = 'APPLICATION_FINALIZED' AND NEW.application_id = '%s')
                EXECUTE FUNCTION test_fail_expiry_at_commit()
                """.formatted(failing));
        try {
            clock.now = REVIEW_DEADLINE.plusSeconds(2);
            runExpiryScan();
            assertFinalization(first, "REJECTED", "REVIEW_EXPIRED", clock.now, 0);
            assertThat(storedStatus(failing)).isEqualTo("PENDING");
            assertThat(finalizationCount(failing)).isZero();
            assertFinalization(last, "REJECTED", "REVIEW_EXPIRED", clock.now, 0);
            assertThat(leaseOwner()).isNull();
            assertExpiryLogs(output, first, last);
        } finally {
            jdbc.execute("DROP TRIGGER test_reject_one_expiry ON application_outbox");
            jdbc.execute("DROP FUNCTION test_fail_expiry_at_commit()");
        }

        clock.now = clock.now.plusSeconds(1);
        runExpiryScan();
        runExpiryScan();
        assertFinalization(failing, "REJECTED", "REVIEW_EXPIRED", clock.now, 0);
        assertFinalization(first, "REJECTED", "REVIEW_EXPIRED", clock.now.minusSeconds(1), 0);
        assertFinalization(last, "REJECTED", "REVIEW_EXPIRED", clock.now.minusSeconds(1), 0);
        assertExpiryLogs(output, first, last, failing);
    }

    @ParameterizedTest
    @CsvSource({"APPROVE, REJECT, APPROVED", "REJECT, APPROVE, REJECTED"})
    void competingVotesObserveTheWinnerAfterWaitingForTheRow(Outcome first, Outcome waiting, Status finalStatus)
            throws Exception {
        UUID id = submitForVotes("1000.00");
        clock.now = CREATED_AT.plusSeconds(10);
        var secondRequest = voteRequest(id.toString(), SECOND_APPROVER, "{\"outcome\":\"" + waiting + "\"}");
        var pending = readCommitted().execute(transaction -> {
            holdApplicationLock(id);
            var response = client.sendAsync(secondRequest, HttpResponse.BodyHandlers.ofString());
            awaitApplicationLockWait();
            assertThat(response.isDone()).isFalse();
            assertThat(applications.recordDecision(new Actor(APPROVER_ID, Role.APPROVER), id, new Vote(first, null)))
                    .isInstanceOfSatisfying(RecordedDecision.class, recorded -> {
                        assertThat(recorded.applicationStatus()).isEqualTo(finalStatus);
                        assertThat(recorded.replay()).isFalse();
                    });
            return response;
        });

        assertCode(pending.get(10, TimeUnit.SECONDS), 409, "APPLICATION_ALREADY_FINAL");
        assertThat(jdbc.queryForObject("SELECT outcome FROM application_decisions WHERE application_id = ?",
                String.class, id)).isEqualTo(first.name());
        assertFinalization(id, finalStatus.name(), null, clock.now, 1);
    }

    @Test
    void lateVoteWaitsForSchedulerAndObservesCommittedExpiry(CapturedOutput output) throws Exception {
        UUID id = submitForVotes("1000.00");
        clock.now = REVIEW_DEADLINE.plusSeconds(1);
        var request = voteRequest(id.toString(), APPROVER, "{\"outcome\":\"APPROVE\"}");
        var reads = new AtomicInteger();
        var schedulerPid = new CompletableFuture<Integer>();
        var allowExpiry = new CompletableFuture<Void>();
        clock.beforeRead = () -> {
            // The first read selects candidates. The second runs with both rows locked.
            if (reads.incrementAndGet() == 2) {
                schedulerPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                allowExpiry.orTimeout(10, TimeUnit.SECONDS).join();
            }
        };
        var scan = CompletableFuture.runAsync(this::runExpiryScan);
        try {
            int locker = schedulerPid.get(10, TimeUnit.SECONDS);
            var response = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            awaitApplicationLockWait(locker);
            assertThat(response.isDone()).isFalse();
            assertThat(storedStatus(id)).isEqualTo("PENDING");
            assertThat(decisionCount(id)).isZero();
            assertThat(finalizationCount(id)).isZero();
            assertExpiryLogs(output);
            allowExpiry.complete(null);
            assertCode(response.get(10, TimeUnit.SECONDS), 409, "APPLICATION_ALREADY_FINAL");
        } finally {
            allowExpiry.complete(null);
            scan.get(10, TimeUnit.SECONDS);
            clock.beforeRead = () -> {};
        }
        assertFinalization(id, "REJECTED", "REVIEW_EXPIRED", clock.now, 0);
        assertExpiryLogs(output, id);
    }

    @Test
    void rollsBackTheVoteAndTerminalStatusWhenTheOutboxRejectsFinalization() throws Exception {
        UUID id = submitForVotes("1000.00");
        jdbc.execute("""
                ALTER TABLE application_outbox ADD CONSTRAINT test_reject_finalization
                CHECK (event_type <> 'APPLICATION_FINALIZED') NOT VALID
                """);
        try {
            assertThatThrownBy(() -> applications.recordDecision(new Actor(APPROVER_ID, Role.APPROVER), id,
                    new Vote(Outcome.APPROVE, "Private comment")))
                    .rootCause().isInstanceOfSatisfying(SQLException.class, error -> {
                        assertThat(error.getSQLState()).isEqualTo("23514");
                        assertThat(error.getMessage()).contains("test_reject_finalization");
                    });
            assertThat(jdbc.queryForObject("SELECT status FROM applications WHERE id = ?", String.class, id))
                    .isEqualTo("PENDING");
            assertThat(decisionCount(id)).isZero();
            assertThat(finalizationCount(id)).isZero();
        } finally {
            jdbc.execute("ALTER TABLE application_outbox DROP CONSTRAINT test_reject_finalization");
        }
        assertDecision(vote(id, APPROVER, "{\"outcome\":\"APPROVE\",\"comment\":\"Private comment\"}"),
                201, APPROVER_ID, "APPROVE", "APPROVED", CREATED_AT);
        assertFinalization(id, "APPROVED", null, CREATED_AT, 1);
    }

    @Test
    void enforcesDecisionAuthenticationRoleCsrfAndValidation() throws Exception {
        UUID id = submitForVotes("1000.00");
        String path = PATH + "/" + id + "/decisions";
        String approve = "{\"outcome\":\"APPROVE\"}";
        assertBasicChallenge(send(request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(approve))));
        assertCode(vote(id, REQUESTER, approve), 403, "FORBIDDEN");
        assertCode(vote(id, REQUESTER, "{"), 403, "FORBIDDEN");
        assertCode(send(request(path).header("Authorization", APPROVER).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(approve))), 403, "CSRF_INVALID");
        assertCode(vote(UUID.randomUUID(), APPROVER, approve), 404, "APPLICATION_NOT_FOUND");
        assertValidation(client.send(voteRequest("invalid", APPROVER, approve), HttpResponse.BodyHandlers.ofString()),
                "id");
        assertValidation(vote(id, APPROVER, "{\"outcome\":\"approve\"}"), "outcome");
        assertValidation(vote(id, APPROVER, "{\"outcome\":0}"), "outcome");
        assertValidation(vote(id, APPROVER, "{\"outcome\":\"APPROVE\",\"comment\":3}"), "comment");
        assertValidation(vote(id, APPROVER, "{\"comment\":\"invalid\\u0000text\"}"), "outcome", "comment");
        var token = token(APPROVER);
        assertCode(send(request(path).header("Authorization", APPROVER).header("Content-Type", "application/json")
                .header("Cookie", token.cookie()).header(token.header(), "invalid")
                .POST(HttpRequest.BodyPublishers.ofString(approve))), 403, "CSRF_INVALID");
        assertThat(send(request(path).header("Authorization", APPROVER).header("Content-Type", "text/plain")
                .header("Cookie", token.cookie()).header(token.header(), token.value())
                .POST(HttpRequest.BodyPublishers.ofString(approve))).statusCode()).isEqualTo(415);
        assertThat(finalizationCount(id)).isZero();
        assertThat(decisionCount(id)).isZero();
    }

    private UUID submitForVotes(String amount) throws Exception {
        var result = submit(REQUESTER, body("Vote fixture", amount, "EUR", EQUIPMENT, OPERATIONS));
        assertThat(result.statusCode()).withFailMessage(result.body()).isEqualTo(201);
        return UUID.fromString(json.readTree(result.body()).get("id").asString());
    }

    private HttpResponse<String> vote(UUID id, String authorization, String body) throws Exception {
        return client.send(voteRequest(id.toString(), authorization, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest voteRequest(String id, String authorization, String body) throws Exception {
        var token = token(authorization);
        return request(PATH + "/" + id + "/decisions").header("Authorization", authorization)
                .header("Content-Type", "application/json").header("Cookie", token.cookie())
                .header(token.header(), token.value()).POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private JsonNode assertDecision(HttpResponse<String> response, int httpStatus, UUID approverId, String outcome,
                                    String applicationStatus, Instant recordedAt) {
        assertThat(response.statusCode()).withFailMessage(response.body()).isEqualTo(httpStatus);
        var body = json.readTree(response.body());
        assertThat(UUID.fromString(body.get("id").asString())).isNotNull();
        assertThat(body.get("approverId").asString()).isEqualTo(approverId.toString());
        assertThat(body.get("outcome").asString()).isEqualTo(outcome);
        assertThat(body.get("applicationStatus").asString()).isEqualTo(applicationStatus);
        assertThat(Instant.parse(body.get("recordedAt").asString())).isEqualTo(recordedAt);
        return body;
    }

    private void assertFinalization(UUID id, String status, String reason, Instant time, long decisionCount) {
        var application = jdbc.queryForMap("SELECT status, resolution_reason FROM applications WHERE id = ?", id);
        assertThat(application.get("status")).isEqualTo(status);
        assertThat(application.get("resolution_reason")).isEqualTo(reason);
        assertThat(decisionCount(id)).isEqualTo(decisionCount);
        assertThat(finalizationCount(id)).isEqualTo(1);
        var event = jdbc.queryForMap("""
                SELECT event_id, occurred_at, schema_version, published_at, payload::text AS payload
                FROM application_outbox WHERE application_id = ? AND event_type = 'APPLICATION_FINALIZED'
                """, id);
        assertThat(event.get("schema_version")).isEqualTo(1);
        assertThat(event.get("published_at")).isNull();
        assertThat(((Timestamp) event.get("occurred_at")).toInstant()).isEqualTo(time);
        var expected = json.createObjectNode()
                .put("eventId", event.get("event_id").toString())
                .put("eventType", "APPLICATION_FINALIZED").put("schemaVersion", 1)
                .put("applicationId", id.toString()).put("requesterId", REQUESTER_ID.toString())
                .put("occurredAt", time.toString()).put("status", status);
        if (reason != null) {
            expected.put("resolutionReason", reason);
        }
        assertThat(json.readTree((String) event.get("payload"))).isEqualTo(expected);
    }

    private String storedStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM applications WHERE id = ?", String.class, id);
    }

    private void runExpiryScan() {
        runExpiryScan(scheduledTasks);
    }

    private static void runExpiryScan(ScheduledAnnotationBeanPostProcessor tasks) {
        var expiryTask = tasks.getScheduledTasks().stream()
                .map(task -> task.getTask().getRunnable())
                .filter(task -> task.toString().endsWith(".closeDueReviews"))
                .findFirst().orElseThrow(() -> new AssertionError("Application expiry is not scheduled"));
        expiryTask.run();
    }

    private ConfigurableApplicationContext startExpiryWorker(String scanDelay) {
        return startWorker(scanDelay, InvestmentApplicationService.class, TestTimeConfiguration.class);
    }

    private ConfigurableApplicationContext startWorker(String scanDelay, Class<?>... sources) {
        return new SpringApplicationBuilder(sources)
                .run("--server.port=0", "--spring.datasource.hikari.schema=" + SCHEMA,
                        "--spring.liquibase.default-schema=" + SCHEMA, "--spring.liquibase.liquibase-schema=" + SCHEMA,
                        "--investment.applications.expiry.scan-delay=" + scanDelay,
                        "--investment.applications.outbox.scan-delay=1d");
    }

    private static Instant postgresWallTime(JdbcTemplate database) {
        return database.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
    }

    private void processReview(UUID applicationId, UUID owner) {
        ReflectionTestUtils.invokeMethod(context.getBean("applicationExpiryScheduler"), "processReview",
                applicationId, owner);
    }

    private static void assertExpiryLogs(CapturedOutput output, UUID... applicationIds) {
        String message = "Expired review for application ";
        var successes = output.getAll().lines()
                .filter(line -> line.contains(" INFO ") && line.contains(message))
                .map(line -> line.substring(line.indexOf(message)))
                .toList();
        assertThat(successes).containsExactlyElementsOf(List.of(applicationIds).stream()
                .map(id -> message + id + " with reason REVIEW_EXPIRED")
                .toList());
    }

    private UUID leaseOwner() {
        return jdbc.queryForObject("SELECT owner_token FROM application_expiry_lease WHERE id = 1", UUID.class);
    }

    private Timestamp leaseExpiry() {
        return jdbc.queryForObject("SELECT expires_at FROM application_expiry_lease WHERE id = 1", Timestamp.class);
    }

    private long finalizationCount(UUID id) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM application_outbox WHERE application_id = ? AND event_type = 'APPLICATION_FINALIZED'
                """, Long.class, id);
    }

    private long decisionCount(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM application_decisions WHERE application_id = ?", Long.class, id);
    }

    private TransactionTemplate readCommitted() {
        var template = new TransactionTemplate(transactions);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template;
    }

    private void holdApplicationLock(UUID id) {
        assertThat(jdbc.queryForObject("SELECT id FROM applications WHERE id = ? FOR UPDATE", UUID.class, id))
                .isEqualTo(id);
    }

    private void awaitApplicationLockWait() {
        awaitApplicationLockWait(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
    }

    private void awaitApplicationLockWait(int locker) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT FROM pg_stat_activity
                        WHERE ? = ANY(pg_blocking_pids(pid))
                          AND wait_event_type = 'Lock' AND query ILIKE '%from applications%for %update%'
                    )
                    """, Boolean.class, locker))) {
                return;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while checking PostgreSQL lock wait", error);
            }
        } while (System.nanoTime() < deadline);
        throw new AssertionError("The competing transaction never waited on the PostgreSQL application lock");
    }

    private HttpResponse<String> submit(String authorization, String body) throws Exception {
        var token = token(authorization);
        return send(writeRequest(authorization, body, "application/json")
                .header("Cookie", token.cookie()).header(token.header(), token.value()));
    }

    private String submitId(String title, UUID category, UUID costCenter) throws Exception {
        var response = submit(REQUESTER, body(title, "1.00", "EUR", category, costCenter));
        assertThat(response.statusCode()).withFailMessage(response.body()).isEqualTo(201);
        return json.readTree(response.body()).get("id").asString();
    }

    private HttpRequest.Builder writeRequest(String authorization, String body, String contentType) {
        return request(PATH).header("Authorization", authorization).header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body));
    }

    private CsrfToken token(String authorization) throws Exception {
        var response = get("/api/v1/csrf", authorization);
        assertThat(response.statusCode()).isEqualTo(200);
        var token = json.readTree(response.body());
        var cookie = response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        return new CsrfToken(cookie, token.get("headerName").asString(), token.get("token").asString());
    }

    private static String body(String title, String amount, String currency, UUID category, UUID costCenter) {
        return """
                {"title":"%s","description":"Equipment for laboratory testing","amount":%s,"currency":"%s",
                 "categoryId":"%s","costCenterId":"%s"}
                """.formatted(title, amount, currency, category, costCenter);
    }

    private static List<String> itemIds(JsonNode page) {
        var ids = new ArrayList<String>();
        page.get("items").forEach(item -> ids.add(item.get("id").asString()));
        return ids;
    }

    private JsonNode getJson(String path, String authorization) throws Exception {
        var response = get(path, authorization);
        assertThat(response.statusCode()).withFailMessage(response.body()).isEqualTo(200);
        return exactJson(response.body());
    }

    private JsonNode exactJson(String body) {
        return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(body);
    }

    private HttpResponse<String> get(String path, String authorization) throws Exception {
        return send(request(path).header("Authorization", authorization).GET());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertValidation(HttpResponse<String> response, String... fields) {
        assertCode(response, 400, "VALIDATION_FAILED");
        assertThat(json.readTree(response.body()).get("fields").propertyNames()).containsExactlyInAnyOrder(fields);
    }

    private void assertCode(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).withFailMessage(response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }

    private static void assertBasicChallenge(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate"))
                .hasValueSatisfying(challenge -> assertThat(challenge)
                        .startsWith("Basic realm=\"investment-application-service\""));
    }

    private void assertTablesEmpty() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM applications", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM application_outbox", Long.class)).isZero();
    }

    private static String basic(String username, String password) {
        String value = username + ":" + password;
        return "Basic " + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    static class IsolatedSchema implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            var environment = context.getEnvironment();
            var connection = new TestDatabase(environment.getRequiredProperty("spring.datasource.url"),
                    environment.getRequiredProperty("spring.datasource.username"),
                    environment.getRequiredProperty("spring.datasource.password"));
            try {
                connection.execute("CREATE SCHEMA " + SCHEMA);
            } catch (SQLException failure) {
                throw new IllegalStateException("Could not create the isolated Applications test schema", failure);
            }
            database = connection;
            environment.getPropertySources().addFirst(new MapPropertySource("applications-test-schema", Map.of(
                    "spring.datasource.hikari.schema", SCHEMA,
                    "spring.liquibase.default-schema", SCHEMA,
                    "spring.liquibase.liquibase-schema", SCHEMA
            )));
        }
    }

    private record TestDatabase(String url, String username, String password) {
        void execute(String sql) throws SQLException {
            try (var connection = DriverManager.getConnection(url, username, password);
                 var statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestTimeConfiguration {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    private static class TestClock implements InstantSource {
        private volatile Instant now = CLOCK_INSTANT;
        private volatile Runnable beforeRead = () -> {};

        @Override
        public Instant instant() {
            beforeRead.run();
            return now;
        }
    }

    private record CsrfToken(String cookie, String header, String value) {}
}
