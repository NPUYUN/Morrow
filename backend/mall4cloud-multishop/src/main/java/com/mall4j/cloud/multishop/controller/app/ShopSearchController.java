package com.mall4j.cloud.multishop.controller.app;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.ShopSearchService;
import com.mall4j.cloud.multishop.vo.ShopSearchVO;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/ua/shops")
public class ShopSearchController {
    private final ShopSearchService service;

    public ShopSearchController(ShopSearchService service) {
        this.service = service;
    }

    @GetMapping("/page")
    public ServerResponseEntity<ShopSearchVO.Page> page(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ServerResponseEntity.success(service.page(keyword, pageNum, pageSize));
    }
}
