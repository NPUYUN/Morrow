package com.mall4j.cloud.product.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.mall4j.cloud.api.multishop.feign.IndexImgFeignClient;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import com.mall4j.cloud.api.product.bo.EsAttrBO;
import com.mall4j.cloud.api.product.bo.EsProductBO;
import com.mall4j.cloud.api.product.constant.CatalogFacetProperties;
import com.mall4j.cloud.api.product.vo.CategoryVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.api.product.vo.SpuAttrValueVO;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.cache.util.RedisUtil;
import com.mall4j.cloud.common.constant.Constant;
import com.mall4j.cloud.common.constant.StatusEnum;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.util.PageUtil;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.product.dto.SpuDTO;
import com.mall4j.cloud.product.dto.SpuPageSearchDTO;
import com.mall4j.cloud.product.mapper.ProductReviewMapper;
import com.mall4j.cloud.product.mapper.SpuMapper;
import com.mall4j.cloud.product.service.*;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.product.model.Spu;
import com.mall4j.cloud.product.model.SpuAttrValue;
import com.mall4j.cloud.product.model.SpuDetail;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.product.model.SpuReviewState;
import io.seata.spring.annotation.GlobalTransactional;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.aop.framework.AopContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * spu信息
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:24
 */
@Service
public class SpuServiceImpl implements SpuService {

    @Autowired
    private SpuMapper spuMapper;

    @Autowired
    private ProductReviewMapper productReviewMapper;

    @Autowired
    private SpuDetailService spuDetailService;

    @Autowired
    private SpuExtensionService spuExtensionService;

    @Autowired
    private SpuAttrValueService spuAttrValueService;



    @Autowired
    private SkuService skuService;

    @Autowired
    private BrandService brandService;

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private ShopDetailFeignClient shopDetailFeignClient;

    @Autowired
    private IndexImgFeignClient indexImgFeignClient;

    @Autowired
    private ProductFileService productFileService;

    @Override
    public PageVO<SpuVO> page(PageDTO pageDTO, SpuPageSearchDTO spuDTO) {
        if (AuthUserContext.get() != null
                && Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())) {
            spuDTO.setShopId(AuthUserContext.get().getTenantId());
        }
        PageVO<SpuVO> spuPage = PageUtil.doPage(pageDTO, () -> spuMapper.list(spuDTO));
        return spuPage;
    }

    @Override
    @Cacheable(cacheNames = CacheNames.SPU_KEY, key = "#spuId",sync = true)
    public SpuVO getBySpuId(Long spuId) {
        return spuMapper.getBySpuId(spuId);
    }

    @Override
    @Cacheable(cacheNames = CacheNames.SPU_EXTENSION_KEY, key = "#spuId",sync = true)
    public SpuExtension getSpuExtension(Long spuId) {
        SpuExtension spuExtension = spuExtensionService.getBySpuId(spuId);
        return spuExtension;
    }
    @Override
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.SPU_KEY, key = "#spuId"),
            @CacheEvict(cacheNames = CacheNames.SPU_EXTENSION_KEY, key = "#spuId")
    })
    public void removeSpuCacheBySpuId(Long spuId) {
    }

    @Override
    public void batchRemoveSpuCacheBySpuId(List<Long> spuIds) {
        RedisUtil.deleteBatch(CacheNames.SPU_KEY, spuIds);
        RedisUtil.deleteBatch(CacheNames.SPU_EXTENSION_KEY, spuIds);
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    public void changeSpuStatus(Long spuId, Integer status) {
        requireMerchantShopId();
        throw ApiV1Exception.rejected("PRODUCT_REVIEW_REQUIRED");
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    public void batchChangeSpuStatus(List<Long> spuIds, Integer status) {
        requireMerchantShopId();
        throw ApiV1Exception.rejected("PRODUCT_REVIEW_REQUIRED");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @GlobalTransactional(rollbackFor = Exception.class)
    public void save(SpuDTO spuDTO) {
        Long shopId = requireMerchantShopId();
        Spu spu = BeanUtil.map(spuDTO, Spu.class);
        spu.setShopId(shopId);
        spu.setBrandIdPresent(spuDTO.isBrandIdPresent());
        // Newly written products are drafts. Publishing is only possible after a
        // recorded platform approval and an explicit merchant publish action.
        spu.setStatus(StatusEnum.DISABLE.value());
        spu.setReviewStatus("DRAFT");
        spu.setReviewReason(null);
        spu.setVersion(1);
        // 1.保存商品信息
        spuMapper.save(spu);
        spuDTO.setSpuId(spu.getSpuId());
        recordProductHistory(spu.getSpuId(), shopId, null, "DRAFT", "CREATE_DRAFT", 1);
        // 2.保存商品其他信息，规格、详细、扩展信息
        List<SpuAttrValue> spuAttrValues = BeanUtil.mapAsList(spuDTO.getSpuAttrValues(), SpuAttrValue.class);
        for (SpuAttrValue spuAttrValue : spuAttrValues) {
            if (Objects.isNull(spuAttrValue.getAttrValueId())) {
                spuAttrValue.setAttrValueId(0L);
            }
        }
        spuAttrValueService.saveBatch(spu.getSpuId(),spuAttrValues);
        SpuDetail spuDetail = new SpuDetail();
        spuDetail.setSpuId(spu.getSpuId());
        spuDetail.setDetail(spuDTO.getDetail());
        spuDetailService.save(spuDetail);

        SpuExtension spuExtension = new SpuExtension();
        spuExtension.setSpuId(spu.getSpuId());
        spuExtension.setActualStock(spuDTO.getTotalStock());
        spuExtension.setStock(spuDTO.getTotalStock());
        spuExtensionService.save(spuExtension);

        // 3.保存sku信息
        skuService.save(spu.getSpuId(),spuDTO.getSkuList());
        synchronizeProductImages(spu.getSpuId(), shopId, requestedImageIds(spuDTO), List.of());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @GlobalTransactional(rollbackFor = Exception.class)
    public void update(SpuDTO spuDTO) {
        Long shopId = requireMerchantShopId();
        if (spuDTO.getVersion() == null || spuDTO.getVersion() < 1) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "version", "商品版本不能为空");
        }
        if (spuDTO.getChangeStock() != null && spuDTO.getChangeStock() != 0) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "changeStock", "已有商品库存请通过库存调整接口修改");
        }
        Spu spu = BeanUtil.map(spuDTO, Spu.class);
        spu.setShopId(shopId);
        spu.setBrandIdPresent(spuDTO.isBrandIdPresent());
        SpuServiceImpl spuService = (SpuServiceImpl) AopContext.currentProxy();
        spu.setOriginPlacePresent(spuDTO.isOriginPlacePresent());
        spu.setLaunchDatePresent(spuDTO.isLaunchDatePresent());
        SpuVO dbSpu = spuService.getBySpuId(spu.getSpuId());
        assertSpuWriteAccess(dbSpu);
        if (dbSpu.getVersion() == null || !Objects.equals(dbSpu.getVersion(), spuDTO.getVersion())) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        if (dbSpu.getVersion() == Integer.MAX_VALUE) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        List<Long> previousImages = persistedImageIds(dbSpu, skuService.listBySpuIdAndExtendInfo(spu.getSpuId()));
        // No edit exemption has been confirmed. Any content update returns the
        // product to a draft and takes it off sale until another review cycle.
        if (spuMapper.updateMerchantProduct(spu, spuDTO.getVersion()) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        List<SpuAttrValue> spuAttrValues = BeanUtil.mapAsList(spuDTO.getSpuAttrValues(), SpuAttrValue.class);
        spuAttrValueService.update(spu.getSpuId(),spuAttrValues, dbSpu.getSpuAttrValues());

        // 2.修改商品详情
        SpuDetail spuDetail = new SpuDetail();
        spuDetail.setSpuId(spu.getSpuId());
        spuDetail.setDetail(spuDTO.getDetail());
        spuDetailService.update(spuDetail);

        // 3.修改商品sku信息; existing stock can only change through the inventory ledger.
        skuService.update(spu.getSpuId(),spuDTO.getSkuList());
        recordProductHistory(spu.getSpuId(), shopId, normalizeReviewStatus(dbSpu.getReviewStatus()),
                "DRAFT", "CONTENT_UPDATE", dbSpu.getVersion() + 1);
        synchronizeProductImages(spu.getSpuId(), shopId, requestedImageIds(spuDTO), previousImages);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @GlobalTransactional(rollbackFor = Exception.class)
    public void deleteById(Long spuId) {
        Long shopId = requireMerchantShopId();
        SpuReviewState state = productReviewMapper.getStateForUpdate(spuId);
        if (state == null || !Objects.equals(state.getShopId(), shopId)
                || Objects.equals(state.getStatus(), StatusEnum.DELETE.value())) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
        if (state.getVersion() == null || state.getVersion() == Integer.MAX_VALUE) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        List<Long> previousImages = persistedImageIds(spuMapper.getBySpuId(spuId), skuService.listBySpuIdAndExtendInfo(spuId));
        // 删除商品、sku信息(逻辑删除)
        if (productReviewMapper.markDeleted(spuId, shopId, state.getVersion()) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        skuService.deleteBySpuId(spuId);
        recordProductHistory(spuId, shopId, normalizeReviewStatus(state.getReviewStatus()),
                "DELETED", "DELETE", state.getVersion() + 1);
        // 把轮播图中关联了该商品的数据删除
        ServerResponseEntity<Void> imgRes = indexImgFeignClient.deleteBySpuId(spuId, shopId);
        if (!imgRes.isSuccess()) {
            throw new Mall4cloudException("服务异常");
        }
        synchronizeProductImages(spuId, shopId, List.of(), previousImages);
    }

    private void synchronizeProductImages(Long spuId, Long shopId, List<Long> current, List<Long> previous) {
        if (current.isEmpty() && previous.isEmpty()) return;
        productFileService.synchronizeProductImages(spuId, shopId, current, previous);
    }

    private List<Long> requestedImageIds(SpuDTO request) {
        List<Long> skuImages = request.getSkuList() == null ? List.of() : request.getSkuList().stream()
                .map(com.mall4j.cloud.product.dto.SkuDTO::getImgFileId).filter(Objects::nonNull).toList();
        return imageIds(request.getMainImgFileId(), request.getImageFileIds(), skuImages);
    }

    private List<Long> persistedImageIds(SpuVO product, List<com.mall4j.cloud.api.product.vo.SkuVO> skus) {
        if (product == null) throw ApiV1Exception.rejected("NOT_FOUND");
        List<Long> skuImages = skus == null ? List.of() : skus.stream()
                .map(com.mall4j.cloud.api.product.vo.SkuVO::getImgFileId).filter(Objects::nonNull).toList();
        return imageIds(product.getMainImgFileId(), product.getImageFileIds(), skuImages);
    }

    private List<Long> imageIds(Long main, String gallery, List<Long> skuImages) {
        Set<Long> ids = new LinkedHashSet<>(skuImages);
        if (main != null) ids.add(main);
        if (gallery != null && !gallery.isBlank()) {
            try { for (String id : gallery.split(",")) ids.add(Long.parseLong(id)); }
            catch (NumberFormatException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        }
        return ids.stream().sorted().toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @GlobalTransactional(rollbackFor = Exception.class)
    public void updateSpuOrSku(SpuDTO spuDTO) {
        Long shopId = requireMerchantShopId();
        if (spuDTO.getVersion() == null || spuDTO.getVersion() < 1) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "version", "商品版本不能为空");
        }
        SpuVO old = getBySpuId(spuDTO.getSpuId());
        assertSpuWriteAccess(old);
        if (old.getVersion() == null || !Objects.equals(old.getVersion(), spuDTO.getVersion())
                || old.getVersion() == Integer.MAX_VALUE) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        if (spuDTO.getChangeStock() != null && spuDTO.getChangeStock() != 0) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "changeStock", "已有商品库存请通过库存调整接口修改");
        }
        Spu spu = new Spu();
        spu.setSpuId(spuDTO.getSpuId());
        spu.setShopId(shopId);
        spu.setName(spuDTO.getName());
        spu.setSeq(spuDTO.getSeq());
        if (CollUtil.isNotEmpty(spuDTO.getSkuList())) {
            skuService.updateAmountOrStock(spuDTO);
        }
        spu.setPriceFee(spuDTO.getPriceFee());
        if (spuMapper.updateMerchantProduct(spu, spuDTO.getVersion()) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        recordProductHistory(spuDTO.getSpuId(), shopId, normalizeReviewStatus(old.getReviewStatus()),
                "DRAFT", "CONTENT_UPDATE", old.getVersion() + 1);
    }

    @Override
    public void updateSpuUpdateTime(List<Long> spuIds, List<Long> categoryIds) {
        if (CollUtil.isEmpty(spuIds) && CollUtil.isEmpty(categoryIds)) {
            return;
        }
        spuMapper.updateSpuUpdateTime(spuIds, categoryIds);
    }

    @Override
    public EsProductBO loadEsProductBO(Long spuId) {
        // 获取商品、品牌数据
        EsProductBO esProductBO = spuMapper.loadEsProductBO(spuId);
        // 获取分类数据
        CategoryVO category = categoryService.getPathNameByCategoryId(esProductBO.getCategoryId());
        String[] categoryIdArray = category.getPath().split(Constant.CATEGORY_INTERVAL);
        esProductBO.setCategoryName(category.getName());
        for (int i = 0;i<categoryIdArray.length;i++) {
            if (i == 0) {
                esProductBO.setPrimaryCategoryId(Long.valueOf(categoryIdArray[i]));
                esProductBO.setPrimaryCategoryName(category.getPathNames().get(i));
            } else {
                esProductBO.setSecondaryCategoryId(Long.valueOf(categoryIdArray[i]));
                esProductBO.setSecondaryCategoryName(category.getPathNames().get(i));
            }
        }
        CategoryVO shopCategory = categoryService.getById(esProductBO.getShopSecondaryCategoryId());
        if (Objects.nonNull(shopCategory)) {
            esProductBO.setShopSecondaryCategoryName(shopCategory.getName());
            esProductBO.setShopPrimaryCategoryId(shopCategory.getParentId());
//            esProductBO.setShopPrimaryCategoryName(shopCategory.getPathNames().get(0));
        }
        // 获取属性
        List<SpuAttrValueVO> spuAttrsBySpuId = spuAttrValueService.getSpuAttrsBySpuId(spuId);
        List<SpuAttrValueVO> attrs = spuAttrsBySpuId.stream()
                .filter(value -> Objects.equals(value.getSearchType(), 1) || CatalogFacetProperties.isColor(value.getAttrName())
                        || CatalogFacetProperties.isOrigin(value.getAttrName()))
                .toList();
        esProductBO.setAttrs(BeanUtil.mapAsList(attrs, EsAttrBO.class));
        esProductBO.setColors(indexedColors(spuId, spuAttrsBySpuId));
        return esProductBO;
    }

    private List<String> indexedColors(Long spuId, List<SpuAttrValueVO> values) {
        Set<String> colors = new LinkedHashSet<>();
        for (SkuVO sku : skuService.listBySpuIdAndExtendInfo(spuId)) {
            if (!Objects.equals(sku.getStatus(), StatusEnum.ENABLE.value())) continue;
            if (sku.getSpuSkuAttrValues() != null) {
                for (var attribute : sku.getSpuSkuAttrValues()) {
                    addColors(colors, attribute.getAttrName(), attribute.getAttrValueName());
                }
            }
            if (sku.getAttrs() != null) {
                for (String property : sku.getAttrs().split(";")) {
                    String[] pair = property.split("[:：]", 2);
                    if (pair.length == 2) addColors(colors, pair[0], pair[1]);
                }
            }
        }
        if (colors.isEmpty()) {
            for (var value : values) addColors(colors, value.getAttrName(), value.getAttrValueName());
        }
        return List.copyOf(colors);
    }

    private void addColors(Set<String> colors, String property, String value) {
        if (CatalogFacetProperties.isColor(property) && value != null) {
            for (String part : value.split("[,，、|\n]")) {
                if (!part.isBlank()) colors.add(part.strip());
            }
        }
    }

    @Override
    public List<Long> getSpuIdsBySpuUpdateDTO(List<Long> shopCategoryIds, List<Long> categoryIds, Long brandId, Long shopId) {
        if (CollUtil.isEmpty(shopCategoryIds) && CollUtil.isEmpty(categoryIds) && Objects.isNull(brandId) && Objects.isNull(shopId)) {
            return new ArrayList<>();
        }
        return spuMapper.getSpuIdsBySpuUpdateDTO(shopCategoryIds, categoryIds, brandId, shopId);
    }

    @Override
    public List<SpuVO> listBySpuIds(List<Long> spuIds, String prodName, Integer isFailure) {
        if (CollUtil.isEmpty(spuIds)) {
            return new ArrayList<>();
        }
        return spuMapper.listBySpuIds(spuIds,prodName,isFailure);
    }

    @Override
    public PageVO<SpuVO> platformPage(PageDTO pageDTO, SpuPageSearchDTO spuDTO) {
        PageVO<SpuVO> page = page(pageDTO, spuDTO);
        Set<Long> shopIdSet = page.getList().stream().map(SpuVO::getShopId).collect(Collectors.toSet());
        ServerResponseEntity<List<ShopDetailVO>> shopResponse = shopDetailFeignClient.listByShopIds(new ArrayList<>(shopIdSet));
        Map<Long, ShopDetailVO> shopMap = shopResponse.getData().stream().collect(Collectors.toMap(ShopDetailVO::getShopId, s -> s));
        for (SpuVO spuVO : page.getList()) {
            ShopDetailVO shopDetailVO = shopMap.get(spuVO.getShopId());
            if (Objects.isNull(shopDetailVO)) {
                continue;
            }
            spuVO.setShopName(shopDetailVO.getShopName());
        }
        return page;
    }

    @Override
    public PageVO<SpuVO> pageByLangAndTagId(PageDTO pageDTO, SpuDTO spuDTO, Integer isContain) {
        return PageUtil.doPage(pageDTO, () -> spuMapper.pageByLangAndTagId(pageDTO,spuDTO,isContain));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void batchChangeSpuStatusByCids(List<Long> cidList, Long shopId, Integer status) {
        if (!Objects.equals(status, StatusEnum.DISABLE.value())) {
            throw ApiV1Exception.rejected("PRODUCT_REVIEW_REQUIRED");
        }
        if (AuthUserContext.get() == null || AuthUserContext.get().getSysType() == null
                || (Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())
                    && (AuthUserContext.get().getTenantId() == null || !Objects.equals(AuthUserContext.get().getTenantId(), shopId)))
                || (Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.PLATFORM.value())
                    && !Objects.equals(Constant.PLATFORM_SHOP_ID, shopId))
                || (!Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())
                    && !Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.PLATFORM.value()))) {
            throw new Mall4cloudException("商品不存在或不可访问");
        }
        List<Long> spuIdList;
        if (Objects.equals(shopId, Constant.PLATFORM_SHOP_ID)) {
            spuIdList = spuMapper.listIdsByCidListAndTypeAndShopId(cidList, 1, shopId);
        } else {
            spuIdList = spuMapper.listIdsByCidListAndTypeAndShopId(cidList, 2, shopId);
        }
        if (Objects.isNull(spuIdList) || spuIdList.size() == 0) {
            return;
        }
        if (spuMapper.batchChangeSpuStatusBySpuIdsAndStatus(spuIdList, status) != spuIdList.size()) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        this.batchRemoveSpuCacheBySpuId(spuIdList);
    }

    private void assertSpuWriteAccess(SpuVO spu) {
        Long shopId = requireMerchantShopId();
        if (spu == null || !Objects.equals(spu.getShopId(), shopId)
                || Objects.equals(spu.getStatus(), StatusEnum.DELETE.value())) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
    }

    /** Persist the audit row in the same transaction as the merchant mutation. */
    private void recordProductHistory(Long spuId, Long shopId, String fromStatus,
                                      String toStatus, String action, Integer version) {
        UserInfoInTokenBO actor = AuthUserContext.get();
        if (actor == null || actor.getUserId() == null
                || !Objects.equals(actor.getSysType(), SysTypeEnum.MULTISHOP.value())
                || !Objects.equals(actor.getTenantId(), shopId)) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        if (spuId == null || version == null || version < 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if (productReviewMapper.insertHistory(spuId, shopId, actor.getUserId(), actor.getSysType(),
                action, fromStatus, toStatus, null, version, null) != 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    /** Unknown historical states never become an approval through normalization. */
    private String normalizeReviewStatus(String value) {
        return value != null && Set.of("DRAFT", "PENDING", "APPROVED", "REJECTED").contains(value)
                ? value : "LEGACY_UNVERIFIED";
    }

    private Long requireMerchantShopId() {
        if (AuthUserContext.get() == null
                || !Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())
                || AuthUserContext.get().getTenantId() == null) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        return AuthUserContext.get().getTenantId();
    }
}
