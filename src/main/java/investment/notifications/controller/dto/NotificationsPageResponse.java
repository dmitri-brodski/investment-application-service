package investment.notifications.controller.dto;

import investment.notifications.Notifications.Page;
import java.util.List;

public record NotificationsPageResponse(
        List<NotificationResponse> items, int page, int size, long totalElements, long totalPages) {
    public static NotificationsPageResponse from(Page result) {
        return new NotificationsPageResponse(result.items().stream().map(NotificationResponse::from).toList(),
                result.page(), result.size(), result.totalElements(), result.totalPages());
    }
}
