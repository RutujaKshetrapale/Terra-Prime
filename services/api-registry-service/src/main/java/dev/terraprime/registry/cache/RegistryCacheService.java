package dev.terraprime.registry.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Tenant-isolated Redis cache for high-read API Registry lookups
 * (service detail views, API summaries, immutable version metadata, and endpoint summaries).
 * Authorization decisions are NEVER cached here.
 */
@Service
public class RegistryCacheService {

    private static final Logger log = LoggerFactory.getLogger(RegistryCacheService.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final Duration ttl;

    public RegistryCacheService(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper,
            @Value("${app.registry.cache.enabled:true}") boolean enabled,
            @Value("${app.registry.cache.ttl-seconds:300}") long ttlSeconds) {
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.objectMapper = objectMapper;
        this.enabled = enabled && this.redisTemplate != null;
        this.ttl = Duration.ofSeconds(Math.max(ttlSeconds, 10));
    }

    public <T> T getOrCompute(String cacheKey, TypeReference<T> typeRef, Supplier<T> loader) {
        if (!enabled) {
            return loader.get();
        }
        Optional<T> cached = readValue(cacheKey, typeRef);
        if (cached.isPresent()) {
            return cached.get();
        }
        T computed = loader.get();
        if (computed != null) {
            writeValue(cacheKey, computed);
        }
        return computed;
    }

    public String serviceKey(UUID tenantId, UUID serviceId) {
        return String.format("tp:registry:%s:svc:%s:%s",
                tenantId, epoch(tenantId, "svc"), serviceId);
    }

    public String apiKey(UUID tenantId, UUID apiId) {
        return String.format("tp:registry:%s:api:%s:%s",
                tenantId, epoch(tenantId, "api"), apiId);
    }

    public String versionKey(UUID tenantId, UUID apiId, UUID versionId) {
        return String.format("tp:registry:%s:ver:%s:%s:%s",
                tenantId, apiId, epoch(tenantId, "api"), versionId);
    }

    public String endpointsKey(
            UUID tenantId,
            UUID apiId,
            UUID versionId,
            String search,
            String method,
            Boolean deprecated,
            int page,
            int size) {
        return String.format("tp:registry:%s:ep:%s:%s:%s:%s:%s:%d:%d",
                tenantId,
                apiId,
                versionId,
                sanitizeSegment(search),
                sanitizeSegment(method),
                deprecated == null ? "all" : deprecated.toString(),
                page,
                size);
    }

    public void invalidateService(UUID tenantId) {
        bumpEpoch(tenantId, "svc");
    }

    public void invalidateApi(UUID tenantId) {
        bumpEpoch(tenantId, "api");
    }

    private String epoch(UUID tenantId, String domain) {
        if (!enabled) {
            return "0";
        }
        try {
            String value = redisTemplate.opsForValue().get(epochKey(tenantId, domain));
            return (value != null && !value.isBlank()) ? value : "0";
        } catch (Exception ex) {
            log.debug("Redis epoch read bypassed: {}", ex.getMessage());
            return "0";
        }
    }

    private void bumpEpoch(UUID tenantId, String domain) {
        if (!enabled) {
            return;
        }
        try {
            String key = epochKey(tenantId, domain);
            redisTemplate.opsForValue().increment(key);
            redisTemplate.expire(key, Duration.ofDays(7));
        } catch (Exception ex) {
            log.debug("Redis epoch invalidation failed cleanly: {}", ex.getMessage());
        }
    }

    private String epochKey(UUID tenantId, String domain) {
        return String.format("tp:registry:%s:epoch:%s", tenantId, domain);
    }

    private <T> Optional<T> readValue(String key, TypeReference<T> typeRef) {
        try {
            String raw = redisTemplate.opsForValue().get(key);
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(raw, typeRef));
        } catch (Exception ex) {
            log.debug("Redis cache miss/deserialize error for key {}: {}", key, ex.getMessage());
            return Optional.empty();
        }
    }

    private void writeValue(String key, Object value) {
        try {
            String serialized = objectMapper.writeValueAsString(value);
            redisTemplate.opsForValue().set(key, serialized, ttl);
        } catch (Exception ex) {
            log.debug("Redis cache write skipped for key {}: {}", key, ex.getMessage());
        }
    }

    private String sanitizeSegment(String value) {
        if (value == null || value.isBlank()) {
            return "_";
        }
        return value.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
