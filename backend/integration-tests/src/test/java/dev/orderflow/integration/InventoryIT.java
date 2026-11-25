package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class InventoryIT extends LivePlatform {
    @Test
    void searchesTheCatalogAndEvictsCachedProductsAfterUpdates() throws Exception {
        var product = product(1200, 9);
        String productPath = "/api/products/" + product.path("id").asText();
        String search = "?q=" + product.path("sku").asText();
        String query = search + "&category=DESK&sort=PRICE_HIGH&size=1";
        var matching = get("/api/products" + query, null, 200);

        assertThat(matching.path("totalElements").asLong()).isEqualTo(1);
        assertThat(matching.path("content").get(0).path("imageKey").asText()).isEqualTo("MAT");
        assertThat(get(productPath, null, 200)).isEqualTo(get(productPath, null, 200));

        Map<String, Object> update = Map.of("name", product.path("name").asText(), "description", "Price updated",
                "unitPriceCents", 1699, "active", true, "category", "TECH", "imageKey", "KEYBOARD");
        call("PUT", productPath, admin(), update, null).expect(200);
        assertThat(get(productPath, null, 200).path("unitPriceCents").asLong()).isEqualTo(1699);
        assertThat(get("/api/products" + query, null, 200).path("totalElements").asLong()).isZero();

        var inactive = new java.util.HashMap<>(update);
        inactive.put("active", false);
        call("PUT", productPath, admin(), inactive, null).expect(200);
        get(productPath, null, 404);
        assertThat(get("/api/admin/products" + search + "&status=INACTIVE", admin(), 200)
                .path("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void stockCorrectionsEnforceRolesAndOptimisticPreconditions() throws Exception {
        var product = product(2500, 6);
        var customer = register();
        String path = "/api/products/" + product.path("id").asText() + "/stock";
        get("/api/admin/products", customer.token(), 403);
        call("PATCH", path, customer.token(), Map.of("delta", 1, "expectedAvailable", 6), null).expect(403);

        var adjusted = call("PATCH", path, admin(), Map.of("delta", -2, "expectedAvailable", 6), null).expect(200);
        assertThat(adjusted.path("available").asLong()).isEqualTo(4);
        call("PATCH", path, admin(), Map.of("delta", 2, "expectedAvailable", 6), null).expect(409);
        call("PATCH", path, admin(), Map.of("delta", -5, "expectedAvailable", 4), null).expect(409);
        assertThat(stock(product)).isEqualTo(4);
    }
}
