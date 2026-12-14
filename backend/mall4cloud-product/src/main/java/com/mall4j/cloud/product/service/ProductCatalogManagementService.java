package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.product.vo.CatalogManagementPage;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.CatalogManagementWrite;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Statement;
import java.util.*;

/** Management projections over the existing catalog, with row locks and compare-and-set writes. */
@Service
public class ProductCatalogManagementService {
    private final JdbcTemplate jdbc;
    private final FileReferenceFeignClient files;
    private final CategoryService categories;
    private final AttrService attributes;
    private final BrandService brands;

    public ProductCatalogManagementService(JdbcTemplate jdbc, FileReferenceFeignClient files,
                                          CategoryService categories, AttrService attributes, BrandService brands) {
        this.jdbc = jdbc; this.files = files; this.categories = categories;
        this.attributes = attributes; this.brands = brands;
    }

    public List<Map<String, Object>> categoryList(boolean platform, Long parentId) {
        long owner = platform ? platformReadableOwner() : owner();
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM category WHERE shop_id=? ORDER BY seq,category_id", owner);
        return rows.stream().filter(r -> parentId == null || number(r, "parent_id") == parentId)
                .map(this::categoryView).toList();
    }

    public Map<String, Object> category(Long id) {
        positive(id, "categoryId");
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM category WHERE category_id=? AND shop_id=?", id, owner());
        // A merchant may select an enabled platform category when editing a product, but may never write it.
        if (rows.isEmpty() && owner() != 0) rows = jdbc.queryForList(
                "SELECT * FROM category WHERE category_id=? AND shop_id=0 AND status=1", id);
        return categoryView(required(rows));
    }

    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void saveCategory(CatalogManagementWrite.Category input, boolean update) {
        long shop = owner(); validateScope(input.scope(), shop);
        String name = text(input.name(), 255, "name"); state(input.status()); sequence(input.seq());
        if (input.parentId() == null || input.parentId() < 0) invalid("parentId", "请选择有效的上级分类");
        if (update) positive(input.categoryId(), "categoryId"); else absent(input.categoryId(), "categoryId");
        List<Map<String, Object>> tree = jdbc.queryForList(
                "SELECT * FROM category WHERE shop_id=? ORDER BY category_id FOR UPDATE", shop);
        Map<Long, Map<String, Object>> byId = index(tree, "category_id");
        Map<String, Object> previous = update ? requireOwned(byId.get(input.categoryId())) : null;
        if (update) version(previous, input.version());
        long id = update ? input.categoryId() : -1;
        List<Long> ancestors = ancestors(input.parentId(), byId, id);
        int depth = ancestors.size();
        if (depth > 2) invalid("parentId", "分类最多三级");
        String path = join(ancestors);
        for (Map<String, Object> row : tree) {
            if (number(row, "parent_id") == input.parentId() && number(row, "category_id") != id
                    && name.equalsIgnoreCase(String.valueOf(row.get("name")))) invalid("name", "同级分类名称已存在");
        }
        if (input.status() == 1) for (Long parent : ancestors) {
            if (number(byId.get(parent), "status") != 1) invalid("parentId", "启用分类前须先启用上级分类");
        }
        if (update && input.status() == 0) assertCategoryUnused(id, tree);
        Map<Long, List<Long>> newPaths = new LinkedHashMap<>();
        if (update) {
            for (Map<String, Object> row : tree) {
                long child = number(row, "category_id");
                if (child == id) continue;
                List<Long> childAncestors = ancestors(number(row, "parent_id"), byId, child);
                int position = childAncestors.indexOf(id);
                if (position >= 0) {
                    List<Long> next = new ArrayList<>(ancestors);
                    next.addAll(childAncestors.subList(position, childAncestors.size()));
                    if (next.size() > 2) invalid("parentId", "移动后子分类将超过三级");
                    newPaths.put(child, next);
                }
            }
            changed(jdbc.update("UPDATE category SET name=?,parent_id=?,path=?,level=?,seq=?,status=?,version=version+1 "
                    + "WHERE category_id=? AND shop_id=? AND version=?", name, input.parentId(), path, depth,
                    input.seq(), input.status(), id, shop, input.version()));
        } else {
            id = insert("INSERT INTO category(shop_id,parent_id,name,path,level,seq,status,version) VALUES(?,?,?,?,?,?,?,1)",
                    shop, input.parentId(), name, path, depth, input.seq(), input.status());
        }
        for (Map.Entry<Long, List<Long>> child : newPaths.entrySet()) jdbc.update(
                "UPDATE category SET path=?,level=?,version=version+1 WHERE category_id=? AND shop_id=?",
                join(child.getValue()), child.getValue().size(), child.getKey(), shop);
        Long imageOwner = imageOwner(previous, "img_file_id", "img_owner_user_id", input.imgFileId());
        String url = image(input.imgFileId(), "CAT_" + id, imageOwner);
        jdbc.update("UPDATE category SET img_file_id=?,img_url=?,img_owner_user_id=? WHERE category_id=? AND shop_id=?", input.imgFileId(), url, imageOwner, id, shop);
        if (previous != null) release(previous, "img_file_id", "img_owner_user_id", input.imgFileId(), "CAT_" + id);
        evictCategoryTree(shop, tree, input.parentId());
    }

    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void deleteCategory(Long id, Integer expectedVersion) {
        positive(id, "categoryId"); long shop = owner();
        List<Map<String, Object>> tree = jdbc.queryForList("SELECT * FROM category WHERE shop_id=? ORDER BY category_id FOR UPDATE", shop);
        Map<String, Object> current = requireOwned(index(tree, "category_id").get(id)); version(current, expectedVersion);
        if (count("SELECT COUNT(*) FROM category WHERE parent_id=?", id) > 0
                || count("SELECT COUNT(*) FROM attr_category WHERE category_id=?", id) > 0
                || count("SELECT COUNT(*) FROM category_brand WHERE category_id=?", id) > 0
                || count("SELECT COUNT(*) FROM spu WHERE category_id=? OR shop_category_id=?", id, id) > 0)
            invalid("categoryId", "分类仍被子分类、商品或基础资料使用，不能删除");
        changed(jdbc.update("DELETE FROM category WHERE category_id=? AND shop_id=? AND version=?", id, shop, expectedVersion));
        release(current, "img_file_id", "img_owner_user_id", null, "CAT_" + id);
        evictCategoryTree(shop, tree, number(current, "parent_id"));
    }

    @Transactional(rollbackFor = Exception.class)
    public void categoryState(CatalogManagementWrite.State input) {
        positive(input.categoryId(), "categoryId"); state(input.status()); long shop = owner();
        List<Map<String, Object>> tree = jdbc.queryForList("SELECT * FROM category WHERE shop_id=? ORDER BY category_id FOR UPDATE", shop);
        Map<Long, Map<String, Object>> byId = index(tree, "category_id");
        Map<String, Object> row = requireOwned(byId.get(input.categoryId())); version(row, input.version());
        if (input.status() == 0) assertCategoryUnused(input.categoryId(), tree);
        if (input.status() == 1) for (Long parent : ancestors(number(row, "parent_id"), byId, input.categoryId()))
            if (number(byId.get(parent), "status") != 1) invalid("status", "启用分类前须先启用上级分类");
        changed(jdbc.update("UPDATE category SET status=?,version=version+1 WHERE category_id=? AND shop_id=? AND version=?",
                input.status(), input.categoryId(), shop, input.version()));
        evictCategoryTree(shop, List.of(row), number(row, "parent_id"));
    }

    public CatalogManagementPage<Map<String, Object>> attributePage(PageDTO page, String name) {
        long shop = owner();
        return page(page, "attr", "shop_id=? AND name LIKE ?", new Object[]{shop, like(name)}, "attr_id", this::attributeView);
    }

    public Map<String, Object> attribute(Long id) {
        positive(id, "attrId");
        return attributeView(required(jdbc.queryForList("SELECT * FROM attr WHERE attr_id=? AND shop_id=?", id, owner())));
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveAttribute(CatalogManagementWrite.Attribute input, boolean update) {
        long shop = owner(); String name = text(input.name(), 100, "name"); state(input.status());
        if (!Set.of("BASIC", "SALE").contains(input.type() == null ? "" : input.type())) invalid("type", "属性类型无效");
        if (input.searchable() == null || ("SALE".equals(input.type()) && input.searchable())) invalid("searchable", "销售规格不能作为搜索属性");
        List<String> values = input.values();
        if (values == null || values.isEmpty() || values.size() > 100) invalid("values", "属性值须为1至100项");
        values = values.stream().map(v -> text(v, 100, "values")).toList();
        if (new HashSet<>(values).size() != values.size()) invalid("values", "属性值不能重复");
        if (update) positive(input.attrId(), "attrId"); else absent(input.attrId(), "attrId");
        List<Long> categoryIds = validCategories(input.categoryIds(), shop);
        if ("BASIC".equals(input.type()) && categoryIds.isEmpty()) invalid("categoryIds", "基本属性必须关联分类");
        long id;
        List<Long> oldCategories = List.of();
        if (update) {
            id = input.attrId();
            Map<String, Object> old = required(jdbc.queryForList("SELECT * FROM attr WHERE attr_id=? AND shop_id=? FOR UPDATE", id, shop));
            version(old, input.version());
            // Product snapshots refer to stable value IDs. In-use values may not silently disappear or change type.
            boolean inUse = attributeInUse(id);
            if (inUse && number(old, "attr_type") != ("BASIC".equals(input.type()) ? 1 : 0)) invalid("type", "商品正在使用此属性，不能修改类型");
            if (inUse && input.status() == 0) invalid("status", "商品正在使用此属性，不能停用");
            List<Map<String, Object>> oldValues = jdbc.queryForList("SELECT * FROM attr_value WHERE attr_id=? ORDER BY attr_value_id", id);
            for (Map<String, Object> oldValue : oldValues) {
                if (!values.contains(String.valueOf(oldValue.get("value"))) && valueInUse(number(oldValue, "attr_value_id")))
                    invalid("values", "商品正在使用的属性值不能删除");
            }
            oldCategories = categoryIds("attr_category", "attr_id", id);
            changed(jdbc.update("UPDATE attr SET name=?,attr_type=?,search_type=?,status=?,version=version+1 WHERE attr_id=? AND shop_id=? AND version=?",
                    name, "BASIC".equals(input.type()) ? 1 : 0, input.searchable() ? 1 : 0, input.status(), id, shop, input.version()));
            for (Map<String, Object> row : oldValues) if (!values.contains(String.valueOf(row.get("value"))))
                jdbc.update("DELETE FROM attr_value WHERE attr_value_id=? AND attr_id=?", row.get("attr_value_id"), id);
        } else {
            id = insert("INSERT INTO attr(shop_id,name,attr_type,search_type,status,version) VALUES(?,?,?,?,?,1)",
                    shop, name, "BASIC".equals(input.type()) ? 1 : 0, input.searchable() ? 1 : 0, input.status());
        }
        for (String value : values) {
            List<String> equivalent = jdbc.queryForList("SELECT value FROM attr_value WHERE attr_id=? AND value=?", String.class, id, value);
            if (equivalent.isEmpty()) jdbc.update("INSERT INTO attr_value(attr_id,value) VALUES(?,?)", id, value);
            else if (!equivalent.contains(value)) invalid("values", "属性值与现有选项重复或冲突");
        }
        replaceCategories("attr_category", "attr_id", id, categoryIds);
        List<Long> affected = new ArrayList<>(oldCategories); affected.addAll(categoryIds);
        afterCommit(() -> attributes.removeAttrByCategoryId(affected));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteAttribute(Long id, Integer expectedVersion) {
        positive(id, "attrId"); long shop = owner();
        Map<String, Object> row = required(jdbc.queryForList("SELECT * FROM attr WHERE attr_id=? AND shop_id=? FOR UPDATE", id, shop));
        version(row, expectedVersion);
        if (attributeInUse(id)) invalid("attrId", "商品正在使用此属性，不能删除");
        List<Long> affected = categoryIds("attr_category", "attr_id", id);
        changed(jdbc.update("DELETE FROM attr WHERE attr_id=? AND shop_id=? AND version=?", id, shop, expectedVersion));
        jdbc.update("DELETE FROM attr_value WHERE attr_id=?", id);
        jdbc.update("DELETE FROM attr_category WHERE attr_id=?", id);
        afterCommit(() -> attributes.removeAttrByCategoryId(affected));
    }

    public CatalogManagementPage<Map<String, Object>> brandPage(PageDTO page, String name) {
        platform();
        return page(page, "brand", "name LIKE ?", new Object[]{like(name)}, "brand_id", this::brandView);
    }

    public Map<String, Object> brand(Long id) {
        platform(); positive(id, "brandId");
        return brandView(required(jdbc.queryForList("SELECT * FROM brand WHERE brand_id=?", id)));
    }

    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void saveBrand(CatalogManagementWrite.Brand input, boolean update) {
        platform(); String name = text(input.name(), 100, "name"); state(input.status()); sequence(input.seq());
        if (input.firstLetter() == null || !input.firstLetter().matches("[A-Z]")) invalid("firstLetter", "首字母须为A至Z");
        positive(input.logoFileId(), "logoFileId");
        if (update) positive(input.brandId(), "brandId"); else absent(input.brandId(), "brandId");
        List<Long> selected = validCategories(input.categoryIds(), 0);
        if (selected.isEmpty()) invalid("categoryIds", "品牌必须关联平台分类");
        long id; List<Long> oldCategories = List.of(); Map<String, Object> previous = null;
        if (update) {
            id = input.brandId(); previous = required(jdbc.queryForList("SELECT * FROM brand WHERE brand_id=? FOR UPDATE", id));
            version(previous, input.version()); oldCategories = categoryIds("category_brand", "brand_id", id);
            changed(jdbc.update("UPDATE brand SET name=?,first_letter=?,seq=?,status=?,version=version+1 WHERE brand_id=? AND version=?",
                    name, input.firstLetter(), input.seq(), input.status(), id, input.version()));
        } else id = insert("INSERT INTO brand(name,first_letter,seq,status,version) VALUES(?,?,?,?,1)", name, input.firstLetter(), input.seq(), input.status());
        Long imageOwner = imageOwner(previous, "logo_file_id", "logo_owner_user_id", input.logoFileId());
        String url = image(input.logoFileId(), "BRAND_" + id, imageOwner);
        jdbc.update("UPDATE brand SET logo_file_id=?,img_url=?,logo_owner_user_id=? WHERE brand_id=?", input.logoFileId(), url, imageOwner, id);
        if (previous != null) release(previous, "logo_file_id", "logo_owner_user_id", input.logoFileId(), "BRAND_" + id);
        replaceCategories("category_brand", "brand_id", id, selected);
        List<Long> affected = new ArrayList<>(oldCategories); affected.addAll(selected);
        afterCommit(() -> brands.removeCache(affected));
    }

    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void deleteBrand(Long id, Integer expectedVersion) {
        platform(); positive(id, "brandId");
        Map<String, Object> row = required(jdbc.queryForList("SELECT * FROM brand WHERE brand_id=? FOR UPDATE", id)); version(row, expectedVersion);
        if (count("SELECT COUNT(*) FROM spu WHERE brand_id=?", id) > 0) invalid("brandId", "商品正在使用此品牌，不能删除");
        List<Long> affected = categoryIds("category_brand", "brand_id", id);
        changed(jdbc.update("DELETE FROM brand WHERE brand_id=? AND version=?", id, expectedVersion));
        jdbc.update("DELETE FROM category_brand WHERE brand_id=?", id);
        release(row, "logo_file_id", "logo_owner_user_id", null, "BRAND_" + id);
        afterCommit(() -> brands.removeCache(affected));
    }

    @Transactional(rollbackFor = Exception.class)
    public void brandState(CatalogManagementWrite.State input) {
        platform(); positive(input.brandId(), "brandId"); state(input.status());
        Map<String, Object> row = required(jdbc.queryForList("SELECT * FROM brand WHERE brand_id=? FOR UPDATE", input.brandId())); version(row, input.version());
        changed(jdbc.update("UPDATE brand SET status=?,version=version+1 WHERE brand_id=? AND version=?", input.status(), input.brandId(), input.version()));
        List<Long> affected = categoryIds("category_brand", "brand_id", input.brandId());
        afterCommit(() -> brands.removeCache(affected));
    }

    private List<Long> validCategories(List<Long> selected, long shop) {
        if (selected == null || selected.size() > 100 || new HashSet<>(selected).size() != selected.size()) invalid("categoryIds", "分类列表无效");
        for (Long id : selected.stream().sorted(Comparator.nullsFirst(Comparator.naturalOrder())).toList()) {
            positive(id, "categoryIds");
            if (jdbc.queryForList("SELECT category_id FROM category WHERE category_id=? AND shop_id=? AND status=1 FOR UPDATE", id, shop).isEmpty())
                invalid("categoryIds", "分类不存在、已停用或不属于当前管理范围");
        }
        return List.copyOf(selected);
    }

    private Map<String, Object> categoryView(Map<String, Object> row) {
        Map<String, Object> out = view(row); out.put("scope", number(row, "shop_id") == 0 ? "PLATFORM" : "SHOP"); return out;
    }
    private Map<String, Object> attributeView(Map<String, Object> row) {
        Map<String, Object> out = view(row); long id = number(row, "attr_id");
        List<Map<String, Object>> values = jdbc.queryForList("SELECT * FROM attr_value WHERE attr_id=? ORDER BY attr_value_id", id);
        out.put("type", number(row, "attr_type") == 1 ? "BASIC" : "SALE"); out.put("searchable", number(row, "search_type") == 1);
        out.put("values", values.stream().map(v -> v.get("value")).toList());
        out.put("attrValues", values.stream().map(this::view).toList());
        out.put("categoryIds", categoryIds("attr_category", "attr_id", id).stream().map(String::valueOf).toList()); return out;
    }
    private Map<String, Object> brandView(Map<String, Object> row) {
        Map<String, Object> out = view(row); long id = number(row, "brand_id");
        out.put("categoryIds", categoryIds("category_brand", "brand_id", id).stream().map(String::valueOf).toList());
        out.put("categories", jdbc.queryForList("SELECT c.* FROM category c JOIN category_brand b ON b.category_id=c.category_id WHERE b.brand_id=? ORDER BY c.category_id", id)
                .stream().map(this::categoryView).toList()); return out;
    }
    private Map<String, Object> view(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        row.forEach((key, value) -> {
            if (key.toLowerCase(Locale.ROOT).endsWith("_owner_user_id")) return;
            String[] words = key.toLowerCase(Locale.ROOT).split("_"); StringBuilder camel = new StringBuilder(words[0]);
            for (int i = 1; i < words.length; i++) camel.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
            if (key.toLowerCase(Locale.ROOT).endsWith("_id") && value != null) value = String.valueOf(value);
            // JDBC driver date/time objects are not exposed as an unstable server-local representation.
            if (value instanceof java.sql.Timestamp stamp) value = stamp.toInstant().toString();
            else if (value instanceof java.time.LocalDateTime local) value = local.atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toString();
            out.put(camel.toString(), value);
        }); return out;
    }

    private CatalogManagementPage<Map<String, Object>> page(PageDTO page, String table, String where, Object[] args,
                                           String idColumn, java.util.function.Function<Map<String, Object>, Map<String, Object>> mapper) {
        if (page.getPageNum() == null || page.getPageNum() < 1 || page.getPageNum() > 500 || page.getPageSize() == null || page.getPageSize() < 1 || page.getPageSize() > 100)
            invalid("pageNum", "分页参数无效，每页最多100条");
        long total = count("SELECT COUNT(*) FROM " + table + " WHERE " + where, args);
        Object[] query = Arrays.copyOf(args, args.length + 2); query[args.length] = page.getPageSize();
        query[args.length + 1] = ((long) page.getPageNum() - 1) * page.getPageSize();
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM " + table + " WHERE " + where + " ORDER BY " + idColumn + " DESC LIMIT ? OFFSET ?", query);
        CatalogManagementPage<Map<String, Object>> result = new CatalogManagementPage<>(); result.setTotal(total); result.setPageNum(page.getPageNum()); result.setPageSize(page.getPageSize());
        result.setPages((int) ((total + page.getPageSize() - 1) / page.getPageSize())); result.setList(rows.stream().map(mapper).toList()); return result;
    }
    private String image(Long fileId, String referenceId, Long uploader) {
        if (fileId == null) return ""; positive(fileId, "imgFileId");
        FileReferenceRequest request = fileRequest(fileId, referenceId, uploader);
        ServerResponseEntity<List<FileReferenceVO>> response;
        try { response = files.claim(request); } catch (RuntimeException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (response == null || !response.isSuccess() || response.getData() == null || response.getData().size() != 1)
            throw ApiV1Exception.rejected("FILE_NOT_READY");
        FileReferenceVO image = response.getData().get(0);
        if (image == null || !Objects.equals(image.getFileId(), fileId) || !"READY".equals(image.getStatus())
                || !"SHOP_BANNER".equals(image.getScene()) || !"CLEAN".equals(image.getScanState())
                || Boolean.TRUE.equals(image.getPrivateFile()) || image.getUrl() == null || image.getUrl().isBlank())
            throw ApiV1Exception.rejected("FILE_NOT_READY");
        return image.getUrl();
    }
    private FileReferenceRequest fileRequest(Long fileId, String referenceId, Long uploader) {
        UserInfoInTokenBO user = identity();
        FileReferenceRequest request = new FileReferenceRequest(); request.setFileIds(List.of(fileId));
        request.setScene("SHOP_BANNER"); request.setReferenceType("SHOP_BANNER"); request.setReferenceId(referenceId);
        request.setOwnerSysType(user.getSysType()); request.setOwnerUserId(uploader); request.setTenantId(user.getSysType() == 1 ? user.getTenantId() : null); return request;
    }
    private Long imageOwner(Map<String, Object> previous, String fileColumn, String ownerColumn, Long next) {
        if (next == null) return null;
        if (previous != null && previous.get(fileColumn) != null && number(previous, fileColumn) == next
                && previous.get(ownerColumn) != null) return number(previous, ownerColumn);
        return identity().getUserId();
    }
    private void release(Map<String, Object> previous, String fileColumn, String ownerColumn, Long current, String referenceId) {
        if (previous.get(fileColumn) == null || previous.get(ownerColumn) == null
                || Objects.equals(number(previous, fileColumn), current)) return;
        ServerResponseEntity<Void> response;
        try { response = files.release(fileRequest(number(previous, fileColumn), referenceId, number(previous, ownerColumn))); }
        catch (RuntimeException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (response == null || (!response.isSuccess() && !"NOT_FOUND".equals(response.getCode())))
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
    }
    private long insert(String sql, Object... args) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> { var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]); return statement; }, key);
        if (key.getKey() == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); return key.getKey().longValue();
    }
    private List<Long> categoryIds(String table, String idColumn, long id) {
        return jdbc.queryForList("SELECT category_id FROM " + table + " WHERE " + idColumn + "=? ORDER BY category_id", Long.class, id);
    }
    private void replaceCategories(String table, String idColumn, long id, List<Long> selected) {
        jdbc.update("DELETE FROM " + table + " WHERE " + idColumn + "=?", id);
        for (Long category : selected) jdbc.update("INSERT INTO " + table + "(" + idColumn + ",category_id) VALUES(?,?)", id, category);
    }
    private void assertCategoryUnused(long id, List<Map<String, Object>> tree) {
        Map<Long, Map<String, Object>> byId = index(tree, "category_id");
        for (Map<String, Object> row : tree) {
            long candidate = number(row, "category_id");
            if ((candidate == id || ancestors(number(row, "parent_id"), byId, candidate).contains(id))
                    && (number(row, "status") == 1 && candidate != id
                    || count("SELECT COUNT(*) FROM spu WHERE category_id=? OR shop_category_id=?", candidate, candidate) > 0))
                invalid("status", "分类仍有启用子分类或关联商品，请先处理后停用");
        }
    }
    private boolean attributeInUse(long id) { return count("SELECT COUNT(*) FROM spu_attr_value WHERE attr_id=?", id) > 0 || count("SELECT COUNT(*) FROM spu_sku_attr_value WHERE attr_id=?", id) > 0; }
    private boolean valueInUse(long id) { return count("SELECT COUNT(*) FROM spu_attr_value WHERE attr_value_id=?", id) > 0 || count("SELECT COUNT(*) FROM spu_sku_attr_value WHERE attr_value_id=?", id) > 0; }
    private long count(String sql, Object... args) { Long value = jdbc.queryForObject(sql, Long.class, args); return value == null ? 0 : value; }
    private static List<Long> ancestors(long parent, Map<Long, Map<String, Object>> tree, long self) {
        LinkedList<Long> path = new LinkedList<>(); Set<Long> seen = new HashSet<>(); seen.add(self);
        while (parent != 0) {
            if (!seen.add(parent)) invalid("parentId", "分类不能形成循环");
            Map<String, Object> row = tree.get(parent); if (row == null) invalid("parentId", "上级分类不属于当前范围");
            path.addFirst(parent); if (path.size() > 2) invalid("parentId", "分类最多三级"); parent = number(row, "parent_id");
        } return path;
    }
    private static Map<Long, Map<String, Object>> index(List<Map<String, Object>> rows, String key) {
        Map<Long, Map<String, Object>> result = new LinkedHashMap<>(); for (Map<String, Object> row : rows) result.put(number(row, key), row); return result;
    }
    private void evictCategoryTree(long shop, List<Map<String, Object>> rows, long parent) {
        Set<Long> parents = new LinkedHashSet<>(); parents.add(0L); parents.add(parent);
        for (Map<String, Object> row : rows) { parents.add(number(row, "category_id")); parents.add(number(row, "parent_id")); }
        afterCommit(() -> parents.forEach(id -> categories.removeCategoryCache(shop, id)));
    }
    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) { action.run(); return; }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() { @Override public void afterCommit() { action.run(); } });
    }
    private static String join(List<Long> ids) { return String.join("-", ids.stream().map(String::valueOf).toList()); }
    private static long number(Map<String, Object> row, String key) { Object value = row.get(key); return value == null ? 0 : ((Number) value).longValue(); }
    private static Map<String, Object> required(List<Map<String, Object>> rows) { if (rows.isEmpty()) throw ApiV1Exception.rejected("NOT_FOUND"); return rows.get(0); }
    private static Map<String, Object> requireOwned(Map<String, Object> row) { if (row == null) throw ApiV1Exception.rejected("NOT_FOUND"); return row; }
    private static UserInfoInTokenBO identity() {
        UserInfoInTokenBO user = AuthUserContext.get();
        if (user == null || user.getUserId() == null || user.getUserId() <= 0 || user.getSysType() == null
                || (user.getSysType() != 1 && user.getSysType() != 2)
                || (user.getSysType() == 1 && (user.getTenantId() == null || user.getTenantId() <= 0))) throw ApiV1Exception.rejected("FORBIDDEN"); return user;
    }
    private static long owner() { UserInfoInTokenBO user = identity(); return user.getSysType() == 2 ? 0 : user.getTenantId(); }
    private static long platformReadableOwner() { identity(); return 0; }
    private static void platform() { if (identity().getSysType() != 2) throw ApiV1Exception.rejected("FORBIDDEN"); }
    private static void validateScope(String scope, long shop) { if (scope != null && !scope.equals(shop == 0 ? "PLATFORM" : "SHOP")) invalid("scope", "分类归属与当前身份不匹配"); }
    private static void version(Map<String, Object> row, Integer value) { if (value == null || value < 1) invalid("version", "必须提供当前版本号"); if (number(row, "version") != value) throw ApiV1Exception.rejected("VERSION_CONFLICT"); }
    private static void changed(int count) { if (count != 1) throw ApiV1Exception.rejected("VERSION_CONFLICT"); }
    private static void positive(Long id, String field) { if (id == null || id <= 0) invalid(field, "编号无效"); }
    private static void absent(Long id, String field) { if (id != null) invalid(field, "新建记录不能指定编号"); }
    private static void state(Integer value) { if (value == null || (value != 0 && value != 1)) invalid("status", "状态只能为0或1"); }
    private static void sequence(Integer value) { if (value == null || value < 0 || value > 999999) invalid("seq", "排序须为0至999999"); }
    private static String text(String value, int max, String field) { if (value == null || value.isBlank() || value.trim().length() > max) invalid(field, "必填且不能超出长度限制"); return value.trim(); }
    private static String like(String value) { if (value != null && value.length() > 100) invalid("keyword", "搜索词过长"); return "%" + (value == null ? "" : value.trim()) + "%"; }
    private static void invalid(String field, String message) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, message); }
}
