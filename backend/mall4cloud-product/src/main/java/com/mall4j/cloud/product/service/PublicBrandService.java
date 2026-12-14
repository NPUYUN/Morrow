package com.mall4j.cloud.product.service;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.serializer.ImgJsonSerializer;
import com.mall4j.cloud.product.vo.CatalogManagementPage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** Public filtering never accepts management status flags or returns private image-owner metadata. */
@Service
public class PublicBrandService {
    private final NamedParameterJdbcTemplate jdbc;

    public PublicBrandService(JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public record Brand(String brandId, String name, String firstLetter, String logoFileId,
                        @JsonSerialize(using = ImgJsonSerializer.class) String logoUrl,
                        List<String> categoryIds, int seq, int status, int version) { }

    public CatalogManagementPage<Brand> page(int pageNum, int pageSize, Long categoryId) {
        if (pageNum < 1 || pageNum > 500) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageNum", "页码须为 1 至 500");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageSize", "每页数量须为 1 至 100");
        }
        if (categoryId != null && categoryId <= 0) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "categoryId", "分类编号必须为正整数");
        }
        // Legacy rows without a public logo have no valid v1 logoFileId. Never fabricate one.
        String source = " FROM brand b WHERE b.status=1 AND b.logo_file_id>0 AND TRIM(b.img_url)<>''";
        MapSqlParameterSource args = new MapSqlParameterSource();
        if (categoryId != null) {
            source += " AND EXISTS (SELECT 1 FROM category_brand cb WHERE cb.brand_id=b.brand_id AND cb.category_id=:categoryId)";
            args.addValue("categoryId", categoryId);
        }
        long total = jdbc.queryForObject("SELECT COUNT(*)" + source, args, Long.class);
        CatalogManagementPage<Brand> page = new CatalogManagementPage<>();
        page.setPageNum(pageNum);
        page.setPageSize(pageSize);
        page.setTotal(total);
        page.setPages((int) ((total + pageSize - 1) / pageSize));
        if (pageNum > page.getPages()) {
            page.setList(List.of());
            return page;
        }
        args.addValue("size", pageSize).addValue("offset", (pageNum - 1) * pageSize);
        // Page brands before joining all their categories, so a multi-category brand occupies one slot.
        String sql = "SELECT p.*, cb.category_id FROM (SELECT b.brand_id,b.name,b.first_letter,b.logo_file_id,"
                + "b.img_url,b.seq,b.status,b.version" + source
                + " ORDER BY b.brand_id DESC LIMIT :size OFFSET :offset) p"
                + " LEFT JOIN category_brand cb ON cb.brand_id=p.brand_id ORDER BY p.brand_id DESC,cb.category_id";
        List<Brand> brands = new ArrayList<>();
        jdbc.query(sql, args, rs -> {
            String brandId = rs.getString("brand_id");
            if (brands.isEmpty() || !brandId.equals(brands.get(brands.size() - 1).brandId())) {
                brands.add(new Brand(brandId, rs.getString("name"), rs.getString("first_letter"),
                        rs.getString("logo_file_id"), rs.getString("img_url"), new ArrayList<>(),
                        rs.getInt("seq"), rs.getInt("status"), rs.getInt("version")));
            }
            String id = rs.getString("category_id");
            if (id != null) brands.get(brands.size() - 1).categoryIds().add(id);
        });
        page.setList(brands);
        return page;
    }
}
