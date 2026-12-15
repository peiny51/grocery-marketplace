package com.marketplace.support;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class TestDatabaseGuardTest {
    /** Permits the dedicated test connection without requiring a running database. */
    @Test
    void acceptsTestDatabaseAndRole() {
        assertThatCode(() -> TestDatabaseGuard.validate(
                "jdbc:postgresql://127.0.0.1:5432/marketplace_test", "marketplace_test"))
                .doesNotThrowAnyException();
    }

    /** Rejects development databases and privileged or development accounts before migration. */
    @Test
    void rejectsDevelopmentTargets() {
        assertThatThrownBy(() -> TestDatabaseGuard.validate(
                "jdbc:postgresql://127.0.0.1:5432/marketplace", "marketplace_test"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TestDatabaseGuard.validate(
                "jdbc:postgresql://127.0.0.1:5432/marketplace_test", "marketplace"))
                .isInstanceOf(IllegalStateException.class);
    }

    /** Rejects JDBC query parameters that could override the declared connection identity. */
    @Test
    void rejectsConnectionOverrides() {
        assertThatThrownBy(() -> TestDatabaseGuard.validate(
                "jdbc:postgresql://127.0.0.1:5432/marketplace_test?user=marketplace", "marketplace_test"))
                .isInstanceOf(IllegalStateException.class);
    }
}
