package investment.applications.controller.dto;

import tools.jackson.databind.JsonNode;

public record DecisionRequest(String outcome, JsonNode comment) {}
