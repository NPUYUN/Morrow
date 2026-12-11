package com.mall4j.cloud.multishop.config;

import com.mall4j.cloud.common.security.adapter.AuthConfigAdapter;
import com.mall4j.cloud.common.security.adapter.DefaultAuthConfigAdapter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.util.ArrayList;
import java.util.List;

@Configuration
public class MarketingCouponInsideAuthConfig {
    @Bean @Primary
    public AuthConfigAdapter marketingCouponInsideAuth() {
        return new DefaultAuthConfigAdapter() {
            @Override public List<String> excludePathPatterns(String... paths) {
                List<String> result = new ArrayList<>(super.excludePathPatterns(paths));
                // AuthFilter still verifies the internal secret/socket before this
                // session exemption. CouponFeignClient registers POST handlers only.
                for (String operation : List.of("claim", "mine", "eligibility", "preview", "reserve", "transfer-reservation", "replacement-preview", "replacement-reserve",
                        "confirm-paid", "release-unpaid", "query-result", "admin/page",
                        "admin/detail", "admin/create", "admin/update", "admin/delete",
                        "admin/publish", "admin/disable", "refunds/apply", "refunds/query-result")) {
                    result.add("/feign/marketing/coupons/" + operation);
                }
                return result;
            }
        };
    }
}
