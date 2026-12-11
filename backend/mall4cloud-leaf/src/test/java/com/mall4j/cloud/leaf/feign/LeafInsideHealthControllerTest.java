package com.mall4j.cloud.leaf.feign;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.leaf.config.LeafInsideAuthInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LeafInsideHealthControllerTest {
    private final HealthEndpoint health = mock(HealthEndpoint.class);
    private final FeignInsideAuthConfig inside = new FeignInsideAuthConfig();
    private MockMvc mvc;

    @BeforeEach void setup() {
        inside.setKey("X-Test-Inside");
        inside.setSecret("unit-test-only");
        inside.setIps(List.of("127.0.0.1"));
        mvc = MockMvcBuilders.standaloneSetup(new LeafInsideHealthController(health, "mall4cloud-leaf"))
                .addInterceptors(new LeafInsideAuthInterceptor(inside, new ObjectMapper())).build();
    }

    @Test void internalHealthUsesActualAggregateAndDoesNotLeakDependencyDetails() throws Exception {
        when(health.health()).thenReturn(Health.up().withDetail("secret-datasource", "must-not-escape").build());
        mvc.perform(get("/feign/insider/health").header("X-Test-Inside", "unit-test-only"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data.service").value("mall4cloud-leaf"))
                .andExpect(jsonPath("$.data.status").value("UP"))
                .andExpect(jsonPath("$.data.checkedAt").isString())
                .andExpect(jsonPath("$.data.secret-datasource").doesNotExist());
        verify(health).health();
    }

    @Test void dependencyDownIsReportedAsDownInsteadOfSyntheticUp() throws Exception {
        when(health.health()).thenReturn(Health.down().build());
        mvc.perform(get("/feign/insider/health").header("X-Test-Inside", "unit-test-only"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("DOWN"));
    }

    @Test void anonymousWrongSecretAndEmptyConfigurationNeverReachHealth() throws Exception {
        mvc.perform(get("/feign/insider/health")).andExpect(status().isUnauthorized());
        mvc.perform(get("/feign/insider/health").header("X-Test-Inside", "incorrect"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("A00004"));
        inside.setSecret("");
        mvc.perform(get("/feign/insider/health").header("X-Test-Inside", "unit-test-only"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(health);
    }

    @Test void socketPeerCannotBeSpoofedWithForwardedHeader() throws Exception {
        mvc.perform(get("/feign/insider/health").header("X-Test-Inside", "unit-test-only")
                .header("X-Forwarded-For", "127.0.0.1").with(request -> { request.setRemoteAddr("203.0.113.9"); return request; }))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(health);
    }

    @Test void aliasesAndUnknownFeignRoutesDoNotExpandTheInternalAllowlist() throws Exception {
        for (String path : List.of("/feign/insider/unknown", "/feign/insider/health;alias=1", "/feign/insider/health/extra")) {
            mvc.perform(get(path).header("X-Test-Inside", "unit-test-only")).andExpect(status().isNotFound());
        }
        verifyNoInteractions(health);
    }

    @Test void existingSegmentRouteRequiresSameInsideIdentityAndOnlyGetIsAllowed() throws Exception {
        var interceptor = new LeafInsideAuthInterceptor(inside, new ObjectMapper());
        var request = new MockHttpServletRequest("GET", "/feign/insider/segment");
        request.setRemoteAddr("127.0.0.1");
        assertFalse(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
        request.addHeader("X-Test-Inside", "unit-test-only");
        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
        request.setMethod("POST");
        var wrongMethod = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request, wrongMethod, new Object()));
        assertEquals(404, wrongMethod.getStatus());
        verifyNoInteractions(health);
    }
}
