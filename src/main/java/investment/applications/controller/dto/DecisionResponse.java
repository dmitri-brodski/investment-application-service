package investment.applications.controller.dto;

import investment.applications.Applications.Outcome;
import investment.applications.Applications.RecordedDecision;
import investment.applications.Applications.Status;
import java.time.Instant;
import java.util.UUID;

public record DecisionResponse(UUID id, UUID approverId, Outcome outcome, String comment, Instant recordedAt,
                               Status applicationStatus) {
    public static DecisionResponse from(RecordedDecision recorded) {
        var decision = recorded.decision();
        return new DecisionResponse(decision.id(), decision.approverId(), decision.outcome(), decision.comment(),
                decision.recordedAt(), recorded.applicationStatus());
    }
}
