package com.billingengine.auth.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApiKeyHasherTest {

    @Test
    void generatedKeysHavePrefixAndConsistentSha256Hash() {
        ApiKeyHasher.GeneratedKey k1 = ApiKeyHasher.generate();
        ApiKeyHasher.GeneratedKey k2 = ApiKeyHasher.generate();

        assertThat(k1.rawKey()).startsWith(k1.prefix() + "_");
        assertThat(k1.prefix()).startsWith("be_live_");
        assertThat(k1.keyHash()).hasSize(64);
        assertThat(ApiKeyHasher.sha256(k1.rawKey())).isEqualTo(k1.keyHash());
        assertThat(k1.rawKey()).isNotEqualTo(k2.rawKey());
        assertThat(k1.keyHash()).isNotEqualTo(k2.keyHash());
    }
}
