package com.mall4j.cloud.multishop.mapper;

import com.mall4j.cloud.multishop.model.ShopDetail;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

public interface ShopSearchMapper {
    String OPEN_MATCH = """
             FROM shop_detail
            WHERE shop_status = 1 AND shop_id > 0
              AND (#{keyword} IS NULL OR LOCATE(#{keyword}, shop_name) > 0)
            """;

    @Select("SELECT COUNT(*) " + OPEN_MATCH)
    long count(@Param("keyword") String keyword);

    @Select("SELECT shop_id, shop_name, shop_logo, intro " + OPEN_MATCH
            + " ORDER BY shop_id ASC LIMIT #{limit} OFFSET #{offset}")
    List<ShopDetail> page(@Param("keyword") String keyword, @Param("offset") int offset, @Param("limit") int limit);
}
