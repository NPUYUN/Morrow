package com.mall4j.cloud.product.controller.app;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.dto.consumer.ConsumerFavoriteSet;
import com.mall4j.cloud.product.service.ConsumerFavoriteService;
import com.mall4j.cloud.product.vo.ConsumerFavoriteVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/a/favorites")
public class ConsumerFavoriteController {
    private final ConsumerFavoriteService service;

    public ConsumerFavoriteController(ConsumerFavoriteService service) {
        this.service = service;
    }

    @GetMapping("/page")
    public ServerResponseEntity<ConsumerFavoriteVO.Page> page(
            @RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "20") int pageSize) {
        return ServerResponseEntity.success(service.page(pageNum, pageSize));
    }

    @GetMapping("/{spuId}")
    public ServerResponseEntity<ConsumerFavoriteVO.Result> get(@PathVariable String spuId) {
        return ServerResponseEntity.success(service.get(spuId));
    }

    @PutMapping
    public ServerResponseEntity<ConsumerFavoriteVO.Result> set(@Valid @RequestBody ConsumerFavoriteSet input) {
        return ServerResponseEntity.success(service.set(input));
    }
}
