package com.mall4j.cloud.multishop.config;

import com.mall4j.cloud.api.auth.feign.TokenFeignClient;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.handler.HttpHandler;
import com.mall4j.cloud.common.security.filter.AuthFilter;
import com.mall4j.cloud.multishop.feign.CouponFeignController;
import com.mall4j.cloud.multishop.service.MarketingCouponService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MarketingCouponInsideAuthConfigTest {
    private static final String SECRET="synthetic-coupon-test-secret";
    private static final List<String> OPERATIONS=List.of("claim","mine","preview","reserve","confirm-paid",
            "release-unpaid","query-result","admin/page","admin/detail","admin/create","admin/update",
            "admin/delete","admin/publish","admin/disable","refunds/apply","refunds/query-result");
    private AuthFilter filter;
    private TokenFeignClient tokens;
    private PermissionFeignClient permissions;
    private HttpHandler handler;

    @BeforeEach void setup() {
        filter=new AuthFilter();tokens=mock(TokenFeignClient.class);permissions=mock(PermissionFeignClient.class);handler=mock(HttpHandler.class);
        FeignInsideAuthConfig inside=new FeignInsideAuthConfig();inside.setKey("X-Internal-Auth");inside.setSecret(SECRET);inside.setIps(List.of("127.0.0.1"));
        ReflectionTestUtils.setField(filter,"authConfigAdapter",new MarketingCouponInsideAuthConfig().marketingCouponInsideAuth());
        ReflectionTestUtils.setField(filter,"tokenFeignClient",tokens);ReflectionTestUtils.setField(filter,"permissionFeignClient",permissions);
        ReflectionTestUtils.setField(filter,"httpHandler",handler);ReflectionTestUtils.setField(filter,"feignInsideAuthConfig",inside);
    }

    @Test void everyRegisteredInsidePostRequiresSecretAndPeerButNoBrowserSession() throws Exception {
        for(String operation:OPERATIONS) {
            var request=request("/feign/marketing/coupons/"+operation,SECRET,"127.0.0.1");var response=new MockHttpServletResponse();var chain=mock(FilterChain.class);
            filter.doFilter(request,response,chain);verify(chain).doFilter(request,response);
        }
        verifyNoInteractions(tokens,permissions,handler);
    }

    @Test void missingWrongSecretAndWrongSocketPeerNeverReachBusinessHandler() throws Exception {
        for(var request:List.of(request("/feign/marketing/coupons/confirm-paid",null,"127.0.0.1"),
                request("/feign/marketing/coupons/confirm-paid","incorrect","127.0.0.1"),
                request("/feign/marketing/coupons/confirm-paid",SECRET,"192.0.2.1"))) {
            var chain=mock(FilterChain.class);filter.doFilter(request,new MockHttpServletResponse(),chain);verifyNoInteractions(chain);
        }
        verify(handler,times(3)).printServerResponseToWeb(any());verifyNoInteractions(tokens,permissions);
    }

    @Test void unknownInsideAndPublicManagementPathsStillNeedSession() throws Exception {
        for(String path:List.of("/feign/marketing/coupons/unknown","/feign/marketing/coupons/reserve/extra",
                "/feign/marketing/coupons/admin/unknown","/m/coupons/page")) {
            var chain=mock(FilterChain.class);filter.doFilter(request(path,SECRET,"127.0.0.1"),new MockHttpServletResponse(),chain);verifyNoInteractions(chain);
        }
        verify(handler,times(4)).printServerResponseToWeb(any());verifyNoInteractions(tokens,permissions);
    }

    @Test void sessionExemptionDoesNotCreateWrongMethodHandlers() throws Exception {
        MarketingCouponService coupons=mock(MarketingCouponService.class);
        var mvc=MockMvcBuilders.standaloneSetup(new CouponFeignController(coupons)).addFilters(filter).build();
        for(String operation:OPERATIONS) {
            mvc.perform(get("/feign/marketing/coupons/"+operation).header("X-Internal-Auth",SECRET)
                    .with(request -> {request.setRemoteAddr("127.0.0.1");return request;})).andExpect(status().isMethodNotAllowed());
        }
        verifyNoInteractions(coupons,tokens,permissions);
    }

    private MockHttpServletRequest request(String path,String secret,String peer) {
        var request=new MockHttpServletRequest("POST",path);request.setRemoteAddr(peer);if(secret!=null)request.addHeader("X-Internal-Auth",secret);return request;
    }
}
