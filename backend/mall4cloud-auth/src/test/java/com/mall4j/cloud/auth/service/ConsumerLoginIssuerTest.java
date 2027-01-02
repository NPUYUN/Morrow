package com.mall4j.cloud.auth.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.vo.TokenInfoVO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.auth.controller.LoginController;
import com.mall4j.cloud.auth.dto.AuthenticationDTO;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.common.cache.config.RedisCacheConfig;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.util.ConsumerWebClient;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConsumerLoginIssuerTest {
    private final TokenStore tokens = mock(TokenStore.class);
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
    private final ConsumerLoginIssuer issuer = new ConsumerLoginIssuer(tokens, jdbc);

    private static UserInfoInTokenBO identity(int type) {
        var user = new UserInfoInTokenBO();
        user.setUserId(81L);
        user.setUid(99L);
        user.setSysType(type);
        return user;
    }

    private static MockHttpServletRequest http(String agent) {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("2001:db8::1");
        request.addHeader("X-Forwarded-For", "203.0.113.8");
        if (agent != null) request.addHeader("User-Agent", agent);
        return request;
    }

    @Test void detectsMobileDesktopAndUnknownWithoutKeepingTheRawAgent() {
        var tablet = http("Mozilla/5.0 (Linux; Android 13; private model) Chrome/124.0.0.0");
        tablet.addHeader("Sec-CH-UA-Mobile", "?0");
        assertEquals(new ConsumerWebClient("MOBILE", "2001:db8::1", "ANDROID", "CHROME/124"),
                ConsumerWebClient.from(tablet));
        assertEquals("MOBILE", ConsumerWebClient.from(http("Mozilla/5.0 (iPad) Version/18.2 Mobile Safari/600")).channel());
        assertEquals("PC", ConsumerWebClient.from(http("Mozilla/5.0 (X11; Linux x86_64) Firefox/120")).channel());
        assertEquals("UNKNOWN", ConsumerWebClient.from(http(null)).channel());
        var unknown = http("CustomClient secret 123");
        unknown.addHeader("X-Login-Channel", "PC");
        assertEquals(new ConsumerWebClient("UNKNOWN", "2001:db8::1", "UNKNOWN", "UNKNOWN"),
                ConsumerWebClient.from(unknown));
        unknown.addHeader("Sec-CH-UA-Mobile", "?1");
        assertEquals("MOBILE", ConsumerWebClient.from(unknown).channel());
    }

    @Test void passwordLoginStoresOneConsumerRowAndUsesTheOriginalSessionTime() {
        jdbc.execute("""
                CREATE TABLE consumer_login_log(user_id BIGINT,login_time DATETIME(3),channel VARCHAR(8),
                    peer_ip VARCHAR(45),device_family VARCHAR(16),browser VARCHAR(24))
                """);
        LoginController login = new LoginController();
        var accounts = mock(AuthAccountService.class);
        var permissions = mock(PermissionFeignClient.class);
        ReflectionTestUtils.setField(login, "authAccountService", accounts);
        ReflectionTestUtils.setField(login, "permissionFeignClient", permissions);
        ReflectionTestUtils.setField(login, "consumerLoginIssuer", issuer);
        ReflectionTestUtils.setField(login, "tokenStore", tokens);
        when(permissions.clearUserPermissionsCache(any())).thenReturn(ServerResponseEntity.success());
        var request = http("Mozilla/5.0 (Windows NT 10.0) Chrome/130.0.0.0 Edg/130.1");
        for (int type = 0; type <= 2; type++) {
            var user = identity(type);
            var input = new AuthenticationDTO();
            input.setPrincipal("19900000005");
            input.setCredentials("Fixture#1");
            input.setSysType(type);
            var token = new TokenInfoVO();
            when(tokens.storeAndGetVo(user)).thenReturn(token);
            when(accounts.getUserInfoInTokenByInputUserNameAndPassword(anyString(), anyString(),
                    eq(type), anyString(), isNull())).thenReturn(ServerResponseEntity.success(user));
            assertSame(token, login.login(input, request).getData());
            if (type != 0) {
                assertNull(user.getLoginChannel());
                continue;
            }
            assertEquals("PC", user.getLoginChannel());
            var time = jdbc.queryForObject("""
                    SELECT login_time FROM consumer_login_log WHERE user_id=81 AND peer_ip='2001:db8::1'
                        AND channel='PC' AND device_family='WINDOWS' AND browser='EDGE/130'
                    """, LocalDateTime.class);
            assertEquals(user.getLoginTimeMillis(), time.toInstant(ZoneOffset.UTC).toEpochMilli());
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_login_log", Integer.class));
    }

    @Test void noLogFailureCanInvalidateOrReissueAnAlreadyIssuedSession() {
        // Deliberately omit the SQL table to exercise the audit-unavailable branch.
        var user = identity(0);
        var token = new TokenInfoVO();
        when(tokens.storeAndGetVo(user)).thenReturn(token);
        assertSame(token, issuer.issue(user, http(null)));
        assertEquals("UNKNOWN", user.getLoginChannel());
        verify(tokens).storeAndGetVo(user);
        verifyNoMoreInteractions(tokens);
    }

    @Test void invalidOrFailedIssuanceNeverCreatesALoginLog() {
        JdbcTemplate unused = mock(JdbcTemplate.class);
        var service = new ConsumerLoginIssuer(tokens, unused);
        assertThrows(ApiV1Exception.class, () -> service.issue(identity(1), http(null)));
        verifyNoInteractions(tokens);
        when(tokens.storeAndGetVo(any())).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, () -> service.issue(identity(0), http(null)));
        verifyNoInteractions(unused);
    }

    @Test void legacyRefreshIdentityKeepsExactBytesAndNewSessionsKeepChannelAndTime() {
        var serializer = new RedisCacheConfig().redisSerializer();
        byte[] old = ("{\"@class\":\"" + UserInfoInTokenBO.class.getName()
                + "\",\"userId\":81,\"uid\":99,\"tenantId\":null,\"sysType\":0,\"isAdmin\":null,"
                + "\"bizUserId\":null,\"bizUid\":null}").getBytes(StandardCharsets.UTF_8);
        var user = (UserInfoInTokenBO)serializer.deserialize(old);
        assertArrayEquals(old, serializer.serialize(user));
        user.setLoginChannel("MOBILE");
        user.setLoginTimeMillis(1777777777777L);
        byte[] current = serializer.serialize(user);
        var decoded = (UserInfoInTokenBO)serializer.deserialize(current);
        assertArrayEquals(current, serializer.serialize(decoded));
        assertEquals(user.getLoginChannel(), decoded.getLoginChannel());
        assertEquals(user.getLoginTimeMillis(), decoded.getLoginTimeMillis());
    }
}
