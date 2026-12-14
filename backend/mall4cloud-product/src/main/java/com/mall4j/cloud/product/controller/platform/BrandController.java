package com.mall4j.cloud.product.controller.platform;

import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.product.vo.CatalogManagementPage;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.dto.BrandDTO;
import com.mall4j.cloud.product.dto.CatalogManagementWrite;
import com.mall4j.cloud.product.service.ProductCatalogManagementService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController("platformBrandController")
@RequestMapping("/platform/brand")
public class BrandController {
    private final ProductCatalogManagementService catalog;
    public BrandController(ProductCatalogManagementService catalog) { this.catalog = catalog; }
    @GetMapping("/page")
    public ServerResponseEntity<CatalogManagementPage<Map<String, Object>>> page(@Valid PageDTO page, BrandDTO filter) {
        return ServerResponseEntity.success(catalog.brandPage(page, filter.getName()));
    }
    @GetMapping
    public ServerResponseEntity<Map<String, Object>> getByBrandId(@RequestParam Long brandId) {
        return ServerResponseEntity.success(catalog.brand(brandId));
    }
    @PostMapping
    public ServerResponseEntity<Void> save(@RequestBody CatalogManagementWrite.Brand input) {
        catalog.saveBrand(input, false); return ServerResponseEntity.success();
    }
    @PutMapping
    public ServerResponseEntity<Void> update(@RequestBody CatalogManagementWrite.Brand input) {
        catalog.saveBrand(input, true); return ServerResponseEntity.success();
    }
    @DeleteMapping
    public ServerResponseEntity<Void> delete(@RequestParam Long brandId, @RequestParam Integer version) {
        catalog.deleteBrand(brandId, version); return ServerResponseEntity.success();
    }
    @PutMapping("/update_brand_status")
    public ServerResponseEntity<Void> updateBrandStatus(@RequestBody CatalogManagementWrite.State input) {
        catalog.brandState(input); return ServerResponseEntity.success();
    }
}
