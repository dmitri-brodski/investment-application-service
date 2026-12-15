package investment.messaging;

public interface MessageSubscription {
    String topic();

    String name();

    /** Returns to acknowledge consumption once the subscriber's work has committed. */
    void consume(EventEnvelope event);
}
