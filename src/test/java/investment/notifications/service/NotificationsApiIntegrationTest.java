package investment.notifications.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import investment.applications.ApplicationAcceptedEvent;
import investment.applications.ApplicationFinalizedEvent;
import investment.applications.Applications;
import investment.messaging.EventEnvelope;
import investment.messaging.MessagePublisher;
import investment.messaging.MessageSubscription;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.MapPropertySource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Tag("postgres")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "investment.applications.expiry.scan-delay=1d", "investment.applications.outbox.scan-delay=50ms",
    "investment.applications.outbox.retry-initial-delay=1s", "investment.messaging.consumer.retry-initial-delay=250ms"
})
@ContextConfiguration(initializers = NotificationsApiIntegrationTest.IsolatedSchema.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class NotificationsApiIntegrationTest {
    private static final String PATH = "/api/v1/notifications";
    private static final String APPLICATIONS = "/api/v1/applications";
    private static final String SCHEMA = "notifications_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String REPLAY_TOPIC = "test.post-commit";
    private static final UUID REQUESTER_ID = UUID.fromString("440f357d-15f4-4c68-a204-272433a1d0f8");
    private static final UUID APPROVER_ID = UUID.fromString("96adb7dd-6216-425d-aa04-252ca3335a70");
    private static final UUID SECOND_APPROVER_ID = UUID.fromString("f728ed63-618e-4ac6-a9b2-440755c58979");
    private static final String REQUESTER = basic("requester", "requester-demo");
    private static final String APPROVER = basic("approver", "approver-demo");
    private static final String SECOND_APPROVER = basic("approver2", "approver2-demo");
    private static final Duration WAIT = Duration.ofSeconds(10);

    private static Database database;

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private TestPublisher publisher;

    @Autowired
    private CommitProbe commitProbe;

    @Autowired
    private ScheduledAnnotationBeanPostProcessor scheduledTasks;

    @BeforeEach
    void reset() {
        publisher.beforePublication = event -> {};
        commitProbe.calls.set(0);
        jdbc.execute("TRUNCATE notification_inbox, application_decisions, application_outbox, applications");
    }

    @AfterAll
    static void removeIsolatedSchema() throws SQLException {
        if (database != null) {
            database.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void publicationCommitsWhileInboxTransactionIsBlockedAndRealRequestsReachOnlyOwnInbox() throws Exception {
        JsonNode submitted;
        try (var connection = database.connect(); var command = connection.createStatement()) {
            connection.setAutoCommit(false);
            command.execute("LOCK TABLE " + SCHEMA + ".notification_inbox IN ACCESS EXCLUSIVE MODE");
            submitted = submit();
            UUID applicationId = UUID.fromString(submitted.get("id").asString());
            await().atMost(WAIT).untilAsserted(() -> {
                assertThat(publishedCount(applicationId)).isEqualTo(1);
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM pg_locks WHERE relation = 'notification_inbox'::regclass
                            AND mode = 'RowExclusiveLock' AND NOT granted
                        """, Long.class)).isPositive();
            });
            connection.commit();
        }

        UUID applicationId = UUID.fromString(submitted.get("id").asString());
        String deadline = submitted.get("reviewDeadline").asString();
        await().atMost(WAIT).untilAsserted(() -> assertThat(inboxCount(applicationId)).isEqualTo(3));
        var accepted = item(inbox(REQUESTER), 0);
        var reviewRequest = item(inbox(APPROVER), 0);
        var secondReviewRequest = item(inbox(SECOND_APPROVER), 0);
        assertThat(accepted.propertyNames()).containsExactlyInAnyOrder(
                "id", "type", "applicationId", "applicationUrl", "message", "occurredAt", "readAt", "reviewDeadline");
        assertThat(accepted.get("type").asString()).isEqualTo("APPLICATION_ACCEPTED");
        assertThat(accepted.get("message").asString())
                .isEqualTo("Your application has been accepted and will be reviewed within 7 days.");
        assertThat(accepted.get("occurredAt")).isEqualTo(submitted.get("createdAt"));
        for (var review : List.of(reviewRequest, secondReviewRequest)) {
            assertThat(review.propertyNames()).hasSameElementsAs(accepted.propertyNames());
            assertThat(review.get("type").asString()).isEqualTo("APPLICATION_REVIEW_REQUESTED");
            assertThat(review.get("message").asString()).isEqualTo("A new application is available for review.");
        }
        for (var message : List.of(accepted, reviewRequest, secondReviewRequest)) {
            assertThat(message.get("applicationId").asString()).isEqualTo(applicationId.toString());
            assertThat(message.get("applicationUrl").asString()).isEqualTo(APPLICATIONS + "/" + applicationId);
            assertThat(message.get("reviewDeadline").asString()).isEqualTo(deadline);
            assertThat(message.get("readAt").isNull()).isTrue();
        }
        assertThat(jdbc.queryForList("""
                SELECT recipient_id FROM notification_inbox WHERE application_id = ?
                """, UUID.class, applicationId)).containsExactlyInAnyOrder(REQUESTER_ID, APPROVER_ID, SECOND_APPROVER_ID);

        var decision = send(write("POST", APPLICATIONS + "/" + applicationId + "/decisions",
                APPROVER, "{\"outcome\":\"APPROVE\"}"));
        assertThat(decision.statusCode()).isEqualTo(201);
        await().atMost(WAIT).untilAsserted(() -> assertThat(inboxCount(applicationId)).isEqualTo(4));
        var requester = inbox(REQUESTER, "?page=0&size=1");
        assertPage(requester, 0, 1, 2, 2, true);
        var finalized = item(requester, 0);
        assertThat(finalized.get("type").asString()).isEqualTo("APPLICATION_FINALIZED");
        assertThat(finalized.get("status").asString()).isEqualTo("APPROVED");
        assertThat(finalized.get("message").asString()).isEqualTo("Your application has been approved.");
        assertThat(finalized.has("reviewDeadline")).isFalse();
        assertThat(finalized.has("resolutionReason")).isFalse();
        assertThat(inbox(APPROVER).get("totalElements").asInt()).isEqualTo(1);
        assertThat(inbox(SECOND_APPROVER).get("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    void readsAndMarksOnlyOwnInboxWithStableFirstTimestampAndIdenticalHiddenAndMissingResponses() throws Exception {
        UUID applicationId = UUID.fromString(submit().get("id").asString());
        await().atMost(WAIT).untilAsserted(() -> assertThat(inboxCount(applicationId)).isEqualTo(3));
        var page = inbox(REQUESTER);
        assertPage(page, 0, 20, 1, 1, true);
        var entry = item(page, 0);
        String id = entry.get("id").asString();
        assertThat(entry.get("readAt").isNull()).isTrue();
        assertThat(item(inbox(REQUESTER), 0).get("readAt").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT read_at::text FROM notification_inbox WHERE id = ?",
                String.class, UUID.fromString(id))).isNull();
        var hidden = send(write("PATCH", PATH + "/" + id, APPROVER, "{\"read\":true}"));
        var missing = send(write("PATCH", PATH + "/" + UUID.randomUUID(), APPROVER, "{\"read\":true}"));
        assertThat(hidden.statusCode()).isEqualTo(404);
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(hidden.body()).isEqualTo(missing.body());
        assertThat(json.readTree(hidden.body()).get("code").asString()).isEqualTo("NOTIFICATION_NOT_FOUND");

        var firstWrite = client.sendAsync(write("PATCH", PATH + "/" + id, REQUESTER, "{\"read\":true}"),
                HttpResponse.BodyHandlers.ofString());
        var simultaneous = client.sendAsync(write("PATCH", PATH + "/" + id, REQUESTER, "{\"read\":true}"),
                HttpResponse.BodyHandlers.ofString());
        assertThat(firstWrite.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        assertThat(simultaneous.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        String firstRead = item(inbox(REQUESTER), 0).get("readAt").asString();
        assertThat(Instant.parse(firstRead)).isAfterOrEqualTo(Instant.parse(entry.get("occurredAt").asString()));
        var repeat = send(write("PATCH", PATH + "/" + id, REQUESTER, "{\"read\":true}"));
        assertThat(repeat.statusCode()).isEqualTo(204);
        assertThat(repeat.body()).isEmpty();
        var requesterAfterRetry = inbox(REQUESTER);
        assertPage(requesterAfterRetry, 0, 20, 1, 1, false);
        assertThat(item(requesterAfterRetry, 0).get("readAt").asString()).isEqualTo(firstRead);
        var approver = inbox(APPROVER);
        assertPage(approver, 0, 20, 1, 1, true);
        assertThat(item(approver, 0).get("id").asString()).isNotEqualTo(id);
        assertThat(item(approver, 0).get("readAt").isNull()).isTrue();
        var approverEntry = item(inbox(APPROVER), 0).get("id").asString();
        assertThat(send(write("PATCH", PATH + "/" + approverEntry, APPROVER, "{\"read\":true}")).statusCode())
                .isEqualTo(204);
        assertThat(item(inbox(APPROVER), 0).get("readAt").isNull()).isFalse();
    }

    @Test
    void reportsUnreadMessagesAcrossPagesWithoutChangingReadState() {
        var occurredAt = Instant.parse("2026-01-01T10:00:00Z");
        var older = ApplicationAcceptedEvent.of(UUID.randomUUID(), REQUESTER_ID, occurredAt, 7,
                occurredAt.plus(Duration.ofDays(7)), Set.of(APPROVER_ID));
        var newer = ApplicationAcceptedEvent.of(UUID.randomUUID(), REQUESTER_ID, occurredAt.plusSeconds(1), 7,
                occurredAt.plusSeconds(1).plus(Duration.ofDays(7)), Set.of(APPROVER_ID));
        publisher.publish("applications.lifecycle", older);
        publisher.publish("applications.lifecycle", newer);
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(inboxCount(older.applicationId())).isEqualTo(2);
            assertThat(inboxCount(newer.applicationId())).isEqualTo(2);
        });

        String firstPage = "?page=0&size=1";
        String secondPage = "?page=1&size=1";
        var newest = item(inbox(REQUESTER, firstPage), 0);
        assertThat(newest.get("applicationId").asString()).isEqualTo(newer.applicationId().toString());
        assertThat(send(write("PATCH", PATH + "/" + newest.get("id").asString(), REQUESTER, "{\"read\":true}"))
                .statusCode()).isEqualTo(204);

        var first = inbox(REQUESTER, firstPage);
        assertPage(first, 0, 1, 2, 2, true);
        assertThat(item(first, 0).get("readAt").isString()).isTrue();
        var second = inbox(REQUESTER, secondPage);
        assertPage(second, 1, 1, 2, 2, true);
        var oldest = item(second, 0);
        assertThat(oldest.get("applicationId").asString()).isEqualTo(older.applicationId().toString());
        assertThat(oldest.get("readAt").isNull()).isTrue();
        assertThat(inbox(REQUESTER, firstPage)).isEqualTo(first);
        assertThat(inbox(REQUESTER, secondPage)).isEqualTo(second);

        assertThat(send(write("PATCH", PATH + "/" + oldest.get("id").asString(), REQUESTER, "{\"read\":true}"))
                .statusCode()).isEqualTo(204);
        assertPage(inbox(REQUESTER, firstPage), 0, 1, 2, 2, false);
        assertPage(inbox(APPROVER, firstPage), 0, 1, 2, 2, true);
    }

    @Test
    void validatesAuthorizationCsrfPaginationJsonAndIdentifiers() throws Exception {
        String idPath = PATH + "/" + UUID.randomUUID();
        var unauthenticated = send(request(PATH, null).GET().build());
        var unauthenticatedWrite = send(request(idPath, null).method("PATCH",
                HttpRequest.BodyPublishers.ofString("{\"read\":true}")).build());
        for (var response : List.of(unauthenticated, unauthenticatedWrite)) {
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.headers().firstValue("WWW-Authenticate").orElseThrow()).startsWith("Basic ");
        }
        var csrfFailure = send(request(idPath, REQUESTER).header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"read\":true}")).build());
        assertThat(csrfFailure.statusCode()).isEqualTo(403);
        assertThat(json.readTree(csrfFailure.body()).get("code").asString()).isEqualTo("CSRF_INVALID");
        assertPage(inbox(REQUESTER), 0, 20, 0, 0, false);
        for (var paging : Map.of("page=-1", "page", "page=no", "page", "size=0", "size",
                "size=101", "size", "size=no", "size").entrySet()) {
            assertValidation(send(request(PATH + "?" + paging.getKey(), REQUESTER).GET().build()), paging.getValue());
        }
        for (String invalid : List.of("{}", "{\"read\":false}", "{\"read\":null}", "{\"read\":\"true\"}",
                "{\"read\":1}", "{\"read\":[]}")) {
            assertValidation(send(write("PATCH", idPath, REQUESTER, invalid)), "read");
        }
        assertValidation(send(write("PATCH", idPath, REQUESTER, "{")), "body");
        assertValidation(send(write("PATCH", PATH + "/1-1-1-1-1", REQUESTER, "{\"read\":true}")), "id");
        assertThat(send(write("PATCH", idPath, REQUESTER, "text/plain", "read=true")).statusCode()).isEqualTo(415);
    }

    @Test
    void delaysRetryAfterPublicationFailureAndSkipsRowsHeldByAnotherRelay(CapturedOutput output) throws Exception {
        var calls = new AtomicInteger();
        var firstCallStarted = new CountDownLatch(1);
        var allowFirstFailure = new CountDownLatch(1);
        publisher.beforePublication = event -> {
            if (calls.incrementAndGet() == 1) {
                firstCallStarted.countDown();
                awaitRelease(allowFirstFailure);
                throw new IllegalStateException("private diagnostic detail");
            }
        };
        UUID id = UUID.fromString(submit().get("id").asString());
        try {
            assertThat(firstCallStarted.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(publishedCount(id)).isZero();
            Runnable concurrentRelay = scheduledTasks.getScheduledTasks().stream()
                    .map(task -> task.getTask().getRunnable())
                    .filter(task -> task.toString().endsWith(".publishPendingEvents")).findFirst().orElseThrow();
            CompletableFuture.runAsync(concurrentRelay).get(3, TimeUnit.SECONDS);
            assertThat(calls.get()).isEqualTo(1);
        } finally {
            allowFirstFailure.countDown();
        }
        await().pollInterval(Duration.ofMillis(20)).atMost(WAIT).untilAsserted(() -> {
            var pending = jdbc.queryForMap("""
                    SELECT publication_attempts, next_publication_at > clock_timestamp() AS deferred, published_at
                    FROM application_outbox WHERE application_id = ?
                    """, id);
            assertThat(pending.get("publication_attempts")).isEqualTo(1);
            assertThat(pending.get("deferred")).isEqualTo(true);
            assertThat(pending.get("published_at")).isNull();
        });
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(publishedCount(id)).isEqualTo(1);
            assertThat(inboxCount(id)).isEqualTo(3);
        });
        assertThat(calls.get()).isEqualTo(2);
        var eventId = jdbc.queryForObject("SELECT event_id FROM application_outbox WHERE application_id = ?", UUID.class, id);
        assertThat(output).contains("Outbox publication failed", "Retrying outbox publication",
                "operation=\"publish\" eventId=\"" + eventId + "\" attempt=\"1\"",
                "operation=\"publish\" eventId=\"" + eventId + "\" attempt=\"2\"")
                .doesNotContain("private diagnostic detail");
    }

    @Test
    void retriesAnInboxCommitFailureWithoutReopeningPublicationOrCommittingPartialRecipients(CapturedOutput output)
            throws Exception {
        jdbc.execute("""
                CREATE FUNCTION reject_test_inbox_commit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'private inbox diagnostic detail';
                END;
                $$
                """);
        jdbc.execute("""
                CREATE CONSTRAINT TRIGGER test_inbox_commit
                AFTER INSERT ON notification_inbox DEFERRABLE INITIALLY DEFERRED
                FOR EACH ROW WHEN (NEW.type = 'APPLICATION_REVIEW_REQUESTED')
                EXECUTE FUNCTION reject_test_inbox_commit()
                """);
        UUID applicationId;
        try {
            applicationId = UUID.fromString(submit().get("id").asString());
            await().atMost(WAIT).untilAsserted(() -> {
                assertThat(publishedCount(applicationId)).isEqualTo(1);
                assertThat(output).contains("Subscription delivery failed");
                assertThat(inboxCount(applicationId)).isZero();
            });
        } finally {
            jdbc.execute("DROP TRIGGER test_inbox_commit ON notification_inbox");
            jdbc.execute("DROP FUNCTION reject_test_inbox_commit()");
        }
        await().atMost(WAIT).untilAsserted(() -> assertThat(inboxCount(applicationId)).isEqualTo(3));
        var eventId = jdbc.queryForObject("SELECT event_id FROM application_outbox WHERE application_id = ?",
                UUID.class, applicationId);
        assertThat(output).contains("Retrying subscription delivery",
                "operation=\"consume\" eventId=\"" + eventId + "\" subscription=\"notifications.application-lifecycle\"")
                .doesNotContain("private inbox diagnostic detail");
        assertThat(jdbc.queryForObject("""
                SELECT publication_attempts FROM application_outbox WHERE application_id = ?
                """, Integer.class, applicationId)).isEqualTo(1);
    }

    @Test
    void retriesAfterInboxCommitWithoutDuplicatesAndChecksDatabaseUniqueness() {
        var event = ApplicationAcceptedEvent.of(UUID.randomUUID(), REQUESTER_ID, Instant.now(), 7,
                Instant.now().plus(Duration.ofDays(7)), Set.of(APPROVER_ID, SECOND_APPROVER_ID));
        publisher.publish(REPLAY_TOPIC, event);
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(commitProbe.calls).hasValue(2);
            assertThat(inboxCount(event.applicationId())).isEqualTo(3);
        });
        assertThat(commitProbe.committedBeforeRetry).isTrue();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO notification_inbox (id, event_id, recipient_id, type, application_id, message,
                                                occurred_at, review_deadline)
                SELECT ?, event_id, recipient_id, type, application_id, message, occurred_at, review_deadline
                FROM notification_inbox WHERE event_id = ? AND recipient_id = ?
                """, UUID.randomUUID(), event.eventId(), REQUESTER_ID)).isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("notification_inbox_event_recipient_unique");
    }

    @Test
    void deliversExpiredOutcomeOnlyToTheRequester() {
        var event = ApplicationFinalizedEvent.of(UUID.randomUUID(), REQUESTER_ID, Instant.now(),
                Applications.Status.REJECTED, Applications.ResolutionReason.REVIEW_EXPIRED);
        publisher.publish("applications.lifecycle", event);
        await().atMost(WAIT).untilAsserted(() -> assertThat(inboxCount(event.applicationId())).isEqualTo(1));
        var outcome = item(inbox(REQUESTER), 0);
        assertThat(outcome.get("type").asString()).isEqualTo("APPLICATION_FINALIZED");
        assertThat(outcome.get("status").asString()).isEqualTo("REJECTED");
        assertThat(outcome.get("resolutionReason").asString()).isEqualTo("REVIEW_EXPIRED");
        assertThat(outcome.get("message").asString())
                .isEqualTo("The review was not completed in time. You can submit a new application.");
        assertThat(inbox(APPROVER).get("totalElements").asInt()).isZero();
    }

    private long inboxCount(UUID applicationId) {
        return jdbc.queryForObject("SELECT count(*) FROM notification_inbox WHERE application_id = ?",
                Long.class, applicationId);
    }

    private long publishedCount(UUID applicationId) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM application_outbox WHERE application_id = ? AND published_at IS NOT NULL
                """, Long.class, applicationId);
    }

    private JsonNode submit() throws Exception {
        var response = send(write("POST", APPLICATIONS, REQUESTER, """
                {"title":"Private equipment order","description":"Private application description","amount":42,
                 "currency":"EUR","categoryId":"3a77859a-d165-46b8-a847-5c8d3022d4c5",
                 "costCenterId":"a20690a3-dfa3-4a26-8efc-9153d199ddb0"}
                """));
        assertThat(response.statusCode()).isEqualTo(201);
        return json.readTree(response.body());
    }

    private JsonNode inbox(String auth) {
        return inbox(auth, "");
    }

    private JsonNode inbox(String auth, String query) {
        var response = send(request(PATH + query, auth).GET().build());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private static JsonNode item(JsonNode page, int index) {
        return page.get("items").get(index);
    }

    private static void assertPage(JsonNode page, int number, int size, int total, int pages, boolean hasUnread) {
        assertThat(page.propertyNames()).containsExactlyInAnyOrder(
                "items", "page", "size", "totalElements", "totalPages", "hasUnread");
        assertThat(page.get("hasUnread").isBoolean()).isTrue();
        assertThat(page.get("hasUnread").asBoolean()).isEqualTo(hasUnread);
        assertThat(page.get("page").asInt()).isEqualTo(number);
        assertThat(page.get("size").asInt()).isEqualTo(size);
        assertThat(page.get("totalElements").asInt()).isEqualTo(total);
        assertThat(page.get("totalPages").asInt()).isEqualTo(pages);
    }

    private void assertValidation(HttpResponse<String> response, String field) {
        assertThat(response.statusCode()).isEqualTo(400);
        var body = json.readTree(response.body());
        assertThat(body.get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.get("fields").has(field)).isTrue();
    }

    private HttpRequest.Builder request(String path, String auth) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(WAIT);
        if (auth != null) {
            request.header("Authorization", auth);
        }
        return request;
    }

    private HttpRequest write(String method, String path, String auth, String body) {
        return write(method, path, auth, "application/json", body);
    }

    private HttpRequest write(String method, String path, String auth, String mediaType, String body) {
        var csrf = send(request("/api/v1/csrf", auth).GET().build());
        var token = json.readTree(csrf.body());
        String cookie = csrf.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        return request(path, auth).header("Content-Type", mediaType).header("Cookie", cookie)
                .header(token.get("headerName").asString(), token.get("token").asString())
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private HttpResponse<String> send(HttpRequest request) {
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join();
    }

    private static String basic(String user, String password) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private static void awaitRelease(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test did not release its publication gate");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    static class IsolatedSchema implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            var environment = context.getEnvironment();
            database = new Database(environment.getProperty("spring.datasource.url"),
                    environment.getProperty("spring.datasource.username"), environment.getProperty("spring.datasource.password"));
            try {
                database.execute("CREATE SCHEMA " + SCHEMA);
            } catch (SQLException failure) {
                throw new IllegalStateException(failure);
            }
            environment.getPropertySources().addFirst(new MapPropertySource("notificationsTestSchema", Map.of(
                    "spring.datasource.hikari.schema", SCHEMA, "spring.liquibase.default-schema", SCHEMA,
                    "spring.liquibase.liquibase-schema", SCHEMA)));
        }
    }

    private record Database(String url, String username, String password) {
        Connection connect() throws SQLException {
            return DriverManager.getConnection(url, username, password);
        }

        void execute(String sql) throws SQLException {
            try (var connection = connect(); var statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }
    }

    @TestConfiguration
    static class TransportProbes {
        @Bean
        @Primary
        TestPublisher testPublisher(@Qualifier("inProcessMessagePublisher") MessagePublisher delegate) {
            return new TestPublisher(delegate);
        }

        @Bean
        CommitProbe commitProbe(@Qualifier("applicationLifecycleSubscription") MessageSubscription delegate, JdbcTemplate jdbc) {
            return new CommitProbe(delegate, jdbc);
        }
    }

    static class TestPublisher implements MessagePublisher {
        private final MessagePublisher delegate;
        volatile Consumer<EventEnvelope> beforePublication = event -> {};

        TestPublisher(MessagePublisher delegate) {
            this.delegate = delegate;
        }

        @Override
        public void publish(String topic, EventEnvelope event) {
            beforePublication.accept(event);
            delegate.publish(topic, event);
        }
    }

    static class CommitProbe implements MessageSubscription {
        private final MessageSubscription delegate;
        private final JdbcTemplate jdbc;
        final AtomicInteger calls = new AtomicInteger();
        volatile boolean committedBeforeRetry;

        CommitProbe(MessageSubscription delegate, JdbcTemplate jdbc) {
            this.delegate = delegate;
            this.jdbc = jdbc;
        }

        @Override
        public String topic() {
            return REPLAY_TOPIC;
        }

        @Override
        public String name() {
            return "test.post-commit-inbox";
        }

        @Override
        public void consume(EventEnvelope event) {
            delegate.consume(event);
            if (calls.incrementAndGet() == 1) {
                committedBeforeRetry = jdbc.queryForObject(
                        "SELECT count(*) FROM notification_inbox WHERE event_id = ?", Long.class, event.eventId()) == 3;
                throw new IllegalStateException("Simulated loss of consumption acknowledgement");
            }
        }
    }
}
