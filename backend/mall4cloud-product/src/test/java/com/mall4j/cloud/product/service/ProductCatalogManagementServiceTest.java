package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.CatalogManagementWrite;
import com.mall4j.cloud.product.vo.CatalogManagementPage;
import io.seata.spring.annotation.GlobalTransactional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Isolated SQL fixtures exercise ownership, CAS, tree changes and value identity preservation. */
class ProductCatalogManagementServiceTest {
    private JdbcTemplate jdbc;
    private ProductCatalogManagementService service;
    private FileReferenceFeignClient files;
    private TransactionTemplate tx;

    @BeforeEach void setUp() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:catalog_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource); tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        jdbc.execute("CREATE TABLE category(category_id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id BIGINT,parent_id BIGINT,name VARCHAR(255),path VARCHAR(255),level INT,seq INT,status INT,version INT DEFAULT 1,img_file_id BIGINT,img_url VARCHAR(2048),img_owner_user_id BIGINT)");
        jdbc.execute("CREATE TABLE brand(brand_id BIGINT AUTO_INCREMENT PRIMARY KEY,name VARCHAR(100),first_letter CHAR(1),seq INT,status INT,version INT DEFAULT 1,logo_file_id BIGINT,img_url VARCHAR(2048),logo_owner_user_id BIGINT)");
        jdbc.execute("CREATE TABLE attr(attr_id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id BIGINT,name VARCHAR(100),attr_type INT,search_type INT,status INT,version INT DEFAULT 1)");
        jdbc.execute("CREATE TABLE attr_value(attr_value_id BIGINT AUTO_INCREMENT PRIMARY KEY,attr_id BIGINT,value VARCHAR(100))");
        jdbc.execute("CREATE TABLE attr_category(attr_category_id BIGINT AUTO_INCREMENT PRIMARY KEY,attr_id BIGINT,category_id BIGINT)");
        jdbc.execute("CREATE TABLE category_brand(id BIGINT AUTO_INCREMENT PRIMARY KEY,brand_id BIGINT,category_id BIGINT)");
        jdbc.execute("CREATE TABLE spu(spu_id BIGINT AUTO_INCREMENT PRIMARY KEY,category_id BIGINT,shop_category_id BIGINT,brand_id BIGINT)");
        jdbc.execute("CREATE TABLE spu_attr_value(spu_id BIGINT,attr_id BIGINT,attr_value_id BIGINT)");
        jdbc.execute("CREATE TABLE spu_sku_attr_value(sku_id BIGINT,attr_id BIGINT,attr_value_id BIGINT)");
        files = mock(FileReferenceFeignClient.class);
        service = new ProductCatalogManagementService(jdbc, files, mock(CategoryService.class), mock(AttrService.class), mock(BrandService.class));
        identity(1, 301L, 41L);
    }
    @AfterEach void clearIdentity() { AuthUserContext.clean(); }

    @Test void categoryDepthAndPathAreDerivedAndCrossShopParentsAreRejected() {
        long root = category(301, 0, "Root");
        write(() -> service.saveCategory(categoryWrite(null, null, "Child", root, null), false));
        Map<String, Object> child = jdbc.queryForMap("SELECT * FROM category WHERE name='Child'");
        assertEquals(1, ((Number) child.get("level")).intValue()); assertEquals(String.valueOf(root), child.get("path"));
        assertEquals("SHOP", service.category(((Number) child.get("category_id")).longValue()).get("scope"));
        long foreign = category(302, 0, "Foreign");
        assertCode("VALIDATION_FAILED", () -> write(() -> service.saveCategory(categoryWrite(null, null, "Illegal", foreign, null), false)));
        assertEquals(0, count("SELECT COUNT(*) FROM category WHERE name='Illegal'"));
    }

    @Test void categoryMoveUpdatesDescendantPathsAndVersionsWithoutCycles() {
        long a = category(301, 0, "A"), b = category(301, a, "B"), other = category(301, 0, "Other");
        write(() -> service.saveCategory(categoryWrite(a, 1, "A", other, null), true));
        Map<String, Object> result = service.category(b);
        assertEquals(other + "-" + a, result.get("path")); assertEquals(2, result.get("level"));
        assertEquals(2, result.get("version"));
        assertCode("VALIDATION_FAILED", () -> write(() -> service.saveCategory(categoryWrite(other, 1, "Other", b, null), true)));
        assertEquals("0", service.category(other).get("parentId"));
    }

    @Test void categoryMoveThatWouldPushAChildPastThreeLevelsIsRejectedAtomically() {
        long a = category(301, 0, "A"), b = category(301, a, "B"), c = category(301, b, "C"), other = category(301, 0, "Other");
        assertCode("VALIDATION_FAILED", () -> write(() -> service.saveCategory(categoryWrite(a, 1, "A", other, null), true)));
        assertEquals("0", service.category(a).get("parentId")); assertEquals(1, service.category(c).get("version"));
    }

    @Test void staleVersionAndForeignOwnershipAreRejectedBeforeClaimingAnyFile() {
        long own = category(301, 0, "Own"), foreign = category(302, 0, "Foreign");
        assertCode("VERSION_CONFLICT", () -> write(() -> service.saveCategory(categoryWrite(own, 99, "Own", 0, 81L), true)));
        assertCode("NOT_FOUND", () -> write(() -> service.saveCategory(categoryWrite(foreign, 1, "Foreign", 0, 81L), true)));
        verifyNoInteractions(files);
        assertCode("VALIDATION_FAILED", () -> write(() -> service.deleteCategory(own, null)));
    }

    @Test void categoryDeleteChecksShopCategoryReferencesAndStateCannotHideLiveChildren() {
        long root = category(301, 0, "Root"), child = category(301, root, "Child");
        jdbc.update("INSERT INTO spu(category_id,shop_category_id) VALUES(999,?)", child);
        assertCode("VALIDATION_FAILED", () -> write(() -> service.deleteCategory(child, 1)));
        assertCode("VALIDATION_FAILED", () -> write(() -> service.categoryState(new CatalogManagementWrite.State(root, null, 1, 0))));
        assertEquals(1, service.category(root).get("status"));
    }

    @Test void disablingThenReenablingCategoryUsesCasAndDoesNotChangeProducts() {
        long root = category(301, 0, "Root");
        write(() -> service.categoryState(new CatalogManagementWrite.State(root, null, 1, 0)));
        assertEquals(2, service.category(root).get("version")); assertEquals(0, service.category(root).get("status"));
        assertCode("VERSION_CONFLICT", () -> write(() -> service.categoryState(new CatalogManagementWrite.State(root, null, 1, 1))));
        write(() -> service.categoryState(new CatalogManagementWrite.State(root, null, 2, 1)));
        assertEquals(3, service.category(root).get("version")); assertEquals(0, count("SELECT COUNT(*) FROM spu"));
    }

    @Test void attributeWritesMapFrozenFieldsAndKeepExistingValueIdsWhenAddingChoices() {
        long cat = category(301, 0, "Shop");
        write(() -> service.saveAttribute(attributeWrite(null, null, "BASIC", List.of("A"), List.of(cat)), false));
        long id = jdbc.queryForObject("SELECT attr_id FROM attr", Long.class);
        long first = jdbc.queryForObject("SELECT attr_value_id FROM attr_value", Long.class);
        jdbc.update("INSERT INTO spu_attr_value VALUES(1,?,?)", id, first);
        write(() -> service.saveAttribute(attributeWrite(id, 1, "BASIC", List.of("A", "B"), List.of(cat)), true));
        assertEquals(first, jdbc.queryForObject("SELECT attr_value_id FROM attr_value WHERE value='A'", Long.class));
        Map<String, Object> view = service.attribute(id);
        assertEquals("BASIC", view.get("type")); assertEquals(List.of("A", "B"), view.get("values"));
        assertEquals(List.of(String.valueOf(cat)), view.get("categoryIds")); assertEquals(false, view.get("searchable"));
        assertEquals(2, view.get("version"));
        assertCode("VALIDATION_FAILED", () -> write(() -> service.saveAttribute(attributeWrite(id, 2, "BASIC", List.of("B"), List.of(cat)), true)));
        assertCode("VALIDATION_FAILED", () -> write(() -> service.deleteAttribute(id, 2)));
        assertEquals(2, service.attribute(id).get("version"));
    }

    @Test void attributeOwnershipAndCategoryScopeCannotBeForged() {
        long platformCategory = category(0, 0, "Platform"), own = category(301, 0, "Own");
        assertCode("VALIDATION_FAILED", () -> write(() -> service.saveAttribute(attributeWrite(null, null, "BASIC", List.of("A"), List.of(platformCategory)), false)));
        write(() -> service.saveAttribute(attributeWrite(null, null, "BASIC", List.of("A"), List.of(own)), false));
        long id = jdbc.queryForObject("SELECT attr_id FROM attr", Long.class);
        identity(1, 302L, 42L);
        assertCode("NOT_FOUND", () -> write(() -> service.deleteAttribute(id, 1)));
        assertCode("NOT_FOUND", () -> service.attribute(id));
    }

    @Test void attributePaginationReturnsCountAndExactStablePageMetadata() {
        for (int i = 0; i < 23; i++) jdbc.update("INSERT INTO attr(shop_id,name,attr_type,search_type,status) VALUES(301,?,0,0,1)", "Size" + i);
        jdbc.update("INSERT INTO attr(shop_id,name,attr_type,search_type,status) VALUES(302,'Foreign',0,0,1)");
        PageDTO page = new PageDTO(); page.setPageNum(2); page.setPageSize(20);
        CatalogManagementPage<Map<String, Object>> result = service.attributePage(page, "Size");
        assertEquals(23L, result.getTotal()); assertEquals(2, result.getPages());
        assertEquals(2, result.getPageNum()); assertEquals(20, result.getPageSize()); assertEquals(3, result.getList().size());
        assertTrue(result.getList().stream().allMatch(row -> "301".equals(row.get("shopId"))));
    }

    @Test void paginationRejectsOutOfRangePagesAndNeverTurnsThemIntoAnUnboundedList() {
        PageDTO page = new PageDTO(); page.setPageNum(501); page.setPageSize(20);
        assertCode("VALIDATION_FAILED", () -> service.attributePage(page, null));
        page.setPageNum(1); page.setPageSize(101);
        assertCode("VALIDATION_FAILED", () -> service.attributePage(page, null));
        page.setPageNum(0); page.setPageSize(20);
        assertCode("VALIDATION_FAILED", () -> service.attributePage(page, null));
    }

    @Test void platformBrandUsesOwnedReadyFileAndReleasesOnlyPreviousStoredUploader() {
        identity(2, 0L, 71L); long cat = category(0, 0, "Platform");
        when(files.claim(any())).thenAnswer(call -> ServerResponseEntity.success(List.of(ready(call.<FileReferenceRequest>getArgument(0).getFileIds().get(0)))));
        when(files.release(any())).thenReturn(ServerResponseEntity.success());
        write(() -> service.saveBrand(brandWrite(null, null, 81L, cat), false));
        long id = jdbc.queryForObject("SELECT brand_id FROM brand", Long.class);
        assertEquals("81", service.brand(id).get("logoFileId")); assertEquals(1, service.brand(id).get("version"));
        assertFalse(service.brand(id).containsKey("logoOwnerUserId"));
        identity(2, 0L, 72L);
        write(() -> service.saveBrand(brandWrite(id, 1, 82L, cat), true));
        ArgumentCaptor<FileReferenceRequest> release = ArgumentCaptor.forClass(FileReferenceRequest.class);
        verify(files).release(release.capture());
        assertEquals(71L, release.getValue().getOwnerUserId()); assertEquals(List.of(81L), release.getValue().getFileIds());
        assertEquals(2, release.getValue().getOwnerSysType()); assertNull(release.getValue().getTenantId());
        assertEquals("BRAND_" + id, release.getValue().getReferenceId());
        write(() -> service.deleteBrand(id, 2));
        assertEquals(0, count("SELECT COUNT(*) FROM brand"));
    }

    @Test void failedFileClaimRollsBackTheBrandAndDoesNotReleaseAnyReference() {
        identity(2, 0L, 71L); long cat = category(0, 0, "Platform");
        when(files.claim(any())).thenReturn(ServerResponseEntity.fail("FILE_NOT_READY", "pending"));
        assertCode("FILE_NOT_READY", () -> write(() -> service.saveBrand(brandWrite(null, null, 81L, cat), false)));
        assertEquals(0, count("SELECT COUNT(*) FROM brand")); verify(files, never()).release(any());
    }

    @Test void unscannedImageIsRejectedAndMerchantCannotUsePlatformBrandManagement() {
        assertCode("FORBIDDEN", () -> service.brand(1L));
        identity(2, 0L, 71L); long cat = category(0, 0, "Platform");
        FileReferenceVO image = ready(81L); image.setScanState("PENDING");
        when(files.claim(any())).thenReturn(ServerResponseEntity.success(List.of(image)));
        assertCode("FILE_NOT_READY", () -> write(() -> service.saveBrand(brandWrite(null, null, 81L, cat), false)));
        assertEquals(0, count("SELECT COUNT(*) FROM brand"));
    }

    @Test void fileChangingMethodsRequireBothLocalAndGlobalRollbackBoundaries() throws Exception {
        for (String name : List.of("saveCategory", "saveBrand", "deleteCategory", "deleteBrand")) {
            var method = java.util.Arrays.stream(ProductCatalogManagementService.class.getMethods()).filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
            assertNotNull(method.getAnnotation(GlobalTransactional.class)); assertNotNull(method.getAnnotation(Transactional.class));
        }
    }

    private void write(Runnable action) { tx.executeWithoutResult(status -> action.run()); }
    private long count(String sql) { return jdbc.queryForObject(sql, Long.class); }
    private long category(long shop, long parent, String name) {
        int depth = parent == 0 ? 0 : jdbc.queryForObject("SELECT level FROM category WHERE category_id=?", Integer.class, parent) + 1;
        String path = "";
        if (parent != 0) { String prefix = jdbc.queryForObject("SELECT path FROM category WHERE category_id=?", String.class, parent); path = prefix.isEmpty() ? String.valueOf(parent) : prefix + "-" + parent; }
        jdbc.update("INSERT INTO category(shop_id,parent_id,name,path,level,seq,status,version) VALUES(?,?,?,?,?,0,1,1)", shop, parent, name, path, depth);
        return jdbc.queryForObject("SELECT category_id FROM category WHERE name=? AND shop_id=?", Long.class, name, shop);
    }
    private CatalogManagementWrite.Category categoryWrite(Long id, Integer version, String name, long parent, Long image) {
        return new CatalogManagementWrite.Category(id, version, "SHOP", name, parent, image, 0, 1);
    }
    private CatalogManagementWrite.Attribute attributeWrite(Long id, Integer version, String type, List<String> values, List<Long> cats) {
        return new CatalogManagementWrite.Attribute(id, version, "Size", type, values, false, cats, 1);
    }
    private CatalogManagementWrite.Brand brandWrite(Long id, Integer version, Long file, long category) {
        return new CatalogManagementWrite.Brand(id, version, "Brand", "B", file, List.of(category), 0, 1);
    }
    private static FileReferenceVO ready(long id) {
        var image = new FileReferenceVO(); image.setFileId(id); image.setStatus("READY"); image.setScene("SHOP_BANNER");
        image.setScanState("CLEAN"); image.setPrivateFile(false); image.setUrl("https://files.example.test/" + id + ".png"); return image;
    }
    private static void identity(int type, Long tenant, Long userId) {
        var user = new UserInfoInTokenBO(); user.setSysType(type); user.setTenantId(tenant); user.setUserId(userId); AuthUserContext.set(user);
    }
    private static void assertCode(String code, Runnable action) { assertEquals(code, assertThrows(ApiV1Exception.class, action::run).getCode()); }
}
