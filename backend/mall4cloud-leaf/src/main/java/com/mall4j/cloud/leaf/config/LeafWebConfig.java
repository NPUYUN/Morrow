package com.mall4j.cloud.leaf.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class LeafWebConfig implements WebMvcConfigurer {
    private final LeafInsideAuthInterceptor inside;

    public LeafWebConfig(LeafInsideAuthInterceptor inside) {
        this.inside = inside;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(inside).addPathPatterns("/feign/**");
    }
}
