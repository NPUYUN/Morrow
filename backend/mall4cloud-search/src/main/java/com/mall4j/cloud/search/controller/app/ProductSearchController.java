package com.mall4j.cloud.search.controller.app;

import cn.hutool.core.collection.CollUtil;
import com.mall4j.cloud.api.multishop.bo.EsShopDetailBO;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.vo.search.ShopInfoSearchVO;
import com.mall4j.cloud.common.constant.StatusEnum;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.api.dto.EsPageDTO;
import com.mall4j.cloud.api.dto.ProductSearchDTO;
import com.mall4j.cloud.search.manager.ProductSearchManager;
import com.mall4j.cloud.api.vo.EsPageVO;
import com.mall4j.cloud.api.vo.search.ProductSearchVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;

/**
 * 商品搜索
 * @author FrozenWatermelon
 * @date 2020/11/16
 */
@RestController("appSearchSpuController")
@RequestMapping("/ua/search")
@Tag(name = "app-spu搜索接口")
public class ProductSearchController {

    @Autowired
    private ProductSearchManager productSearchManager;

    @Autowired
    private ShopDetailFeignClient shopDetailFeignClient;
    @Autowired private com.mall4j.cloud.api.product.feign.ProductFeignClient consumerProducts;

    @GetMapping("/page")
    @Operation(summary = "商品信息列表-包含spu、品牌、分类、属性和店铺信息" , description = "spu列表-包含spu、品牌、分类、属性和店铺信息")
    public ServerResponseEntity<EsPageVO<ProductSearchVO>> page(@Valid EsPageDTO pageDTO, ProductSearchDTO productSearchDTO) {
        productSearchDTO.setSpuStatus(StatusEnum.ENABLE.value());
        EsPageVO<ProductSearchVO> searchPage = productSearchManager.page(pageDTO, productSearchDTO);
        loadShopData(searchPage.getList());
        return ServerResponseEntity.success(searchPage);
    }

    @GetMapping("/simple_page")
    @Operation(summary = "商品信息列表-包含spu信息" , description = "商品信息列表-包含spu信息")
    public ServerResponseEntity<EsPageVO<ProductSearchVO>> simplePage(@Valid EsPageDTO pageDTO, ProductSearchDTO productSearchDTO) {
        productSearchDTO.setSpuStatus(StatusEnum.ENABLE.value());
        EsPageVO<ProductSearchVO> searchPage =  productSearchManager.simplePage(pageDTO, productSearchDTO);
        loadShopData(searchPage.getList());
        return ServerResponseEntity.success(searchPage);
    }

    /**
     * 获取店铺数据
     * @param list
     */
    private void loadShopData(List<ProductSearchVO> list) {
        if (CollUtil.isEmpty(list)) {
            return;
        }
        var ids=list.stream().filter(value->value.getSpus()!=null).flatMap(value->value.getSpus().stream()).map(com.mall4j.cloud.api.vo.search.SpuSearchVO::getSpuId).distinct().toList();
        var cards=new java.util.HashMap<String,com.mall4j.cloud.api.product.vo.ConsumerProductCardVO>();
        for(int from=0;from<ids.size();from+=100){var response=consumerProducts.consumerCards(new com.mall4j.cloud.api.product.dto.ConsumerCardQuery("SPU",ids.subList(from,Math.min(from+100,ids.size())),null,com.mall4j.cloud.common.security.BusinessAccess.optionalConsumer()));
            if(response==null || !response.isSuccess() || response.getData()==null)throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            for(var card:response.getData())cards.put(card.spuId(),card);
        }
        for(var group:list)if(group.getSpus()!=null){group.setSpus(group.getSpus().stream().filter(spu->cards.containsKey(spu.getSpuId().toString())).peek(spu->{var card=cards.get(spu.getSpuId().toString());spu.setPriceFee(card.priceFee());spu.setHasStock(card.hasStock());}).toList());}
        for (ProductSearchVO productSearchVO : list) {
            if (Objects.isNull(productSearchVO.getShopInfo()) || Objects.isNull(productSearchVO.getShopInfo().getShopId())) {
                continue;
            }
            ServerResponseEntity<EsShopDetailBO> shopDataResponse = shopDetailFeignClient.shopExtensionData(productSearchVO.getShopInfo().getShopId());
            if (Objects.equals(shopDataResponse.getCode(), ResponseEnum.OK.value())) {
                EsShopDetailBO esShopDetailBO = shopDataResponse.getData();
                ShopInfoSearchVO shopInfo = productSearchVO.getShopInfo();
                shopInfo.setShopLogo(esShopDetailBO.getShopLogo());
                shopInfo.setShopName(esShopDetailBO.getShopName());
                shopInfo.setType(esShopDetailBO.getType());
            }
        }
    }
}
