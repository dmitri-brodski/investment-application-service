package investment.catalogue.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface CatalogueCategoryRepository extends Repository<CatalogueCategory, UUID> {
    @Query("""
            select category from CatalogueCategory category
            left join fetch category.costCenters
            order by category.name, category.id
            """)
    List<CatalogueCategory> findAvailableCategories();

    @Query("""
            select category.name as categoryName, center.name as costCenterName
            from CatalogueCategory category join category.costCenters center
            where category.id = :categoryId and center.id = :costCenterId
            """)
    Optional<SelectionNames> findSelectionNames(
            @Param("categoryId") UUID categoryId, @Param("costCenterId") UUID costCenterId);

    interface SelectionNames {
        String getCategoryName();

        String getCostCenterName();
    }
}
