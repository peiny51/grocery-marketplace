package com.marketplace;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class MarketplaceApplication {
    /** Starts the local marketplace API and applies pending Flyway migrations. */
    public static void main(String[] args) {
        SpringApplication.run(MarketplaceApplication.class, args);
    }
}
