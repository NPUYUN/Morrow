package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.product.dto.SkuStockLockDTO;
import com.mall4j.cloud.api.product.feign.StockConsumptionResult;
import com.mall4j.cloud.common.response.ServerResponseEntity;

import java.util.List;

/**
 * 库存锁定信息
 *
 * @author FrozenWatermelon
 * @date 2020-12-22 16:12:10
 */
public interface SkuStockLockService {

	/**
	 * 锁定库存
	 * @param skuStockLocksParam 参数
	 * @return 是否成功
	 */
	ServerResponseEntity<Void> lock(List<SkuStockLockDTO> skuStockLocksParam);

	/**
	 * 根据订单号进行库存解锁
	 * @param orderIds 订单ids
	 */
    void unlockStock(List<Long> orderIds);

	/**
	 * 正式锁定库存，标记为使用状态
	 * @param orderIds 订单ids
	 */
    void markerStockUse(List<Long> orderIds);

	/** Atomically consume reservations or report why payment cannot consume them. */
	StockConsumptionResult consumeStock(List<Long> orderIds);
}
