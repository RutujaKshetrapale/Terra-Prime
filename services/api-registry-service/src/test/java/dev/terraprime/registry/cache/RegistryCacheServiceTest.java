package dev.terraprime.registry.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RegistryCacheServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void enforcesTenantPrefixedKeysAndEpochInvalidationOnMutations() {
        Map<String, String> backingStore = new ConcurrentHashMap<>();
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(valueOps.get(anyString())).thenAnswer(inv -> backingStore.get(inv.<String>getArgument(0)));
        doAnswer(inv -> {
            backingStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(valueOps.increment(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            long next = Long.parseLong(backingStore.getOrDefault(key, "0")) + 1L;
            backingStore.put(key, String.valueOf(next));
            return next;
        });

        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redisTemplate);

        RegistryCacheService cache = new RegistryCacheService(provider, new ObjectMapper(), true, 300);

        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID sharedResourceId = UUID.randomUUID();

        String keyA = cache.serviceKey(tenantA, sharedResourceId);
        String keyB = cache.serviceKey(tenantB, sharedResourceId);
        assertThat(keyA).startsWith("tp:registry:" + tenantA + ":");
        assertThat(keyB).startsWith("tp:registry:" + tenantB + ":");
        assertThat(keyA).isNotEqualTo(keyB);

        AtomicInteger dbLoads = new AtomicInteger();
        String first = cache.getOrCompute(keyA, new TypeReference<>() {}, () -> {
            dbLoads.incrementAndGet();
            return "tenant-a-value-v1";
        });
        String cachedHit = cache.getOrCompute(keyA, new TypeReference<>() {}, () -> {
            dbLoads.incrementAndGet();
            return "should-not-hit-db";
        });
        assertThat(first).isEqualTo("tenant-a-value-v1");
        assertThat(cachedHit).isEqualTo("tenant-a-value-v1");
        assertThat(dbLoads.get()).isEqualTo(1);

        // Tenant B cache miss even for identical resource UUID
        String valueB = cache.getOrCompute(keyB, new TypeReference<>() {}, () -> "tenant-b-value");
        assertThat(valueB).isEqualTo("tenant-b-value");

        // Invalidate Tenant A services -> bumps Tenant A epoch only
        cache.invalidateService(tenantA);
        String invalidatedKeyA = cache.serviceKey(tenantA, sharedResourceId);
        assertThat(invalidatedKeyA).isNotEqualTo(keyA);

        String afterMutationA = cache.getOrCompute(invalidatedKeyA, new TypeReference<>() {}, () -> {
            dbLoads.incrementAndGet();
            return "tenant-a-value-v2";
        });
        assertThat(afterMutationA).isEqualTo("tenant-a-value-v2");
        assertThat(dbLoads.get()).isEqualTo(2);
    }
}
