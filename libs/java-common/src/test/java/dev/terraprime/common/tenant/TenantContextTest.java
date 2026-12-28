package dev.terraprime.common.tenant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TenantContextTest {

    @Test
    void scopeRestoresAndClearsTenantContext() {
        assertThat(TenantContext.getTenantId()).isEmpty();

        try (TenantContext.Scope outer = TenantContext.openScope("tenant-a")) {
            assertThat(TenantContext.getTenantId()).contains("tenant-a");
            try (TenantContext.Scope inner = TenantContext.openScope("tenant-b")) {
                assertThat(TenantContext.getTenantId()).contains("tenant-b");
            }
            assertThat(TenantContext.getTenantId()).contains("tenant-a");
        }

        assertThat(TenantContext.getTenantId()).isEmpty();
    }
}
