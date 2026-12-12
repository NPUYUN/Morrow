package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.product.constant.ProductSaleStatusEnum;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.consumer.ConsumerFavoriteSet;
import com.mall4j.cloud.product.mapper.ConsumerFavoriteMapper;
import com.mall4j.cloud.product.mapper.SpuMapper;
import com.mall4j.cloud.product.vo.ConsumerFavoriteVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;

@Service
public class ConsumerFavoriteService {
    private final ConsumerFavoriteMapper favorites;
    private final SpuMapper products;
    private final ProductAvailabilityService availability;
    private final ShopDetailFeignClient shops;
    @org.springframework.beans.factory.annotation.Autowired private ConsumerPricingProjection prices;

    public ConsumerFavoriteService(ConsumerFavoriteMapper favorites, SpuMapper products,
                                   ProductAvailabilityService availability, ShopDetailFeignClient shops) {
        this.favorites = favorites;
        this.products = products;
        this.availability = availability;
        this.shops = shops;
    }

    @Transactional(readOnly = true)
    public ConsumerFavoriteVO.Page page(int pageNum, int pageSize) {
        long userId = consumer();
        if (pageNum < 1 || pageNum > 500) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageNum", "页码须为1至500");
        if (pageSize < 1 || pageSize > 100) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageSize", "每页须为1至100项");
        long total = favorites.count(userId);
        var cards = favorites.page(userId, (pageNum - 1) * pageSize, pageSize).stream().map(this::card).toList();
        return new ConsumerFavoriteVO.Page(cards, total, (total + pageSize - 1) / pageSize, pageNum, pageSize);
    }

    public ConsumerFavoriteVO.Result get(String rawId) {
        long userId = consumer();
        long spuId = parseId(rawId);
        return new ConsumerFavoriteVO.Result(rawId, favorites.exists(userId, spuId));
    }

    @Transactional
    public ConsumerFavoriteVO.Result set(ConsumerFavoriteSet input) {
        long userId = consumer();
        if (input == null || input.getSelected() == null)
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "selected", "必须为布尔值");
        long spuId = parseId(input.getSpuId());
        if (!input.getSelected()) {
            favorites.remove(userId, spuId);
        } else if (!favorites.exists(userId, spuId)) {
            SpuVO spu = products.getBySpuId(spuId);
            if (spu == null || !Boolean.TRUE.equals(availability.getSpuSaleabilityForSnapshot(spu).getAvailable())) {
                throw ApiV1Exception.rejected("NOT_FOUND");
            }
            var shop = shops.getShopNameByShopId(spu.getShopId());
            if (shop == null || !shop.isSuccess() || shop.getData() == null) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            favorites.select(userId, spu, shop.getData());
        }
        return new ConsumerFavoriteVO.Result(input.getSpuId(), input.getSelected());
    }

    private ConsumerFavoriteVO.Card card(SpuVO spu) {
        String status = ProductSaleStatusEnum.DELETED.name();
        String reason = "商品已删除";
        if (spu.getStatus() != null) {
            var current = availability.getSpuSaleabilityForSnapshot(spu);
            status = current.getSaleStatus();
            reason = current.getUnavailableReason();
        }
        boolean hasStock = ProductSaleStatusEnum.ON_SALE.name().equals(status) && spu.getTotalStock() > 0;
        long price=ProductSaleStatusEnum.ON_SALE.name().equals(status)?prices.minimum(consumer(),spu.getSpuId()):spu.getPriceFee();
        return new ConsumerFavoriteVO.Card(spu.getSpuId().toString(), spu.getName(), spu.getShopId().toString(),
                spu.getShopName(), price, spu.getMarketPriceFee(), spu.getMainImgUrl(), hasStock,
                spu.getSaleNum(), status, spu.getCategoryId().toString(), reason);
    }

    private long consumer() {
        UserInfoInTokenBO current = AuthUserContext.get();
        if (current == null || current.getUserId() == null || current.getUserId() <= 0
                || !Objects.equals(current.getSysType(), SysTypeEnum.ORDINARY.value())) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        return current.getUserId();
    }

    private long parseId(String id) {
        if (id != null && id.matches("^[1-9][0-9]{0,18}$")) {
            try {
                return Long.parseLong(id);
            } catch (NumberFormatException ignored) {
                // The text exceeds the signed range of a Leaf ID.
            }
        }
        throw ApiV1Exception.fieldError("VALIDATION_FAILED", "spuId", "商品编号须为有效的十进制ID");
    }
}
