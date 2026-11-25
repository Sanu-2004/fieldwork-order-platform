package dev.orderflow.inventory;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class CatalogInvalidation {
    @TransactionalEventListener
    @Caching(evict = {
            @CacheEvict(cacheNames = CatalogCache.PRODUCTS, key = "#event.productId()"),
            @CacheEvict(cacheNames = CatalogCache.PRODUCTS, key = "'sku:' + #event.sku()")
    })
    public void evict(CatalogService.CatalogChanged event) {
    }
}
