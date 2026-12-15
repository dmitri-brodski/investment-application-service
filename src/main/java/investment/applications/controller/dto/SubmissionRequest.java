package investment.applications.controller.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@Schema(requiredProperties = {"title", "description", "amount", "currency", "categoryId", "costCenterId"})
public record SubmissionRequest(String title, String description,
                                @Schema(description = "Positive decimal with up to two fractional digits.",
                                        minimum = "0.01", multipleOf = 0.01) BigDecimal amount,
                                @Schema(allowableValues = {"EUR", "USD"}) String currency,
                                @Schema(format = "uuid") String categoryId, @Schema(format = "uuid") String costCenterId) {}
