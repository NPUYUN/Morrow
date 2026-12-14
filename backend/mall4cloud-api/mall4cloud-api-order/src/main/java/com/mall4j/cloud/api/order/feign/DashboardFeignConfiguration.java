package com.mall4j.cloud.api.order.feign;

import feign.Request;
import org.springframework.context.annotation.Bean;

import java.util.concurrent.TimeUnit;

/** Per-client limits for dashboard reads; no write or payment Feign client timeout is changed. */
public class DashboardFeignConfiguration {
    @Bean
    public Request.Options dashboardRequestOptions() {
        return new Request.Options(2, TimeUnit.SECONDS, 3, TimeUnit.SECONDS, true);
    }
}
