package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.multishop.mapper.ShopSearchMapper;
import com.mall4j.cloud.multishop.vo.ShopSearchVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.net.URI;
import java.util.List;
import java.util.Objects;

@Service
public class ShopSearchService {
    private final ShopSearchMapper shops;

    public ShopSearchService(ShopSearchMapper shops) {
        this.shops = shops;
    }

    @Transactional(readOnly = true)
    public ShopSearchVO.Page page(String keyword, int pageNum, int pageSize) {
        if (pageNum < 1 || pageNum > 500) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageNum", "页码须为1至500");
        if (pageSize < 1 || pageSize > 100) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageSize", "每页须为1至100项");
        String query = keyword == null ? null : keyword.strip();
        if (query != null && (query.isEmpty() || query.length() > 100)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "keyword", "关键词须为1至100个字符");
        }
        long total = shops.count(query);
        var list = shops.page(query, (pageNum - 1) * pageSize, pageSize).stream()
                .map(shop -> new ShopSearchVO(shop.getShopId().toString(), shop.getShopName(),
                        publicLogo(shop.getShopLogo()), Objects.toString(shop.getIntro(), ""),
                        "OPEN", List.of(), List.of(), "", ""))
                .toList();
        return new ShopSearchVO.Page(list, total, (total + pageSize - 1) / pageSize, pageNum, pageSize);
    }

    private String publicLogo(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            URI uri = URI.create(value);
            if (uri.getHost() == null || uri.getUserInfo() != null) return null;
            if ("https".equalsIgnoreCase(uri.getScheme())) return value;
            if ("http".equalsIgnoreCase(uri.getScheme())
                    && List.of("127.0.0.1", "localhost", "[::1]").contains(uri.getHost())) return value;
        } catch (IllegalArgumentException ignored) {
            // Legacy storage keys are not public URLs.
        }
        return null;
    }
}
