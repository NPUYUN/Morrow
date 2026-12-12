package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.api.product.vo.SpuVO;
import org.apache.ibatis.annotations.*;
import java.util.List;

public interface ConsumerFavoriteMapper {
    @Select("SELECT EXISTS (SELECT 1 FROM consumer_product_favorite WHERE user_id = #{userId} AND spu_id = #{spuId})")
    boolean exists(@Param("userId") long userId, @Param("spuId") long spuId);

    @Delete("DELETE FROM consumer_product_favorite WHERE user_id = #{userId} AND spu_id = #{spuId}")
    void remove(@Param("userId") long userId, @Param("spuId") long spuId);

    @Insert("""
            INSERT INTO consumer_product_favorite
                (user_id, spu_id, shop_id, category_id, spu_name, shop_name, main_img_url, price_fee, market_price_fee)
            VALUES (#{userId}, #{spu.spuId}, #{spu.shopId}, #{spu.categoryId}, #{spu.name}, #{shopName},
                    #{spu.mainImgUrl}, #{spu.priceFee}, #{spu.marketPriceFee})
            ON DUPLICATE KEY UPDATE created_at = consumer_product_favorite.created_at
            """)
    void select(@Param("userId") long userId, @Param("spu") SpuVO spu, @Param("shopName") String shopName);

    @Select("SELECT COUNT(*) FROM consumer_product_favorite WHERE user_id = #{userId}")
    long count(@Param("userId") long userId);

    @Select("""
            SELECT f.spu_id AS spu_id, COALESCE(s.name, f.spu_name) AS name,
                   COALESCE(s.shop_id, f.shop_id) AS shop_id, f.shop_name AS shop_name,
                   COALESCE(s.category_id, f.category_id) AS category_id, s.shop_category_id AS shop_category_id,
                   COALESCE(s.price_fee, f.price_fee) AS price_fee,
                   COALESCE(s.market_price_fee, f.market_price_fee) AS market_price_fee,
                   COALESCE(s.main_img_url, f.main_img_url) AS main_img_url, s.status AS status,
                   s.review_status AS review_status, COALESCE(e.sale_num, 0) AS sale_num,
                   EXISTS (SELECT 1 FROM sku k JOIN sku_stock st ON st.sku_id = k.sku_id
                           WHERE k.spu_id = f.spu_id AND k.status = 1 AND st.stock > 0) AS total_stock
              FROM consumer_product_favorite f
              LEFT JOIN spu s ON s.spu_id = f.spu_id
              LEFT JOIN spu_extension e ON e.spu_id = f.spu_id
             WHERE f.user_id = #{userId}
             ORDER BY f.created_at DESC, f.spu_id DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<SpuVO> page(@Param("userId") long userId, @Param("offset") int offset, @Param("limit") int limit);
}
