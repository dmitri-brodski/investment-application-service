package investment.messaging.adapter;

import investment.messaging.EventEnvelope;
import investment.messaging.MessagePublisher;
import investment.messaging.MessageSubscription;
import investment.messaging.RetryBackoff;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
@Slf4j
class InProcessMessagePublisher implements MessagePublisher {
    private final Map<String, List<SubscriptionQueue>> routes;
    private final RetryBackoff backoff;
    private boolean closed;

    InProcessMessagePublisher(List<MessageSubscription> subscriptions,
            @Value("${investment.messaging.consumer.retry-initial-delay:1s}") Duration retryInitial,
            @Value("${investment.messaging.consumer.retry-max-delay:30s}") Duration retryMaximum) {
        this.backoff = new RetryBackoff(retryInitial, retryMaximum);
        var names = new HashSet<String>();
        for (var subscription : subscriptions) {
            if (!names.add(subscription.name())) {
                throw new IllegalArgumentException("Duplicate message subscription: " + subscription.name());
            }
        }
        this.routes = subscriptions.stream()
                .collect(Collectors.groupingBy(MessageSubscription::topic,
                        Collectors.mapping(SubscriptionQueue::new, Collectors.toUnmodifiableList())));
    }

    @Override
    public synchronized void publish(String topic, EventEnvelope event) {
        var subscribers = routes.get(topic);
        if (closed || subscribers == null) {
            throw new IllegalStateException("Topic is unavailable for publication");
        }
        for (var subscriber : subscribers) {
            subscriber.enqueue(event, 1, Duration.ZERO);
        }
    }

    @PreDestroy
    synchronized void close() {
        closed = true;
        routes.values().forEach(queues -> queues.forEach(queue -> queue.worker.shutdownNow()));
    }

    private synchronized void retry(SubscriptionQueue subscriber, EventEnvelope event, int attempt) {
        if (!closed) {
            int nextAttempt = attempt == Integer.MAX_VALUE ? attempt : attempt + 1;
            subscriber.enqueue(event, nextAttempt, backoff.afterFailure(attempt));
        }
    }

    private final class SubscriptionQueue {
        private final MessageSubscription subscription;
        private final ScheduledExecutorService worker;

        private SubscriptionQueue(MessageSubscription subscription) {
            this.subscription = subscription;
            // Each worker owns a queue of new deliveries and delayed retries for one subscription.
            this.worker = new ScheduledThreadPoolExecutor(1, task -> {
                var thread = new Thread(task, "subscription-" + subscription.name());
                thread.setDaemon(true);
                return thread;
            });
        }

        private void enqueue(EventEnvelope event, int attempt, Duration delay) {
            worker.schedule(() -> deliver(event, attempt), delay.toMillis(), TimeUnit.MILLISECONDS);
        }

        private void deliver(EventEnvelope event, int attempt) {
            if (attempt > 1) {
                log.atInfo().addKeyValue("operation", "consume").addKeyValue("eventId", event.eventId())
                        .addKeyValue("subscription", subscription.name()).addKeyValue("attempt", attempt)
                        .log("Retrying subscription delivery");
            }
            try {
                subscription.consume(event);
            } catch (RuntimeException failure) {
                log.atWarn().addKeyValue("operation", "consume").addKeyValue("eventId", event.eventId())
                        .addKeyValue("subscription", subscription.name()).addKeyValue("attempt", attempt)
                        .addKeyValue("failureType", failure.getClass().getSimpleName())
                        .log("Subscription delivery failed");
                retry(this, event, attempt);
            }
        }
    }
}
