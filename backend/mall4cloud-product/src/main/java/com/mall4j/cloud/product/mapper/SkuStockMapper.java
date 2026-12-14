package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.product.bo.SkuWithStockBO;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.vo.SkuStockVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 库存信息
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:24
 */
public interface SkuStockMapper {

	/** Read current sellable stock while serializing cart quantity changes for this SKU. */
	SkuStock getBySkuIdForUpdate(@Param("skuId") Long skuId);

	/** Read the current sellable stock for availability responses. */
	SkuStock getBySkuId(@Param("skuId") Long skuId);

	/** Current inventory for all active variants, independent of cached SKU descriptions. */
	List<SkuStock> listActiveBySpuId(@Param("spuId") Long spuId);

	/**
	 * 批量保存
	 *
	 * @param skuStocks 库存信息集合
	 */
	void saveBatch(@Param("skuStocks") List<SkuStock> skuStocks);

	int reserveByOrder(@Param("skuId") Long skuId, @Param("count") Integer count);

	int releaseReservation(@Param("skuId") Long skuId, @Param("count") Integer count);

	int consumeReservation(@Param("skuId") Long skuId, @Param("count") Integer count);

	int adjustInventory(@Param("skuId") Long skuId, @Param("delta") Integer delta,
			@Param("expectedVersion") Integer expectedVersion);

	/**
	 * 通过sku集合获取库存信息
	 *
	 * @param skuVOList
	 * @return 库存信息
	 */
	List<SkuStockVO> listBySkuList(@Param("skuVOList") List<SkuVO> skuVOList);

	/**
	 * 通过订单减少库存
	 *
	 * @param skuId 商品id
	 * @param count 数量
	 * @return
	 */
}
