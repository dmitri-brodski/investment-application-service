package investment.applications.controller.dto;

import java.util.Map;

public record ApplicationError(String code, String message) {
    public record Validation(String code, Map<String, String> fields) {
        public Validation(Map<String, String> fields) {
            this("VALIDATION_FAILED", fields);
        }
    }
}
