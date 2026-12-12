package com.mall4j.cloud.product.controller.admin;

import com.mall4j.cloud.api.product.vo.AttrVO;
import com.mall4j.cloud.common.constant.Constant;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.product.vo.CatalogManagementPage;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.product.dto.AttrDTO;
import com.mall4j.cloud.product.dto.CatalogManagementWrite;
import com.mall4j.cloud.product.service.ProductCatalogManagementService;
import java.util.Map;
import com.mall4j.cloud.product.service.AttrService;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;

/**
 * 属性信息
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:23
 */
@RestController("platformAttrController")
@RequestMapping("/admin/attr")
@Tag(name = "admin-属性信息")
public class AttrController {

    @Autowired
    private AttrService attrService;

    @Autowired
    private ProductCatalogManagementService catalog;



    @GetMapping("/page")
    public ServerResponseEntity<CatalogManagementPage<Map<String, Object>>> page(@Valid PageDTO pageDTO, AttrDTO filter) {
        return ServerResponseEntity.success(catalog.attributePage(pageDTO, filter.getName()));
    }
    @GetMapping
    public ServerResponseEntity<Map<String, Object>> getByAttrId(@RequestParam Long attrId) {
        return ServerResponseEntity.success(catalog.attribute(attrId));
    }
    @PostMapping
    public ServerResponseEntity<Void> save(@RequestBody CatalogManagementWrite.Attribute input) {
        catalog.saveAttribute(input, false); return ServerResponseEntity.success();
    }
    @PutMapping
    public ServerResponseEntity<Void> update(@RequestBody CatalogManagementWrite.Attribute input) {
        catalog.saveAttribute(input, true); return ServerResponseEntity.success();
    }
    @DeleteMapping
    public ServerResponseEntity<Void> delete(@RequestParam Long attrId, @RequestParam Integer version) {
        catalog.deleteAttribute(attrId, version); return ServerResponseEntity.success();
    }

    @GetMapping("/get_attrs_by_category_id")
    @Operation(summary = "根据分类及属性类别获取属性列表" , description = "根据分类及属性类别获取属性列表")
    @Parameter(name = "categoryId", description = "分类id" , required = true)
    public ServerResponseEntity<List<AttrVO>> getAttrsByCategoryId(@RequestParam(value = "categoryId") Long categoryId) {
        return ServerResponseEntity.success(attrService.getAttrsByCategoryIdAndAttrType(categoryId));
    }

    @GetMapping("/get_shop_attrs")
    @Operation(summary = "获取店铺中的销售属性" , description = "获取店铺中的销售属性")
    public ServerResponseEntity<List<AttrVO>> getShopAttrs () {
        return ServerResponseEntity.success(attrService.getShopAttrs(currentShopId()));
    }

    private Long currentShopId() {
        if (AuthUserContext.get() == null || AuthUserContext.get().getSysType() == null) {
            throw new Mall4cloudException("当前账号无权访问属性");
        }
        if (Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.PLATFORM.value())) return Constant.PLATFORM_SHOP_ID;
        if (Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())
                && AuthUserContext.get().getTenantId() != null) return AuthUserContext.get().getTenantId();
        throw new Mall4cloudException("当前账号无权访问属性");
    }

}
