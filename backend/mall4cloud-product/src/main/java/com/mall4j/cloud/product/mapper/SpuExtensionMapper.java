package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.product.bo.SkuWithStockBO;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.product.vo.SpuExtensionVO;
import org.apache.ibatis.annotations.Param;

import java.util.List;


/**
 * @author FrozenWatermelon
 * @date 2020-11-11 13:49:06
 */
public interface SpuExtensionMapper {

	/**
	 * 获取列表
	 *
	 * @return 列表
	 */
	List<SpuExtensionVO> list();

	/**
	 * 根据id获取
	 *
	 * @param spuExtendId id
	 * @return
	 */
	SpuExtensionVO getBySpuExtendId(@Param("spuExtendId") Long spuExtendId);

	/**
	 * 保存
	 *
	 * @param spuExtension
	 */
	void save(@Param("spuExtension") SpuExtension spuExtension);

	/**
	 * 通过订单减少库存
	 *
	 * @param spuId 商品id
	 * @param count 数量
	 * @return
	 */
	int reserveByOrder(@Param("spuId") Long spuId, @Param("count") Integer count);

	int releaseReservation(@Param("spuId") Long spuId, @Param("count") Integer count);

	int consumeReservation(@Param("spuId") Long spuId, @Param("count") Integer count);

	int adjustInventory(@Param("spuId") Long spuId, @Param("delta") Integer delta);

	SpuExtension getBySpuIdForUpdate(@Param("spuId") Long spuId);

	/**
	 * 获取spu扩展信息
	 * @param spuId
	 * @return
	 */
    SpuExtension getBySpuId(Long spuId);
}
