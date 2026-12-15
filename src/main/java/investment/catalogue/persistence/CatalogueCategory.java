package investment.catalogue.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "categories")
class CatalogueCategory {
    @Id
    UUID id;

    @Column(nullable = false, length = 120)
    String name;

    @ManyToMany
    @JoinTable(
            name = "category_cost_centers",
            joinColumns = @JoinColumn(name = "category_id"),
            inverseJoinColumns = @JoinColumn(name = "cost_center_id"))
    @OrderBy("name ASC, id ASC")
    List<CatalogueCostCenter> costCenters;

    protected CatalogueCategory() {}
}
