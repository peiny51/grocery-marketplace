package com.marketplace.search.service;

import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "marketplace.search.sync-enabled", havingValue = "true", matchIfMissing = true)
public class CatalogSearchScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogSearchScheduler.class);
    private final CatalogIndexSync index;
    private boolean unavailable;

    /** Receives the transactional index worker. */
    public CatalogSearchScheduler(CatalogIndexSync index) {
        this.index = index;
    }

    /** Retries durable index updates and logs the first failure and later recovery. */
    @Scheduled(fixedDelayString = "${marketplace.search.sync-delay:3000}")
    public void synchronize() {
        try {
            index.sync();
            if (unavailable) LOG.info("Catalog search synchronization resumed.");
            unavailable = false;
        } catch (IOException | RuntimeException exception) {
            if (!unavailable) LOG.warn("Catalog search synchronization will retry: {}", exception.getMessage());
            unavailable = true;
        }
    }
}
