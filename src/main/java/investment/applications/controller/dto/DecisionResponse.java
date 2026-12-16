package investment.applications.controller.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import investment.applications.Applications.Outcome;
import investment.applications.Applications.PersonalDecision;
import java.time.Instant;

public record DecisionResponse(Outcome outcome, @Schema(types = {"string", "null"}) String comment, Instant recordedAt) {
    public static DecisionResponse from(PersonalDecision decision) {
        return new DecisionResponse(decision.outcome(), decision.comment(), decision.recordedAt());
    }
}
