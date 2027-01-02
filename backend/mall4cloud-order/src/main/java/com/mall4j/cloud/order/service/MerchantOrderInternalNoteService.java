package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderInternalNoteInput;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderInternalNoteVO;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Merchant-only note storage isolated from every buyer order projection. */
@Service
public class MerchantOrderInternalNoteService {
    private static final Pattern POSITIVE_ID = Pattern.compile("^[1-9][0-9]{0,18}$");
    private final JdbcTemplate jdbc;
    private final MerchantOrderQueryService merchantOrders;

    public MerchantOrderInternalNoteService(JdbcTemplate jdbc, MerchantOrderQueryService merchantOrders) {
        this.jdbc = jdbc;
        this.merchantOrders = merchantOrders;
    }

    @Transactional(readOnly = true)
    public MerchantOrderInternalNoteVO read(UserInfoInTokenBO identity, String rawOrderId) {
        long shopId = merchantOrders.requireMerchantShop(identity);
        long orderId = parseOrderId(rawOrderId);
        requireOwnedOrder(orderId, shopId, false);
        // updated_at is a DATETIME written with UTC_TIMESTAMP, independent of the JVM time zone.
        var rows = jdbc.query(
                "SELECT note,version,updated_at FROM order_merchant_internal_note WHERE order_id=? AND shop_id=?",
                (rs, row) -> new MerchantOrderInternalNoteVO(Long.toString(orderId), rs.getString("note"),
                        rs.getInt("version"), rs.getObject("updated_at", LocalDateTime.class)
                                .toInstant(ZoneOffset.UTC).toString()), orderId, shopId);
        return rows.isEmpty() ? new MerchantOrderInternalNoteVO(Long.toString(orderId), "", 0, null) : rows.get(0);
    }

    @Transactional(rollbackFor = Exception.class)
    public MerchantOrderInternalNoteVO save(UserInfoInTokenBO identity, String rawOrderId,
                                             MerchantOrderInternalNoteInput input) {
        long shopId = merchantOrders.requireMerchantShop(identity);
        long orderId = parseOrderId(rawOrderId);
        if (input == null || input.getVersion() == null || input.getVersion() < 0 || input.getNote() == null
                || input.getNote().indexOf('\u0000') >= 0
                || input.getNote().codePointCount(0, input.getNote().length()) > 1000) {
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        }
        requireOwnedOrder(orderId, shopId, true);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT version FROM order_merchant_internal_note WHERE order_id=? AND shop_id=? FOR UPDATE",
                orderId, shopId);
        int expectedVersion = input.getVersion();
        if (rows.isEmpty()) {
            if (expectedVersion != 0) throw ApiV1Exception.rejected("VERSION_CONFLICT");
            try {
                jdbc.update("INSERT INTO order_merchant_internal_note "
                                + "(order_id,shop_id,note,version,updated_by,created_at,updated_at) "
                                + "VALUES(?,?,?,1,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",
                        orderId, shopId, input.getNote(), identity.getUserId());
            } catch (DuplicateKeyException conflict) {
                throw ApiV1Exception.rejected("VERSION_CONFLICT");
            }
        } else {
            int actualVersion = ((Number) rows.get(0).get("version")).intValue();
            if (actualVersion != expectedVersion || expectedVersion == Integer.MAX_VALUE) {
                throw ApiV1Exception.rejected("VERSION_CONFLICT");
            }
            int changed = jdbc.update("UPDATE order_merchant_internal_note SET note=?,version=version+1,updated_by=?,"
                            + "updated_at=UTC_TIMESTAMP(3) WHERE order_id=? AND shop_id=? AND version=?",
                    input.getNote(), identity.getUserId(), orderId, shopId, expectedVersion);
            if (changed != 1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        return read(identity, rawOrderId);
    }

    private void requireOwnedOrder(long orderId, long shopId, boolean lock) {
        String sql = "SELECT order_id FROM `order` WHERE order_id=? AND shop_id=? AND delete_status IN (0,2)"
                + (lock ? " FOR UPDATE" : "");
        if (!jdbc.queryForList(sql, Long.class, orderId, shopId).isEmpty()) return;
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM `order` WHERE order_id=? AND delete_status IN (0,2))", Boolean.class, orderId);
        throw ApiV1Exception.rejected(Boolean.TRUE.equals(exists) ? "FORBIDDEN" : "NOT_FOUND");
    }

    private long parseOrderId(String rawOrderId) {
        if (rawOrderId == null || !POSITIVE_ID.matcher(rawOrderId).matches()) {
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        }
        try {
            return Long.parseLong(rawOrderId);
        } catch (NumberFormatException invalid) {
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        }
    }

}
