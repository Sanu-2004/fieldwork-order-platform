package dev.orderflow.inventory;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.SimpleCacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

@Configuration(proxyBeanMethods = false)
@EnableCaching
class CatalogCache implements CachingConfigurer {
    static final String PRODUCTS = "catalogProducts";
    private static final Logger log = LoggerFactory.getLogger(CatalogCache.class);

    @Bean
    RedisCacheManager cacheManager(RedisConnectionFactory redis, ObjectMapper json) {
        var productSerializer = new Jackson2JsonRedisSerializer<>(json, CatalogController.ProductView.class);
        var configuration = RedisCacheConfiguration.defaultCacheConfig()
                .computePrefixWith(name -> name + "::v3::")
                .entryTtl(Duration.ofMinutes(2)).disableCachingNullValues()
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(productSerializer));
        return RedisCacheManager.builder(redis)
                .withInitialCacheConfigurations(Map.of(PRODUCTS, configuration))
                .disableCreateOnMissingCache()
                .enableStatistics()
                .build();
    }

    @Override
    public SimpleCacheErrorHandler errorHandler() {
        return new SimpleCacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
                log.warn("Catalog cache read failed: {}", exception.toString());
            }

            @Override
            public void handleCachePutError(RuntimeException exception, Cache cache, Object key, Object value) {
                log.warn("Catalog cache write failed: {}", exception.toString());
            }

            @Override
            public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
                log.warn("Catalog cache eviction failed: {}", exception.toString());
            }
        };
    }
}
