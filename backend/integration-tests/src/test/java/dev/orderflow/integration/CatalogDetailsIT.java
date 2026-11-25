package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.Test;

class CatalogDetailsIT extends LivePlatform {
    @Test
    void productLookupUsesStableSkuAndAdminChangesEvictItsCachedDetails() throws Exception {
        var initial = product(2200, 2);
        String id = initial.path("id").asText();
        String sku = initial.path("sku").asText();
        String path = "/api/products/by-sku/" + sku.toLowerCase(Locale.ROOT);
        assertThat(get(path, null, 200).path("id").asText()).isEqualTo(id);
        get(path, null, 200);

        var changes = Map.<String, Object>of("name", "Revised product", "description", "A revised test item",
                "unitPriceCents", 2599, "active", true,
                "highlights", List.of("Compact profile", "Solid wood"),
                "specifications", List.of(Map.of("label", "Material", "value", "Walnut")));
        call("PUT", "/api/products/" + id, admin(), changes, null).expect(200);
        var revised = get(path, null, 200);
        assertThat(revised.path("name").asText()).isEqualTo("Revised product");
        assertThat(revised.path("highlights").get(0).asText()).isEqualTo("Compact profile");
        assertThat(revised.path("specifications").get(0).path("value").asText()).isEqualTo("Walnut");

        var hidden = new java.util.HashMap<>(changes);
        hidden.put("active", false);
        call("PUT", "/api/products/" + id, admin(), hidden, null).expect(200);
        get(path, null, 404);
        get("/api/products/by-sku/DOES-NOT-EXIST", null, 404);
    }

    @Test
    void catalogCanExcludeOutOfStockProductsUsingCurrentInventory() throws Exception {
        var empty = product(1000, 0);
        String query = "?q=" + empty.path("sku").asText();
        assertThat(get("/api/products" + query, null, 200).path("totalElements").asLong()).isEqualTo(1);
        assertThat(get("/api/products" + query + "&inStock=true", null, 200).path("totalElements").asLong()).isZero();
        var saved = get("/api/products/by-skus?sku=" + empty.path("sku").asText() + ",DOES-NOT-EXIST", null, 200);
        assertThat(saved.size()).isEqualTo(1);
        assertThat(saved.get(0).path("inStock").asBoolean()).isFalse();
        post("/api/products/" + empty.path("id").asText() + "/stock", admin(), Map.of("quantity", 1), 200);
        assertThat(get("/api/products" + query + "&inStock=true", null, 200).path("totalElements").asLong()).isEqualTo(1);
    }
}
