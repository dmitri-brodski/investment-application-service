package investment.messaging.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import investment.applications.ApplicationAcceptedEvent;
import investment.messaging.EventEnvelope;
import investment.messaging.MessageSubscription;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class InProcessMessagePublisherTest {
    private static final String TOPIC = "applications.lifecycle";
    private static final String SUBSCRIPTION = "notifications.application-lifecycle";
    private static final Duration WAIT = Duration.ofSeconds(5);

    @Test
    void acknowledgesAfterFanOutAndRetriesOnlyTheSubscriberThatFailed() throws Exception {
        var event = event();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var otherDelivery = new CompletableFuture<EventEnvelope>();
        var attempts = new AtomicInteger();
        var otherAttempts = new AtomicInteger();
        var transport = transport(
                new Subscriber(SUBSCRIPTION, delivered -> {
                    assertThat(delivered).isEqualTo(event);
                    if (attempts.incrementAndGet() == 1) {
                        entered.countDown();
                        awaitRelease(release);
                        throw new IllegalStateException("Simulated consumer failure");
                    }
                }),
                new Subscriber("another-subscriber", delivered -> {
                    otherAttempts.incrementAndGet();
                    otherDelivery.complete(delivered);
                }));
        try {
            CompletableFuture.runAsync(() -> transport.publish(TOPIC, event)).get(5, TimeUnit.SECONDS);
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(otherDelivery.get(5, TimeUnit.SECONDS)).isEqualTo(event);
            assertThat(attempts.get()).isEqualTo(1);
            release.countDown();
            await().atMost(WAIT).untilAsserted(() -> assertThat(attempts.get()).isEqualTo(2));
            assertThat(otherAttempts.get()).isEqualTo(1);
        } finally {
            release.countDown();
            transport.close();
        }
    }

    @Test
    void closesWithAcknowledgedWorkStillQueuedAndReplacementStartsWithAnEmptyQueue() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        var firstWorker = transport(new Subscriber(SUBSCRIPTION, event -> {
            attempts.incrementAndGet();
            entered.countDown();
            awaitRelease(release);
        }));
        var queued = event();
        try {
            firstWorker.publish(TOPIC, event());
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            firstWorker.publish(TOPIC, queued);
        } finally {
            firstWorker.close();
            release.countDown();
        }
        assertThat(attempts.get()).isEqualTo(1);
        assertThatThrownBy(() -> firstWorker.publish(TOPIC, queued)).isInstanceOf(IllegalStateException.class);

        var replacementDeliveries = new AtomicInteger();
        var replacementEvent = new CompletableFuture<EventEnvelope>();
        var replacement = transport(new Subscriber(SUBSCRIPTION, event -> {
            replacementDeliveries.incrementAndGet();
            replacementEvent.complete(event);
        }));
        try {
            var fresh = event();
            replacement.publish(TOPIC, fresh);
            assertThat(replacementEvent.get(5, TimeUnit.SECONDS)).isEqualTo(fresh);
            assertThat(replacementDeliveries.get()).isEqualTo(1);
        } finally {
            replacement.close();
        }
    }

    private static InProcessMessagePublisher transport(Subscriber... subscriptions) {
        return new InProcessMessagePublisher(List.of(subscriptions), Duration.ofMillis(50), Duration.ofSeconds(1));
    }

    private static EventEnvelope event() {
        var now = Instant.now();
        return ApplicationAcceptedEvent.of(UUID.randomUUID(), UUID.randomUUID(), now, 7,
                now.plus(Duration.ofDays(7)), Set.of());
    }

    private static void awaitRelease(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test did not release its consumer gate");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private record Subscriber(String name, Consumer<EventEnvelope> handler) implements MessageSubscription {
        @Override
        public String topic() {
            return TOPIC;
        }

        @Override
        public void consume(EventEnvelope event) {
            handler.accept(event);
        }
    }
}
