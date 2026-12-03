package com.mall4j.cloud.product.service;

import com.mall4j.cloud.product.dto.InventoryAdjustmentDTO;
import com.mall4j.cloud.product.vo.InventoryItemVO;
import com.mall4j.cloud.product.vo.InventoryLedgerVO;
import com.mall4j.cloud.product.vo.InventoryPageVO;

public interface InventoryService {
    InventoryPageVO<InventoryItemVO> page(int pageNum, int pageSize, String keyword, String spuId,
                                          Boolean lowStockOnly);
    InventoryPageVO<InventoryLedgerVO> ledger(int pageNum, int pageSize, String skuId, String kind);
    InventoryItemVO adjust(String idempotencyKey, InventoryAdjustmentDTO request);
}
