package investment.notifications.controller.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import investment.applications.Applications.ResolutionReason;
import investment.applications.Applications.Status;
import investment.notifications.Notifications.Item;
import investment.notifications.Notifications.Type;
import java.time.Instant;
import java.util.UUID;

public record NotificationResponse(
        UUID id, Type type, UUID applicationId, String applicationUrl, String message, Instant occurredAt,
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(types = {"string", "null"}, format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant readAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) Instant reviewDeadline,
        @JsonInclude(JsonInclude.Include.NON_NULL) Status status,
        @JsonInclude(JsonInclude.Include.NON_NULL) ResolutionReason resolutionReason) {
    public static NotificationResponse from(Item item) {
        return new NotificationResponse(item.id(), item.type(), item.applicationId(),
                "/api/v1/applications/" + item.applicationId(), item.message(), item.occurredAt(), item.readAt(),
                item.reviewDeadline(), item.status(), item.resolutionReason());
    }
}
