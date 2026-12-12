package com.mall4j.cloud.multishop.controller.app;

import com.mall4j.cloud.multishop.service.IndexImgService;
import com.mall4j.cloud.multishop.vo.IndexImgVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/**
 * 轮播图
 *
 * @author YXF
 * @date 2020-11-24 16:38:32
 */
@RestController("appIndexImgController")
@RequestMapping("/ua/index_img")
@Tag(name = "app-轮播图")
public class IndexImgController {

    @Autowired
    private IndexImgService indexImgService;

    @Autowired private com.mall4j.cloud.multishop.service.StorefrontContentService content;
	@GetMapping("/list")
	@Operation(summary = "获取轮播图列表" , description = "分页获取轮播图列表")
	@Parameter(name = "shopId", description = "店铺id（平台：0）")
    public ServerResponseEntity<?> getList(@RequestParam("shopId") Long shopId,@RequestParam(required=false) String client,@RequestParam(required=false) String position) {
        if(shopId==null||shopId<0)throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VALIDATION_FAILED");
        if(client!=null)return ServerResponseEntity.success(content.publicBanners(shopId,client,position));
        return ServerResponseEntity.success(indexImgService.getListByShopId(shopId));
    }
}
