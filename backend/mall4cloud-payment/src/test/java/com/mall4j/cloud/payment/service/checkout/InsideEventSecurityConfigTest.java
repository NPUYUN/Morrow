package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.config.InsideEventSecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.util.AntPathMatcher;
import static org.junit.jupiter.api.Assertions.*;

class InsideEventSecurityConfigTest {
    @Test void onlyTheTwoHmacVerifiedEventHandlersAreExemptFromBrowserSessions() {
        var rules=new InsideEventSecurityConfig().paymentInsideEventAuth().excludePathPatterns();
        var paths=new AntPathMatcher();
        for(String allowed:new String[]{"/inside/events/payment","/inside/events/refund"})
            assertTrue(rules.stream().anyMatch(rule->paths.match(rule,allowed)));
        for(String denied:new String[]{"/inside/events","/inside/events/refund/extra","/inside/events/arbitrary","/a/refunds/123","/m/refunds/123/retry"})
            assertFalse(rules.stream().anyMatch(rule->paths.match(rule,denied)));
    }
}
