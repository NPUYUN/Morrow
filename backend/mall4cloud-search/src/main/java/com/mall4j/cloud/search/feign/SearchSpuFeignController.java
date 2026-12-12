package com.mall4j.cloud.search.feign;


import cn.hutool.core.collection.CollUtil;
import com.mall4j.cloud.api.dto.EsPageDTO;
import com.mall4j.cloud.api.dto.ProductSearchDTO;
import com.mall4j.cloud.api.feign.SearchSpuFeignClient;
import com.mall4j.cloud.api.vo.EsPageVO;
import com.mall4j.cloud.api.vo.search.ProductSearchVO;
import com.mall4j.cloud.api.vo.search.SpuSearchVO;
import com.mall4j.cloud.common.constant.Constant;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.search.manager.ProductSearchManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 商品搜索feign连接
 * @author YXF
 * @date 2020/12/07
 */
@RestController
public class SearchSpuFeignController implements SearchSpuFeignClient {

    @Autowired
    private ProductSearchManager productSearchManager;
    @Autowired private com.mall4j.cloud.api.product.feign.CategoryFeignClient storefrontCategories;

    @Override
    public ServerResponseEntity<List<List<SpuSearchVO>>> storefrontBatch(List<com.mall4j.cloud.api.dto.StorefrontSearchQuery> queries){
        if(queries==null||queries.size()>10)throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VALIDATION_FAILED");
        var result=new ArrayList<List<SpuSearchVO>>();
        for(var query:queries){
            if(query==null||query.limit()<1||query.limit()>10||query.shopId()!=null&&query.shopId()<0||query.keyword()!=null&&query.keyword().length()>100)throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VALIDATION_FAILED");
            var filter=new ProductSearchDTO();if(query.shopId()!=null&&query.shopId()>0)filter.setShopId(query.shopId());if(query.categoryId()!=null){var category=storefrontCategories.consumerCategory(query.categoryId());if(category==null||!category.isSuccess()||category.getData()==null)throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");Integer level=category.getData().getLevel();if(Integer.valueOf(0).equals(level))filter.setPrimaryCategoryId(query.categoryId());else if(Integer.valueOf(1).equals(level))filter.setSecondaryCategoryId(query.categoryId());else if(Integer.valueOf(2).equals(level))filter.setCategoryId(query.categoryId());else throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VALIDATION_FAILED");}filter.setKeyword(query.keyword());
            var page=new EsPageDTO();page.setPageNum(1);page.setPageSize(query.limit());
            var found=productSearchManager.simplePage(page,filter);
            result.add(found.getList().stream().filter(group->group.getSpus()!=null).flatMap(group->group.getSpus().stream()).limit(query.limit()).toList());
        }
        return ServerResponseEntity.success(result);
    }
    @Override
    public ServerResponseEntity<EsPageVO<ProductSearchVO>> search(EsPageDTO pageDTO, ProductSearchDTO productSearchDTO) {
        return ServerResponseEntity.success(productSearchManager.simplePage(pageDTO, productSearchDTO));
    }

    @Override
    public ServerResponseEntity<List<SpuSearchVO>> getSpusBySpuIds(List<Long> spuIds){
        if (CollUtil.isEmpty(spuIds)) {
            return ServerResponseEntity.success(new ArrayList<>());
        }
        ProductSearchDTO productSearchDTO = new ProductSearchDTO();
        productSearchDTO.setSpuIds(spuIds);
        List<SpuSearchVO> list = productSearchManager.list(productSearchDTO);
        return ServerResponseEntity.success(list);
    }

    @Override
    public ServerResponseEntity<EsPageVO<ProductSearchVO>> spuPage(Integer pageNum, Integer pageSize, Long shopId) {
        EsPageDTO pageDTO = new EsPageDTO();
        pageDTO.setPageNum(pageNum);
        pageDTO.setPageSize(pageSize);
        ProductSearchDTO productSearchDTO = new ProductSearchDTO();
        // 平台id则搜索整个平台的商品
        if (!Objects.equals(shopId, Constant.PLATFORM_SHOP_ID)) {
            productSearchDTO.setShopId(shopId);
        }
        EsPageVO<ProductSearchVO> page = productSearchManager.page(pageDTO, productSearchDTO);
        return ServerResponseEntity.success(page);
    }

    @Override
    public ServerResponseEntity<List<SpuSearchVO>> limitSizeListByShopIds(List<Long> shopIds, Integer size) {
        if (CollUtil.isEmpty(shopIds)) {
            return ServerResponseEntity.success(new ArrayList<>());
        }
        List<SpuSearchVO> list = productSearchManager.limitSizeListByShopIds(shopIds, size);
        return ServerResponseEntity.success(list);
    }
}
