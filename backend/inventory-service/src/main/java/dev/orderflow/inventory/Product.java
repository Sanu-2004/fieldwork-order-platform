package dev.orderflow.inventory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "products")
class Product {
    @Id
    UUID id;
    @Column(nullable = false, length = 60, updatable = false)
    String sku;
    @Column(nullable = false, length = 160)
    String name;
    @Column(nullable = false, length = 1000)
    String description;
    @Column(nullable = false)
    long unitPriceCents;
    @Column(nullable = false)
    long available;
    @Column(nullable = false)
    boolean active;
    @Column(nullable = false, length = 24)
    String category;
    @Column(nullable = false, length = 24)
    String imageKey;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    List<String> highlights = List.of();
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    List<CatalogController.Specification> specifications = List.of();

    protected Product() {}

    Product(CatalogController.CreateProduct input) {
        id = UUID.randomUUID();
        sku = input.sku();
        name = input.name().strip();
        description = input.description().strip();
        unitPriceCents = input.unitPriceCents();
        available = input.initialStock();
        active = true;
        category = (input.category() == null ? CatalogController.Category.OTHER : input.category()).name();
        imageKey = (input.imageKey() == null ? CatalogController.ImageKey.NONE : input.imageKey()).name();
        describe(input.highlights(), input.specifications());
    }

    void update(CatalogController.UpdateProduct input) {
        name = input.name().strip();
        description = input.description().strip();
        unitPriceCents = input.unitPriceCents();
        active = input.active();
        if (input.category() != null) {
            category = input.category().name();
        }
        if (input.imageKey() != null) {
            imageKey = input.imageKey().name();
        }
        describe(input.highlights(), input.specifications());
    }

    private void describe(List<String> highlights, List<CatalogController.Specification> specifications) {
        if (highlights != null) {
            this.highlights = highlights.stream().map(String::strip).toList();
        }
        if (specifications != null) {
            this.specifications = List.copyOf(specifications);
        }
    }
}
