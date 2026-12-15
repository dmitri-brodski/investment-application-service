package investment.catalogue.persistence;

import investment.catalogue.Catalogue;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class JpaCatalogue implements Catalogue {
    private final CatalogueCategoryRepository categories;

    @Override
    public List<Category> listCategories() {
        return categories.findAvailableCategories().stream()
                .map(category -> new Category(category.id, category.name, category.costCenters.stream()
                        .map(center -> new CostCenter(center.id, center.name))
                        .toList()))
                .toList();
    }

    @Override
    public Optional<Selection> findSelection(UUID categoryId, UUID costCenterId) {
        return categories.findSelectionNames(categoryId, costCenterId)
                .map(names -> new Selection(names.getCategoryName(), names.getCostCenterName()));
    }
}
