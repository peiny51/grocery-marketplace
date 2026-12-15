package com.marketplace.product.bestsellers;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.data.redis.RedisConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class BestSellerRedisConfiguration {
    /** Connects the ranking cache and refresh lock to the application's Redis on first use. */
    @Bean(destroyMethod = "shutdown")
    public RedissonClient bestSellerRedis(RedisConnectionDetails details, @Value("${spring.data.redis.url}") String url) {
        var redis = details.getStandalone();
        var config = new Config();
        config.setLazyInitialization(true);
        config.useSingleServer()
                .setAddress((url.startsWith("rediss:") ? "rediss://" : "redis://") + redis.getHost() + ":" + redis.getPort())
                .setDatabase(redis.getDatabase())
                .setUsername(details.getUsername())
                .setPassword(details.getPassword())
                .setConnectTimeout(500)
                .setTimeout(500)
                .setRetryAttempts(0)
                .setConnectionMinimumIdleSize(1)
                .setConnectionPoolSize(4);
        return Redisson.create(config);
    }
}
