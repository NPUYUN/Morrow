package com.mall4j.cloud.product.controller.app;

import cn.hutool.core.collection.CollectionUtil;
import com.mall4j.cloud.api.product.manager.ShopCartAdapter;
import com.mall4j.cloud.common.order.vo.ShopCartVO;
import com.mall4j.cloud.common.order.vo.ShopCartWithAmountVO;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.shopcart.ChangeShopCartItemDTO;
import com.mall4j.cloud.product.dto.shopcart.CheckShopCartItemDTO;
import com.mall4j.cloud.product.service.ShopCartService;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.product.vo.ShopCartAmountVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;

/**
 * 购物车
 *
 * @author FrozenWatermelon
 * @date 2020-11-20 15:47:32
 */
@RestController
@RequestMapping("/a/shop_cart")
@Tag(name = "app-购物车")
public class ShopCartController {

    @Autowired
    private ShopCartService shopCartService;
    @Autowired
    private ShopCartAdapter shopCartAdapter;

    /**
     * 获取用户购物车信息
     *
     * @return
     */
    @GetMapping("/info")
    @Operation(summary = "获取用户购物车信息" , description = "获取用户购物车信息")
    public ServerResponseEntity<ShopCartWithAmountVO> info() {
        // 拿到购物车的所有item
        List<ShopCartItemVO> shopCartItems = shopCartService.getShopCartItems();
        List<ShopCartVO> shopCarts = shopCartAdapter.conversionShopCart(shopCartItems);
        ShopCartWithAmountVO shopCartWithAmountVO = new ShopCartWithAmountVO();
        long total = 0L;
        for (ShopCartItemVO shopCartItem : shopCartItems) {
            if (Objects.equals(shopCartItem.getIsChecked(),1) && Boolean.TRUE.equals(shopCartItem.getAvailable())){
                total = Math.addExact(total, shopCartItem.getTotalAmount());
            }
        }
        shopCartWithAmountVO.setShopCarts(shopCarts);
        shopCartWithAmountVO.setTotalMoney(total);
        return ServerResponseEntity.success(shopCartWithAmountVO);
    }

    /**
     * 获取用户购物车信息
     *
     * @return
     */
    @GetMapping("/amount_info")
    @Operation(summary = "获取用户购物车金额信息" , description = "获取用户购物车金额信息")
    public ServerResponseEntity<ShopCartAmountVO> amountInfo() {
        // 拿到购物车的所有item
        List<ShopCartItemVO> shopCartItems = shopCartService.getShopCartItems();
        List<ShopCartVO> shopCarts = shopCartAdapter.conversionShopCart(shopCartItems);
        ShopCartWithAmountVO shopCartWithAmountVO = new ShopCartWithAmountVO();
        shopCartWithAmountVO.setShopCarts(shopCarts);

        return ServerResponseEntity.success(BeanUtil.map(shopCartWithAmountVO, ShopCartAmountVO.class));
    }



    @DeleteMapping("/delete_item")
    @Operation(summary = "删除用户购物车物品" , description = "通过购物车id删除用户购物车物品")
    public ServerResponseEntity<Void> deleteItem(@RequestBody List<Long> shopCartItemIds) {
        Long userId = AuthUserContext.get().getUserId();
        if (CollectionUtil.isNotEmpty(shopCartItemIds)) {
            shopCartService.deleteShopCartItemsByShopCartItemIds(userId, shopCartItemIds);
        }
        return ServerResponseEntity.success();
    }

    @DeleteMapping("/delete_all")
    @Operation(summary = "清空用户购物车所有物品" , description = "清空用户购物车所有物品")
    public ServerResponseEntity<String> deleteAll() {
        Long userId = AuthUserContext.get().getUserId();
        shopCartService.deleteAllShopCartItems(userId);
        // 删除成功
        return ServerResponseEntity.success();
    }

    @PostMapping("/check_items")
    @Operation(summary = "", description = "")
    public ServerResponseEntity<Void> checkItems(@Valid @RequestBody List<CheckShopCartItemDTO> params) {
        if(CollectionUtil.isEmpty(params)) {
            return ServerResponseEntity.success();
        }
        Long userId = AuthUserContext.get().getUserId();
        shopCartService.checkShopCartItems(userId,params);
        return ServerResponseEntity.success();
    }


    @PostMapping("/change_item")
    @Operation(summary = "添加、修改用户购物车物品", description = "count为有符号数量增量；旧消费者端减至0和oldSkuId换规格继续兼容")
    public ServerResponseEntity<Void> addItem(@Valid @RequestBody ChangeShopCartItemDTO param) {
        return shopCartService.changeShopCartItem(AuthUserContext.get().getUserId(), param);
    }

    @GetMapping("/prod_count")
    @Operation(summary = "获取购物车商品数量" , description = "获取购物车商品数量")
    public ServerResponseEntity<Integer> prodCount() {
        return ServerResponseEntity.success(shopCartService.getShopCartItemCount(AuthUserContext.get().getUserId()));
    }

    @GetMapping("/expiry_prod_list")
    @Operation(summary = "获取购物车失效商品信息" , description = "获取购物车失效商品列表")
    public ServerResponseEntity<List<ShopCartItemVO>> expiryProdList() {
        return ServerResponseEntity.success(shopCartService.getShopCartExpiryItems());
    }

}
