package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.order.dto.merchant.MerchantMessageReadInput;
import com.mall4j.cloud.order.vo.merchant.MerchantMessagePageVO;
import com.mall4j.cloud.order.vo.merchant.MerchantMessageUnreadVO;
import com.mall4j.cloud.order.vo.merchant.MerchantMessageVO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Tenant-scoped merchant inbox with separate order and aftersale read capabilities. */
@Service
public class MerchantMessageService {
    private static final String ORDER_SCOPE = "ORDER";
    private static final String AFTERSALE_SCOPE = "AFTERSALE";
    // The order read grant is registered under the gateway-stripped route in RBAC.
    private static final String ORDER_READ = "/m/order/page";
    private static final String AFTERSALE_READ = "/mall4cloud_order/m/aftersales/page";
    private static final String ID_PATTERN = "^[1-9][0-9]{0,18}$";

    private final JdbcTemplate jdbc;
    private final BusinessAccess access;

    public MerchantMessageService(JdbcTemplate jdbc, BusinessAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public MerchantMessagePageVO page(UserInfoInTokenBO identity, String rawScope, Integer rawPageNum,
                                      Integer rawPageSize, Boolean unreadOnly) {
        Set<String> scopes = authorizedScopes(identity);
        if (rawScope != null && !rawScope.isBlank()) {
            String scope = normalizeScope(rawScope);
            if (!scopes.contains(scope)) throw ApiV1Exception.rejected("FORBIDDEN");
            scopes = Set.of(scope);
        }
        if (scopes.isEmpty()) throw ApiV1Exception.rejected("FORBIDDEN");
        int pageNum = rawPageNum == null ? 1 : rawPageNum;
        int pageSize = rawPageSize == null ? 20 : rawPageSize;
        if (pageNum < 1 || pageNum > 500) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageNum", "页码范围为1至500");
        if (pageSize < 1 || pageSize > 100) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageSize", "每页数量范围为1至100");

        List<Object> args = scopeArgs(identity, scopes);
        String where = where(scopes, Boolean.TRUE.equals(unreadOnly));
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_message m " + readJoin() + where,
                Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((pageNum - 1) * pageSize);
        List<MerchantMessageVO> list = jdbc.query("SELECT m.message_id,m.scope,m.event_code,m.title,m.content," +
                        "m.target_type,m.target_id,m.created_at,(r.message_id IS NOT NULL) AS is_read " +
                        "FROM order_merchant_message m " + readJoin() + where +
                        " ORDER BY m.created_at DESC,m.message_id DESC LIMIT ? OFFSET ?",
                (rs, row) -> new MerchantMessageVO(Long.toString(rs.getLong("message_id")), rs.getString("scope"),
                        rs.getString("event_code"), rs.getString("title"), rs.getString("content"),
                        rs.getString("target_type"), Long.toString(rs.getLong("target_id")),
                        toUtc(rs.getObject("created_at", LocalDateTime.class)), rs.getBoolean("is_read")),
                pageArgs.toArray());
        long count = total == null ? 0 : total;
        return new MerchantMessagePageVO(list, count, count == 0 ? 0 : (int) ((count + pageSize - 1) / pageSize),
                pageNum, pageSize);
    }

    @Transactional(readOnly = true)
    public MerchantMessageUnreadVO unreadCount(UserInfoInTokenBO identity) {
        Set<String> scopes = authorizedScopes(identity);
        if (scopes.isEmpty()) throw ApiV1Exception.rejected("FORBIDDEN");
        Long orders = scopes.contains(ORDER_SCOPE) ? countUnread(identity, ORDER_SCOPE) : null;
        Long aftersales = scopes.contains(AFTERSALE_SCOPE) ? countUnread(identity, AFTERSALE_SCOPE) : null;
        return new MerchantMessageUnreadVO(orders, aftersales,
                (orders == null ? 0 : orders) + (aftersales == null ? 0 : aftersales));
    }

    @Transactional
    public int markRead(UserInfoInTokenBO identity, MerchantMessageReadInput input) {
        if (input == null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "缺少已读请求");
        String scope = normalizeScope(input.getScope());
        requireScope(identity, scope);
        boolean all = Boolean.TRUE.equals(input.getAll());
        List<String> ids = input.getIds() == null ? List.of() : input.getIds();
        if (ids.size() > 100) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "ids", "单次最多标记100条消息");
        if (all && !ids.isEmpty()) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "ids", "标记全部时不应同时传入ids");
        LinkedHashSet<Long> parsed = new LinkedHashSet<>();
        for (int index = 0; index < ids.size(); index++) {
            String value = ids.get(index);
            if (value == null || !value.matches(ID_PATTERN))
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "ids[" + index + "]", "消息ID必须为正十进制字符串");
            try { parsed.add(Long.parseLong(value)); }
            catch (NumberFormatException error) {
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "ids[" + index + "]", "消息ID超出范围");
            }
        }
        long shopId = identity.getTenantId();
        long userId = identity.getUserId();
        if (all) {
            return jdbc.update("INSERT IGNORE INTO order_merchant_message_read(message_id,user_id,read_at) " +
                    "SELECT m.message_id,?,UTC_TIMESTAMP(3) FROM order_merchant_message m " +
                    "WHERE m.shop_id=? AND m.scope=? AND m.visibility_status='VISIBLE'", userId, shopId, scope);
        }
        if (parsed.isEmpty()) return 0;
        String placeholders = String.join(",", java.util.Collections.nCopies(parsed.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(userId); args.add(shopId); args.add(scope); args.addAll(parsed);
        return jdbc.update("INSERT IGNORE INTO order_merchant_message_read(message_id,user_id,read_at) " +
                "SELECT m.message_id,?,UTC_TIMESTAMP(3) FROM order_merchant_message m " +
                "WHERE m.shop_id=? AND m.scope=? AND m.visibility_status='VISIBLE' AND m.message_id IN (" +
                placeholders + ")", args.toArray());
    }

    private long countUnread(UserInfoInTokenBO identity, String scope) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_message m " + readJoin() +
                " WHERE m.shop_id=? AND m.scope=? AND m.visibility_status='VISIBLE' AND r.message_id IS NULL",
                Long.class, identity.getUserId(), identity.getTenantId(), scope);
        return value == null ? 0 : value;
    }

    private Set<String> authorizedScopes(UserInfoInTokenBO identity) {
        verifyMerchant(identity);
        LinkedHashSet<String> scopes = new LinkedHashSet<>();
        if (access.canRead(1, ORDER_READ)) scopes.add(ORDER_SCOPE);
        if (access.canRead(1, AFTERSALE_READ)) scopes.add(AFTERSALE_SCOPE);
        return scopes;
    }

    private void requireScope(UserInfoInTokenBO identity, String scope) {
        verifyMerchant(identity);
        String resource = ORDER_SCOPE.equals(scope) ? ORDER_READ : AFTERSALE_READ;
        if (!access.canRead(1, resource)) throw ApiV1Exception.rejected("FORBIDDEN");
    }

    private void verifyMerchant(UserInfoInTokenBO identity) {
        if (identity == null || !Objects.equals(identity.getSysType(), 1) || identity.getTenantId() == null
                || identity.getTenantId() <= 0 || identity.getUserId() == null || identity.getUserId() <= 0)
            throw ApiV1Exception.rejected("FORBIDDEN");
        UserInfoInTokenBO current = BusinessAccess.identity(1);
        if (!Objects.equals(identity.getUserId(), current.getUserId())
                || !Objects.equals(identity.getTenantId(), current.getTenantId()))
            throw ApiV1Exception.rejected("FORBIDDEN");
    }

    private String normalizeScope(String value) {
        if (ORDER_SCOPE.equals(value) || AFTERSALE_SCOPE.equals(value)) return value;
        throw ApiV1Exception.fieldError("VALIDATION_FAILED", "scope", "消息范围必须为ORDER或AFTERSALE");
    }

    private List<Object> scopeArgs(UserInfoInTokenBO identity, Set<String> scopes) {
        List<Object> args = new ArrayList<>();
        args.add(identity.getUserId()); args.add(identity.getTenantId()); args.addAll(scopes);
        return args;
    }

    private String where(Set<String> scopes, boolean unreadOnly) {
        String placeholders = String.join(",", java.util.Collections.nCopies(scopes.size(), "?"));
        return " WHERE m.shop_id=? AND m.visibility_status='VISIBLE' AND m.scope IN (" + placeholders + ")" +
                (unreadOnly ? " AND r.message_id IS NULL" : "");
    }

    private String readJoin() {
        return "LEFT JOIN order_merchant_message_read r ON r.message_id=m.message_id AND r.user_id=?";
    }

    private String toUtc(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
    }
}
