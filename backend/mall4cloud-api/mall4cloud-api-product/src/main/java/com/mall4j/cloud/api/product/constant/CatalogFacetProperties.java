package com.mall4j.cloud.api.product.constant;

import java.util.List;

public final class CatalogFacetProperties {
    public static final List<String> COLOR_NAMES = List.of(
            "颜色", "颜色分类", "色彩", "配色", "颜色款式", "Color", "color", "Colour", "colour");
    public static final List<String> ORIGIN_NAMES = List.of(
            "产地", "商品产地", "原产地", "原产国", "Origin", "origin");

    private CatalogFacetProperties() { }

    public static boolean isColor(String name) {
        return name != null && COLOR_NAMES.stream().anyMatch(value -> value.equalsIgnoreCase(name.strip()));
    }

    public static boolean isOrigin(String name) {
        return name != null && ORIGIN_NAMES.stream().anyMatch(value -> value.equalsIgnoreCase(name.strip()));
    }
}
