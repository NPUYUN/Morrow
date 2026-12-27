package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.vo.ProductFileMetadataVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.ProductAttrWriteDTO;
import com.mall4j.cloud.product.dto.ProductSkuWriteDTO;
import com.mall4j.cloud.product.dto.ProductUpdateDTO;
import com.mall4j.cloud.product.dto.ProductWriteDTO;
import com.mall4j.cloud.product.dto.SkuDTO;
import com.mall4j.cloud.product.dto.SpuAttrValueDTO;
import com.mall4j.cloud.product.dto.SpuDTO;
import com.mall4j.cloud.product.dto.SpuSkuAttrValueDTO;
import com.mall4j.cloud.product.service.ProductFileService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class ProductWriteAdapter {
    private static final com.fasterxml.jackson.databind.ObjectMapper MEMBER_PRICE_JSON = new com.fasterxml.jackson.databind.ObjectMapper();
    @Autowired private ProductFileService productFileService;

    public SpuDTO toCreate(ProductWriteDTO request) {
        return map(request, null, null);
    }

    public SpuDTO toUpdate(ProductUpdateDTO request) {
        if (request == null) throw field("body", "商品更新请求不能为空");
        if (!request.isBrandIdPresent()) throw field("brandId", "更新请求必须显式包含brandId，可传null");
        return map(request, parseId(request.getSpuId(), "spuId"), request.getVersion());
    }

    private SpuDTO map(ProductWriteDTO request, Long spuId, Integer version) {
        if (request == null) throw field("body", "商品请求不能为空");
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || identity.getTenantId() == null) throw ApiV1Exception.rejected("FORBIDDEN");
        if (request.getImageFileIds() == null || request.getImageFileIds().isEmpty()
                || request.getImageFileIds().size() > 9 || new LinkedHashSet<>(request.getImageFileIds()).size() != request.getImageFileIds().size()) {
            throw field("imageFileIds", "图集须为1至9个不同文件ID");
        }
        Long mainFileId = parseId(request.getMainImgFileId(), "mainImgFileId");
        List<Long> imageIds = request.getImageFileIds().stream().map(id -> parseId(id, "imageFileIds")).toList();
        if (!imageIds.contains(mainFileId)) throw field("mainImgFileId", "主图文件必须包含在图集中");

        List<ProductAttrWriteDTO> attrs = request.getSpuAttrValues() == null ? List.of() : request.getSpuAttrValues();
        if (attrs.size() > 100) throw field("spuAttrValues", "商品参数最多100项");
        long saleAttributeCount = attrs.stream().filter(a -> Boolean.TRUE.equals(a.getSaleAttribute())).count();
        if (saleAttributeCount > 2) throw field("spuAttrValues", "每个商品最多两种销售属性");
        Set<Long> attrIds = new LinkedHashSet<>();
        Set<String> attrNames = new LinkedHashSet<>();
        for (ProductAttrWriteDTO attr : attrs) {
            if (attr == null) throw field("spuAttrValues", "商品参数不完整");
            if (!attrIds.add(parseId(attr.getAttrId(), "spuAttrValues.attrId")) || !attrNames.add(attr.getName())) {
                throw field("spuAttrValues", "商品属性不能重复");
            }
        }
        if (request.getSkuList() == null || request.getSkuList().isEmpty() || request.getSkuList().size() > 500) {
            throw field("skuList", "SKU数量须为1至500");
        }
        List<Long> allFileIds = new ArrayList<>(imageIds);
        for (ProductSkuWriteDTO sku : request.getSkuList()) {
            if (sku == null) throw field("skuList", "SKU字段不完整");
            if (sku.getImgFileId() != null) allFileIds.add(parseId(sku.getImgFileId(), "skuList.imgFileId"));
            validateMemberPrices(sku.getMemberPrices());
        }
        List<Long> distinctFileIds = allFileIds.stream().distinct().toList();
        Map<Long, ProductFileMetadataVO> files = productFileService.requireOwnedProductImages(identity.getTenantId(), distinctFileIds);
        for (Long fileId : distinctFileIds) {
            ProductFileMetadataVO file = files.get(fileId);
            if (file == null || !validPublicImageUrl(file.getFileUrl())) {
                throw ApiV1Exception.rejected("FILE_NOT_READY");
            }
        }
        List<String> imageUrls = imageIds.stream().map(id -> files.get(id).getFileUrl()).toList();

        SpuDTO dto = new SpuDTO();
        dto.setSpuId(spuId);
        dto.setVersion(version);
        dto.setName(request.getName());
        dto.setSellingPoint(request.getSellingPoint());
        dto.setCategoryId(parseId(request.getCategoryId(), "categoryId"));
        dto.setShopCategoryId(parseId(request.getShopCategoryId(), "shopCategoryId"));
        dto.setBrandId(request.getBrandId() == null ? null : parseId(request.getBrandId(), "brandId"));
        dto.setBrandIdPresent(request instanceof ProductUpdateDTO update && update.isBrandIdPresent());
        var origin = request.getOriginPlace();
        dto.setOriginPlace(origin == null || origin.isBlank() ? null : origin.strip());
        dto.setOriginPlacePresent(request.isOriginPlacePresent());
        dto.setLaunchDate(launchDate(request.getLaunchDate()));
        dto.setLaunchDatePresent(request.isLaunchDatePresent());
        dto.setMainImgFileId(mainFileId);
        dto.setImageFileIds(imageIds.stream().map(String::valueOf).collect(Collectors.joining(",")));
        dto.setMainImgUrl(files.get(mainFileId).getFileUrl());
        dto.setImgUrls(String.join(",", imageUrls));
        dto.setDetail(request.getDetail());
        dto.setSeq(request.getSeq());
        dto.setSupportsSevenDay(request.getSupportsSevenDay());
        dto.setSpuAttrValues(toSpuAttributes(attrs));

        List<SkuDTO> skuList = new ArrayList<>();
        long initialStockTotal = 0;
        Long minimumPriceFee = null;
        Long minimumMarketPriceFee = null;
        Set<String> properties = new LinkedHashSet<>();
        Set<String> merchantCodes = new LinkedHashSet<>();
        for (ProductSkuWriteDTO input : request.getSkuList()) {
            if (input.getPriceFee() == null || input.getMarketPriceFee() == null || input.getInitialStock() == null
                    || input.getInitialStock() < 0 || input.getSkuName() == null || input.getSkuName().isBlank()
                    || input.getProperties() == null || input.getProperties().isBlank()
                    || input.getMerchantCode() == null || input.getMerchantCode().isBlank()) {
                throw field("skuList", "SKU价格、库存、规格或商家编码不完整");
            }
            if (!properties.add(input.getProperties()) || !merchantCodes.add(input.getMerchantCode())) {
                throw ApiV1Exception.rejected("SKU_COMBINATION_DUPLICATED");
            }
            Long skuId = input.getSkuId() == null ? null : parseId(input.getSkuId(), "skuList.skuId");
            if (skuId != null && input.getInitialStock() != 0) throw field("skuList.initialStock", "已有SKU更新时initialStock必须为0");
            Long imageId = input.getImgFileId() == null ? mainFileId : parseId(input.getImgFileId(), "skuList.imgFileId");
            Map<String, String> skuProperties = saleAttributeCount == 0 ? Map.of() : parseProperties(input.getProperties());
            List<SpuSkuAttrValueDTO> skuAttrs = skuAttributes(attrs, skuProperties);
            SkuDTO sku = new SkuDTO();
            sku.setSkuId(skuId); sku.setSkuName(input.getSkuName()); sku.setAttrs(skuAttrs.stream()
                    .map(item -> String.valueOf(item.getAttrId())).collect(Collectors.joining(",")));
            sku.setImgUrl(files.get(imageId).getFileUrl()); sku.setPriceFee(input.getPriceFee());
            sku.setImgFileId(imageId);
            sku.setMemberPrices(input.getMemberPrices());
            if (input.hasWeightKg()) sku.setWeight(dimension(input.getWeightKg(), "skuList.weightKg"));
            if (input.hasVolumeM3()) sku.setVolume(dimension(input.getVolumeM3(), "skuList.volumeM3"));
            sku.setMarketPriceFee(input.getMarketPriceFee()); sku.setStock(input.getInitialStock());
            sku.setPartyCode(input.getMerchantCode()); sku.setSpuSkuAttrValues(skuAttrs);
            skuList.add(sku);
            minimumPriceFee = minimumPriceFee == null ? input.getPriceFee() : Math.min(minimumPriceFee, input.getPriceFee());
            minimumMarketPriceFee = minimumMarketPriceFee == null ? input.getMarketPriceFee()
                    : Math.min(minimumMarketPriceFee, input.getMarketPriceFee());
            initialStockTotal += input.getInitialStock();
            if (initialStockTotal > Integer.MAX_VALUE) throw field("skuList.initialStock", "商品初始库存超出整数范围");
        }
        dto.setSkuList(skuList);
        dto.setPriceFee(minimumPriceFee);
        dto.setMarketPriceFee(minimumMarketPriceFee);
        dto.setTotalStock((int) initialStockTotal);
        return dto;
    }

    private String launchDate(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() >= 1000 && date.getYear() <= 9999) return date.toString();
        } catch (DateTimeParseException invalid) {
            // Report a field error so the editor can retain the draft.
        }
        throw field("launchDate", "请输入有效的上市日期，格式为 YYYY-MM-DD");
    }

    private void validateMemberPrices(List<Object> prices) {
        if (prices == null) return;
        if (prices.size() > 20) throw field("skuList.memberPrices", "会员价最多20档");
        Set<Long> levels = new LinkedHashSet<>();
        try {
            for (Object value : prices) {
                com.fasterxml.jackson.databind.JsonNode price = MEMBER_PRICE_JSON.valueToTree(value);
                com.mall4j.cloud.common.util.BusinessInput.fields(price, Set.of("memberLevelId", "priceFee"), "memberLevelId", "priceFee");
                long level = com.mall4j.cloud.common.util.BusinessInput.id(price, "memberLevelId");
                com.mall4j.cloud.common.util.BusinessInput.number(price, "priceFee", 0, 1_000_000_000_000L);
                if (!levels.add(level)) throw field("skuList.memberPrices", "会员等级不能重复");
            }
        } catch (ApiV1Exception invalid) {
            throw field("skuList.memberPrices", "会员价须包含不重复的memberLevelId字符串和整数分priceFee");
        }
    }

    private java.math.BigDecimal dimension(String value, String fieldName) {
        if (value == null) return null;
        if (!value.matches("^(?:0|[1-9][0-9]{0,11})(?:\\.[0-9]{1,3})?$")) {
            throw field(fieldName, "物流规格须为正数，最多保留三位小数");
        }
        var amount = new java.math.BigDecimal(value);
        if (amount.signum() <= 0) throw field(fieldName, "物流规格须大于零");
        return amount;
    }

    private List<SpuAttrValueDTO> toSpuAttributes(List<ProductAttrWriteDTO> input) {
        List<SpuAttrValueDTO> result = new ArrayList<>();
        for (ProductAttrWriteDTO attr : input) {
            SpuAttrValueDTO value = new SpuAttrValueDTO();
            value.setAttrId(parseId(attr.getAttrId(), "spuAttrValues.attrId")); value.setAttrName(attr.getName());
            value.setAttrValueId(0L); value.setAttrValueName(attr.getValue()); result.add(value);
        }
        return result;
    }

    private List<SpuSkuAttrValueDTO> skuAttributes(List<ProductAttrWriteDTO> attrs, Map<String, String> values) {
        List<SpuSkuAttrValueDTO> result = new ArrayList<>();
        Set<String> used = new LinkedHashSet<>();
        for (ProductAttrWriteDTO attr : attrs) {
            if (!Boolean.TRUE.equals(attr.getSaleAttribute())) continue;
            String value = values.get(attr.getName());
            if (value == null || !used.add(attr.getName())) throw field("skuList.properties", "SKU规格必须覆盖全部销售属性");
            SpuSkuAttrValueDTO item = new SpuSkuAttrValueDTO();
            item.setAttrId(parseId(attr.getAttrId(), "spuAttrValues.attrId")); item.setAttrName(attr.getName());
            item.setAttrValueId(0L); item.setAttrValueName(value); result.add(item);
        }
        if (used.size() != values.size()) throw field("skuList.properties", "SKU规格包含未声明的属性");
        return result;
    }

    private Map<String, String> parseProperties(String value) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String part : value.split(";")) {
            int split = part.indexOf(':');
            if (split <= 0 || split == part.length() - 1) throw field("skuList.properties", "规格格式须为名称:值");
            String name = part.substring(0, split).trim(); String propertyValue = part.substring(split + 1).trim();
            if (name.isEmpty() || propertyValue.isEmpty() || result.putIfAbsent(name, propertyValue) != null) {
                throw field("skuList.properties", "规格名称重复或为空");
            }
        }
        return result;
    }

    private Long parseId(String value, String field) {
        if (value == null || !value.matches("^[1-9][0-9]{0,18}$")) throw field(field, "必须为正十进制ID字符串");
        try { return Long.parseLong(value); }
        catch (NumberFormatException exception) { throw field(field, "ID超出Long范围"); }
    }

    private boolean validPublicImageUrl(String value) {
        if (value == null || value.length() > 2048) return false;
        try {
            java.net.URI uri = java.net.URI.create(value);
            String scheme = uri.getScheme();
            if (uri.getHost() == null) return false;
            if ("https".equalsIgnoreCase(scheme)) return true;
            return "http".equalsIgnoreCase(scheme)
                    && java.net.InetAddress.getByName(uri.getHost()).isLoopbackAddress();
        } catch (IllegalArgumentException exception) { return false; }
        catch (java.net.UnknownHostException exception) { return false; }
    }
    private ApiV1Exception field(String name, String message) { return ApiV1Exception.fieldError("VALIDATION_FAILED", name, message); }
}
