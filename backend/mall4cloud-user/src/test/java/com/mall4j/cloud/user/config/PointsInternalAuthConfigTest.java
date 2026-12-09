package com.mall4j.cloud.user.config;

import com.mall4j.cloud.api.auth.feign.TokenFeignClient;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.handler.HttpHandler;
import com.mall4j.cloud.common.security.filter.AuthFilter;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.mockito.Mockito.*;

class PointsInternalAuthConfigTest {
    private AuthFilter filter;
    private TokenFeignClient tokens;
    private PermissionFeignClient permissions;

    @BeforeEach void filter() {
        filter = new AuthFilter();
        tokens = mock(TokenFeignClient.class);
        permissions = mock(PermissionFeignClient.class);
        FeignInsideAuthConfig inside = new FeignInsideAuthConfig();
        inside.setKey("X-Internal-Auth");
        inside.setSecret("synthetic-points-test-secret");
        inside.setIps(List.of("127.0.0.1"));
        ReflectionTestUtils.setField(filter, "tokenFeignClient", tokens);
        ReflectionTestUtils.setField(filter, "permissionFeignClient", permissions);
        ReflectionTestUtils.setField(filter, "httpHandler", mock(HttpHandler.class));
        ReflectionTestUtils.setField(filter, "feignInsideAuthConfig", inside);
        ReflectionTestUtils.setField(filter, "authConfigAdapter", new ConsumerPublicReadConfig().consumerPublicReadAuth());
    }

    @Test void backgroundPointsOperationsNeedInsideCredentialsButNoBrowserSession() throws Exception {
        for (String operation : List.of("preview", "reserve", "confirm-paid", "release-unpaid",
                "grant", "review-reward", "query-result", "refunds/apply", "refunds/query-result")) {
            MockHttpServletRequest request = request("/feign/points/" + operation, "synthetic-points-test-secret", "127.0.0.1");
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, new MockHttpServletResponse(), chain);

            verify(chain).doFilter(eq(request), any());
        }
        verifyNoInteractions(tokens, permissions);
    }

    @Test void missingWrongOrForeignPeerCredentialsNeverReachPointsOperations() throws Exception {
        for (MockHttpServletRequest request : List.of(
                request("/feign/points/confirm-paid", null, "127.0.0.1"),
                request("/feign/points/confirm-paid", "wrong", "127.0.0.1"),
                request("/feign/points/confirm-paid", "synthetic-points-test-secret", "203.0.113.10"),
                request("/feign/points/refunds/apply", null, "127.0.0.1"),
                request("/feign/points/refunds/query-result", "synthetic-points-test-secret", "203.0.113.10"))) {
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, new MockHttpServletResponse(), chain);

            verifyNoInteractions(chain);
        }
        verifyNoInteractions(tokens, permissions);
    }

    @Test void theExemptionDoesNotCoverUnknownPointsPathsOrPublicAdministration() throws Exception {
        for (String path : List.of("/feign/points/rewrite", "/feign/points/confirm-paid/extra", "/feign/points/refunds/rewrite", "/feign/points/refunds/apply/extra", "/p/points/adjustments")) {
            MockHttpServletRequest request = request(path, "synthetic-points-test-secret", "127.0.0.1");
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, new MockHttpServletResponse(), chain);

            verifyNoInteractions(chain);
        }
        verifyNoInteractions(tokens, permissions);
    }

    private MockHttpServletRequest request(String path, String secret, String peer) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(peer);
        if (secret != null) request.addHeader("X-Internal-Auth", secret);
        return request;
    }
}
