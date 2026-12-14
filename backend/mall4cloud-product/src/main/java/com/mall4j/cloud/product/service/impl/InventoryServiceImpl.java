package com.mall4j.cloud.product.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.InventoryAdjustmentDTO;
import com.mall4j.cloud.product.mapper.InventoryMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.mapper.StockLedgerMapper;
import com.mall4j.cloud.product.model.InventoryAdjustmentClaim;
import com.mall4j.cloud.product.model.InventoryLedgerRow;
import com.mall4j.cloud.product.model.SkuOwner;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.product.service.InventoryService;
import com.mall4j.cloud.product.vo.InventoryItemVO;
import com.mall4j.cloud.product.vo.InventoryLedgerVO;
import com.mall4j.cloud.product.vo.InventoryPageVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
public class InventoryServiceImpl implements InventoryService {
    private static final Pattern LEAF_ID = Pattern.compile("^[1-9][0-9]{0,18}$");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{16,128}$");
    private static final int MAX_PAGE_SIZE = 100;
    private static final int LOW_STOCK_THRESHOLD = 10;

    @Autowired private InventoryMapper inventoryMapper;
    @Autowired private SkuStockMapper skuStockMapper;
    @Autowired private SpuExtensionMapper spuExtensionMapper;
    @Autowired private StockLedgerMapper stockLedgerMapper;
    @Autowired private ObjectMapper objectMapper;

    @Override
    public InventoryPageVO<InventoryItemVO> page(int pageNum, int pageSize, String keyword, String spuId,
                                                  Boolean lowStockOnly) {
        UserInfoInTokenBO user = requireMerchant();
        validatePage(pageNum, pageSize);
        if (keyword != null && keyword.length() > 100) throw error("VALIDATION_FAILED", "关键词最多100个字符");
        Long parsedSpuId = parseOptionalId(spuId, "spuId");
        long offset = (long) (pageNum - 1) * pageSize;
        List<InventoryItemVO> rows = inventoryMapper.listInventory(user.getTenantId(), keyword, parsedSpuId,
                lowStockOnly, pageSize, offset);
        Long total = inventoryMapper.countInventory(user.getTenantId(), keyword, parsedSpuId, lowStockOnly);
        return new InventoryPageVO<>(rows, total == null ? 0 : total, pageNum, pageSize);
    }

    @Override
    public InventoryPageVO<InventoryLedgerVO> ledger(int pageNum, int pageSize, String skuId, String kind) {
        UserInfoInTokenBO user = requireMerchant();
        validatePage(pageNum, pageSize);
        Long parsedSkuId = parseRequiredId(skuId, "skuId");
        if (kind != null && !kind.isBlank() && !List.of("RESERVE", "RELEASE", "PAY_DEDUCT",
                "REFUND_RESTOCK", "REPLENISH", "COUNT_GAIN", "COUNT_LOSS").contains(kind)) {
            throw error("VALIDATION_FAILED", "kind 不符合库存流水类型");
        }
        long offset = (long) (pageNum - 1) * pageSize;
        List<InventoryLedgerRow> rows = inventoryMapper.listLedger(user.getTenantId(), parsedSkuId, kind,
                pageSize, offset);
        List<InventoryLedgerVO> result = new ArrayList<>();
        for (InventoryLedgerRow row : rows) result.add(toLedgerVO(row));
        Long total = inventoryMapper.countLedger(user.getTenantId(), parsedSkuId, kind);
        return new InventoryPageVO<>(result, total == null ? 0 : total, pageNum, pageSize);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public InventoryItemVO adjust(String idempotencyKey, InventoryAdjustmentDTO request) {
        UserInfoInTokenBO user = requireMerchant();
        validateAdjustment(idempotencyKey, request);
        Long skuId = parseRequiredId(request.getSkuId(), "skuId");
        Long shopId = user.getTenantId();
        String requestHash = sha256(skuId + "|" + request.getDelta() + "|" + request.getKind() + "|"
                + request.getReason() + "|" + request.getVersion());

        inventoryMapper.insertAdjustmentClaim(shopId, user.getUserId(), idempotencyKey, requestHash);
        InventoryAdjustmentClaim claim = inventoryMapper.getAdjustmentClaimForUpdate(shopId, user.getUserId(), idempotencyKey);
        if (claim == null) throw error("SERVICE_UNAVAILABLE", "库存调整结果暂不可确认，请使用同一幂等键重试");
        if (!Objects.equals(claim.getRequestHash(), requestHash)) {
            throw error("IDEMPOTENCY_CONFLICT", "同一幂等键不能提交不同的库存调整内容");
        }
        if (claim.getResultJson() != null) {
            try {
                return objectMapper.readValue(claim.getResultJson(), InventoryItemVO.class);
            } catch (JsonProcessingException exception) {
                throw error("SERVICE_UNAVAILABLE", "库存调整结果需要人工核对，请保留原幂等键");
            }
        }
        if (!"PROCESSING".equals(claim.getStatus())) {
            throw error("SERVICE_UNAVAILABLE", "库存调整结果暂不可确认，请使用同一幂等键重试");
        }

        SkuOwner owner = inventoryMapper.getSkuOwner(skuId, shopId);
        if (owner == null) throw error("NOT_FOUND", "SKU 不存在或不属于当前店铺");
        SkuStock stock = skuStockMapper.getBySkuIdForUpdate(skuId);
        if (stock == null) throw error("NOT_FOUND", "SKU 库存记录不存在");
        if (!Objects.equals(stock.getVersion(), request.getVersion()) || stock.getVersion() == Integer.MAX_VALUE) {
            throw error("VERSION_CONFLICT", "库存版本已更新，请刷新后重试");
        }
        int delta = request.getDelta();
        long actualAfter = (long) stock.getActualStock() + delta;
        long availableAfter = (long) stock.getStock() + delta;
        if (actualAfter < stock.getLockStock() || availableAfter < 0) {
            throw error("STOCK_BELOW_RESERVED", "盘点后在库不能低于已预占库存");
        }
        if (actualAfter > Integer.MAX_VALUE || availableAfter > Integer.MAX_VALUE) {
            throw error("QUANTITY_INVALID", "调整后库存超出允许范围");
        }
        SpuExtension extension = spuExtensionMapper.getBySpuIdForUpdate(owner.getSpuId());
        if (extension == null || extension.getActualStock() == null || extension.getLockStock() == null
                || extension.getStock() == null || (long) extension.getActualStock() + delta < extension.getLockStock()
                || (long) extension.getActualStock() + delta > Integer.MAX_VALUE
                || (long) extension.getStock() + delta < 0 || (long) extension.getStock() + delta > Integer.MAX_VALUE) {
            throw error("OUT_OF_STOCK", "商品汇总库存无法应用该调整");
        }
        if (skuStockMapper.adjustInventory(skuId, delta, request.getVersion()) != 1) {
            throw error("VERSION_CONFLICT", "库存已被其他操作更新，请刷新后重试");
        }
        if (spuExtensionMapper.adjustInventory(owner.getSpuId(), delta) != 1) {
            throw error("OUT_OF_STOCK", "商品汇总库存无法应用该调整");
        }
        stock.setActualStock((int) actualAfter);
        stock.setStock((int) availableAfter);
        stock.setVersion(stock.getVersion() + 1);
        InventoryItemVO result = toItemVO(owner, stock);

        String businessId = sha256(shopId + ":" + user.getUserId() + ":" + idempotencyKey);
        if (stockLedgerMapper.insertEvent(skuId, businessId, request.getKind(), delta, 0,
                stock.getActualStock(), stock.getLockStock(), request.getReason()) != 1) {
            throw error("SERVICE_UNAVAILABLE", "库存流水写入失败，调整已回滚");
        }
        try {
            String resultJson = objectMapper.writeValueAsString(result);
            if (inventoryMapper.completeAdjustmentClaim(shopId, user.getUserId(), idempotencyKey,
                    requestHash, resultJson) != 1) {
                throw error("SERVICE_UNAVAILABLE", "库存调整结果无法确认，请使用同一幂等键查询");
            }
        } catch (JsonProcessingException exception) {
            throw error("SERVICE_UNAVAILABLE", "库存调整结果无法保存，请使用同一幂等键查询");
        }
        return result;
    }

    private UserInfoInTokenBO requireMerchant() {
        UserInfoInTokenBO user = AuthUserContext.get();
        if (user == null || user.getUserId() == null || user.getTenantId() == null
                || !Objects.equals(user.getSysType(), SysTypeEnum.MULTISHOP.value())) {
            throw error("FORBIDDEN", "仅当前店铺商家可操作库存台账");
        }
        return user;
    }

    private void validatePage(int pageNum, int pageSize) {
        if (pageNum < 1 || pageNum > 500 || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw error("VALIDATION_FAILED", "分页参数超出允许范围");
        }
    }

    private void validateAdjustment(String key, InventoryAdjustmentDTO request) {
        if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw error("VALIDATION_FAILED", "Idempotency-Key 必须为16至128位字母、数字、下划线或连字符");
        }
        if (request == null || request.getDelta() == null || request.getDelta() == 0
                || request.getDelta() == Integer.MIN_VALUE || request.getVersion() == null
                || request.getVersion() < 1 || request.getKind() == null || request.getReason() == null
                || request.getReason().isBlank() || request.getReason().length() > 200) {
            throw error("VALIDATION_FAILED", "库存调整字段不完整或超出范围");
        }
        boolean positive = "REPLENISH".equals(request.getKind()) || "COUNT_GAIN".equals(request.getKind());
        boolean negative = "COUNT_LOSS".equals(request.getKind());
        if ((!positive && !negative) || (positive && request.getDelta() < 1)
                || (negative && request.getDelta() > -1)) {
            throw error("VALIDATION_FAILED", "补库和盘盈必须为正数，盘亏必须为负数");
        }
    }

    private Long parseOptionalId(String value, String field) {
        if (value == null || value.isBlank()) return null;
        return parseRequiredId(value, field);
    }

    private Long parseRequiredId(String value, String field) {
        if (value == null || !LEAF_ID.matcher(value).matches()) throw error("VALIDATION_FAILED", field + " 必须是有效的Leaf ID字符串");
        try { return Long.parseLong(value); }
        catch (NumberFormatException exception) { throw error("VALIDATION_FAILED", field + " 超出Long范围"); }
    }

    private InventoryItemVO toItemVO(SkuOwner owner, SkuStock stock) {
        InventoryItemVO result = new InventoryItemVO();
        result.setSkuId(String.valueOf(owner.getSkuId())); result.setSpuId(String.valueOf(owner.getSpuId()));
        result.setName(owner.getName()); result.setSkuName(owner.getSkuName() == null ? owner.getName() : owner.getSkuName());
        result.setActualStock(stock.getActualStock()); result.setReservedStock(stock.getLockStock());
        result.setAvailableStock(stock.getStock()); result.setVersion(stock.getVersion());
        return result;
    }

    private InventoryLedgerVO toLedgerVO(InventoryLedgerRow row) {
        InventoryLedgerVO result = new InventoryLedgerVO();
        result.setEntryId(String.valueOf(row.getEntryId())); result.setSkuId(String.valueOf(row.getSkuId()));
        result.setBusinessId(row.getBusinessId()); result.setKind(row.getKind());
        result.setActualDelta(row.getActualDelta()); result.setReservedDelta(row.getReservedDelta());
        result.setActualAfter(row.getActualAfter()); result.setReservedAfter(row.getReservedAfter());
        result.setCreatedAt(row.getCreatedAt()); result.setReason(row.getReason());
        return result;
    }

    private String sha256(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private InventoryOperationException error(String code, String message) {
        return new InventoryOperationException(code, message);
    }
}
