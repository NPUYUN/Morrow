package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HotSearchManagementService {

    private static final int MAX_TITLE_LENGTH = 100;
    private static final int MAX_CONTENT_LENGTH = 30;
    private static final int MAX_FILTER_LENGTH = 100;

    private final JdbcTemplate jdbc;
    private final PermissionFeignClient permissions;
    private final HotSearchService cache;

    public HotSearchManagementService(
            JdbcTemplate jdbc, PermissionFeignClient permissions, HotSearchService cache) {
        this.jdbc = jdbc;
        this.permissions = permissions;
        this.cache = cache;
    }

    private long scope(int method) {
        var user = AuthUserContext.get();
        if (user == null
                || user.getUserId() == null
                || user.getSysType() == null
                || !Set.of(1, 2).contains(user.getSysType())
                || (Integer.valueOf(1).equals(user.getSysType())
                        && (user.getTenantId() == null || user.getTenantId() <= 0))) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        var response =
                permissions.checkPermission(
                        user.getUserId(),
                        user.getSysType(),
                        "/admin/hot_search",
                        user.getIsAdmin(),
                        user.getTenantId(),
                        method);
        if (response == null || !response.isSuccess() || !Boolean.TRUE.equals(response.getData())) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        return Integer.valueOf(2).equals(user.getSysType()) ? 0 : user.getTenantId();
    }

    private Map<String, Object> project(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("hotSearchId", row.get("hot_search_id").toString());
        result.put("shopId", row.get("shop_id").toString());
        result.put("title", row.get("title"));
        result.put("content", row.get("content"));
        result.put("seq", row.get("seq"));
        result.put("status", row.get("status"));
        result.put("version", row.get("version"));
        return result;
    }

    private Map<String, Object> owned(long shopId, long hotSearchId) {
        List<Map<String, Object>> rows =
                jdbc.queryForList(
                        "SELECT hot_search_id, shop_id, title, content, COALESCE(seq, 0) AS seq, status, version "
                                + "FROM hot_search WHERE shop_id = ? AND hot_search_id = ?",
                        shopId,
                        hotSearchId);
        if (rows.size() != 1) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
        return rows.get(0);
    }

    public Map<String, Object> detail(long hotSearchId) {
        return project(owned(scope(1), hotSearchId));
    }

    /**
     * New callers use title/content/status. The old keyword remains a deprecated alias for
     * content, and only applies when content was omitted or blank.
     */
    public Map<String, Object> page(
            int page,
            int size,
            String keyword,
            String title,
            String content,
            Integer status) {
        long shopId = scope(1);
        if (page < 1 || page > 500 || size < 1 || size > 100) {
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        }
        String titleFilter = filter(title, "title");
        String contentFilter = filter(content, "content");
        String legacyKeyword = filter(keyword, "keyword");
        if (contentFilter == null) {
            contentFilter = legacyKeyword;
        }
        if (status != null && status != 0 && status != 1) {
            throw ApiV1Exception.fieldError(
                    "VALIDATION_FAILED", "status", "状态只能为0或1");
        }

        StringBuilder where = new StringBuilder(" WHERE shop_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(shopId);
        if (titleFilter != null) {
            where.append(" AND title LIKE ?");
            args.add("%" + titleFilter + "%");
        }
        if (contentFilter != null) {
            where.append(" AND content LIKE ?");
            args.add("%" + contentFilter + "%");
        }
        if (status != null) {
            where.append(" AND status = ?");
            args.add(status);
        }

        Long total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM hot_search" + where,
                        Long.class,
                        args.toArray());
        args.add(size);
        args.add((page - 1) * size);
        List<Map<String, Object>> rows =
                jdbc.queryForList(
                        "SELECT hot_search_id, shop_id, title, content, COALESCE(seq, 0) AS seq, status, version "
                                + "FROM hot_search"
                                + where
                                + " ORDER BY seq DESC, hot_search_id DESC LIMIT ? OFFSET ?",
                        args.toArray());
        long count = Objects.requireNonNullElse(total, 0L);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", rows.stream().map(this::project).toList());
        result.put("total", count);
        result.put("pages", (count + size - 1) / size);
        result.put("pageNum", page);
        result.put("pageSize", size);
        return result;
    }

    /** Compatibility for Java callers compiled against the previous service signature. */
    public Map<String, Object> page(int page, int size, String keyword, Integer status) {
        return page(page, size, keyword, null, null, status);
    }

    private String filter(String value, String field) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.length() > MAX_FILTER_LENGTH) {
            throw ApiV1Exception.fieldError(
                    "VALIDATION_FAILED", field, "筛选条件不能超过100字");
        }
        return normalized.isEmpty() ? null : normalized;
    }

    private long integer(JsonNode body, String name, long minimum, long maximum) {
        JsonNode value = body.get(name);
        if (value == null
                || !value.isIntegralNumber()
                || !value.canConvertToLong()
                || value.longValue() < minimum
                || value.longValue() > maximum) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", name, "整数范围无效");
        }
        return value.longValue();
    }

    private String requiredText(JsonNode body, String name, int maximumLength) {
        JsonNode value = body.get(name);
        if (value == null || !value.isTextual()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", name, "请填写有效文本");
        }
        String normalized = value.textValue().strip();
        if (normalized.isBlank() || normalized.length() > maximumLength) {
            throw ApiV1Exception.fieldError(
                    "VALIDATION_FAILED", name, "内容不能为空且不能超过" + maximumLength + "字");
        }
        return normalized;
    }

    private long id(JsonNode body) {
        try {
            JsonNode value = body.get("hotSearchId");
            if (value == null
                    || !value.isTextual()
                    || !value.textValue().matches("[1-9][0-9]{0,18}")) {
                throw new IllegalArgumentException();
            }
            return Long.parseLong(value.textValue());
        } catch (RuntimeException exception) {
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> save(JsonNode body, boolean update) {
        long shopId = scope(update ? 3 : 2);
        if (body == null || !body.isObject()) {
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        }
        Set<String> fields =
                update
                        ? Set.of("hotSearchId", "version", "title", "content", "seq", "status")
                        : Set.of("title", "content", "seq", "status");
        body.fieldNames()
                .forEachRemaining(
                        field -> {
                            if (!fields.contains(field)) {
                                throw ApiV1Exception.rejected("VALIDATION_FAILED");
                            }
                        });

        String title = requiredText(body, "title", MAX_TITLE_LENGTH);
        String content = requiredText(body, "content", MAX_CONTENT_LENGTH);
        long seq = integer(body, "seq", 0, 999999);
        long status = integer(body, "status", 0, 1);
        long hotSearchId;
        if (update) {
            hotSearchId = id(body);
            long version = integer(body, "version", 1, Integer.MAX_VALUE - 1L);
            owned(shopId, hotSearchId);
            int changed =
                    jdbc.update(
                            "UPDATE hot_search SET title = ?, content = ?, seq = ?, status = ?, version = version + 1 "
                                    + "WHERE hot_search_id = ? AND shop_id = ? AND version = ?",
                            title,
                            content,
                            seq,
                            status,
                            hotSearchId,
                            shopId,
                            version);
            if (changed != 1) {
                throw ApiV1Exception.rejected("VERSION_CONFLICT");
            }
        } else {
            GeneratedKeyHolder holder = new GeneratedKeyHolder();
            jdbc.update(
                    connection -> {
                        var statement =
                                connection.prepareStatement(
                                        "INSERT INTO hot_search(shop_id, title, content, seq, status, version) "
                                                + "VALUES(?, ?, ?, ?, ?, 1)",
                                        Statement.RETURN_GENERATED_KEYS);
                        statement.setLong(1, shopId);
                        statement.setString(2, title);
                        statement.setString(3, content);
                        statement.setLong(4, seq);
                        statement.setLong(5, status);
                        return statement;
                    },
                    holder);
            hotSearchId = Objects.requireNonNull(holder.getKey()).longValue();
        }
        invalidateCacheAfterCommit(shopId);
        return project(owned(shopId, hotSearchId));
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(long hotSearchId, long version) {
        long shopId = scope(4);
        owned(shopId, hotSearchId);
        if (version < 1
                || jdbc.update(
                                "DELETE FROM hot_search WHERE hot_search_id = ? AND shop_id = ? AND version = ?",
                                hotSearchId,
                                shopId,
                                version)
                        != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        invalidateCacheAfterCommit(shopId);
    }

    private void invalidateCacheAfterCommit(long shopId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            cache.removeHotSearchListCache(shopId);
                        }
                    });
            return;
        }
        cache.removeHotSearchListCache(shopId);
    }
}
