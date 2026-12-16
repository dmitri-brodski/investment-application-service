package investment.notifications.controller.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import investment.notifications.Notifications.Page;
import java.util.List;

public record NotificationsPageResponse(
        List<NotificationResponse> items, int page, int size, long totalElements, long totalPages,
        @Schema(description = "Whether the caller has any unread messages across all pages.",
                requiredMode = Schema.RequiredMode.REQUIRED)
        boolean hasUnread) {
    public static NotificationsPageResponse from(Page result) {
        return new NotificationsPageResponse(result.items().stream().map(NotificationResponse::from).toList(),
                result.page(), result.size(), result.totalElements(), result.totalPages(), result.hasUnread());
    }
}
