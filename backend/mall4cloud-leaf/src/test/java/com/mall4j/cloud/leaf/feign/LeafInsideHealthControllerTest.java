package com.mall4j.cloud.leaf.feign;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.leaf.config.LeafInsideAuthInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.util.List;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LeafInsideHealthControllerTest {
    private final LeafHealthController database = mock(LeafHealthController.class);
    private final FeignInsideAuthConfig inside = new FeignInsideAuthConfig();
    private MockMvc mvc;

    @BeforeEach void setup() {
        inside.setKey("X-Test-Inside");
        inside.setSecret("unit-test-only");
        inside.setIps(List.of("127.0.0.1"));
        mvc = MockMvcBuilders.standaloneSetup(new LeafInsideHealthController(database, "mall4cloud-leaf"))
                .addInterceptors(new LeafInsideAuthInterceptor(inside, new ObjectMapper())).build();
    }

    @Test void internalHealthUsesActualAggregateAndDoesNotLeakDependencyDetails() throws Exception {
        when(database.databaseStatus()).thenReturn("UP");
        mvc.perform(get("/feign/insider/health").header("X-Test-Inside", "unit-test-only"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data.service").value("mall4cloud-leaf"))
                .andExpect(jsonPath("$.data.status").value("UP"))
                .andExpect(jsonPath("$.data.checkedAt").isString())
                .andExpect(jsonPath("$.data.secret-datasource").doesNotExist());
        verify(database).databaseStatus();
    }

    @Test void dependencyDownIsReportedAsDownInsteadOfSyntheticUp() throws Exception {
        when(database.databaseStatus()).thenReturn("DOWN");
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
        verifyNoInteractions(database);
    }

    @Test void socketPeerCannotBeSpoofedWithForwardedHeader() throws Exception {
        mvc.perform(get("/feign/insider/health").header("X-Test-Inside", "unit-test-only")
                .header("X-Forwarded-For", "127.0.0.1").with(request -> { request.setRemoteAddr("203.0.113.9"); return request; }))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(database);
    }

    @Test void aliasesAndUnknownFeignRoutesDoNotExpandTheInternalAllowlist() throws Exception {
        for (String path : List.of("/feign/insider/unknown", "/feign/insider/health;alias=1", "/feign/insider/health/extra")) {
            mvc.perform(get(path).header("X-Test-Inside", "unit-test-only")).andExpect(status().isNotFound());
        }
        verifyNoInteractions(database);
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
        verifyNoInteractions(database);
    }

    @Test void controllerMappingIsUniqueAcrossLeafRestControllers() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        long mappings = scanner.findCandidateComponents("com.mall4j.cloud.leaf").stream()
                .map(candidate -> candidate.getBeanClassName())
                .filter(java.util.Objects::nonNull)
                .map(name -> {
                    try { return Class.forName(name); }
                    catch (ClassNotFoundException ex) { throw new IllegalStateException(ex); }
                })
                .flatMap(type -> java.util.Arrays.stream(type.getDeclaredMethods()))
                .map(method -> new Mapping(method, method.getAnnotation(GetMapping.class)))
                .filter(mapping -> mapping.getMapping() != null)
                .filter(mapping -> java.util.Arrays.asList(mapping.getMapping().value()).contains("/feign/insider/health")
                        || java.util.Arrays.asList(mapping.getMapping().path()).contains("/feign/insider/health"))
                .count();
        assertEquals(1, mappings);
    }

    @Test void databaseProbeRunsSelectOneAndContainsDriverFailures() throws Exception {
        DataSource source = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        ResultSet result = mock(ResultSet.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery("SELECT 1")).thenReturn(result);
        when(result.next()).thenReturn(true);
        when(result.getInt(1)).thenReturn(1);
        assertEquals("UP", new LeafHealthController(source).databaseStatus());
        verify(statement).setQueryTimeout(1);

        when(source.getConnection()).thenThrow(new java.sql.SQLException("private driver details"));
        assertEquals("DOWN", new LeafHealthController(source).databaseStatus());
    }

    private record Mapping(Method method, GetMapping getMapping) { }
}
