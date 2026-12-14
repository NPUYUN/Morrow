package com.mall4j.cloud.product.controller.app;

import com.mall4j.cloud.product.service.PublicBrandService;
import com.mall4j.cloud.product.vo.CatalogManagementPage;
import com.mall4j.cloud.product.service.BrandService;
import com.mall4j.cloud.api.product.vo.BrandVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/**
 * 品牌信息
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:24
 */
@RestController("appBrandController")
@RequestMapping("/ua/brand")
@Tag(name = "app-品牌信息")
public class BrandController {

    @Autowired
    private BrandService brandService;

    @Autowired
    private PublicBrandService publicBrands;

    @GetMapping("/page")
    @Operation(summary = "获取品牌信息列表" , description = "分页获取品牌信息列表")
    public ServerResponseEntity<CatalogManagementPage<PublicBrandService.Brand>> page(
            @RequestParam(value = "pageNum", defaultValue = "1") int pageNum,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize,
            @RequestParam(value = "categoryId", required = false) Long categoryId) {
        return ServerResponseEntity.success(publicBrands.page(pageNum, pageSize, categoryId));
    }

    @GetMapping("/top_brand_list")
    @Operation(summary = "置顶品牌列表" , description = "置顶品牌列表")
    public ServerResponseEntity<List<BrandVO>> topBrandList() {
        List<BrandVO> brandPage = brandService.topBrandList();
        return ServerResponseEntity.success(brandPage);
    }

    @GetMapping("/list_by_category")
    @Operation(summary = "分类-推荐品牌信息列表" , description = "分类-推荐品牌信息列表")
    public ServerResponseEntity<List<BrandVO>> getTopBrandList(Long categoryId) {
        List<BrandVO> brandPage = brandService.listByCategory(categoryId);
        return ServerResponseEntity.success(brandPage);
    }
}
