package com.mall4j.cloud.product.controller.admin;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.dto.CatalogManagementWrite;
import com.mall4j.cloud.product.service.ProductCatalogManagementService;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

/** Platform and merchant catalog forms share a route; ownership comes from the authenticated identity. */
@RestController("platformCategoryController")
@RequestMapping("/admin/category")
public class CategoryController {
    private final ProductCatalogManagementService catalog;
    public CategoryController(ProductCatalogManagementService catalog) { this.catalog = catalog; }
    @GetMapping("/page")
    public ServerResponseEntity<Map<String,Object>> page(@RequestParam(defaultValue="1") int pageNum,
            @RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String keyword,
            @RequestParam(required=false) Integer status) {
        com.mall4j.cloud.common.util.BusinessInput.page(pageNum,pageSize);
        if(keyword!=null && (keyword.length()>100 || keyword.chars().anyMatch(Character::isISOControl)))throw com.mall4j.cloud.common.util.BusinessInput.field("keyword","关键词无效");
        if(status!=null && status!=0 && status!=1)throw com.mall4j.cloud.common.util.BusinessInput.field("status","状态无效");
        var all=catalog.categoryList(false,null).stream().filter(row->(keyword==null || row.get("name").toString().contains(keyword)) && (status==null || ((Number)row.get("status")).intValue()==status)).toList();
        int start=Math.min(all.size(),(pageNum-1)*pageSize),end=Math.min(all.size(),start+pageSize);
        return ServerResponseEntity.success(Map.of("list",all.subList(start,end),"total",all.size(),"pages",(all.size()+pageSize-1)/pageSize,"pageNum",pageNum,"pageSize",pageSize));
    }
    @GetMapping
    public ServerResponseEntity<Map<String, Object>> getByCategoryId(@RequestParam Long categoryId) {
        return ServerResponseEntity.success(catalog.category(categoryId));
    }
    @PostMapping
    public ServerResponseEntity<Void> save(@RequestBody CatalogManagementWrite.Category input) {
        catalog.saveCategory(input, false); return ServerResponseEntity.success();
    }
    @PutMapping
    public ServerResponseEntity<Void> update(@RequestBody CatalogManagementWrite.Category input) {
        catalog.saveCategory(input, true); return ServerResponseEntity.success();
    }
    @DeleteMapping
    public ServerResponseEntity<Void> delete(@RequestParam Long categoryId, @RequestParam Integer version) {
        catalog.deleteCategory(categoryId, version); return ServerResponseEntity.success();
    }
    @GetMapping("/platform_categories")
    public ServerResponseEntity<List<Map<String, Object>>> platformCategories() {
        return ServerResponseEntity.success(catalog.categoryList(true, null));
    }
    @GetMapping("/shop_categories")
    public ServerResponseEntity<List<Map<String, Object>>> shopCategories() {
        return ServerResponseEntity.success(catalog.categoryList(false, null));
    }
    @GetMapping("/get_list_by_parent_id")
    public ServerResponseEntity<List<Map<String, Object>>> getListByParentId(@RequestParam Long parentId) {
        return ServerResponseEntity.success(catalog.categoryList(false, parentId));
    }
    @PutMapping("/category_enable_or_disable")
    public ServerResponseEntity<Boolean> categoryEnableOrDisable(@RequestBody CatalogManagementWrite.State input) {
        catalog.categoryState(input); return ServerResponseEntity.success(true);
    }
}
