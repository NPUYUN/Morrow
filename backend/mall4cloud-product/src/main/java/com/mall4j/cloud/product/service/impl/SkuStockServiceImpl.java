package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.service.SkuStockService;
import com.mall4j.cloud.product.vo.SkuStockVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 库存信息
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:24
 */
@Service
public class SkuStockServiceImpl implements SkuStockService {

    @Autowired
    private SkuStockMapper skuStockMapper;

    @Override
    public void saveBatch(List<SkuStock> skuStocks) {
        skuStockMapper.saveBatch(skuStocks);
    }

    @Override
    public List<SkuStockVO> listBySkuList(List<SkuVO> skuVOList) {
        return skuStockMapper.listBySkuList(skuVOList);
    }
}
