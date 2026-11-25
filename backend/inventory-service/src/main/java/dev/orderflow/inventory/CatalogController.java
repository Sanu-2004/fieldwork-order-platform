package dev.orderflow.inventory;

import dev.orderflow.common.http.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CatalogController {
    private final CatalogService catalog;

    CatalogController(CatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/api/products")
    PageResponse<ListingProduct> list(@RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                                   @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
                                   @RequestParam(defaultValue = "") @Size(max = 100) String q,
                                   @RequestParam(required = false) Category category,
                                   @RequestParam(defaultValue = "NAME") SortOrder sort,
                                   @RequestParam(defaultValue = "false") boolean inStock) {
        return catalog.list(page, size, q, category, sort, inStock);
    }

    @GetMapping("/api/admin/products")
    @PreAuthorize("hasRole('ADMIN')")
    PageResponse<InventoryView> adminList(@RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                                         @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
                                         @RequestParam(defaultValue = "") @Size(max = 100) String q,
                                         @RequestParam(defaultValue = "ALL") ProductStatus status) {
        return catalog.adminList(page, size, q, status);
    }

    @GetMapping("/api/products/{id}")
    ProductView get(@PathVariable UUID id) {
        return catalog.get(id);
    }

    @GetMapping("/api/products/by-sku/{sku}")
    ProductView getBySku(@PathVariable @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{0,59}") String sku) {
        return catalog.getBySku(sku.toUpperCase(Locale.ROOT));
    }

    @GetMapping("/api/products/by-skus")
    List<ListingProduct> getBySkus(@RequestParam @Size(min = 1, max = 30)
                                  List<@Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{0,59}") String> sku) {
        return catalog.getBySkus(sku.stream().map(value -> value.toUpperCase(Locale.ROOT)).distinct().toList());
    }

    @GetMapping("/api/products/{id}/stock")
    StockView stock(@PathVariable UUID id) {
        return catalog.stock(id);
    }

    @PostMapping("/api/products")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    ProductView create(@Valid @RequestBody CreateProduct input) {
        return catalog.create(input);
    }

    @PutMapping("/api/products/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    ProductView update(@PathVariable UUID id, @Valid @RequestBody UpdateProduct input) {
        return catalog.update(id, input);
    }

    @PostMapping("/api/products/{id}/stock")
    @PreAuthorize("hasRole('ADMIN')")
    StockView addStock(@PathVariable UUID id, @Valid @RequestBody StockAdjustment input) {
        return catalog.addStock(id, input.quantity());
    }

    @PatchMapping("/api/products/{id}/stock")
    @PreAuthorize("hasRole('ADMIN')")
    StockView adjustStock(@PathVariable UUID id, @Valid @RequestBody StockCorrection input) {
        return catalog.adjustStock(id, input.delta(), input.expectedAvailable());
    }

    @PostMapping("/internal/catalog/quote")
    List<QuoteProduct> quote(@Valid @RequestBody QuoteRequest input) {
        return catalog.quote(input.productIds());
    }

    record CreateProduct(@NotNull @Pattern(regexp = "[A-Z0-9][A-Z0-9_-]{0,59}") String sku,
                         @NotBlank @Size(max = 160) String name,
                         @NotNull @Size(max = 1000) String description,
                         @NotNull @Min(1) @Max(100_000_000) Long unitPriceCents,
                         @NotNull @Min(0) @Max(1_000_000) Integer initialStock,
                         Category category, ImageKey imageKey,
                         @Size(max = 8) List<@NotBlank @Size(max = 120) String> highlights,
                         @Size(max = 12) List<@NotNull @Valid Specification> specifications) {}

    record UpdateProduct(@NotBlank @Size(max = 160) String name,
                         @NotNull @Size(max = 1000) String description,
                         @NotNull @Min(1) @Max(100_000_000) Long unitPriceCents,
                         @NotNull Boolean active, Category category, ImageKey imageKey,
                         @Size(max = 8) List<@NotBlank @Size(max = 120) String> highlights,
                         @Size(max = 12) List<@NotNull @Valid Specification> specifications) {}

    record Specification(@NotBlank @Size(max = 48) String label, @NotBlank @Size(max = 120) String value) {
        Specification {
            label = label == null ? null : label.strip();
            value = value == null ? null : value.strip();
        }
    }

    record StockAdjustment(@Min(1) @Max(1_000_000) int quantity) {}
    record StockCorrection(@NotNull @Min(-1_000_000) @Max(1_000_000) Integer delta,
                           @NotNull @Min(0) Long expectedAvailable) {}
    record QuoteRequest(@NotNull @Size(min = 1, max = 20) List<@NotNull UUID> productIds) {}

    enum Category { DESK, TECH, STATIONERY, LIGHTING, OTHER }
    enum ImageKey {
        KEYBOARD, MAT, MOUSE, NOTEBOOK, STAND, LAMP, NONE, RISER, TRAY, CABLE, COASTER, PEN, TASK_LAMP,
        HUB, SPEAKER, HEADPHONES, PLANNER, TIMER, ORGANIZER
    }
    enum ProductStatus { ALL, ACTIVE, INACTIVE }
    enum SortOrder { NAME, PRICE_LOW, PRICE_HIGH }

    record ProductView(UUID id, String sku, String name, String description, long unitPriceCents, boolean active,
                       String category, String imageKey, List<String> highlights, List<Specification> specifications) {
        static ProductView of(Product product) {
            return new ProductView(product.id, product.sku, product.name, product.description,
                    product.unitPriceCents, product.active, product.category, product.imageKey,
                    product.highlights, product.specifications);
        }
    }

    record InventoryView(ProductView product, long available) {
        static InventoryView of(Product product) {
            return new InventoryView(ProductView.of(product), product.available);
        }
    }

    record ListingProduct(UUID id, String sku, String name, String description, long unitPriceCents, boolean active,
                          String category, String imageKey, boolean inStock) {
        static ListingProduct of(Product product) {
            return new ListingProduct(product.id, product.sku, product.name, product.description,
                    product.unitPriceCents, product.active, product.category, product.imageKey, product.available > 0);
        }
    }

    record StockView(UUID productId, long available) {}
    record QuoteProduct(UUID id, String name, long unitPriceCents, long available) {}
}
