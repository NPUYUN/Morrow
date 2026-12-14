package com.mall4j.cloud.api.product.feign;

import feign.Request;
import org.springframework.context.annotation.Bean;

import java.util.concurrent.TimeUnit;

/** Bounded timeout for the read-only product dashboard client. */
public class ProductDashboardFeignConfiguration {
    @Bean
    public Request.Options dashboardRequestOptions() {
        return new Request.Options(2, TimeUnit.SECONDS, 3, TimeUnit.SECONDS, true);
    }
}
