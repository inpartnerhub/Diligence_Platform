package com.inpartnerhub.diligence.shared.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Configuration;

/**
 * Turns on Spring's cache abstraction; the store is Redis ({@code spring.cache.type: redis}, TTL
 * {@code spring.cache.redis.time-to-live}), shared by every replica so an eviction reaches all of them. Only
 * reference data that is identical for every caller and not protected by row-level security is cached (issue #60);
 * cached values must be {@link java.io.Serializable}.
 */
@Configuration(proxyBeanMethods = false)
@EnableCaching
class CachingConfiguration implements CachingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(CachingConfiguration.class);

    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
                log.warn("Cache get failed (cache={}, key={}): {}", cacheName(cache), key, exception.getMessage());
            }

            @Override
            public void handleCachePutError(RuntimeException exception, Cache cache, Object key, Object value) {
                log.warn("Cache put failed (cache={}, key={}): {}", cacheName(cache), key, exception.getMessage());
            }

            @Override
            public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
                log.warn("Cache evict failed (cache={}, key={}): {}", cacheName(cache), key, exception.getMessage());
            }

            @Override
            public void handleCacheClearError(RuntimeException exception, Cache cache) {
                log.warn("Cache clear failed (cache={}): {}", cacheName(cache), exception.getMessage());
            }
        };
    }

    private static String cacheName(Cache cache) {
        return cache == null ? "unknown" : cache.getName();
    }
}
