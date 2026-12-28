package com.mall4j.cloud.rbac.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.rbac.model.Role;
import com.mall4j.cloud.rbac.vo.RoleVO;
import org.junit.jupiter.api.*;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ManagementCatalogContractTest {
 private final ObjectMapper json=new ObjectMapper();
 private JdbcTemplate jdbc;private TransactionTemplate tx;private ManagementPermissionService resources;
 private ManagementRoleService service;private RoleService roles;private AccountFeignClient auth;private ConcurrentMapCacheManager cache;
 @BeforeEach void setup() throws Exception {
  var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
  jdbc.execute("CREATE TABLE menu(menu_id BIGINT PRIMARY KEY,biz_type INT)");
  jdbc.execute("CREATE TABLE menu_permission(menu_permission_id BIGINT AUTO_INCREMENT PRIMARY KEY,menu_id BIGINT,biz_type INT,name VARCHAR(100),uri VARCHAR(300),method INT,permission VARCHAR(100),version INT DEFAULT 1,update_time TIMESTAMP,UNIQUE(permission,biz_type))");
  jdbc.execute("CREATE TABLE role(role_id BIGINT AUTO_INCREMENT PRIMARY KEY,role_name VARCHAR(50),remark VARCHAR(500),biz_type INT,tenant_id BIGINT,status INT DEFAULT 1,version INT DEFAULT 1)");
  jdbc.execute("CREATE TABLE role_menu(role_id BIGINT,menu_id BIGINT,menu_permission_id BIGINT)");
  jdbc.execute("CREATE TABLE user_role(user_id BIGINT,role_id BIGINT)");
  jdbc.update("INSERT INTO menu VALUES(11,1),(22,2)");
  cache=new ConcurrentMapCacheManager(CacheNames.URI_PERMISSION_KEY,CacheNames.USER_PERMISSIONS_KEY,CacheNames.MENU_ID_LIST_KEY);
  resources=new ManagementPermissionService(jdbc,cache);roles=mock(RoleService.class);auth=mock(AccountFeignClient.class);when(auth.touchAdminScope(anyInt(),nullable(Long.class))).thenReturn(ServerResponseEntity.success());
  doAnswer(inv->{Role r=inv.getArgument(0);jdbc.update("INSERT INTO role(role_name,remark,biz_type,tenant_id) VALUES(?,?,?,?)",r.getRoleName(),r.getRemark(),r.getBizType(),r.getTenantId());r.setRoleId(jdbc.queryForObject("SELECT MAX(role_id) FROM role",Long.class));return null;}).when(roles).save(any(),anyList(),anyList());
  doAnswer(inv->{Role r=inv.getArgument(0);jdbc.update("UPDATE role SET role_name=?,remark=? WHERE role_id=?",r.getRoleName(),r.getRemark(),r.getRoleId());return null;}).when(roles).update(any(),anyList(),anyList(),anyInt(),nullable(Long.class));
  when(roles.getByRoleId(anyLong(),anyInt(),nullable(Long.class))).thenAnswer(inv->{long id=inv.getArgument(0);var rows=jdbc.queryForList("SELECT * FROM role WHERE role_id=?",id);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");var r=new RoleVO();r.setRoleId(id);r.setRoleName(rows.get(0).get("role_name").toString());r.setRemark(Objects.toString(rows.get(0).get("remark"),""));r.setMenuIds(List.of());r.setMenuPermissionIds(List.of());return r;});
  service=new ManagementRoleService(jdbc,roles,auth);identity(2,null);
 }
 @AfterEach void cleanup(){AuthUserContext.clean();}
 private void identity(int type,Long tenant){var a=new UserInfoInTokenBO();a.setUserId(101L);a.setSysType(type);a.setTenantId(tenant);AuthUserContext.set(a);}
 private ObjectNode resource()throws Exception{return(ObjectNode)json.readTree("{\"menuId\":\"11\",\"name\":\"接口资源\",\"method\":\"GET\",\"path\":\"/mall4cloud_order/m/order/page\",\"permission\":\"reg:read\",\"sysType\":1}");}
 private ObjectNode role()throws Exception{return(ObjectNode)json.readTree("{\"roleName\":\"合成角色\",\"remark\":\"角色说明\",\"menuIds\":[],\"menuPermissionIds\":[],\"status\":1}");}
 private long resourceId(){return jdbc.queryForObject("SELECT MAX(menu_permission_id) FROM menu_permission",Long.class);}
 private long roleId(){return jdbc.queryForObject("SELECT MAX(role_id) FROM role",Long.class);}
 private String code(Runnable task){return assertThrows(ApiV1Exception.class,task::run).getCode();}
 @Test void platformCanManageMerchantCatalogWithFrozenMethodAndVersion()throws Exception {
  var b=resource();tx.executeWithoutResult(s->resources.save(b,false));long id=resourceId();assertEquals("GET",resources.get(id).get("method"));assertEquals(1,resources.get(id).get("sysType"));assertEquals(1,resources.get(id).get("version"));
  b.put("menuPermissionId",Long.toString(id)).put("version",1).put("method","PATCH");tx.executeWithoutResult(s->resources.save(b,true));assertEquals("PATCH",resources.get(id).get("method"));assertEquals(2,resources.get(id).get("version"));
  assertEquals("VERSION_CONFLICT",code(()->tx.executeWithoutResult(s->resources.save(b,true))));
  assertEquals("VERSION_CONFLICT",code(()->tx.executeWithoutResult(s->resources.delete(id,1))));tx.executeWithoutResult(s->resources.delete(id,2));assertEquals("NOT_FOUND",code(()->resources.get(id)));
 }
 @Test void crossCatalogParentInvalidMethodAndConsumerCannotMutate()throws Exception{
  var b=resource();b.put("sysType",2);assertEquals("NOT_FOUND",code(()->resources.save(b,false)));b.put("sysType",1).put("method","INVALID");assertEquals("VALIDATION_FAILED",code(()->resources.save(b,false)));identity(0,null);assertEquals("FORBIDDEN",code(()->resources.page(1,20,null)));assertEquals("FORBIDDEN",code(()->service.list()));identity(2,77L);assertEquals("FORBIDDEN",code(()->resources.get(1)));
 }
 @Test void assignedResourcesCannotChangeMeaningOrBeDeletedButCanBeRenamed()throws Exception{
  var b=resource();tx.executeWithoutResult(s->resources.save(b,false));long id=resourceId();jdbc.update("INSERT INTO role_menu VALUES(91,NULL,?)",id);b.put("menuPermissionId",Long.toString(id)).put("version",1).put("path","/mall4cloud_order/m/other");assertEquals("RESOURCE_IN_USE",code(()->tx.executeWithoutResult(s->resources.save(b,true))));assertEquals("RESOURCE_IN_USE",code(()->tx.executeWithoutResult(s->resources.delete(id,1))));
  b.put("path","/mall4cloud_order/m/order/page").put("name","已改名");tx.executeWithoutResult(s->resources.save(b,true));assertEquals("已改名",resources.get(id).get("name"));assertEquals(2,resources.get(id).get("version"));
 }
 @Test void failedTransactionDoesNotEvictOrPersistButCommitInvalidatesCaches()throws Exception{
  var b=resource();var c=cache.getCache(CacheNames.URI_PERMISSION_KEY);c.put("catalog","old");assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{resources.save(b,false);throw new IllegalStateException();}));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission",Integer.class));assertEquals("old",c.get("catalog",String.class));tx.executeWithoutResult(s->resources.save(b,false));assertNull(c.get("catalog"));
 }
 @Test void rolesExposeStatusRevisionAndRejectStaleWrites()throws Exception{
  var b=role();tx.executeWithoutResult(s->service.save(b,false));long id=roleId();assertEquals(1,service.get(id).get("version"));assertEquals(1,service.get(id).get("status"));b.put("roleId",Long.toString(id)).put("version",1).put("remark","修改角色");tx.executeWithoutResult(s->service.save(b,true));assertEquals(2,service.get(id).get("version"));assertEquals("VERSION_CONFLICT",code(()->tx.executeWithoutResult(s->service.save(b,true))));verify(roles,times(1)).update(any(),anyList(),anyList(),eq(2),isNull());
 }
 @Test void assignedRoleCannotBeDisabledAndInactiveRolesAreNotAssignable()throws Exception{
  var b=role();tx.executeWithoutResult(s->service.save(b,false));long id=roleId();jdbc.update("INSERT INTO user_role VALUES(100,?)",id);b.put("roleId",Long.toString(id)).put("version",1).put("status",0);assertEquals("RESOURCE_IN_USE",code(()->tx.executeWithoutResult(s->service.save(b,true))));assertEquals(1,service.get(id).get("version"));jdbc.update("DELETE FROM user_role");tx.executeWithoutResult(s->service.save(b,true));assertTrue(service.list().isEmpty());
 }
 @Test void foreignMenuCannotBeGrantedAndPageBoundsAreValidated()throws Exception{
  var b=role();b.withArray("menuIds").add("11");assertEquals("FORBIDDEN",code(()->tx.executeWithoutResult(s->service.save(b,false))));verify(roles,never()).save(any(),anyList(),anyList());assertEquals("VALIDATION_FAILED",code(()->service.page(1,0,null)));assertEquals("VALIDATION_FAILED",code(()->resources.page(501,20,null)));
 }
 @Test void resourceSearchFiltersBeforeCountingAndKeepsCatalogScope()throws Exception{
  var first=resource();first.put("name","目标订单接口").put("path","/mall4cloud_order/m/order/page");
  tx.executeWithoutResult(s->resources.save(first,false));
  var other=resource();other.put("name","会员接口").put("path","/mall4cloud_user/p/members/page").put("sysType",2).put("menuId","22");
  tx.executeWithoutResult(s->resources.save(other,false));
  assertEquals(1L,resources.page(1,10,2,"会员接口").get("total"));
  assertEquals(0L,resources.page(1,10,1,"会员接口").get("total"));
  var matched=resources.page(1,1,1,"目标订单");
  assertEquals(1L,matched.get("total"));assertEquals(1L,matched.get("pages"));assertEquals(1,((List<?>)matched.get("list")).size());
  var missing=resources.page(1,10,1,"DF28-P-NO-MATCH-9999");
  assertEquals(0L,missing.get("total"));assertEquals(0L,missing.get("pages"));assertTrue(((List<?>)missing.get("list")).isEmpty());
  assertEquals(1L,resources.page(1,10,1,null).get("total"));
 }
 @Test void merchantRoleSearchUsesTheTenantScopedBackendKeyword()throws Exception{
  identity(1,2001L);
  jdbc.update("INSERT INTO role(role_name,remark,biz_type,tenant_id) VALUES('目标角色','',1,2001),('另店角色','',1,2002),('平台角色','',2,NULL)");
  var matched=service.page(1,10,"目标");
  assertEquals(1L,matched.get("total"));assertEquals(1,((List<?>)matched.get("list")).size());
  var missing=service.page(1,10,"DF28-P-NO-MATCH-9999");
  assertEquals(0L,missing.get("total"));assertEquals(0L,missing.get("pages"));assertTrue(((List<?>)missing.get("list")).isEmpty());
  assertEquals(1L,service.page(1,10,null).get("total"));
 }
}
