package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ManagementMenuServiceTest {
    private ManagementMenuService service;
    private JdbcTemplate jdbc;

    @BeforeEach void setup() {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE menu(menu_id BIGINT AUTO_INCREMENT PRIMARY KEY,parent_id BIGINT,biz_type INT,name VARCHAR(100),title VARCHAR(100),path VARCHAR(200),component VARCHAR(200),permission VARCHAR(100),hidden INT,seq INT,status INT,version INT,update_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE menu_permission(menu_id BIGINT)");
        jdbc.execute("CREATE TABLE role_menu(menu_id BIGINT)");
        service = new ManagementMenuService(jdbc);
        identity(2, null);
    }
    @AfterEach void clean() { AuthUserContext.clean(); }

    @Test void platformCanMaintainShopCatalogWithoutChangingIdentity() {
        service.save(input(null, 0L, 1, "Orders", "订单", 1, null), false);
        var page = service.page(1, 1, 20, "订单");
        assertEquals(1, page.getTotal());
        assertEquals(1, page.getPageNum());
        assertEquals(20, page.getPageSize());
        var row = page.getList().get(0);
        assertEquals(1, row.sysType());
        assertEquals(2, AuthUserContext.get().getSysType());
        long id = Long.parseLong(row.menuId());
        service.save(input(id, 0L, 1, "Orders", "新订单", 1, row.version()), true);
        assertEquals(2, service.get(id, 1).version());
        assertEquals("新订单", service.get(id, 1).title());
        rejected("VERSION_CONFLICT", () -> service.save(input(id, 0L, 1, "Orders", "过期修改", 1, row.version()), true));
        rejected("VERSION_CONFLICT", () -> service.delete(id, 1, 1));
        service.delete(id, 1, 2);
        rejected("NOT_FOUND", () -> service.get(id, 1));
    }
    @Test void tenantAndIdentitySpoofingCannotReadOrModifyCatalogs() {
        for (int type : new int[] {0, 1}) {
            identity(type, type == 1 ? 12L : null);
            rejected("FORBIDDEN", () -> service.page(1, 1, 20, null));
            rejected("FORBIDDEN", () -> service.save(input(null, 0L, 1, "Orders", "订单", 1, null), false));
        }
        identity(2, 12L);
        rejected("FORBIDDEN", () -> service.page(1, 1, 20, null));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM menu", Integer.class));
    }
    @Test void crossCatalogParentsCyclesAndReferencedDeletionAreRejected() {
        service.save(input(null, 0L, 2, "Platform", "平台", 1, null), false);
        long platform = Long.parseLong(service.page(2,1,20,null).getList().get(0).menuId());
        rejected("NOT_FOUND", () -> service.save(input(null, platform, 1, "Shop", "店铺", 1, null), false));
        service.save(input(null, 0L, 1, "Shop", "店铺", 1, null), false);
        long shop = Long.parseLong(service.page(1,1,20,null).getList().get(0).menuId());
        service.save(input(null, shop, 1, "Child", "子菜单", 1, null), false);
        long child = Long.parseLong(service.page(1,1,20,"子菜单").getList().get(0).menuId());
        rejected("VALIDATION_FAILED", () -> service.save(input(shop, child, 1,"Shop","店铺",1,1), true));
        rejected("RESOURCE_IN_USE", () -> service.save(input(shop,0L,1,"Shop","店铺",0,1), true));
        rejected("RESOURCE_IN_USE", () -> service.delete(shop,1,1));
        jdbc.update("INSERT INTO role_menu(menu_id) VALUES(?)", child);
        rejected("RESOURCE_IN_USE", () -> service.delete(child,1,1));
        rejected("NOT_FOUND", () -> service.get(platform,1));
    }
    @Test void invalidAndUnsafeFieldsNeverReachPersistence() {
        var valid = input(null,0L,1,"Shop","店铺",1,null);
        var unsafe = new ManagementMenuService.Input(null,0L,1,"Shop","店铺","//external.test","Layout","order:read",0,0,1,null);
        rejected("VALIDATION_FAILED", () -> service.save(unsafe,false));
        rejected("VALIDATION_FAILED", () -> service.page(1,0,20,null));
        rejected("VALIDATION_FAILED", () -> service.page(1,501,20,null));
        service.save(valid,false);
        rejected("RESOURCE_CONFLICT", () -> service.save(valid,false));
    }
    private ManagementMenuService.Input input(Long id, Long parent, int scope, String name, String title, int status, Integer version) {
        return new ManagementMenuService.Input(id,parent,scope,name,title,"/"+name,"Layout","order:read",0,0,status,version);
    }
    private void identity(int type, Long tenant) {
        UserInfoInTokenBO user = new UserInfoInTokenBO();
        user.setUserId(8001L); user.setSysType(type); user.setTenantId(tenant); AuthUserContext.set(user);
    }
    private void rejected(String code, org.junit.jupiter.api.function.Executable action) {
        assertEquals(code, assertThrows(ApiV1Exception.class,action).getCode());
    }
}
