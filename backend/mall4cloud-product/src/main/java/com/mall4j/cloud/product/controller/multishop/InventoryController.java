package com.mall4j.cloud.product.controller.multishop;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.dto.InventoryAdjustmentDTO;
import com.mall4j.cloud.product.service.InventoryService;
import com.mall4j.cloud.product.service.impl.InventoryOperationException;
import com.mall4j.cloud.product.util.ProductResponseErrors;
import com.mall4j.cloud.product.vo.InventoryItemVO;
import com.mall4j.cloud.product.vo.InventoryLedgerVO;
import com.mall4j.cloud.product.vo.InventoryPageVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/m/inventory")
public class InventoryController {
    @Autowired private InventoryService inventoryService;

    @GetMapping("/page")
    public ServerResponseEntity<InventoryPageVO<InventoryItemVO>> page(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "20") Integer pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String spuId,
            @RequestParam(required = false) Boolean lowStockOnly) {
        try {
            return ServerResponseEntity.success(inventoryService.page(pageNum, pageSize, keyword, spuId, lowStockOnly));
        } catch (InventoryOperationException exception) {
            return ProductResponseErrors.of(exception.getCode(), exception.getMessage());
        }
    }

    @PostMapping("/adjustments")
    public ServerResponseEntity<InventoryItemVO> adjust(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody InventoryAdjustmentDTO request) {
        try {
            return ServerResponseEntity.success(inventoryService.adjust(idempotencyKey, request));
        } catch (InventoryOperationException exception) {
            return ProductResponseErrors.of(exception.getCode(), exception.getMessage());
        }
    }

    @GetMapping("/ledger")
    public ServerResponseEntity<InventoryPageVO<InventoryLedgerVO>> ledger(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "20") Integer pageSize,
            @RequestParam String skuId,
            @RequestParam(required = false) String kind) {
        try {
            return ServerResponseEntity.success(inventoryService.ledger(pageNum, pageSize, skuId, kind));
        } catch (InventoryOperationException exception) {
            return ProductResponseErrors.of(exception.getCode(), exception.getMessage());
        }
    }
}
