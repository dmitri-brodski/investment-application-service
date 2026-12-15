package investment.notifications.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import investment.notifications.Notifications;
import investment.notifications.controller.dto.NotificationsPageResponse;
import investment.notifications.controller.dto.ReadNotificationRequest;
import investment.security.DemoAccountPrincipal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping(path = "/api/v1/notifications", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
class NotificationsController {
    private static final Map<String, String> NOT_FOUND =
            Map.of("code", "NOTIFICATION_NOT_FOUND", "message", "Notification not found");

    private final Notifications notifications;

    @Operation(summary = "Lists the caller’s private inbox",
            description = "Both roles. Listing messages preserves their read state.")
    @ApiResponse(responseCode = "200", description = "A page of messages.",
            content = @Content(schema = @Schema(implementation = NotificationsPageResponse.class)))
    @GetMapping
    ResponseEntity<?> list(@Parameter(hidden = true) @AuthenticationPrincipal DemoAccountPrincipal principal,
                           @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        var fields = new LinkedHashMap<String, String>();
        if (page < 0) {
            fields.put("page", "Must be zero or greater");
        }
        if (size < 1 || size > 100) {
            fields.put("size", "Must be between 1 and 100");
        }
        if (!fields.isEmpty()) {
            return ResponseEntity.badRequest().body(new ValidationError(fields));
        }
        return ResponseEntity.ok(NotificationsPageResponse.from(notifications.list(principal.accountId(), page, size)));
    }

    @Operation(summary = "Marks a message in the caller’s inbox as read",
            description = "Both roles. Repeated requests preserve the first read timestamp.")
    @ApiResponse(responseCode = "204", description = "Read state recorded or unchanged.", content = @Content)
    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> markRead(@Parameter(hidden = true) @AuthenticationPrincipal DemoAccountPrincipal principal,
                               @Parameter(schema = @Schema(type = "string", format = "uuid")) @PathVariable NotificationId id, @RequestBody ReadNotificationRequest request) {
        if (request.read() == null || !request.read().isBoolean() || !request.read().booleanValue()) {
            return ResponseEntity.badRequest().body(new ValidationError(Map.of("read", "Must be true")));
        }
        if (notifications.markRead(principal.accountId(), id.value())) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(NOT_FOUND);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ValidationError invalidArgument(MethodArgumentTypeMismatchException error) {
        String message = error.getRequiredType() == NotificationId.class ? "Must be a valid notification ID" : "Invalid value";
        return new ValidationError(Map.of(error.getName(), message));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ValidationError invalidBody() {
        return new ValidationError(Map.of("body", "Must be a valid JSON request"));
    }

    record NotificationId(UUID value) {
        public static NotificationId valueOf(String raw) {
            UUID id = UUID.fromString(raw);
            if (!id.toString().equalsIgnoreCase(raw)) {
                throw new IllegalArgumentException("Invalid notification ID");
            }
            return new NotificationId(id);
        }
    }

    record ValidationError(String code, Map<String, String> fields) {
        ValidationError(Map<String, String> fields) {
            this("VALIDATION_FAILED", Map.copyOf(fields));
        }
    }
}
