package investment.catalogue;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface Catalogue {
    List<Category> listCategories();

    Optional<Selection> findSelection(UUID categoryId, UUID costCenterId);

    record Category(UUID id, String name, List<CostCenter> costCenters) {
        public Category {
            costCenters = List.copyOf(costCenters);
        }
    }

    record CostCenter(UUID id, String name) {}

    record Selection(String categoryName, String costCenterName) {}
}
