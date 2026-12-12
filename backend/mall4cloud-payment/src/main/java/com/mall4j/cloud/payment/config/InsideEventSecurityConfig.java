package com.mall4j.cloud.payment.config;

import com.mall4j.cloud.common.security.adapter.AuthConfigAdapter;
import com.mall4j.cloud.common.security.adapter.DefaultAuthConfigAdapter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import java.util.ArrayList;
import java.util.List;

/** Only normalized event handlers own this boundary; they require HMAC, time and nonce verification. */
@Configuration
public class InsideEventSecurityConfig {
    @Bean @Primary
    public AuthConfigAdapter paymentInsideEventAuth() {
        return new DefaultAuthConfigAdapter() {
            @Override public List<String> excludePathPatterns(String... paths) {
                var result=new ArrayList<>(super.excludePathPatterns(paths));
                result.add("/inside/events/payment");result.add("/inside/events/refund");return result;
            }
        };
    }
}
