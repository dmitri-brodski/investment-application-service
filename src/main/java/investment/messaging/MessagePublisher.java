package investment.messaging;

public interface MessagePublisher {
    /** Returns when the transport accepts publication. An exception leaves it eligible for retry. */
    void publish(String topic, EventEnvelope event);
}
