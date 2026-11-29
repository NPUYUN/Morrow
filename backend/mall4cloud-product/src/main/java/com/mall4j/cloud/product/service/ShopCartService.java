package com.mall4j.cloud.product.service;

import com.mall4j.cloud.product.dto.shopcart.ChangeShopCartItemDTO;
import com.mall4j.cloud.product.dto.shopcart.CheckShopCartItemDTO;
import com.mall4j.cloud.product.model.ShopCartItem;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;

import java.util.List;

/**
 * 购物车
 *
 * @author FrozenWatermelon
 * @date 2020-11-20 15:47:32
 */
public interface ShopCartService {

	/**
	 * 根据购物车项id删除购物车
	 * @param shopCartItemIds 购物车项id
	 * @param userId 用户id
	 */
	ServerResponseEntity<Void> deleteShopCartItemsByShopCartItemIds(Long userId,List<Long> shopCartItemIds);

	/**
	 * 添加购物项
     * @param userId 用户id
     * @param param 购物项
     * @param priceFee 加入购物车时候的价格
     */
	void addShopCartItem(Long userId, ChangeShopCartItemDTO param, Long priceFee);

	/** Atomically validate and apply an API-09 signed quantity delta or legacy SKU switch. */
	ServerResponseEntity<Void> changeShopCartItem(Long userId, ChangeShopCartItemDTO param);

	/**
	 * 更新购物项
	 * @param shopCartItem 购物项
	 * @param userId 用户id
	 */
	void updateShopCartItem(Long userId, ShopCartItem shopCartItem);

	/**
	 * 清空用户购物车
	 * @param userId 用户id
	 */
	void deleteAllShopCartItems(Long userId);

	/**
	 * 获取用户所有未过期的购物项
	 * @return 未过期的购物项
	 */
	List<ShopCartItemVO> getShopCartItems();

	/**
	 * 获取已过期的购物项
	 * @return 已过期的购物项
	 */
	List<ShopCartItemVO> getShopCartExpiryItems();

	/**
	 * 购物项数量，有缓存
	 * @param userId 用户id
	 * @return 购物项数量
	 */
	Integer getShopCartItemCount(Long userId);

	/**
	 * 获取被选中的购物车项
	 * @return 被选中的购物车项
	 */
	List<ShopCartItemVO> getCheckedShopCartItems(Long userId);

	/** Read only the requested cart rows belonging to this authenticated user. */
	List<ShopCartItemVO> getShopCartItemsByUserIdAndIds(Long userId, List<Long> cartItemIds);


	/**
	 * 商品下架 or 变成预售的时候 移除购物车商品数量缓存
	 * @param spuId
	 */
	void removeShopCartItemCache(Long spuId);

	/**
	 * 勾选购物车状态
	 * @param userId 用户id
	 * @param params 参数
	 */
    ServerResponseEntity<Void> checkShopCartItems(Long userId, List<CheckShopCartItemDTO> params);
}
