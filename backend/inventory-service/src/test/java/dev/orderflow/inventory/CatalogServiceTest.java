package dev.orderflow.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.orderflow.common.http.ApiException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class CatalogServiceTest {
    @Mock Products products;
    @Mock ApplicationEventPublisher events;
    private CatalogService catalog;
    private final UUID id = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        catalog = new CatalogService(products, events);
    }

    @Test
    void listsActiveProductsUsingSelectedCategoryAndSort() {
        var page = PageRequest.of(0, 10, Sort.by("unitPriceCents", "id"));
        when(products.findCatalog("ACTIVE", "TECH", "desk", true, page)).thenReturn(new PageImpl<>(List.of()));
        assertThat(catalog.list(0, 10, " desk ", CatalogController.Category.TECH,
                CatalogController.SortOrder.PRICE_LOW, true).content()).isEmpty();
    }

    @Test
    void metadataCanChangeWithoutOverwritingAvailableStock() {
        var product = lockedProduct();
        var input = new CatalogController.UpdateProduct("New name", "New description", 3900L, false,
                CatalogController.Category.LIGHTING, CatalogController.ImageKey.LAMP, null, null);

        var result = catalog.update(id, input);

        assertThat(result.category()).isEqualTo("LIGHTING");
        assertThat(result.imageKey()).isEqualTo("LAMP");
        assertThat(result.active()).isFalse();
        assertThat(product.available).isEqualTo(7);
        verify(events).publishEvent(new CatalogService.CatalogChanged(id, product.sku));
    }

    @Test
    void stockCorrectionRejectsStaleOrNegativeUpdates() {
        var product = lockedProduct();

        assertThatThrownBy(() -> catalog.adjustStock(id, 2, 8L))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> catalog.adjustStock(id, -8, 7L))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(product.available).isEqualTo(7);
    }

    @Test
    void correctionChangesOnlyTheExpectedStock() {
        lockedProduct();
        assertThat(catalog.adjustStock(id, -2, 7L).available()).isEqualTo(5);
    }

    private Product lockedProduct() {
        var product = new Product();
        product.id = id;
        product.sku = "TEST-1";
        product.available = 7;
        when(products.findForUpdate(id)).thenReturn(Optional.of(product));
        return product;
    }
}
