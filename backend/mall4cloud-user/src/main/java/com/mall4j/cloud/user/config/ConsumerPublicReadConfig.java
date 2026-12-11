package com.mall4j.cloud.user.config;

import com.mall4j.cloud.common.security.adapter.AuthConfigAdapter;
import com.mall4j.cloud.common.security.adapter.DefaultAuthConfigAdapter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.util.*;

@Configuration
public class ConsumerPublicReadConfig {
    @Bean @org.springframework.context.annotation.Primary public AuthConfigAdapter consumerPublicReadAuth() {
        return new DefaultAuthConfigAdapter() {
            @Override public List<String> excludePathPatterns(String... paths) {
                List<String> result=new ArrayList<>(super.excludePathPatterns(paths));
                result.add("/area/list_by_pid");
                // AuthFilter checks the internal secret and socket peer before these exact routes.
                // Trusted MQ settlement has no browser session, even after its original token expires.
                for (String operation : List.of("preview", "reserve", "transfer-reservation", "replacement-preview", "replacement-reserve", "confirm-paid", "release-unpaid",
                        "grant", "review-reward", "query-result", "refunds/apply", "refunds/query-result")) {
                    result.add("/feign/points/" + operation);
                }
                return result;
            }
        };
    }
}
