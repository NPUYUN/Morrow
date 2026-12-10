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
