package com.mall4j.cloud.auth.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.vo.TokenInfoVO;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.util.ConsumerWebClient;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/** Called after authentication and permission checks, never on refresh or staff login. */
@Service
public class ConsumerLoginIssuer {
    private static final Logger LOG = LoggerFactory.getLogger(ConsumerLoginIssuer.class);
    private final TokenStore tokens;
    private final JdbcTemplate jdbc;

    public ConsumerLoginIssuer(TokenStore tokens, JdbcTemplate jdbc) {
        this.tokens = tokens;
        this.jdbc = jdbc;
    }

    public TokenInfoVO issue(UserInfoInTokenBO identity, HttpServletRequest request) {
        if (identity == null || identity.getUserId() == null || identity.getUid() == null
                || !Objects.equals(SysTypeEnum.ORDINARY.value(), identity.getSysType())) {
            throw ApiV1Exception.rejected("A00004");
        }
        ConsumerWebClient client = ConsumerWebClient.from(request);
        long now = System.currentTimeMillis();
        identity.setLoginChannel(client.channel());
        identity.setLoginTimeMillis(now);
        TokenInfoVO result = tokens.storeAndGetVo(identity);
        // Session issuance is complete. A log outage must not turn it into an apparent failed login.
        try {
            jdbc.update("""
                    INSERT INTO consumer_login_log (user_id, login_time, channel, peer_ip, device_family, browser)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, identity.getUserId(), LocalDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC),
                    client.channel(), client.peerIp(), client.deviceFamily(), client.browser());
        } catch (RuntimeException unavailable) {
            LOG.warn("Consumer login log unavailable ({})", unavailable.getClass().getSimpleName());
        }
        return result;
    }
}
