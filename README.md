# Investment Application Service

The Investment Application Service includes a Spring Boot API and an Angular web portal. Applicants submit investment applications and track their outcomes. Reviewers work through a personal queue and can approve or reject each application once. Both roles have a private inbox for notifications.

## How to build, run, and test the service

### Run the demo with Docker Compose

Before starting the demo, check that Git, Docker, Compose v2, and Buildx are available and that Docker Engine is running.

```sh
git --version
docker --version
docker compose version
docker buildx version
docker info --format '{{.ServerVersion}}'
```

The first build needs internet access to download the container images, Gradle, and the build dependencies.

From the repository root, run `docker compose up --build -d` to start the portal, backend service, and database. Open the [portal](http://127.0.0.1:8081/) and sign in with one of the demo accounts below. The backend service is available at [127.0.0.1:8080](http://127.0.0.1:8080/). Use `docker compose logs -f app` to check when the backend is ready. Both ports are bound to loopback.

If a default port is already in use, set a different port in the terminal when you start Compose. For example, run `WEB_PORT=8082 docker compose up --build -d` from the repository root and open the [portal on port 8082](http://127.0.0.1:8082/). Use `APP_PORT` in the same way to change the port for direct backend access, including Swagger UI.

#### Demo accounts

| Role | Username | Password |
| --- | --- | --- |
| Applicant | `requester` | `requester-demo` |
| Reviewer | `approver` | `approver-demo` |
| Reviewer | `approver2` | `approver2-demo` |

#### Stop the demo

Run this from the repository root when you finish the demo. It stops the portal, backend service, and database. Compose keeps the database volume and uses the same data on the next startup.

```sh
docker compose down
```

### Explore the API

Sign in with a demo account to explore the API in [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html) or read the [OpenAPI document](http://127.0.0.1:8080/v3/api-docs).

### Demo walkthrough

#### Submit and approve an application in the portal

1. Sign in as `requester` and choose **New application**. Enter `Site equipment` as the title and `Replacement equipment for the demo` as the description. Set **Amount** to `1500` and **Currency** to `EUR`. Choose a category and one of its cost centers, then select **Submit application**. This amount requires two approvals.
2. Sign out and sign in as `approver`. Open the application from **Waiting for your decision**, enter `Budget checked` as the comment, and select **Approve**. Confirm that the application appears under **You approved** in this Reviewer’s history.
3. Sign back in as `requester` and check that the application is still **Pending**. The first approval counts toward the two required approvals.
4. Sign out and sign in as `approver2`. Open the same application from **Waiting for your decision** and select **Approve** to record the second approval.
5. Sign back in as `requester` and open the application. Check the approved status, **Decision date**, and the comment, which appears without the reviewer’s name.
6. Open **Inbox** and find the submission confirmation and the final outcome. If either message is still missing, select **Refresh** after a short wait. Select **Mark as read** on the final outcome and check that it changes to **Read**.

#### Verify scheduled expiry

For this demo, start the Compose services with a two-second expiry scan interval. This lets you see the result quickly after changing the test application’s deadline.

```sh
INVESTMENT_APPLICATIONS_EXPIRY_SCANDELAY=2s docker compose up -d
```

Once the backend is ready, sign in to the portal as `requester` and submit a new application with a unique title. In Swagger UI, run `GET /api/v1/applications?status=PENDING` as `requester`. Find the new application by title and copy its `id`. Replace `APPLICATION_ID` in the SQL below with that ID to move the deadline of that one pending application into the past.

```sh
docker compose exec -T postgres psql -v ON_ERROR_STOP=1 \
  -v id="APPLICATION_ID" -U investment -d investment <<'SQL'
UPDATE applications
SET review_deadline = clock_timestamp() - interval '1 second'
WHERE id = :'id'::uuid AND status = 'PENDING';
SQL
```

After a few seconds, reopen the application in the portal as `requester`. Check that its status is **Rejected** and its details show **Review expired**. Open **Inbox** and look for the **Review expired** notification. If it has yet to arrive, select **Refresh** after a short wait.

When you finish, restore the default five-minute scan interval.

```sh
docker compose up -d
```

### Build and test locally

Use a Java 21 JDK to build and test the backend locally. From the repository root, run `./gradlew test` for unit tests without a database. To run the full test suite and build the executable JAR, follow the steps below with a separate PostgreSQL 17.2 test database.

#### Start a test database

The integration tests use a real PostgreSQL database to check how the service works. Start a fresh database so the tests can write data separately from the demo. Use the same shell for setup, tests, and cleanup.

```sh
test_db=$(docker run --rm -d -p 127.0.0.1::5432 \
  -e POSTGRES_DB=investment_test -e POSTGRES_USER=investment \
  -e POSTGRES_PASSWORD=investment postgres:17.2) &&
test_db_address=$(docker port "$test_db" 5432/tcp) &&
docker exec "$test_db" pg_isready -h 127.0.0.1 -U investment -d investment_test
```

Docker assigns an available local port, and `docker port` records the address for the test commands. If PostgreSQL is still starting, repeat the `docker exec` readiness check before continuing.

Once the test database is ready, choose the quick check or the full run below.

#### Quick check with core integration tests

Run these three integration tests from the repository root for a quick check of the main workflows. They cover approval by two distinct Reviewers, rejection and what each role can see, and access to each account’s private Inbox.

```sh
DATABASE_URL="jdbc:postgresql://${test_db_address}/investment_test" \
  POSTGRES_USER=investment POSTGRES_PASSWORD=investment \
  ./gradlew integrationTest \
  --tests 'ApplicationsApiIntegrationTest.settlesOnlyAfterDistinctApprovalsAndReplaysTheSamePersonalDecision' \
  --tests 'ApplicationsApiIntegrationTest.showsPersonalApprovalAfterOverallRejectionAndSharesOnlyAnonymousCommentsWithTheApplicant' \
  --tests 'NotificationsApiIntegrationTest.readsAndMarksOnlyOwnInboxWithStableFirstTimestampAndIdenticalHiddenAndMissingResponses'
```

#### Full backend test suite and JAR build

Use this option for a full regression run or when you need the packaged application. It runs all backend unit and integration tests and builds the executable JAR.

```sh
DATABASE_URL="jdbc:postgresql://${test_db_address}/investment_test" \
  POSTGRES_USER=investment POSTGRES_PASSWORD=investment \
  ./gradlew clean check bootJar
```

#### Clean up

Run this after the test run, even if a test fails. Docker removes the container when it stops because it was started with `--rm`.

```sh
docker stop "$test_db"
```

#### Develop and test the portal

Use Node.js 24.24.0, the version pinned in `frontend/.nvmrc`. From the repository root, start the backend on its default port, then start the portal’s development server.

```sh
docker compose up -d --build app
cd frontend
npm ci
npm start
```

Open the [development portal](http://localhost:4200/) and sign in with a demo account. The development server forwards API requests to port `8080`.

From `frontend/`, run `npm test` to test the portal and `npm run build` to create the production bundle at `frontend/dist/investment-portal/browser/` relative to the repository root.

To run the portal tests in Docker, start from the repository root. If you are still in `frontend/` from the previous steps, run `cd ..` first.

```sh
docker build --target build -t investment-portal-test frontend &&
docker run --rm investment-portal-test npm test
```

## Design decisions and trade-offs

### Role boundaries and independent review

We designed each desk around the decisions its user needs to make. Applicants submit and track their requests and receive feedback to understand the outcome. Reviewers assess each request on its merits and record an independent decision.

To avoid biased decisions, the service keeps the Applicant’s identity and other Reviewers’ activity private during review. Applicants receive reviewer feedback as anonymous comments. See [Access and voting rules](#access-and-voting-rules) for the details.

### One service with three modules

The demo runs Catalogue, Applications, and Notifications in one Spring Boot service with one PostgreSQL database. Each module owns its tables and exposes a small Java interface. For example, Applications checks categories through the Catalogue interface, and Notifications receives application events to build the user’s inbox.

Separate services would add network calls and deployment setup. One service is easier to run for the demo. The trade-off is that the three modules are deployed together.

The browser loads the portal and requests application data through the same address, `http://127.0.0.1:8081` by default. The web container serves the portal and forwards API requests to the backend.

### Transactional outbox and an in-memory queue

The service writes an outbox event in the same PostgreSQL transaction that creates or closes an application. If publication fails, the event stays in the outbox for a retry. The relay marks the event as published when the queue accepts it. The subscriber confirms delivery after saving the notification in the inbox.

We chose an in-memory JDK queue for the demo because the publisher and subscriber run in the same service. Kafka or RabbitMQ would add a separate broker to deploy and configure. The transport interface leaves room to add a broker later. This simpler setup comes with a [risk of losing notifications on restart](#notifications-can-be-lost-on-restart).

The JDK's `ScheduledThreadPoolExecutor` gives each subscription its own worker and queue and can schedule a retry after a delay. Guava's `AsyncEventBus` would still need an executor and our own code to schedule retries and confirm delivery.

### PostgreSQL and Liquibase

We use PostgreSQL to store money amounts exactly, lock an application while a vote or expiry is being recorded, and prevent duplicate votes and notifications with database constraints. The integration tests use the same database engine as the demo, so they exercise the same locking and transaction behavior. The trade-off is that running the full test suite requires PostgreSQL.

Liquibase applies versioned SQL migrations at startup. The migrations create the tables and seed the catalogue, and Hibernate checks that the schema matches the application mappings. This makes database changes reviewable and repeatable. The demo database account needs permission to apply the migrations.

### HTTP Basic

The portal and Swagger UI use the same local accounts and HTTP Basic authentication. At sign-in, the portal opens the desk for the account’s role. It keeps credentials in the current tab’s memory and sends them only with API requests to the portal’s own address. Reloading the tab requires sign-in again. Selecting **Sign out** clears the credentials, open desk state, and unsaved drafts.

We chose HTTP Basic for the first release because it was the simplest way to support sign-in and enforce role-based access. We deferred keeping users signed in across full page reloads so we could focus on the application and review workflows.

Server-managed sessions and JWT-based authentication are options for a future release. Both would require additional implementation work.

We left cross-site request forgery (CSRF) protection out of scope for the loopback-only demo to keep implementation and review focused on the investment approval workflow. A deployment beyond this local demo would need CSRF protection for state-changing requests.

### Shared application routes

We considered separate application routes for Applicants and Reviewers. That would make each role’s response schema explicit in the URL and require maintaining two sets of routes for the same application resource.

We kept `/api/v1/applications` because both desks open the same application by ID and each account has one role. The backend uses that role to select the applications and fields the caller can see. API clients use the response schema for the authenticated account’s role.

We would revisit this choice if review work gained its own lifecycle, such as assignment or reassignment.

### Portal UX decisions

#### Move through applications from the card

We placed **Previous** and **Next** on the application card primarily to help Reviewers work through submissions from multiple Applicants. A Reviewer can open the first application in the queue, record a decision, and select **Next** to continue, including across table pages. This saves a trip back to the list and another row selection between decisions. Applicants can use the same controls to browse their own submissions.

#### Prioritize the Reviewer queue

The Reviewer desk opens on **Waiting for your decision** in **Soonest first** order. This puts the most time-sensitive applications at the top so Reviewers can decide where to start from the list.

The **Review deadline** badge makes urgency visible in the queue and on cards still open for review. Pink means fewer than 24 hours remaining or a deadline that has passed. Amber means 24 to 72 hours remaining. Later deadlines use a neutral style. Hovering over the date or focusing it with the keyboard shows the time remaining. If the deadline has passed while the review is still open, the hint says that the Reviewer can still act.

#### Show application status in the Applicant list

In **All applications**, each row has a labeled status badge. Amber indicates **Pending**, green indicates **Approved**, and pink indicates **Rejected**. The labels and colors help Applicants scan their submissions and spot an outcome directly in the list.

#### Help Applicants complete the form

A live counter shows how much room is left in the description as the Applicant writes. The cost center menu shows the options for the selected category and clears the previous selection when the category changes. If validation fails, the form keeps the draft, shows messages beside the relevant fields, and focuses the first field that needs correction.

### Application card navigation

See [Move through applications from the card](#move-through-applications-from-the-card) for the workflow this design supports.

We chose to capture the order of matching applications when a user opens a card from the list. The portal first fetches the ordered IDs across all pages, then loads the selected application’s details. **Previous** and **Next** follow that saved order across table page boundaries, while each card loads its current details. This keeps navigation predictable as other users act on applications in the queue.

The trade-off is an extra request before the first card opens. The response grows with the number of matching applications. A user who browses several cards reuses the same order. A user who returns to the list and opens another card fetches the order again.

If opening individual cards is common, we could load the selected card and the ordered IDs in parallel. Another option is to reuse the current table page’s IDs and fetch the next or previous page only when the user reaches its boundary. That would reduce the initial work, but changes to the queue could shift which application comes next across pages. The choice depends on queue size and how often users browse cards in sequence.

### Voting and expiry

A vote and the expiry scheduler lock the same application row in PostgreSQL. Each checks the current status after acquiring the lock, so the application can be closed only once. If the scheduler closes it first, the review becomes unavailable for a new decision. If a vote closes it first, the scheduler skips the application.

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

### Application input

An application requires a title, a description, and a positive amount with at most two decimal places. The description is limited to 1,000 UTF-16 code units, using the same count as the portal’s description field. The selected cost center must belong to the selected category. The form validates the fields before submission, and the backend validates them again before saving.

### Currencies and exchange rate

The demo accepts EUR and USD and uses a fixed rate of 1 EUR = 1.0820 USD. It divides the EUR equivalent by 1,000 and rounds the result up to get the required number of approvals. For example, USD 1,082.00 requires one approval and USD 1,082.01 requires two. The service stores the original amount, currency, and applied rate with the application.

### Seven-day review period

The service sets the review deadline seven 24-hour days after the first whole UTC minute at or after submission. It stores the submission time separately.

The scheduler checks for overdue applications every five minutes by default. When it reaches an overdue application, it closes it as `REVIEW_EXPIRED` if it is still `PENDING`. Reviewers can still vote after the deadline while the application is pending. A rejection or the final required approval can close it before the scheduler reaches it.

After the application closes, the Applicant sees the recorded closure time as **Decision date**. Older applications with an unknown closure time show an em dash.

### When there are too few approvers

The service accepts a valid application even when it needs more approvals than the configured accounts can give. For example, an application for EUR 2,500 needs three approvals. With the two demo accounts, both can approve it and it will still be `PENDING`. Either approver can reject it when recording their decision. An application that stays pending follows the [usual expiry rules](#seven-day-review-period).

### Access and voting rules

Each account has one role. The backend checks that role on every request and returns the fields available to it.

| Role | What the account can see and do |
| --- | --- |
| Applicant (`REQUESTER`) | Submit applications, view their own applications, and filter them by overall status. Application details show the review deadline and, after closure, the outcome, the recorded decision date when available, and the reason if the review expired. Nonblank reviewer comments appear as anonymous text in recorded order. |
| Reviewer (`APPROVER`) | View applications waiting for their decision and browse their own approval and rejection history. Approve or reject an application with an optional comment. Application details show the reviewer’s own decision, when they recorded it, and their comment. |

To support independent judgment, the backend keeps the overall outcome, vote counts, approval thresholds, and other reviewers’ decisions and comments private from each Reviewer. When showing comments to Applicants, the backend withholds author names and account identifiers. A comment’s wording can still identify its author.

Each Reviewer can record one decision per application. A single rejection closes the application immediately. Retrying the same decision and comment returns the saved decision, even after the application closes. The recorded decision and comment are final.

#### Reviewer queue and navigation

Both desks display dates and times to the minute using the browser’s locale and time zone. See [Prioritize the Reviewer queue](#prioritize-the-reviewer-queue) for the default order and deadline cues.

If an application closes before the Reviewer records a decision, the card shows **Application no longer available**. **Next** continues through the [saved application order](#application-card-navigation).

#### Inbox

Each account has a private **Inbox**. Applicants receive submission confirmations and final outcomes, including expiry. Reviewers receive requests to review new applications.

At sign-in, the portal checks for unread messages across all inbox pages. If it finds any, it shows a notice and a **New** indicator on **Inbox**. Opening **Inbox** or selecting **Refresh** fetches messages and preserves their read status. Dismissing the notice also preserves read status.

**Mark as read** and **Open application** mark only the selected message as read. Application links follow the account’s current access rules, so an old review request can lead to an unavailable application.

#### Future Manager role

A future **Manager** role could see the full review history across applications, including who voted, how they voted, the questions and comments they added, when each action occurred, and the final outcome.

An expired-review report could count applications that expired before a decision. For each application, it could show the votes recorded before the deadline, how many approvals were still needed, and which expected reviewers took part or missed the review. The report could distinguish reviews with no participation from those with partial participation and show an expiry reason when the service can establish one.

#### Future dual-role accounts

A person assigned both Applicant and Reviewer roles could sign in once and explicitly switch the active role within the same session. The active role would determine which desk opens, what information is visible, and which actions are available.

The backend would verify that the account is assigned the requested role before switching. It would then enforce the active role when authorizing requests, selecting response fields, and deciding which inbox messages the user can see.

Under the proposed business rule, a Reviewer could approve only applications submitted by a different account. The backend would compare the Reviewer’s account ID with the submitter’s account ID before accepting an approval.

## Known limitations

### Inbox history grows over time

The inbox keeps messages indefinitely and displays them in pages. Marking a message as read leaves it in the inbox, so the stored history keeps growing. We accepted this limitation for the demo. In a future release, we could let users archive or delete messages and define how long notifications are retained.

### Identifying the signed-in account

The header shows which desk is open. When a user signs in to different accounts with the same role in separate tabs, those tabs are hard to tell apart. A future version could display the signed-in username next to **Inbox** so users can verify which account they are acting as.

### Notifications can be lost on restart

The demo queue lives in memory. If the service crashes after the relay marks an event as published but before the subscriber saves the notification, the queued event can be lost. On restart, the relay skips that event because it is already marked as published. Applications and inbox messages already saved in PostgreSQL survive.

With more time, we would use a broker that confirms publication after storing the event on disk. We would also test recovery after a crash.

### Permanent failures and stalled scans

If the relay reads an event but finds an invalid payload or an unsupported version, retrying the same data will keep failing. The relay delays each retry, up to 30 seconds, and keeps trying. Other events can still be delivered while that event waits.

`ApplicationOutbox.lockNext()` reads and locks the next event. If it fails before returning the row, the relay stops the current scan without recording a retry for an individual event. If the same first row causes the error on every scan, it can hold up delivery of the events behind it.

With more time, we would set aside events that keep failing so an operator can inspect them. We would also alert on repeated errors reading the outbox.

### Notifications can arrive out of order

Submitting an application and closing it produce separate events. The relay takes those events from the outbox, and the notification handler turns them into inbox messages. If the first event is waiting for a retry, or another service instance is still processing it, the later event can reach the inbox first. A requester can therefore see the final decision before the acceptance message arrives.

The inbox sorts available messages by the time their events occurred, newest first. With more time, we would add a sequence number per application and use it to deliver that application’s events in order.

## AI usage note

Over the past year, I’ve reviewed many pull requests from teams that use coding agents daily. As the agents improved and teams learned to work with them, I saw routine coding issues become rarer, especially where teams had clear coding standards. In recent months, line-by-line review has often found few additional issues while slowing delivery. The issues that still needed close attention were usually in business behavior or architecture.

The way we review software needs to evolve as the way we build it changes. Engineers still need to understand the code and look closely at implementation choices where they affect correctness. More of our attention belongs one level up, on the business rules, the behavior users rely on, and the architectural decisions that shape both.

I now adjust the depth of review to the impact of the change. Routine implementation changes can often rely on clear standards and automated checks. Changes to business rules or architecture warrant close human review. I deliberately applied the same principle to building this demo. I shaped the overall solution, set its architectural direction, and guided decisions about business behavior as the work progressed. I delegated writing the code to Codex and evaluated the implementation against the business rules and acceptance criteria I had set.

I used OpenAI Codex to plan the backend, draft and revise the code and tests, run verification, and draft the documentation. I chose Gradle and the module layout. During review, I changed the proposed voting rule so approvers can still vote after the deadline while an application is pending. I also asked for a shared PostgreSQL lease so multiple instances would not run the expiry job at the same time.

For the portal, I used OpenAI Codex to prototype both desks, implement frontend and backend changes, and draft regression tests and documentation. I led the UX design for both desks. I defined how Applicants submit and track requests, how Reviewers work through their queue, and which information should draw attention at each step. I set the criteria for reviewing the prototypes. For example, I prioritized showing urgent reviews at the top of the queue and letting Reviewers move from one application to the next directly from the card.
