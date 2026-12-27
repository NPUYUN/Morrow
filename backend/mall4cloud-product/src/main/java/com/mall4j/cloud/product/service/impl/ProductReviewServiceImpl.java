package com.mall4j.cloud.product.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import com.mall4j.cloud.api.product.constant.ProductSaleStatusEnum;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.api.product.vo.SpuAttrValueVO;
import com.mall4j.cloud.api.product.vo.SpuSkuAttrValueVO;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.api.rbac.constant.HttpMethodEnum;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.ProductStatusInput;
import com.mall4j.cloud.product.dto.ReasonInput;
import com.mall4j.cloud.product.dto.ReviewDecisionDTO;
import com.mall4j.cloud.product.dto.VersionInput;
import com.mall4j.cloud.product.mapper.ProductReviewMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.mapper.SpuMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.model.SpuReviewOperation;
import com.mall4j.cloud.product.model.SpuReviewState;
import com.mall4j.cloud.product.service.ProductAvailabilityService;
import com.mall4j.cloud.product.service.ProductReviewService;
import com.mall4j.cloud.product.service.CategoryService;
import com.mall4j.cloud.product.service.SkuService;
import com.mall4j.cloud.product.service.SpuService;
import com.mall4j.cloud.product.vo.ProductAdminVO;
import com.mall4j.cloud.product.vo.ProductReviewPageVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
public class ProductReviewServiceImpl implements ProductReviewService {
    @Autowired private com.mall4j.cloud.product.service.ConsumerReviewService consumerReviews;
    @org.springframework.beans.factory.annotation.Autowired private com.mall4j.cloud.product.service.MemberSkuPriceService memberPrices;
    private static final Pattern LEAF_ID = Pattern.compile("^[1-9][0-9]{0,18}$");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{16,128}$");
    private static final String LEGACY_UNVERIFIED = "LEGACY_UNVERIFIED";

    @Autowired private ProductReviewMapper reviewMapper;
    @Autowired private SpuService spuService;
    @Autowired private SkuService skuService;
    @Autowired private SkuStockMapper skuStockMapper;
    @Autowired private SpuMapper spuMapper;
    @Autowired private SkuMapper skuMapper;
    @Autowired private SpuExtensionMapper spuExtensionMapper;
    @Autowired private ProductAvailabilityService availabilityService;
    @Autowired private CategoryService categoryService;
    @Autowired private ShopDetailFeignClient shopDetailFeignClient;
    @Autowired private PermissionFeignClient permissionFeignClient;
    @Autowired private ObjectMapper objectMapper;

    @Override
    public ProductAdminVO getProductAdmin(Long spuId) { return view(spuId); }

    @Override
    public void assertMerchantProductRead() {
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || !Objects.equals(identity.getSysType(), SysTypeEnum.MULTISHOP.value())
                || identity.getUserId() == null || identity.getTenantId() == null) throw ApiV1Exception.rejected("FORBIDDEN");
        authorize(identity, "/admin/spu/page", HttpMethodEnum.GET, "product:read");
    }

    @Override
    public void assertPlatformProductRead() {
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || !Objects.equals(identity.getSysType(), SysTypeEnum.PLATFORM.value())
                || identity.getUserId() == null) throw ApiV1Exception.rejected("FORBIDDEN");
        authorize(identity, "/admin/spu/platform_page", HttpMethodEnum.GET, "product:read");
    }

    @Override
    public void assertAdminProductRead() {
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || identity.getUserId() == null
                || (!Objects.equals(identity.getSysType(), SysTypeEnum.MULTISHOP.value())
                && !Objects.equals(identity.getSysType(), SysTypeEnum.PLATFORM.value()))
                || (Objects.equals(identity.getSysType(), SysTypeEnum.MULTISHOP.value()) && identity.getTenantId() == null)) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        authorize(identity, "/admin/spu", HttpMethodEnum.GET, "product:read");
    }

    @Override
    public ProductReviewPageVO<ProductAdminVO> projectPage(PageVO<SpuVO> page, int pageNum, int pageSize) {
        validatePage(pageNum, pageSize);
        List<ProductAdminVO> rows = new ArrayList<>();
        if (page != null && page.getList() != null) {
            for (SpuVO item : page.getList()) if (item != null && item.getSpuId() != null) rows.add(view(item.getSpuId()));
        }
        long total = page == null || page.getTotal() == null ? 0 : page.getTotal();
        return new ProductReviewPageVO<>(rows, total, pageNum, pageSize);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductAdminVO submitReview(String rawSpuId, VersionInput request) {
        Long spuId = parseId(rawSpuId, "spuId");
        UserInfoInTokenBO identity = requireMerchant("/m/spu/" + spuId + "/submit-review", HttpMethodEnum.POST);
        validateVersion(request == null ? null : request.getVersion());
        SpuReviewState state = reviewMapper.getStateForUpdate(spuId);
        assertShopOwnership(state, identity.getTenantId());
        assertVersion(state, request.getVersion());
        if (!List.of("DRAFT", "REJECTED", LEGACY_UNVERIFIED).contains(state.getReviewStatus())) {
            throw ApiV1Exception.rejected("PRODUCT_REVIEW_REQUIRED");
        }
        int changed = reviewMapper.updateReviewState(spuId, request.getVersion(), "PENDING", 3, null);
        if (changed != 1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        history(state, identity, "SUBMIT", "PENDING", null, null);
        evict(spuId);
        return view(spuId);
    }

    @Override
    public ProductReviewPageVO<ProductAdminVO> reviewQueue(int pageNum, int pageSize, String keyword,
                                                            String reviewStatus, String rawShopId) {
        UserInfoInTokenBO identity = requirePlatform("/p/spu/reviews/page", HttpMethodEnum.GET, "product:review");
        validatePage(pageNum, pageSize);
        if (keyword != null && keyword.length() > 100) throw field("keyword", "关键词最多100个字符");
        String state = reviewStatus == null || reviewStatus.isBlank() ? "PENDING" : reviewStatus;
        if (!List.of("DRAFT", "PENDING", "APPROVED", "REJECTED").contains(state)) throw field("reviewStatus", "审核状态不合法");
        Long shopId = rawShopId == null || rawShopId.isBlank() ? null : parseId(rawShopId, "shopId");
        long offset = (long) (pageNum - 1) * pageSize;
        List<SpuVO> rows = reviewMapper.listReviewQueue(state, shopId, keyword, pageSize, offset);
        List<ProductAdminVO> result = new ArrayList<>();
        if (rows != null) for (SpuVO row : rows) result.add(view(row.getSpuId()));
        long total = reviewMapper.countReviewQueue(state, shopId, keyword);
        return new ProductReviewPageVO<>(result, total, pageNum, pageSize);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductAdminVO review(String rawSpuId, String key, ReviewDecisionDTO request) {
        Long spuId = parseId(rawSpuId, "spuId");
        UserInfoInTokenBO identity = requirePlatform("/p/spu/" + spuId + "/review", HttpMethodEnum.POST, "product:review");
        validateKey(key);
        validateReviewDecision(request);
        String decision = request.getDecision();
        String next = "APPROVE".equals(decision) ? "APPROVED" : "REJECTED";
        int oldSaleStatus = 0;
        return executeIdempotent(identity, "REVIEW", spuId, key,
                request.getVersion() + "|" + decision + "|" + request.getReason(), () -> {
                    SpuReviewState state = reviewMapper.getStateForUpdate(spuId);
                    if (state == null) throw ApiV1Exception.rejected("NOT_FOUND");
                    assertVersion(state, request.getVersion());
                    if (!"PENDING".equals(state.getReviewStatus())) throw ApiV1Exception.rejected("PRODUCT_REVIEW_REQUIRED");
                    int changed = reviewMapper.updateReviewState(spuId, request.getVersion(), next, oldSaleStatus,
                            request.getReason().isBlank() ? null : request.getReason());
                    if (changed != 1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
                    history(state, identity, "REVIEW_" + decision, next, request.getReason(), key);
                    evict(spuId);
                    return view(spuId);
                });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductAdminVO offline(String rawSpuId, String key, ReasonInput request) {
        Long spuId = parseId(rawSpuId, "spuId");
        UserInfoInTokenBO identity = requirePlatform("/p/spu/" + spuId + "/offline", HttpMethodEnum.POST, "product:offline");
        validateKey(key);
        if (request == null || request.getVersion() == null || request.getVersion() < 1
                || request.getReason() == null || request.getReason().isBlank() || request.getReason().length() > 500) {
            throw field("reason", "下架原因必填且最多500字");
        }
        return executeIdempotent(identity, "OFFLINE", spuId, key,
                request.getVersion() + "|" + request.getReason(), () -> {
                    SpuReviewState state = reviewMapper.getStateForUpdate(spuId);
                    if (state == null) throw ApiV1Exception.rejected("NOT_FOUND");
                    assertVersion(state, request.getVersion());
                    if (!"APPROVED".equals(state.getReviewStatus())) throw ApiV1Exception.rejected("PRODUCT_REVIEW_REQUIRED");
                    if (reviewMapper.updateReviewState(spuId, request.getVersion(), "REJECTED", 2, request.getReason()) != 1) {
                        throw ApiV1Exception.rejected("VERSION_CONFLICT");
                    }
                    history(state, identity, "PLATFORM_OFFLINE", "REJECTED", request.getReason(), key);
                    evict(spuId);
                    return view(spuId);
                });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductAdminVO changeSaleStatus(ProductStatusInput request) {
        UserInfoInTokenBO identity = requireMerchant("/admin/spu/prod_status", HttpMethodEnum.PUT);
        if (request == null) throw field("body", "商品状态请求不能为空");
        if (request.getStatus() == null || (request.getStatus() != 0 && request.getStatus() != 1)) throw field("status", "商品状态只能为0或1");
        if (request.getVersion() == null || request.getVersion() < 1) throw field("version", "版本必须为正整数");
        if (request.getReason() == null || request.getReason().length() > 500) throw field("reason", "原因最多500字");
        Long spuId = parseId(request.getSpuId(), "spuId");
        SpuReviewState state = reviewMapper.getStateForUpdate(spuId);
        assertShopOwnership(state, identity.getTenantId());
        assertVersion(state, request.getVersion());
        if (request.getStatus() == 1) {
            if (!"APPROVED".equals(state.getReviewStatus())) throw ApiV1Exception.rejected("PRODUCT_REVIEW_REQUIRED");
            verifyPublishEligibility(spuId, state.getShopId());
        }
        String action = request.getStatus() == 1 ? "PUBLISH" : "UNPUBLISH";
        if (reviewMapper.updateReviewState(spuId, request.getVersion(), state.getReviewStatus(), request.getStatus(),
                state.getReviewReason()) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        history(state, identity, action, state.getReviewStatus(), request.getReason(), null);
        evict(spuId);
        return view(spuId);
    }

    private ProductAdminVO executeIdempotent(UserInfoInTokenBO identity, String operation, Long spuId, String key,
                                               String canonicalRequest, ProductAdminSupplier action) {
        String hash = sha256(canonicalRequest);
        reviewMapper.insertOperation(identity.getSysType(), identity.getUserId(), operation, spuId, key, hash);
        SpuReviewOperation claim = reviewMapper.getOperationForUpdate(identity.getSysType(), identity.getUserId(),
                operation, spuId, key);
        if (claim == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!Objects.equals(hash, claim.getRequestHash())) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if ("COMPLETED".equals(claim.getStatus())) {
            try { return objectMapper.readValue(claim.getResultJson(), ProductAdminVO.class); }
            catch (Exception exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        }
        if (!"PROCESSING".equals(claim.getStatus())) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        ProductAdminVO result = action.get();
        try {
            if (reviewMapper.completeOperation(identity.getSysType(), identity.getUserId(), operation, spuId,
                    key, hash, objectMapper.writeValueAsString(result)) != 1) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
        } catch (JsonProcessingException exception) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return result;
    }

    private ProductAdminVO view(Long spuId) {
        // Cache evictions can be deferred until commit. Read the current SQL
        // transaction so responses and durable idempotency results reflect the
        // mutation just performed, rather than the previous cached version.
        SpuVO spu = spuMapper.getBySpuId(spuId);
        if (spu == null) throw ApiV1Exception.rejected("NOT_FOUND");
        ProductAdminVO result = new ProductAdminVO();
        result.setSpuId(String.valueOf(spu.getSpuId()));
        result.setShopId(String.valueOf(spu.getShopId()));
        result.setShopName(shopName(spu.getShopId()));
        result.setPriceFee(spu.getPriceFee() == null ? 0L : spu.getPriceFee());
        result.setMarketPriceFee(spu.getMarketPriceFee() == null ? 0L : spu.getMarketPriceFee());
        result.setMainImgUrl(spu.getMainImgUrl());
        result.setCategoryId(String.valueOf(spu.getCategoryId()));
        result.setName(spu.getName());
        result.setSellingPoint(spu.getSellingPoint() == null ? "" : spu.getSellingPoint());
        result.setImgUrls(spu.getImgUrls());
        List<String> images = splitImages(spu.getImgUrls());
        if (images.isEmpty() && spu.getMainImgUrl() != null && !spu.getMainImgUrl().isBlank()) {
            images = List.of(spu.getMainImgUrl());
        }
        result.setImages(images);
        result.setDetail(spu.getDetail() == null ? "" : spu.getDetail());
        result.setVersion(spu.getVersion() == null ? 1 : spu.getVersion());
        result.setReviewStatus(apiReviewStatus(spu.getReviewStatus()));
        result.setReviewReason(spu.getReviewReason());
        java.util.Date updatedAt = spu.getUpdateTime() == null ? spu.getCreateTime() : spu.getUpdateTime();
        if (updatedAt == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        result.setUpdatedAt(updatedAt.toInstant().atOffset(ZoneOffset.UTC));

        List<SkuVO> skus = skuMapper.listBySpuIdAndExtendInfo(spuId);
        spu.setSkus(skus);
        List<Map<String, Object>> skuViews = new ArrayList<>();
        List<Map<String, Object>> editableSkus = new ArrayList<>();
        long availableTotal = 0;
        long actualTotal = 0;
        for (SkuVO sku : skus) {
            SkuStock stock = skuStockMapper.getBySkuId(sku.getSkuId());
            int available = stock == null || stock.getStock() == null ? 0 : Math.max(0, stock.getStock());
            int actual = stock == null || stock.getActualStock() == null ? 0 : Math.max(0, stock.getActualStock());
            int reserved = stock == null || stock.getLockStock() == null ? 0 : Math.max(0, stock.getLockStock());
            availableTotal += available;
            actualTotal += actual;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("skuId", String.valueOf(sku.getSkuId())); item.put("skuName", sku.getSkuName());
            item.put("properties", properties(sku)); item.put("priceFee", sku.getPriceFee());
            item.put("marketPriceFee", sku.getMarketPriceFee()); item.put("stock", available);
            item.put("reservedStock", reserved); item.put("actualStock", actual);
            item.put("imgUrl", sku.getImgUrl() == null ? spu.getMainImgUrl() : sku.getImgUrl());
            item.put("version", stock == null || stock.getVersion() == null ? 1 : stock.getVersion());
            item.put("memberPriceFee", null);
            skuViews.add(item);
            Map<String, Object> edit = new LinkedHashMap<>();
            edit.put("skuName", sku.getSkuName()); edit.put("properties", properties(sku));
            edit.put("priceFee", sku.getPriceFee()); edit.put("marketPriceFee", sku.getMarketPriceFee());
            edit.put("initialStock", 0); edit.put("merchantCode", sku.getPartyCode());
            if (sku.getWeight() != null && sku.getWeight().signum() > 0) {
                edit.put("weightKg", sku.getWeight().stripTrailingZeros().toPlainString());
            }
            if (sku.getVolume() != null && sku.getVolume().signum() > 0) {
                edit.put("volumeM3", sku.getVolume().stripTrailingZeros().toPlainString());
            }
            edit.put("skuId", String.valueOf(sku.getSkuId())); edit.put("memberPrices", memberPrices.configured(sku.getSkuId()));
            if (sku.getImgFileId() != null) edit.put("imgFileId", String.valueOf(sku.getImgFileId()));
            editableSkus.add(edit);
        }
        result.setSkus(skuViews);
        result.setHasStock(availableTotal > 0);
        SpuExtensionSnapshot extension = extension(spuId, actualTotal);
        result.setTotalStock(extension.actualStock());
        result.setSaleNum(extension.saleNum());
        result.setAttributes(attributeViews(spu));
        try {
            result.setReviewSummary(consumerReviews.summary(spuId));
            result.setReviewSummaryUnavailableReason(null);
        } catch (RuntimeException unavailable) {
            result.setReviewSummary(null);
            result.setReviewSummaryUnavailableReason("REVIEW_SERVICE_UNAVAILABLE");
        }
        result.setReturnPolicy(Map.of("supportsSevenDay", Boolean.TRUE.equals(spu.getSupportsSevenDay()), "exclusions", List.of()));
        ProductAvailabilityVO availability;
        try { availability = availabilityService.getSpuSaleabilityForSnapshot(spu); }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        result.setSaleStatus(saleStatus(spu, availability));
        result.setUnavailableReason(availability == null ? null : availability.getUnavailableReason());

        Map<String, Object> editable = new LinkedHashMap<>();
        editable.put("name", spu.getName()); editable.put("sellingPoint", spu.getSellingPoint() == null ? "" : spu.getSellingPoint());
        editable.put("categoryId", String.valueOf(spu.getCategoryId()));
        editable.put("shopCategoryId", String.valueOf(spu.getShopCategoryId()));
        editable.put("brandId", spu.getBrandId() == null || spu.getBrandId() == 0 ? null : String.valueOf(spu.getBrandId()));
        editable.put("originPlace", spu.getOriginPlace());
        editable.put("launchDate", spu.getLaunchDate());
        editable.put("mainImgFileId", spu.getMainImgFileId() == null ? null : String.valueOf(spu.getMainImgFileId()));
        editable.put("imageFileIds", parseFileIds(spu.getImageFileIds()));
        editable.put("detail", spu.getDetail() == null ? "" : spu.getDetail());
        editable.put("spuAttrValues", editableAttributes(spu)); editable.put("skuList", editableSkus);
        editable.put("seq", spu.getSeq() == null ? 0 : spu.getSeq());
        editable.put("supportsSevenDay", Boolean.TRUE.equals(spu.getSupportsSevenDay()));
        result.setEditable(editable);
        return result;
    }

    private SpuExtensionSnapshot extension(Long spuId, long actualFromSku) {
        var extension = spuExtensionMapper.getBySpuId(spuId);
        if (extension != null && extension.getActualStock() != null) {
            return new SpuExtensionSnapshot(Math.max(0, extension.getActualStock()), extension.getSaleNum());
        }
        return new SpuExtensionSnapshot((int) Math.min(Integer.MAX_VALUE, actualFromSku),
                extension == null ? null : extension.getSaleNum());
    }

    private List<Map<String, Object>> attributeViews(SpuVO spu) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (spu.getOriginPlace() != null) out.add(Map.of("name", "产地", "value", spu.getOriginPlace()));
        if (spu.getLaunchDate() != null) out.add(Map.of("name", "上市日期", "value", spu.getLaunchDate()));
        if (spu.getSpuAttrValues() != null) for (SpuAttrValueVO attr : spu.getSpuAttrValues()) {
            if (spu.getOriginPlace() != null
                    && com.mall4j.cloud.api.product.constant.CatalogFacetProperties.isOrigin(attr.getAttrName()))
                continue;
            Map<String, Object> item = new LinkedHashMap<>(); item.put("name", attr.getAttrName());
            item.put("value", attr.getAttrValueName() == null ? "" : attr.getAttrValueName()); out.add(item);
        }
        return out;
    }

    private List<Map<String, Object>> editableAttributes(SpuVO spu) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (spu.getSpuAttrValues() != null) for (SpuAttrValueVO attr : spu.getSpuAttrValues()) {
            Map<String, Object> item = new LinkedHashMap<>(); item.put("attrId", String.valueOf(attr.getAttrId()));
            item.put("name", attr.getAttrName()); item.put("value", attr.getAttrValueName() == null ? "" : attr.getAttrValueName());
            item.put("saleAttribute", isSaleAttribute(spu, attr.getAttrId())); out.add(item);
        }
        return out;
    }

    private boolean isSaleAttribute(SpuVO spu, Long attrId) {
        if (spu.getSkus() == null) return false;
        for (SkuVO sku : spu.getSkus()) if (sku.getSpuSkuAttrValues() != null)
            for (SpuSkuAttrValueVO attr : sku.getSpuSkuAttrValues()) if (Objects.equals(attr.getAttrId(), attrId)) return true;
        return false;
    }

    private String properties(SkuVO sku) {
        if (sku.getSpuSkuAttrValues() == null || sku.getSpuSkuAttrValues().isEmpty()) return "-";
        StringBuilder value = new StringBuilder();
        for (SpuSkuAttrValueVO attr : sku.getSpuSkuAttrValues()) {
            if (value.length() > 0) value.append(';');
            value.append(attr.getAttrName()).append(':').append(attr.getAttrValueName());
        }
        return value.toString();
    }

    private List<String> splitImages(String images) {
        if (images == null || images.isBlank()) return List.of();
        return java.util.Arrays.stream(images.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private List<String> parseFileIds(String value) {
        if (value == null || value.isBlank()) return List.of();
        return java.util.Arrays.stream(value.split(",")).filter(s -> !s.isBlank()).toList();
    }

    private String apiReviewStatus(String value) { return LEGACY_UNVERIFIED.equals(value) || value == null ? "DRAFT" : value; }

    private String saleStatus(SpuVO spu, ProductAvailabilityVO availability) {
        if (Integer.valueOf(-1).equals(spu.getStatus())) return "DELETED";
        if ("PENDING".equals(spu.getReviewStatus())) return "REVIEWING";
        if ("REJECTED".equals(spu.getReviewStatus())) return "REJECTED";
        if (!"APPROVED".equals(spu.getReviewStatus())) return "OFF_SHELF";
        if (availability != null && ProductSaleStatusEnum.SHOP_CLOSED.name().equals(availability.getSaleStatus())) return "SHOP_CLOSED";
        if (availability != null && ProductSaleStatusEnum.CATEGORY_DISABLED.name().equals(availability.getSaleStatus())) return "CATEGORY_DISABLED";
        return Integer.valueOf(1).equals(spu.getStatus()) ? "ON_SALE" : "OFF_SHELF";
    }

    private String shopName(Long shopId) {
        if (Objects.equals(shopId, 0L)) return "平台自营";
        try {
            ServerResponseEntity<String> response = shopDetailFeignClient.getShopNameByShopId(shopId);
            if (response == null || !response.isSuccess() || response.getData() == null || response.getData().isBlank()) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            return response.getData();
        } catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private void verifyPublishEligibility(Long spuId, Long shopId) {
        SpuVO spu = spuMapper.getBySpuId(spuId);
        if (spu == null) throw ApiV1Exception.rejected("NOT_FOUND");
        var platformCategory = categoryService.getByIdForShop(spu.getCategoryId(), 0L, false);
        if (platformCategory == null || !Objects.equals(platformCategory.getStatus(), 1)) {
            throw ApiV1Exception.rejected("CATEGORY_DISABLED");
        }
        var shopCategory = categoryService.getByIdForShop(spu.getShopCategoryId(), shopId, false);
        if (shopCategory == null || !Objects.equals(shopCategory.getStatus(), 1)) {
            throw ApiV1Exception.rejected("CATEGORY_DISABLED");
        }
        try {
            ServerResponseEntity<List<ShopDetailVO>> shops = shopDetailFeignClient.getShopDetailByShopIdAndShopName(List.of(shopId), "");
            ShopDetailVO shop = shops == null || !shops.isSuccess() || shops.getData() == null ? null
                    : shops.getData().stream().filter(s -> Objects.equals(s.getShopId(), shopId)).findFirst().orElse(null);
            if (shop == null || !Objects.equals(shop.getShopStatus(), 1)) throw ApiV1Exception.rejected("SHOP_CLOSED");
        } catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private void history(SpuReviewState old, UserInfoInTokenBO actor, String action, String to,
                         String reason, String key) {
        int nextVersion = (old.getVersion() == null ? 1 : old.getVersion()) + 1;
        if (reviewMapper.insertHistory(old.getSpuId(), old.getShopId(), actor.getUserId(), actor.getSysType(),
                action, old.getReviewStatus(), to, reason, nextVersion, key) != 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    private UserInfoInTokenBO requireMerchant(String path, HttpMethodEnum method) {
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || !Objects.equals(identity.getSysType(), SysTypeEnum.MULTISHOP.value())
                || identity.getUserId() == null || identity.getTenantId() == null) throw ApiV1Exception.rejected("FORBIDDEN");
        authorize(identity, path, method, "product:publish");
        return identity;
    }

    private UserInfoInTokenBO requirePlatform(String path, HttpMethodEnum method, String permissionCode) {
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || !Objects.equals(identity.getSysType(), SysTypeEnum.PLATFORM.value())
                || identity.getUserId() == null) throw ApiV1Exception.rejected("FORBIDDEN");
        authorize(identity, path, method, permissionCode);
        return identity;
    }

    private void authorize(UserInfoInTokenBO identity, String path, HttpMethodEnum method, String permission) {
        if (permission == null || permission.isBlank()) throw ApiV1Exception.rejected("FORBIDDEN");
        try {
            ServerResponseEntity<Boolean> response = permissionFeignClient.checkPermission(identity.getUserId(),
                    identity.getSysType(), path, identity.getIsAdmin(), identity.getTenantId(), method.value());
            if (response != null && "FORBIDDEN".equals(response.getCode())) throw ApiV1Exception.rejected("FORBIDDEN");
            if (response == null || !response.isSuccess()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if (!Boolean.TRUE.equals(response.getData())) throw ApiV1Exception.rejected("FORBIDDEN");
        } catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private void assertShopOwnership(SpuReviewState state, Long shopId) {
        if (state == null || !Objects.equals(state.getShopId(), shopId)) throw ApiV1Exception.rejected("NOT_FOUND");
    }
    private void assertVersion(SpuReviewState state, Integer version) {
        if (state == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (Integer.valueOf(-1).equals(state.getStatus())) throw ApiV1Exception.rejected("NOT_FOUND");
        if (state.getVersion() == null || !Objects.equals(state.getVersion(), version) || state.getVersion() == Integer.MAX_VALUE)
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
    }
    private void validateVersion(Integer value) { if (value == null || value < 1) throw field("version", "版本必须为正整数"); }
    private void validateReviewDecision(ReviewDecisionDTO request) {
        if (request == null || request.getVersion() == null || request.getVersion() < 1
                || request.getDecision() == null || !List.of("APPROVE", "REJECT").contains(request.getDecision())
                || request.getReason() == null || request.getReason().length() > 500
                || ("REJECT".equals(request.getDecision()) && request.getReason().isBlank())) {
            throw field("decision", "审核决定或原因不符合契约");
        }
    }
    private void validateKey(String value) {
        if (value == null || !IDEMPOTENCY_KEY.matcher(value).matches()) throw field("Idempotency-Key", "幂等键须为16至128位字母、数字、下划线或连字符");
    }
    private void validatePage(int pageNum, int pageSize) {
        if (pageNum < 1 || pageNum > 500 || pageSize < 1 || pageSize > 100) throw field("pageSize", "分页参数超出范围");
    }
    private Long parseId(String value, String field) {
        if (value == null || !LEAF_ID.matcher(value).matches()) throw field(field, "必须为正十进制ID字符串");
        try { return Long.parseLong(value); }
        catch (NumberFormatException exception) { throw field(field, "ID超出Long范围"); }
    }
    private ApiV1Exception field(String name, String message) { return ApiV1Exception.fieldError("VALIDATION_FAILED", name, message); }
    private String sha256(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2); for (byte b : bytes) hex.append(String.format("%02x", b)); return hex.toString();
        } catch (Exception exception) { throw new IllegalStateException("SHA-256 unavailable"); }
    }
    private void evict(Long spuId) {
        invalidateProductCaches(spuId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    // view() can repopulate caches from the uncommitted transaction. Clear
                    // again after commit or rollback so no uncommitted projection escapes.
                    invalidateProductCaches(spuId);
                }
            });
        }
    }

    private void invalidateProductCaches(Long spuId) {
        spuService.removeSpuCacheBySpuId(spuId);
        skuService.removeSkuCacheBySpuIdOrSkuIds(spuId, null);
    }
    @FunctionalInterface private interface ProductAdminSupplier { ProductAdminVO get(); }
    private record SpuExtensionSnapshot(int actualStock, Integer saleNum) { }
}
