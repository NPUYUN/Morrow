package com.mall4j.cloud.product.feign;

import cn.hutool.core.collection.CollectionUtil;
import com.mall4j.cloud.api.product.feign.ShopCartFeignClient;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ShopCartService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * @author FrozenWatermelon
 * @date 2020/12/8
 */
@RestController
public class ShopCartFeignController implements ShopCartFeignClient {

    @Autowired
    private ShopCartService shopCartService;

    @Override
    public ServerResponseEntity<List<ShopCartItemVO>> getCheckedShopCartItems(@RequestParam("userId") Long userId) {
        if (userId == null) {
            return ServerResponseEntity.showFailMsg("缺少登录用户信息");
        }
        List<ShopCartItemVO> checkedShopCartItems = shopCartService.getCheckedShopCartItems(userId);
        return ServerResponseEntity.success(checkedShopCartItems);
    }

    @Override
    public ServerResponseEntity<List<ShopCartItemVO>> getShopCartItemsByCartItemIds(@RequestParam("userId") Long userId,
                                                                                    @RequestBody List<Long> cartItemIds) {
        if (userId == null) {
            return ServerResponseEntity.showFailMsg("缺少登录用户信息");
        }
        return ServerResponseEntity.success(shopCartService.getShopCartItemsByUserIdAndIds(userId, cartItemIds));
    }

    @Override
    public ServerResponseEntity<Void> deleteItem(List<Long> shopCartItemIds) {
        Long userId = com.mall4j.cloud.common.security.AuthUserContext.get().getUserId();
        if (CollectionUtil.isNotEmpty(shopCartItemIds)) {
            return shopCartService.deleteShopCartItemsByShopCartItemIds(userId, shopCartItemIds);
        }
        return ServerResponseEntity.success();
    }
}
