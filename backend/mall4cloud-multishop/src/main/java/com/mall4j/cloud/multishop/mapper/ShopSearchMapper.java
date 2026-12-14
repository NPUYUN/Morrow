package com.mall4j.cloud.multishop.mapper;

import com.mall4j.cloud.multishop.model.ShopDetail;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

public interface ShopSearchMapper {
    String OPEN_MATCH = """
             FROM shop_detail
            WHERE shop_status = 1 AND onboarding_pending = 0 AND shop_id > 0
              AND (#{keyword} IS NULL OR LOCATE(#{keyword}, shop_name) > 0)
            """;

    @Select("SELECT COUNT(*) " + OPEN_MATCH)
    long count(@Param("keyword") String keyword);

    @Select("SELECT shop_id, shop_name, shop_logo, intro " + OPEN_MATCH
            + " ORDER BY shop_id ASC LIMIT #{limit} OFFSET #{offset}")
    List<ShopDetail> page(@Param("keyword") String keyword, @Param("offset") int offset, @Param("limit") int limit);

    record PublicProfile(String shopName, String logoUrl, String description, String businessStatus) {}

    @Select("""
            SELECT d.shop_name, d.shop_logo AS logo_url, COALESCE(s.description, d.intro, '') AS description,
                   CASE WHEN d.onboarding_pending=1 THEN 'NOT_OPEN'
                        WHEN d.shop_status=1 THEN 'OPEN' ELSE 'CLOSED' END AS business_status
            FROM shop_detail d LEFT JOIN morrow_shop_settings s ON s.shop_id=d.shop_id
            WHERE d.shop_id=#{shopId} AND d.shop_status<>-1
            """)
    PublicProfile publicProfile(@Param("shopId") long shopId);
}
