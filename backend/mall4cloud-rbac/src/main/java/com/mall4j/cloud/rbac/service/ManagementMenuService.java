package com.mall4j.cloud.rbac.service;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.rbac.dto.StrictMenuIdDeserializer;
import com.mall4j.cloud.rbac.dto.StrictMenuIntegerDeserializer;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Platform-owned menu definitions. The target catalog never changes the caller's identity. */
@Service
public class ManagementMenuService {
    private final JdbcTemplate jdbc;
    public ManagementMenuService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Input(@JsonDeserialize(using = StrictMenuIdDeserializer.class) Long menuId,
                        @JsonDeserialize(using = StrictMenuIdDeserializer.class) Long parentId,
                        @JsonDeserialize(using = StrictMenuIntegerDeserializer.class) Integer sysType,
                        String name, String title, String path, String component, String permission,
                        @JsonDeserialize(using = StrictMenuIntegerDeserializer.class) Integer hidden,
                        @JsonDeserialize(using = StrictMenuIntegerDeserializer.class) Integer seq,
                        @JsonDeserialize(using = StrictMenuIntegerDeserializer.class) Integer status,
                        @JsonDeserialize(using = StrictMenuIntegerDeserializer.class) Integer version) { }
    public record View(String menuId, String parentId, int sysType, String name, String title,
                       String path, String component, String permission, int hidden,
                       int seq, int status, int version) { }
    public static class MenuPage extends PageVO<View> {
        private final int pageNum;
        private final int pageSize;
        public MenuPage(int pageNum, int pageSize) { this.pageNum = pageNum; this.pageSize = pageSize; }
        public int getPageNum() { return pageNum; }
        public int getPageSize() { return pageSize; }
    }

    public MenuPage page(Integer sysType, int pageNum, int pageSize, String keyword) {
        int scope = scope(sysType);
        if (pageNum < 1 || pageNum > 500 || pageSize < 1 || pageSize > 100)
            throw rejected("VALIDATION_FAILED");
        String search = keyword == null ? "" : keyword.trim();
        if (search.length() > 100) throw rejected("VALIDATION_FAILED");
        String pattern = "%" + search.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        String where = " WHERE biz_type=? AND (title LIKE ? ESCAPE '!' OR name LIKE ? ESCAPE '!')";
        long total = Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM menu" + where,
                Long.class, scope, pattern, pattern));
        MenuPage result = new MenuPage(pageNum, pageSize);
        result.setTotal(total);
        result.setPages((int) ((total + pageSize - 1) / pageSize));
        result.setList(jdbc.query("SELECT * FROM menu" + where + " ORDER BY seq,menu_id LIMIT ? OFFSET ?",
                this::view, scope, pattern, pattern, pageSize, (pageNum - 1) * pageSize));
        return result;
    }

    public View get(long id, Integer sysType) {
        int scope = scope(sysType);
        if (id < 1) throw rejected("VALIDATION_FAILED");
        return jdbc.query("SELECT * FROM menu WHERE menu_id=? AND biz_type=?", this::view, id, scope)
                .stream().findFirst().orElseThrow(() -> rejected("NOT_FOUND"));
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.MENU_LIST_KEY, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.MENU_ID_LIST_KEY, allEntries = true)
    })
    public void save(Input input, boolean update) {
        if (input == null) throw rejected("VALIDATION_FAILED");
        int scope = scope(input.sysType());
        validate(input, update);
        List<View> locked = jdbc.query("SELECT * FROM menu WHERE biz_type=? ORDER BY menu_id FOR UPDATE", this::view, scope);
        Map<String, View> nodes = new HashMap<>();
        locked.forEach(row -> nodes.put(row.menuId(), row));
        String id = input.menuId() == null ? null : input.menuId().toString();
        if (update && !nodes.containsKey(id)) throw rejected("NOT_FOUND");
        if (update && nodes.get(id).version() != input.version()) throw rejected("VERSION_CONFLICT");
        String parent = input.parentId().toString();
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (id != null) seen.add(id);
        while (!"0".equals(parent)) {
            if (!seen.add(parent)) throw rejected("VALIDATION_FAILED");
            View node = nodes.get(parent);
            if (node == null) throw rejected("NOT_FOUND");
            if (node.status() != 1 && input.status() == 1) throw rejected("RESOURCE_IN_USE");
            parent = node.parentId();
        }
        if (update && input.status() == 0 && locked.stream()
                .anyMatch(row -> id.equals(row.parentId()) && row.status() == 1)) throw rejected("RESOURCE_IN_USE");
        if (locked.stream().anyMatch(row -> !row.menuId().equals(id) && (row.name().equals(input.name())
                || row.path().equals(input.path())))) throw rejected("RESOURCE_CONFLICT");
        if (update) {
            int changed = jdbc.update("UPDATE menu SET parent_id=?,name=?,title=?,path=?,component=?,permission=?,hidden=?,seq=?,status=?,version=version+1,update_time=CURRENT_TIMESTAMP WHERE menu_id=? AND biz_type=? AND version=?",
                    input.parentId(), input.name(), input.title(), input.path(), input.component(),
                    input.permission(), input.hidden(), input.seq(), input.status(), input.menuId(), scope, input.version());
            if (changed != 1) throw rejected("VERSION_CONFLICT");
        } else {
            jdbc.update("INSERT INTO menu(parent_id,biz_type,name,title,path,component,permission,hidden,seq,status,version) VALUES(?,?,?,?,?,?,?,?,?,?,1)",
                    input.parentId(), scope, input.name(), input.title(), input.path(), input.component(),
                    input.permission(), input.hidden(), input.seq(), input.status());
        }
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.MENU_LIST_KEY, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.MENU_ID_LIST_KEY, allEntries = true)
    })
    public void delete(long id, Integer sysType, Integer version) {
        int scope = scope(sysType);
        if (id < 1 || version == null || version < 1) throw rejected("VALIDATION_FAILED");
        List<View> catalog = jdbc.query("SELECT * FROM menu WHERE biz_type=? ORDER BY menu_id FOR UPDATE", this::view, scope);
        View row = catalog.stream().filter(item -> item.menuId().equals(Long.toString(id)))
                .findFirst().orElseThrow(() -> rejected("NOT_FOUND"));
        if (row.version() != version) throw rejected("VERSION_CONFLICT");
        if (catalog.stream().anyMatch(item -> item.parentId().equals(Long.toString(id)))) throw rejected("RESOURCE_IN_USE");
        Long references = jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM menu_permission WHERE menu_id=?)+(SELECT COUNT(*) FROM role_menu WHERE menu_id=?)", Long.class, id, id);
        if (references != null && references > 0) throw rejected("RESOURCE_IN_USE");
        if (jdbc.update("DELETE FROM menu WHERE menu_id=? AND biz_type=? AND version=?", id, scope, version) != 1)
            throw rejected("VERSION_CONFLICT");
    }

    private void validate(Input input, boolean update) {
        if (update && (input.menuId() == null || input.menuId() < 1 || input.version() == null || input.version() < 1)
                || !update && input.menuId() != null || input.parentId() == null || input.parentId() < 0
                || !text(input.name(), 100)
                || !text(input.title(), 100) || !text(input.path(), 200)
                || !input.path().matches("/(?!/)[A-Za-z0-9_/:.\\-]*")
                || !text(input.component(), 200) || !input.component().matches("[A-Za-z0-9_/-]+")
                || input.permission() != null && !input.permission().isEmpty()
                && (!text(input.permission(), 100) || !input.permission().matches("[A-Za-z0-9_:-]+"))
                || input.hidden() == null || input.hidden() < 0 || input.hidden() > 1
                || input.status() == null || input.status() < 0 || input.status() > 1
                || input.seq() == null || input.seq() < 0 || input.seq() > 1000000)
            throw rejected("VALIDATION_FAILED");
    }

    private boolean text(String value, int length) {
        return value != null && !value.isBlank() && value.length() <= length && value.equals(value.trim())
                && value.chars().noneMatch(Character::isISOControl);
    }
    private int scope(Integer target) {
        UserInfoInTokenBO caller = AuthUserContext.get();
        if (caller == null || caller.getUserId() == null || caller.getUserId() < 1
                || !Integer.valueOf(2).equals(caller.getSysType())
                || caller.getTenantId() != null && caller.getTenantId() != 0L) throw rejected("FORBIDDEN");
        int scope = target == null ? 2 : target;
        if (scope != 1 && scope != 2) throw rejected("VALIDATION_FAILED");
        return scope;
    }
    private View view(ResultSet row, int index) throws SQLException {
        return new View(row.getString("menu_id"), row.getString("parent_id"), row.getInt("biz_type"),
                row.getString("name"), row.getString("title"), row.getString("path"), row.getString("component"),
                row.getString("permission"), row.getInt("hidden"), row.getInt("seq"), row.getInt("status"), row.getInt("version"));
    }
    private ApiV1Exception rejected(String code) { return ApiV1Exception.rejected(code); }
}
