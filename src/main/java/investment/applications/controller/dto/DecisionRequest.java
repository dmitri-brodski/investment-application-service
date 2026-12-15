package investment.applications.controller.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

public record DecisionRequest(
        @Schema(allowableValues = {"APPROVE", "REJECT"}, requiredMode = Schema.RequiredMode.REQUIRED) String outcome,
        JsonNode comment) {}
