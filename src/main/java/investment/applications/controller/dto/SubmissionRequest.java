package investment.applications.controller.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@Schema(requiredProperties = {"title", "description", "amount", "currency", "categoryId", "costCenterId"})
public record SubmissionRequest(String title,
                                @Schema(description = "Nonblank description, up to 1,000 UTF-16 code units.",
                                        maxLength = 1000) String description,
                                BigDecimal amount,
                                @Schema(allowableValues = {"EUR", "USD"}) String currency,
                                @Schema(format = "uuid") String categoryId, @Schema(format = "uuid") String costCenterId) {}
