package com.mall4j.cloud.product.controller;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class ProductControllerRegistrationTest {
    @Test
    void consumerMerchantAndPlatformControllersCanBeRegisteredTogether() {
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(context, false);
            scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
            assertDoesNotThrow(() -> scanner.scan("com.mall4j.cloud.product.controller"));
        }
    }
}
