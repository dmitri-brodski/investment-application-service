package investment.applications;

import investment.messaging.EventEnvelope;
import java.util.UUID;

public sealed interface ApplicationLifecycleEvent extends EventEnvelope
        permits ApplicationAcceptedEvent, ApplicationFinalizedEvent {
    String TOPIC = "applications.lifecycle";

    UUID applicationId();

    @Override
    default UUID routingKey() {
        return applicationId();
    }
}
