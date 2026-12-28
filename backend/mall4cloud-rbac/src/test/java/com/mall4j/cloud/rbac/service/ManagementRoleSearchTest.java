package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.rbac.vo.RoleVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ManagementRoleSearchTest {
    private JdbcTemplate jdbc;
    private ManagementRoleService service;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE role(role_id BIGINT PRIMARY KEY,role_name VARCHAR(50),remark VARCHAR(500),biz_type INT,tenant_id BIGINT,status INT DEFAULT 1,version INT DEFAULT 1)");
        jdbc.update("INSERT INTO role(role_id,role_name,remark,biz_type,tenant_id) VALUES(1,'目标角色','',1,2001),(2,'另店目标角色','',1,2002),(3,'平台角色','',2,NULL)");
        var identity = new UserInfoInTokenBO();
        identity.setUserId(90L); identity.setSysType(1); identity.setTenantId(2001L);
        AuthUserContext.set(identity);
        RoleService roleService = (RoleService) Proxy.newProxyInstance(RoleService.class.getClassLoader(),
                new Class<?>[]{RoleService.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("getByRoleId")) return null;
                    long id = (Long) args[0];
                    var row = jdbc.queryForMap("SELECT role_id,role_name,remark FROM role WHERE role_id=?", id);
                    var result = new RoleVO();
                    result.setRoleId(id); result.setRoleName(row.get("role_name").toString());
                    result.setRemark(Objects.toString(row.get("remark"), ""));
                    result.setMenuIds(List.of()); result.setMenuPermissionIds(List.of());
                    return result;
                });
        AccountFeignClient accountClient = (AccountFeignClient) Proxy.newProxyInstance(AccountFeignClient.class.getClassLoader(),
                new Class<?>[]{AccountFeignClient.class}, (proxy, method, args) -> method.getName().equals("touchAdminScope")
                        ? ServerResponseEntity.success() : null);
        service = new ManagementRoleService(jdbc, roleService, accountClient);
    }

    @AfterEach
    void cleanIdentity() { AuthUserContext.clean(); }

    @Test
    void merchantRoleKeywordAndTotalStayInsideTheAuthenticatedShop() {
        var match = service.page(1, 10, "目标");
        assertEquals(1L, match.get("total"));
        assertEquals(1, ((List<?>) match.get("list")).size());
        var missing = service.page(1, 10, "DF28-P-NO-MATCH-9999");
        assertEquals(0L, missing.get("total"));
        assertEquals(0L, missing.get("pages"));
        assertTrue(((List<?>) missing.get("list")).isEmpty());
        assertEquals(1L, service.page(1, 10, null).get("total"));
    }
}
