package investment.notifications.controller.dto;

import tools.jackson.databind.JsonNode;

public record ReadNotificationRequest(JsonNode read) {}
