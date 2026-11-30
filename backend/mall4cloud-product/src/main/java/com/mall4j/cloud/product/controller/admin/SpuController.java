package com.mall4j.cloud.product.controller.admin;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mall4j.cloud.common.constant.Constant;
import com.mall4j.cloud.common.constant.StatusEnum;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.product.dto.SkuDTO;
import com.mall4j.cloud.product.dto.SpuDTO;
import com.mall4j.cloud.product.dto.SpuPageSearchDTO;
import com.mall4j.cloud.product.dto.ProductStatusInput;
import com.mall4j.cloud.product.dto.ProductWriteDTO;
import com.mall4j.cloud.product.dto.ProductUpdateDTO;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.product.service.*;
import com.mall4j.cloud.api.product.vo.*;
import com.mall4j.cloud.product.vo.ProductAdminVO;
import com.mall4j.cloud.product.service.impl.ProductWriteAdapter;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.*;
import java.util.stream.Collectors;

/**
 * spu信息
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:24
 */
@RestController("platformSpuController")
@RequestMapping("/admin/spu")
@Tag(name = "admin-spu信息")
public class SpuController {

    @Autowired
    private SpuService spuService;
    @Autowired
    private SkuService skuService;
    @Autowired
    private CategoryService categoryService;
    @Autowired
    private AttrService attrService;
    @Autowired
    private BrandService brandService;
    @Autowired
    private ProductReviewService productReviewService;
    @Autowired
    private ProductWriteAdapter productWriteAdapter;

    @GetMapping("/platform_page")
    @Operation(summary = "获取平台spu信息列表" , description = "分页获取平台spu信息列表")
    public ServerResponseEntity<com.mall4j.cloud.product.vo.ProductReviewPageVO<ProductAdminVO>> platformPage(PageDTO pageDTO, SpuPageSearchDTO spuDTO) {
        normalizePage(pageDTO);
        validateProductFilters(spuDTO);
        productReviewService.assertPlatformProductRead();
        PageVO<SpuVO> spuPage = spuService.platformPage(pageDTO, spuDTO);
        return ServerResponseEntity.success(productReviewService.projectPage(spuPage, pageDTO.getPageNum(), pageDTO.getPageSize()));
    }

    @GetMapping("/page")
    @Operation(summary = "获取spu信息列表" , description = "分页获取spu信息列表")
    public ServerResponseEntity<com.mall4j.cloud.product.vo.ProductReviewPageVO<ProductAdminVO>> page(PageDTO pageDTO, SpuPageSearchDTO spuDTO) {
        normalizePage(pageDTO);
        validateProductFilters(spuDTO);
        productReviewService.assertMerchantProductRead();
        PageVO<SpuVO> spuPage = spuService.page(pageDTO, spuDTO);
        return ServerResponseEntity.success(productReviewService.projectPage(spuPage, pageDTO.getPageNum(), pageDTO.getPageSize()));
    }

    private void normalizePage(PageDTO pageDTO) {
        if (pageDTO.getPageNum() == null) pageDTO.setPageNum(1);
        if (pageDTO.getPageSize() == null) pageDTO.setPageSize(20);
        if (pageDTO.getPageNum() < 1 || pageDTO.getPageNum() > 500
                || pageDTO.getPageSize() < 1 || pageDTO.getPageSize() > 100) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageSize", "分页参数超出范围");
        }
    }

    private void validateProductFilters(SpuPageSearchDTO request) {
        if (request == null) return;
        if (request.getKeyword() != null && request.getKeyword().length() > 100) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "keyword", "关键词最多100个字符");
        }
        if (request.getReviewStatus() != null && !request.getReviewStatus().isBlank()
                && !List.of("DRAFT", "PENDING", "APPROVED", "REJECTED").contains(request.getReviewStatus())) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "reviewStatus", "审核状态不合法");
        }
        if (request.getSaleStatus() != null && !request.getSaleStatus().isBlank()
                && !List.of("ON_SALE", "OFF_SHELF", "REVIEWING", "REJECTED").contains(request.getSaleStatus())) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "saleStatus", "当前仅支持销售与审核状态筛选，店铺/分类停用及已删除筛选尚不可用");
        }
    }

    @GetMapping
    @Operation(summary = "获取spu信息" , description = "根据spuId获取spu信息")
    public ServerResponseEntity<ProductAdminVO> getBySpuId(@RequestParam Long spuId) {
        productReviewService.assertAdminProductRead();
        SpuVO spuVO = spuService.getBySpuId(spuId);
        assertSpuReadable(spuVO);
        return ServerResponseEntity.success(productReviewService.getProductAdmin(spuId));
    }


    @PostMapping
    @Operation(summary = "保存spu信息" , description = "保存spu信息")
    public ServerResponseEntity<ProductAdminVO> create(@Valid @RequestBody ProductWriteDTO request) {
        SpuDTO spuDTO = productWriteAdapter.toCreate(request);
        checkSaveOrUpdateInfo(spuDTO);
        spuService.save(spuDTO);
        spuService.removeSpuCacheBySpuId(spuDTO.getSpuId());
        skuService.removeSkuCacheBySpuIdOrSkuIds(spuDTO.getSpuId(), null);
        return ServerResponseEntity.success(productReviewService.getProductAdmin(spuDTO.getSpuId()));
    }

    /** Source compatibility for old direct controller tests; the external route only accepts ProductWrite. */
    public ServerResponseEntity<Void> save(SpuDTO spuDTO) {
        checkSaveOrUpdateInfo(spuDTO); spuService.save(spuDTO); return ServerResponseEntity.success();
    }

    @PutMapping
    @Operation(summary = "更新spu信息" , description = "更新spu信息")
    public ServerResponseEntity<ProductAdminVO> update(@Valid @RequestBody ProductUpdateDTO request) {
        SpuDTO spuDTO = productWriteAdapter.toUpdate(request);
        checkSaveOrUpdateInfo(spuDTO);
        List<Long> skuIds = skuService.listBySpuIdAndExtendInfo(spuDTO.getSpuId()).stream()
                .map(SkuVO::getSkuId).collect(Collectors.toList());
        spuService.update(spuDTO);
        // 清除缓存
        spuService.removeSpuCacheBySpuId(spuDTO.getSpuId());
        skuService.removeSkuCacheBySpuIdOrSkuIds(spuDTO.getSpuId(), skuIds);
        return ServerResponseEntity.success(productReviewService.getProductAdmin(spuDTO.getSpuId()));
    }

    /** Source compatibility for internal callers; public updates use versioned ProductUpdate. */
    public ServerResponseEntity<Void> update(SpuDTO spuDTO) {
        checkSaveOrUpdateInfo(spuDTO); spuService.update(spuDTO); return ServerResponseEntity.success();
    }


    @DeleteMapping
    @Operation(summary = "删除spu信息" , description = "根据spu信息id删除spu信息")
    public ServerResponseEntity<Void> delete(@RequestParam Long spuId) {
        List<Long> skuIds = skuService.listBySpuIdAndExtendInfo(spuId).stream()
                .map(SkuVO::getSkuId).collect(Collectors.toList());
        spuService.deleteById(spuId);
        // 清除缓存
        spuService.removeSpuCacheBySpuId(spuId);
        skuService.removeSkuCacheBySpuIdOrSkuIds(spuId, skuIds);
        return ServerResponseEntity.success();
    }

    @PutMapping("/update_spu_data")
    @Operation(summary = "修改spu（名称、价格、库存、序号）信息" , description = "更新spu信息")
    public ServerResponseEntity<Void> updateSpuData(@RequestBody SpuDTO spuDTO) {
        spuService.updateSpuOrSku(spuDTO);
        // 清除缓存
        spuService.removeSpuCacheBySpuId(spuDTO.getSpuId());
        skuService.removeSkuCacheBySpuIdOrSkuIds(spuDTO.getSpuId(), null);
        return ServerResponseEntity.success();
    }


    /**
     * 更新商品状态
     */
    @PutMapping("/prod_status")
    @Operation(summary = "商品上下架" , description = "商品上下架")
    public ServerResponseEntity<ProductAdminVO> spuChangeStatus(@Valid @RequestBody ProductStatusInput request) {
        return ServerResponseEntity.success(productReviewService.changeSaleStatus(request));
    }

    /**
     * spu上下架
     * @param spu
     */
    private void spuUpdateStatus(SpuDTO spu) {
        SpuVO dbSpu = spuService.getBySpuId(spu.getSpuId());
        String error = checkUpdateStatusData(dbSpu);
        if (StrUtil.isNotBlank(error)) {
            throw new Mall4cloudException(error);
        }
        spuService.changeSpuStatus(spu.getSpuId(), spu.getStatus());
        spuService.removeSpuCacheBySpuId(spu.getSpuId());
    }

    /**
     * spu批量上下架
     * @param spu
     */
    private void spuBatchUpdateStatus(SpuDTO spu) {
        if (spu.getSpuIds() == null || spu.getSpuIds().isEmpty()) throw new Mall4cloudException("请选择要操作的商品");
        List<Long> spuIds = spu.getSpuIds().stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
        List<SpuVO> products = spuService.listBySpuIds(spuIds, null, null);
        if (products.size() != spuIds.size()) throw new Mall4cloudException("商品不存在或不可访问");
        Map<Long, SpuVO> spuMap = products.stream().collect(Collectors.toMap(SpuVO::getSpuId, s -> s));
        for (Long spuId : spuIds) {
            String errorInfo = checkUpdateStatusData(spuMap.get(spuId));
            if (StrUtil.isNotBlank(errorInfo)) throw new Mall4cloudException(errorInfo);
        }
        spuService.batchChangeSpuStatus(spuIds, spu.getStatus());
    }

    /**
     * 加载spu属性列表
     * @param spuVO
     */
    private void loadSpuAttrs(SpuVO spuVO) {
        Map<Long, SpuAttrValueVO> attrMap = null;
        if (CollUtil.isNotEmpty(spuVO.getSpuAttrValues())) {
            attrMap = spuVO.getSpuAttrValues().stream().collect(Collectors.toMap(SpuAttrValueVO::getAttrId, s -> s));
        } else {
             attrMap = new HashMap<>(1);
        }
        List<AttrVO> attrList = attrService.getAttrsByCategoryIdAndAttrType(spuVO.getCategoryId());
        List<SpuAttrValueVO> spuAttrValues = new ArrayList<>();
        for (AttrVO attrVO : attrList) {
            SpuAttrValueVO spuAttrValueVO = attrMap.get(attrVO.getAttrId());
            SpuAttrValueVO newSpuAttrValue = new SpuAttrValueVO();
            if (Objects.nonNull(spuAttrValueVO)) {
                Boolean hasValue = false;
                for (AttrValueVO attrValue : attrVO.getAttrValues()) {
                    if (Objects.equals(attrValue.getAttrValueId(), spuAttrValueVO.getAttrValueId())) {
                        hasValue = true;
                    }
                }
                if (hasValue || CollUtil.isEmpty(attrVO.getAttrValues())) {
                    spuAttrValues.add(spuAttrValueVO);
                    continue;
                }
                newSpuAttrValue.setSpuAttrValueId(spuAttrValueVO.getSpuAttrValueId());
            }
            newSpuAttrValue.setAttrId(attrVO.getAttrId());
            newSpuAttrValue.setAttrName(attrVO.getName());
            newSpuAttrValue.setSearchType(attrVO.getSearchType());
            spuAttrValues.add(newSpuAttrValue);
        }
        spuVO.setSpuAttrValues(spuAttrValues);
    }

    /**
     * 校验spu新增或更新信息
     * @param spuDTO
     */
    private void checkSaveOrUpdateInfo(SpuDTO spuDTO) {
        if (AuthUserContext.get() == null
                || !Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())
                || AuthUserContext.get().getTenantId() == null) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        if (Objects.isNull(spuDTO.getShopCategoryId())) {
            throw new Mall4cloudException("店铺分类不能为空");
        }
        if (Objects.isNull(spuDTO.getCategoryId())) {
            throw new Mall4cloudException("平台分类不能为空");
        }
        categoryService.getByIdForShop(spuDTO.getCategoryId(), Constant.PLATFORM_SHOP_ID, false);
        if (spuDTO.getShopCategoryId() != null) {
            Long expectedShopId = AuthUserContext.get().getTenantId();
            categoryService.getByIdForShop(spuDTO.getShopCategoryId(), expectedShopId, false);
        }
        if (Objects.isNull(spuDTO.getSeq())) {
            spuDTO.setSeq(0);
        }
        if (Objects.isNull(spuDTO.getBrandId())) {
            spuDTO.setBrandId(0L);
        }
    }

    /**
     * 校验spu上下架信息
     * @param spu
     * @return
     */
    private String checkUpdateStatusData(SpuVO spu) {
        if (AuthUserContext.get() == null
                || !Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())
                || AuthUserContext.get().getTenantId() == null) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        if (Objects.isNull(spu)) {
            return "查找不到该商品信息";
        }
        if (!Objects.equals(spu.getShopId(), AuthUserContext.get().getTenantId())) {
            return "查找不到该商品信息";
        }
        if (!(Objects.equals(spu.getStatus(), StatusEnum.ENABLE.value())
                || Objects.equals(spu.getStatus(), StatusEnum.DISABLE.value()))) {
            return "商品状态异常，清刷新后重试";
        }
        if(Objects.equals(spu.getStatus(),StatusEnum.ENABLE.value())){
            CategoryVO category = categoryService.getByIdForShop(spu.getCategoryId(), Constant.PLATFORM_SHOP_ID, false);
            if (category == null || Objects.equals(category.getStatus(), StatusEnum.DISABLE.value())){
                return "该商品所属的平台分类处于下线中，商品不能上架，请联系管理员后再进行操作";
            }

            if (spu.getShopCategoryId() != null) {
                CategoryVO shopCategory = categoryService.getByIdForShop(spu.getShopCategoryId(), spu.getShopId(), false);
                if (shopCategory == null || Objects.equals(shopCategory.getStatus(), StatusEnum.DISABLE.value())){
                    return "该商品所属的店铺分类禁用中，商品不能进行上架操作";
                }
            }
        }
        return null;
    }

    private void assertSpuReadable(SpuVO spu) {
        if (spu == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (AuthUserContext.get() == null || AuthUserContext.get().getSysType() == null) throw ApiV1Exception.rejected("FORBIDDEN");
        if (Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())
                && !Objects.equals(spu.getShopId(), AuthUserContext.get().getTenantId())) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
        if (!Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())
                && !Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.PLATFORM.value())) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
    }


}
