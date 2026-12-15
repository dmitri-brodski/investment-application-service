package investment.catalogue.controller;

import io.swagger.v3.oas.annotations.Operation;
import investment.catalogue.Catalogue;
import investment.catalogue.controller.dto.CategoryResponse;
import investment.catalogue.controller.dto.CostCenterResponse;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class CatalogueController {
    private final Catalogue catalogue;

    @Operation(summary = "Lists the permitted category and cost center pairs",
            description = "Both roles.")
    @GetMapping(path = "/api/v1/categories", produces = MediaType.APPLICATION_JSON_VALUE)
    List<CategoryResponse> listCategories() {
        return catalogue.listCategories().stream()
                .map(category -> new CategoryResponse(
                        category.id(),
                        category.name(),
                        category.costCenters().stream()
                                .map(center -> new CostCenterResponse(center.id(), center.name()))
                                .toList()))
                .toList();
    }
}
