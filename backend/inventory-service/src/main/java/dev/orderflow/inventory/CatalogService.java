package dev.orderflow.inventory;

import dev.orderflow.common.http.ApiException;
import dev.orderflow.common.http.PageResponse;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CatalogService {
    private final Products products;
    private final ApplicationEventPublisher events;

    CatalogService(Products products, ApplicationEventPublisher events) {
        this.products = products;
        this.events = events;
    }

    PageResponse<CatalogController.ListingProduct> list(int page, int size, String search,
                                                     CatalogController.Category category,
                                                     CatalogController.SortOrder order, boolean inStock) {
        var sort = switch (order) {
            case NAME -> Sort.by("name", "id");
            case PRICE_LOW -> Sort.by("unitPriceCents", "id");
            case PRICE_HIGH -> Sort.by(Sort.Direction.DESC, "unitPriceCents", "id");
        };
        var rows = products.findCatalog("ACTIVE", category == null ? "" : category.name(), search.strip(), inStock,
                PageRequest.of(page, size, sort));
        return PageResponse.from(rows, CatalogController.ListingProduct::of);
    }

    PageResponse<CatalogController.InventoryView> adminList(int page, int size, String search,
                                                            CatalogController.ProductStatus status) {
        var rows = products.findCatalog(status.name(), "", search.strip(), false,
                PageRequest.of(page, size, Sort.by("name", "id")));
        return PageResponse.from(rows, CatalogController.InventoryView::of);
    }

    @Cacheable(CatalogCache.PRODUCTS)
    public CatalogController.ProductView get(UUID id) {
        return products.findByIdAndActiveTrue(id).map(CatalogController.ProductView::of)
                .orElseThrow(CatalogService::unknownProduct);
    }

    @Cacheable(cacheNames = CatalogCache.PRODUCTS, key = "'sku:' + #sku")
    public CatalogController.ProductView getBySku(String sku) {
        return products.findBySkuAndActiveTrue(sku).map(CatalogController.ProductView::of)
                .orElseThrow(CatalogService::unknownProduct);
    }

    List<CatalogController.ListingProduct> getBySkus(List<String> skus) {
        return products.findBySkuInAndActiveTrue(skus).stream().map(CatalogController.ListingProduct::of).toList();
    }

    CatalogController.StockView stock(UUID id) {
        var product = products.findByIdAndActiveTrue(id).orElseThrow(CatalogService::unknownProduct);
        return new CatalogController.StockView(id, product.available);
    }

    CatalogController.ProductView create(CatalogController.CreateProduct input) {
        validateSpecifications(input.specifications());
        try {
            return CatalogController.ProductView.of(products.saveAndFlush(new Product(input)));
        } catch (DataIntegrityViolationException exception) {
            throw new ApiException(HttpStatus.CONFLICT, "A product already uses this SKU.");
        }
    }

    @Transactional
    public CatalogController.ProductView update(UUID id, CatalogController.UpdateProduct input) {
        validateSpecifications(input.specifications());
        var product = products.findForUpdate(id).orElseThrow(CatalogService::unknownProduct);
        product.update(input);
        events.publishEvent(new CatalogChanged(id, product.sku));
        return CatalogController.ProductView.of(product);
    }

    @Transactional
    public CatalogController.StockView addStock(UUID id, int quantity) {
        return adjustStock(id, quantity, null);
    }

    @Transactional
    public CatalogController.StockView adjustStock(UUID id, int delta, Long expectedAvailable) {
        if (delta == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Stock adjustment cannot be zero.");
        }
        var product = products.findForUpdate(id).orElseThrow(CatalogService::unknownProduct);
        if (expectedAvailable != null && product.available != expectedAvailable) {
            throw new ApiException(HttpStatus.CONFLICT, "Stock changed. Refresh inventory before adjusting it.");
        }
        long available = Math.addExact(product.available, delta);
        if (available < 0) {
            throw new ApiException(HttpStatus.CONFLICT, "The adjustment would make available stock negative.");
        }
        product.available = available;
        return new CatalogController.StockView(id, product.available);
    }

    List<CatalogController.QuoteProduct> quote(List<UUID> ids) {
        return products.findByIdInAndActiveTrue(ids).stream()
                .map(product -> new CatalogController.QuoteProduct(product.id, product.name,
                        product.unitPriceCents, product.available)).toList();
    }

    private static void validateSpecifications(List<CatalogController.Specification> specifications) {
        if (specifications != null && specifications.stream().map(CatalogController.Specification::label)
                .map(label -> label.toLowerCase(Locale.ROOT)).distinct().count() != specifications.size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Each specification needs a unique label.");
        }
    }

    private static ApiException unknownProduct() {
        return new ApiException(HttpStatus.NOT_FOUND, "Product not found.");
    }

    record CatalogChanged(UUID productId, String sku) {}
}
