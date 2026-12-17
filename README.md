# Investment Application Service

This backend lets requesters submit investment applications and approvers approve or reject them. Both roles have a private inbox for notifications. The frontend is handled separately.

## How to build, run, and test the service

### Run the demo with Docker Compose

To run the demo, install Docker with Compose v2 and Buildx. The first build needs internet access to download the container images, Gradle, and the build dependencies.

From the repository root, `docker compose up --build -d` builds the service and starts it with PostgreSQL. Use `docker compose logs -f app` to see when the service is ready. The service is available at `http://127.0.0.1:8080`.

#### Stop the demo

Run this from the repository root when you finish the demo. It stops the service and PostgreSQL while keeping the database volume. The next Compose startup uses the same data.

```sh
docker compose down
```

### Explore the API

Open [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html) in your browser and sign in as `requester` with the password `requester-demo`. Expand an operation to see its inputs and possible responses.

To see the OpenAPI definition itself, open [OpenAPI JSON](http://127.0.0.1:8080/v3/api-docs) in the same browser. It lists the API paths, request and response schemas, and security settings.

#### Demo accounts

Use the requester account to submit an application. Use the two approver accounts to review it and cast separate votes. Each account can see and mark messages in its own inbox.

| Role | Username | Password |
| --- | --- | --- |
| Requester | `requester` | `requester-demo` |
| Approver | `approver` | `approver-demo` |
| Approver | `approver2` | `approver2-demo` |

#### Try a write in Swagger UI

POST and PATCH requests need a CSRF token. In Swagger UI, click **Authorize** and enter your demo username and password. Run `GET /api/v1/csrf`, copy the `token` from the response, and enter it in the `csrfToken` field under **Authorize**. Keep using the same browser so it sends the matching cookie with your write request.

### Demo walkthrough

#### Submit a sample application

In Swagger UI, sign in as `requester` and get a CSRF token as described above. Run `GET /api/v1/categories` to find a category and one of its cost centers. Then open `POST /api/v1/applications` and use this request body. Replace `CATEGORY_ID` and `COST_CENTER_ID` with the IDs you just found.

```json
{
  "title": "Site equipment",
  "description": "Replacement equipment for the demo",
  "amount": 1082.01,
  "currency": "USD",
  "categoryId": "CATEGORY_ID",
  "costCenterId": "COST_CENTER_ID"
}
```

The response should be `201 Created` with status `PENDING` and `requiredApprovals: 2`. Save the application `id` for the voting step.

#### Approve the application with two accounts

In Swagger UI, authorize as `approver` and get a CSRF token for the write. Open `POST /api/v1/applications/{id}/decisions` and use the application ID from the previous step. This request records the first approval and its comment.

```json
{
  "outcome": "APPROVE",
  "comment": "Budget checked"
}
```

The response should be `201 Created` with `applicationStatus: "PENDING"`. The application still needs one more approval.

Switch to `approver2` under **Authorize** and get a fresh CSRF token. Use the same endpoint and application ID. This request records the second approval and closes the application.

```json
{
  "outcome": "APPROVE"
}
```

The response should be `201 Created` with `applicationStatus: "APPROVED"`. Run `GET /api/v1/applications/{id}` to confirm the final status and see both decisions.

#### Check the inbox and mark a notification as read

Switch back to `requester` in Swagger UI and run `GET /api/v1/notifications` to see the messages for this account. Find `APPLICATION_ACCEPTED` and `APPLICATION_FINALIZED` for your application ID. If a message has yet to arrive, run the request again after a short wait.

Copy the final notification’s own `id` and get a fresh CSRF token. Use that ID in `PATCH /api/v1/notifications/{id}`. This request marks the selected notification as read.

```json
{
  "read": true
}
```

The response should be `204 No Content`. Run `GET /api/v1/notifications` again to check that the notification has a `readAt` timestamp. Repeating the PATCH keeps the first timestamp.

#### Verify scheduled expiry

For this demo, restart the app with a two-second expiry scan interval. This lets you see the result quickly after changing the test application’s deadline.

```sh
INVESTMENT_APPLICATIONS_EXPIRY_SCANDELAY=2s docker compose up -d app
```

Once the app is ready, submit a new application as `requester` in Swagger UI and copy its `id`. The SQL below moves the deadline of that one pending application into the past. Replace `APPLICATION_ID` with the ID you copied.

```sh
docker compose exec -T postgres psql -v ON_ERROR_STOP=1 \
  -v id="APPLICATION_ID" -U investment -d investment <<'SQL'
UPDATE applications
SET review_deadline = clock_timestamp() - interval '1 second'
WHERE id = :'id'::uuid AND status = 'PENDING';
SQL
```

After a few seconds, open `GET /api/v1/applications/{id}` in Swagger UI. The scheduler should have changed the status to `REJECTED` with `resolutionReason: "REVIEW_EXPIRED"`. Check `GET /api/v1/notifications` as `requester` for the final notification.

When you finish, restore the default five-minute scan interval.

```sh
docker compose up -d app
```

### Build and test locally

To build and test the service locally, use a Java 21 JDK and a disposable PostgreSQL 17.2 database. Set `DATABASE_URL`, `POSTGRES_USER`, and `POSTGRES_PASSWORD`, then run `./gradlew clean check bootJar`. This runs the unit and PostgreSQL integration tests and builds the executable JAR.

#### Start a test database

The integration tests use a real PostgreSQL database to check how the service works. Start a fresh database so the tests can write data separately from the demo. Run all three steps in the same shell.

```sh
test_db=$(docker run --rm -d -p 127.0.0.1:15432:5432 \
  -e POSTGRES_DB=investment_test -e POSTGRES_USER=investment \
  -e POSTGRES_PASSWORD=investment postgres:17.2)

docker exec "$test_db" pg_isready -h 127.0.0.1 -U investment -d investment_test
```

The second command checks whether PostgreSQL accepts connections. If it is still starting, run that check again before continuing.

#### Run the tests and build the JAR

The environment variables point Gradle to the test database. `check` runs both the unit and integration tests. `bootJar` builds the executable JAR.

```sh
DATABASE_URL=jdbc:postgresql://127.0.0.1:15432/investment_test \
  POSTGRES_USER=investment POSTGRES_PASSWORD=investment \
  ./gradlew clean check bootJar
```

#### Clean up

Run this after the test run, even if a test fails. Docker removes the container when it stops because it was started with `--rm`.

```sh
docker stop "$test_db"
```

## Design decisions and trade-offs

### One service with three modules

The demo runs Catalogue, Applications, and Notifications in one Spring Boot service with one PostgreSQL database. Each module owns its tables and exposes a small Java interface. For example, Applications checks categories through the Catalogue interface, and Notifications receives application events to build the user’s inbox.

Separate services would add network calls and deployment setup. One service is easier to run for the demo. The trade-off is that the three modules are deployed together.

### Transactional outbox and an in-memory queue

The service writes an outbox event in the same PostgreSQL transaction that creates or closes an application. If publication fails, the event stays in the outbox for a retry. The relay marks the event as published when the queue accepts it. The subscriber confirms delivery after saving the notification in the inbox.

We chose a JDK queue for the demo because the publisher and subscriber run in the same service. Kafka or RabbitMQ would add a separate broker to run and configure. The transport interface gives us a place to add either broker later. The trade-off is that a process crash can lose a queued event after publication is recorded but before the inbox write commits.

The JDK's `ScheduledThreadPoolExecutor` gives each subscription its own worker and queue and can schedule a retry after a delay. Guava's `AsyncEventBus` would still need an executor and our own code to schedule retries and confirm delivery.

### PostgreSQL and Liquibase

We use PostgreSQL to store money amounts exactly, lock an application while a vote or expiry is being recorded, and prevent duplicate votes and notifications with database constraints. The integration tests use the same database engine as the demo, so they exercise the same locking and transaction behavior. The trade-off is that running the full test suite requires PostgreSQL.

Liquibase applies versioned SQL migrations at startup. The migrations create the tables and seed the catalogue, and Hibernate checks that the schema matches the application mappings. This makes database changes reviewable and repeatable. The demo database account needs permission to apply the migrations.

### HTTP Basic and CSRF

We use HTTP Basic with local accounts so a reviewer can sign in to Swagger and try both roles without setting up an identity provider. This keeps the local demo easy to run.

A browser can reuse Basic credentials automatically. We kept CSRF protection so a write request also needs a CSRF token in the header and the matching cookie. This protects against another site triggering a write on the user’s behalf. The trade-off is one extra request to get the token before trying a write. [Spring Security CSRF guide](https://docs.spring.io/spring-security/reference/features/exploits/csrf.html)

### Voting and expiry

A vote and the expiry scheduler lock the same application row in PostgreSQL. Each checks the current status after getting the lock. If the scheduler closes the application first, a waiting new vote gets `409 APPLICATION_ALREADY_FINAL`. If a vote closes it first, the scheduler sees the final status and preserves it. An overdue application can still receive votes while its status is `PENDING`.

The transaction that closes the application saves its final status and one outbox event together. The trade-off is that concurrent updates to the same application wait for each other.

The expiry scheduler uses a shared two-minute lease in PostgreSQL. Only the instance holding the lease can process overdue applications. It renews the lease as it processes each application. If the instance stops, another one can take over after the lease expires.

### Java 21, Temurin, and Gradle Wrapper

We chose Java 21 as a long-term support release. Eclipse Temurin provides both the Java 21 JDK we use to build the service and the Java 21 runtime we use in the final Docker image. That keeps the build tools out of the image that runs the app.

The Gradle Wrapper pins Gradle to version 9.9.4 and checks the downloaded distribution’s checksum. Local and Docker builds use the same Gradle version. The first build needs internet access to download Gradle and the dependencies.

### Spring Boot, Spring MVC, and Spring Data JPA

We chose Spring Boot to simplify application setup and manage dependency versions. Spring MVC routes HTTP requests to controllers and handles JSON. Spring Data JPA handles most database operations for applications and votes, so we write less code for routine reads and writes.

We use PostgreSQL queries directly where delivery depends on specific database behavior. The outbox uses `FOR UPDATE SKIP LOCKED` so two workers do not pick up the same event at the same time. The inbox uses `ON CONFLICT` to avoid creating a second notification when the same event is delivered again.

### Database connections with HikariCP

Spring Boot sets up a HikariCP connection pool for PostgreSQL. The pool lets API requests and background jobs reuse open connections. The demo uses the default pool size and the default wait time for a connection. Each app instance has its own pool, so running more instances can increase the total number of connections to PostgreSQL.

## Assumptions

### Currencies and exchange rate

The demo accepts EUR and USD and uses a fixed rate of 1 EUR = 1.0820 USD. It divides the EUR equivalent by 1,000 and rounds the result up to get the required number of approvals. For example, USD 1,082.00 requires one approval and USD 1,082.01 requires two. The service stores the original amount, currency, and applied rate with the application.

### Seven-day review period

The review deadline is seven days after the application was created, using UTC. Once the deadline passes, the scheduler can close the application with `REVIEW_EXPIRED`. It checks for overdue applications every five minutes by default. Approvers can still vote while the application is `PENDING`, even after the deadline.

### When there are too few approvers

The service accepts a valid application even when it needs more approvals than the configured accounts can give. For example, an application for EUR 2,500 needs three approvals. With the two demo accounts, both can approve it and it will still be `PENDING`. Either approver can reject it. If it stays pending past the deadline, the scheduler closes it with `REVIEW_EXPIRED`.

### Access and voting rules

Requesters can submit applications and view their own applications. Approvers can view all applications and vote. Each account can see and mark messages in its own inbox.

Each approver can vote once per application. A single rejection closes the application immediately. Sending the same vote and comment again returns the saved vote and the current application status, even after the application has closed. Sending a different vote or changing the comment returns `409 Conflict`.

## Known limitations

### Notifications can be lost on restart

The demo queue lives in memory. If the service crashes after the relay marks an event as published but before the subscriber saves the notification, the queued event can be lost. On restart, the relay skips that event because it is already marked as published. Applications and inbox messages already saved in PostgreSQL survive.

With more time, we would use a broker that confirms publication after storing the event on disk. We would also test recovery after a crash.

### Permanent failures and stalled scans

When an application is submitted or closed, the service saves an event in the PostgreSQL outbox. A background relay reads that table and sends events to the notification handler, which writes messages to each user’s inbox.

If the relay reads an event but finds an invalid payload or an unsupported version, retrying the same data will keep failing. The relay delays each retry, up to 30 seconds, and keeps trying. Other events can still be delivered while that event waits.

`ApplicationOutbox.lockNext()` reads and locks the next event. If it fails before returning the row, the relay stops the current scan without recording a retry for an individual event. If the same first row causes the error on every scan, it can hold up delivery of the events behind it.

With more time, we would set aside events that keep failing so an operator can inspect them. We would also alert on repeated errors reading the outbox.

### Notifications can arrive out of order

Submitting an application and closing it produce separate events. The relay takes those events from the outbox, and the notification handler turns them into inbox messages. If the first event is waiting for a retry, or another service instance is still processing it, the later event can reach the inbox first. A requester can therefore see the final decision before the acceptance message arrives.

The inbox sorts available messages by the time their events occurred, newest first. With more time, we would add a sequence number per application and use it to deliver that application’s events in order.

## AI usage note

I used OpenAI Codex to plan the backend, draft and revise the code and tests, run verification, and draft the documentation. I chose Gradle and the module layout. During review, I changed the proposed voting rule so approvers can still vote after the deadline while an application is pending. I also asked for a shared PostgreSQL lease so multiple instances would not run the expiry job at the same time.
