package com.marketplace.support;

import java.net.URI;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/** Rejects unsafe test connections before datasource creation or Flyway migration. */
public class TestDatabaseGuard implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    /** Checks resolved test settings before Spring creates any database beans. */
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        validate(context.getEnvironment().getRequiredProperty("spring.datasource.url"),
                context.getEnvironment().getRequiredProperty("spring.datasource.username"));
    }

    /** Allows only the dedicated test database and role, with no URL property overrides. */
    static void validate(String url, String username) {
        if (!url.startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException("Tests require a dedicated PostgreSQL connection.");
        }
        URI uri = URI.create(url.substring("jdbc:".length()));
        if (!"/marketplace_test".equals(uri.getPath()) || !"marketplace_test".equals(username)
                || uri.getQuery() != null || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalStateException("Tests require database and role marketplace_test without URL overrides.");
        }
    }
}
