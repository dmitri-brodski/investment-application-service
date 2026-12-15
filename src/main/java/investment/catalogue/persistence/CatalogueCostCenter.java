package investment.catalogue.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "cost_centers")
class CatalogueCostCenter {
    @Id
    UUID id;

    @Column(nullable = false, length = 120)
    String name;

    protected CatalogueCostCenter() {}
}
