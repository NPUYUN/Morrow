package com.mall4j.cloud.multishop.controller.platform;

import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import com.mall4j.cloud.common.constant.Constant;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.dto.ShopDetailDTO;
import com.mall4j.cloud.multishop.dto.UpdateShopPasswordDTO;
import com.mall4j.cloud.multishop.model.ShopDetail;
import com.mall4j.cloud.multishop.service.ShopDetailService;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import com.mall4j.cloud.common.util.BeanUtil;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Objects;

/**
 * 店铺详情
 *
 * @author FrozenWatermelon
 * @date 2020-12-05 15:50:25
 */
@RestController("platformShopDetailController")
@RequestMapping("/platform/shop_detail")
@Tag(name = "platform-店铺信息")
public class ShopDetailController {
    @Autowired private com.mall4j.cloud.multishop.service.ShopSettingsService settings;

    @Autowired
    private ShopDetailService shopDetailService;



    @GetMapping("/page")
    @Operation(summary = "分页查询" , description = "分页查询")
    public ServerResponseEntity<java.util.Map<String,Object>> getShopAuditingPage(@RequestParam(value="pageNum",defaultValue="1") int page,@RequestParam(value="pageSize",defaultValue="20") int size,@RequestParam(value="keyword",required=false) String keyword,@RequestParam(value="businessStatus",required=false) String status) {
        return ServerResponseEntity.success(settings.page(page,size,keyword,status));
    }

    @GetMapping("/info")
    @Operation(summary = "店铺详情" , description = "店铺详情")
    public ServerResponseEntity<java.util.Map<String,Object>> getInfo(@RequestParam Long shopId) {
        return ServerResponseEntity.success(settings.detail(shopId));
    }

    /**
     * 新建店铺
     */
    @PostMapping("/create_shop")
    @Operation(summary = "新建店铺" , description = "新建店铺")
    public ServerResponseEntity<Void> createShop(@RequestBody ShopDetailDTO shopDetailDTO) {
        shopDetailService.createShop(shopDetailDTO);
        return ServerResponseEntity.success();
    }

    @PutMapping("/update_shop")
    @Operation(summary = "更新店铺" , description = "更新店铺")
    public ServerResponseEntity<java.util.Map<String,Object>> updateShop(@RequestBody com.fasterxml.jackson.databind.JsonNode body) {
        return ServerResponseEntity.success(settings.save(body,true));
    }

    @PutMapping("/reset_shop_password")
    @Operation(summary = "重置店铺密码" , description = "重置店铺密码")
    public ServerResponseEntity<Void> resetShopPassword(@Valid @RequestBody UpdateShopPasswordDTO updateShopPasswordDTO) {
        shopDetailService.resetShopPassword(updateShopPasswordDTO);
        return ServerResponseEntity.success();
    }
}
