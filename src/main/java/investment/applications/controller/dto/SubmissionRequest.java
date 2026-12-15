package investment.applications.controller.dto;

import java.math.BigDecimal;

public record SubmissionRequest(String title, String description, BigDecimal amount, String currency,
                                String categoryId, String costCenterId) {}
