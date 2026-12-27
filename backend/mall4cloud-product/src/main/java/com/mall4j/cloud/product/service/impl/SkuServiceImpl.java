package com.mall4j.cloud.product.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mall4j.cloud.api.product.vo.SpuSkuAttrValueVO;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.cache.util.RedisUtil;
import com.mall4j.cloud.common.constant.StatusEnum;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.product.dto.SkuDTO;
import com.mall4j.cloud.product.dto.SpuDTO;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.mapper.SkuStockLockMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.model.Sku;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.model.SpuSkuAttrValue;
import com.mall4j.cloud.product.service.SkuService;
import com.mall4j.cloud.product.service.SkuStockService;
import com.mall4j.cloud.product.service.SpuSkuAttrValueService;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.product.vo.app.SkuAppVO;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.aop.framework.AopContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * sku信息
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:24
 */
@Service
public class SkuServiceImpl implements SkuService {
    @Autowired private com.mall4j.cloud.product.service.MemberSkuPriceService memberPrices;

    @Autowired
    private SkuMapper skuMapper;
    @Autowired
    private SpuSkuAttrValueService spuSkuAttrValueService;
    @Autowired
    private SkuStockService skuStockService;
    @Autowired
    private SkuStockLockMapper skuStockLockMapper;
    @Autowired
    private SkuStockMapper skuStockMapper;
    @Autowired
    private SpuExtensionMapper spuExtensionMapper;


    @Override
    public void save(Long spuId, List<SkuDTO> skuList) {
        skuList.forEach(sku -> {
            sku.setSpuId(spuId);
            sku.setStatus(StatusEnum.ENABLE.value());
        });
        // 处理数据，保存库存、属性
        skuMapper.saveBatch(skuList);
        for(SkuDTO sku:skuList)memberPrices.replace(sku.getSkuId(),sku.getMemberPrices());
        List<SkuStock> skuStocks = new ArrayList<>();
        List<SpuSkuAttrValue> spuSkuAttrValues = new ArrayList<>();
        for (SkuDTO skuDTO : skuList) {
            SkuStock skuStock = new SkuStock();
            skuStock.setSkuId(skuDTO.getSkuId());
            skuStock.setStock(skuDTO.getStock());
            skuStock.setActualStock(skuDTO.getStock());
            skuStock.setLockStock(0);
            skuStocks.add(skuStock);
            List<SpuSkuAttrValue> spuSkuAttrValueList = BeanUtil.mapAsList(skuDTO.getSpuSkuAttrValues(), SpuSkuAttrValue.class);
            for (SpuSkuAttrValue spuSkuAttrValue : spuSkuAttrValueList) {
                spuSkuAttrValue.setSpuId(spuId);
                spuSkuAttrValue.setSkuId(skuDTO.getSkuId());
                spuSkuAttrValue.setStatus(StatusEnum.ENABLE.value());
                spuSkuAttrValues.add(spuSkuAttrValue);
            }
        }
        skuStockService.saveBatch(skuStocks);
        spuSkuAttrValueService.saveBatch(spuSkuAttrValues);
    }


    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long spuId, List<SkuDTO> skuList) {
        // 获取当前商品所有的sku
        List<SkuVO> skuListDb = skuMapper.listBySpuId(spuId);
        List<Long> skuIdsDb = skuListDb.stream().map(SkuVO::getSkuId).collect(Collectors.toList());
        validateSkuOwnership(skuList, skuIdsDb, true);
        List<Long> skuIds = new ArrayList<>();
        List<SkuDTO> updateSkus = new ArrayList<>();
        List<SkuDTO> insertSkus = new ArrayList<>();
        for (SkuDTO sku : skuList) {
            sku.setSpuId(spuId);
            if (skuIdsDb.contains(sku.getSkuId())) {
                updateSkus.add(sku);
                skuIds.add(sku.getSkuId());
            } else if (Objects.isNull(sku.getSkuId())){
                insertSkus.add(sku);
            }
        }
        skuIdsDb.removeAll(skuIds);
        long removedActualStock = lockAndAssertRemovable(skuIdsDb);
        long addedStock = 0;
        for (SkuDTO sku : insertSkus) {
            if (sku.getStock() == null || sku.getStock() < 0) {
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "skuList.initialStock", "新SKU初始库存无效");
            }
            addedStock += sku.getStock();
        }
        long extensionDelta = addedStock - removedActualStock;
        if (extensionDelta < Integer.MIN_VALUE || extensionDelta > Integer.MAX_VALUE) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "skuList.initialStock", "SPU库存汇总变化超出范围");
        }
        // 新增的sku--保存
        if(CollUtil.isNotEmpty(insertSkus)) {
            save(spuId,insertSkus);
        }
        // 已有的sku--更新
        if(CollUtil.isNotEmpty(updateSkus)){
            for (SkuDTO input : updateSkus) {
                Sku sku = BeanUtil.map(input, Sku.class);
                sku.setWeightPresent(input.weightPresent());
                sku.setVolumePresent(input.volumePresent());
                if (skuMapper.update(sku) != 1) {
                    throw ApiV1Exception.rejected("VERSION_CONFLICT");
                }
            }
            for(SkuDTO sku:updateSkus)memberPrices.replace(sku.getSkuId(),sku.getMemberPrices());
            // ProductUpdate supplies the complete attribute set for retained
            // SKUs too. Replacing only the basic SKU row would keep old colors,
            // sizes, etc. after a successful edit and subsequent review.
            spuSkuAttrValueService.changeStatusBySkuId(skuIds, StatusEnum.DELETE.value());
            List<SpuSkuAttrValue> replacementAttributes = new ArrayList<>();
            for (SkuDTO sku : updateSkus) {
                if (sku.getSpuSkuAttrValues() == null) continue;
                for (SpuSkuAttrValue attr : BeanUtil.mapAsList(sku.getSpuSkuAttrValues(), SpuSkuAttrValue.class)) {
                    attr.setSpuId(spuId);
                    attr.setSkuId(sku.getSkuId());
                    attr.setStatus(StatusEnum.ENABLE.value());
                    replacementAttributes.add(attr);
                }
            }
            spuSkuAttrValueService.saveBatch(replacementAttributes);
        }
        // 不存在的sku--删除
        if (CollUtil.isNotEmpty(skuIdsDb)) {
            deleteSkuBatch(skuIdsDb);
        }
        if (extensionDelta != 0 && spuExtensionMapper.adjustInventory(spuId, (int) extensionDelta) != 1) {
            throw ApiV1Exception.rejected("OUT_OF_STOCK");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteById(Long skuId) {
        lockAndAssertRemovable(List.of(skuId));
        skuMapper.deleteById(skuId);
    }

    @Override
    @Cacheable(cacheNames = CacheNames.SKU_LIST_KEY, key = "#spuId",sync = true)
    public List<SkuVO> listBySpuId(Long spuId) {
        return skuMapper.listBySpuId(spuId);
    }

    @Override
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.SKU_LIST_KEY, key = "#spuId"),
            @CacheEvict(cacheNames = CacheNames.SKU_OF_SPU_DETAIL_KEY, key = "#spuId")
    })
    public void removeSkuCacheBySpuIdOrSkuIds(Long spuId, List<Long> skuIds) {
        // 根据spuId删除缓存
        if (CollUtil.isEmpty(skuIds)) {
            // 获取当前类的代理，这样就可以利用spring的方法获取缓存了，不要删了
            SkuServiceImpl skuService = (SkuServiceImpl) AopContext.currentProxy();
            List<SkuVO> skuList =  skuService.listBySpuId(spuId);
            skuIds = skuList.stream().map(SkuVO::getSkuId).collect(Collectors.toList());
        }
        RedisUtil.deleteBatch(CacheNames.SKU_BY_ID_KEY, skuIds);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteBySpuId(Long spuId) {
        List<Long> skuIds = skuMapper.listBySpuId(spuId).stream().map(SkuVO::getSkuId).toList();
        lockAndAssertRemovable(skuIds);
        skuMapper.updateBySpuId(spuId);
    }

    @Override
    public List<SkuVO> listBySpuIdAndExtendInfo(Long spuId) {
        return skuMapper.listBySpuIdAndExtendInfo(spuId);
    }

    @Override
    @Cacheable(cacheNames = CacheNames.SKU_BY_ID_KEY, key = "#skuId")
    public SkuVO getSkuBySkuId(Long skuId) {
        return skuMapper.getSkuBySkuId(skuId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateAmountOrStock(SpuDTO spuDTO) {
        List<SkuDTO> skuList = spuDTO.getSkuList();
        List<Long> ownedSkuIds = skuMapper.listBySpuId(spuDTO.getSpuId()).stream()
                .map(SkuVO::getSkuId).collect(Collectors.toList());
        validateSkuOwnership(skuList, ownedSkuIds, false);
        List<Sku> skus = new ArrayList<>();
        for (SkuDTO skuDTO : skuList) {
            if (skuDTO.getChangeStock() != null && skuDTO.getChangeStock() != 0) {
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "skuList.initialStock", "已有 SKU 的库存请通过库存调整接口修改");
            }
            if (Objects.nonNull(skuDTO.getPriceFee())) {
                Sku sku = new Sku();
                sku.setSkuId(skuDTO.getSkuId());
                sku.setSpuId(spuDTO.getSpuId());
                sku.setPriceFee(skuDTO.getPriceFee());
                skus.add(sku);
            }
        }
        if (CollUtil.isNotEmpty(skus)) {
            for (Sku sku : skus) {
                if (skuMapper.update(sku) != 1) {
                    throw ApiV1Exception.rejected("VERSION_CONFLICT");
                }
            }
        }
    }

    private void validateSkuOwnership(List<SkuDTO> requested, List<Long> ownedSkuIds, boolean allowNewSkus) {
        if (requested == null || requested.isEmpty()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "skuList", "商品规格不能为空");
        }
        Set<Long> owned = new HashSet<>(ownedSkuIds);
        Set<Long> seen = new HashSet<>();
        for (SkuDTO sku : requested) {
            if (sku == null) {
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "skuList", "商品规格不能为空");
            }
            Long skuId = sku.getSkuId();
            if (skuId == null && allowNewSkus) continue;
            if (skuId == null || !owned.contains(skuId)) {
                throw ApiV1Exception.rejected("NOT_FOUND");
            }
            if (!seen.add(skuId)) {
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "skuList", "商品规格不能重复");
            }
        }
    }

    @Override
    @Cacheable(cacheNames = CacheNames.SKU_OF_SPU_DETAIL_KEY, key = "#spuId",sync = true)
    public List<SkuAppVO> getSkuBySpuId(Long spuId) {
        String attrUnionAttrValue = ":";
        String attrUnionAttr = ";";
        List<SkuAppVO> skuAppList = new ArrayList<>();
        List<SkuVO> skuData = skuMapper.getSkuBySpuId(spuId);
        for (SkuVO sku : skuData) {
            SkuAppVO skuAppVO = BeanUtil.map(sku, SkuAppVO.class);
            String properties = "";
            for (SpuSkuAttrValueVO spuSkuAttrValue : sku.getSpuSkuAttrValues()) {
                if (Objects.isNull(spuSkuAttrValue.getSpuSkuAttrId())) {
                    continue;
                }
                properties = properties + spuSkuAttrValue.getAttrName() + attrUnionAttrValue + spuSkuAttrValue.getAttrValueName() + attrUnionAttr;
            }
            if (StrUtil.isNotBlank(properties)) {
                skuAppVO.setProperties(properties.substring(0, properties.length()-1));
            } else {
                skuAppVO.setProperties(properties);
            }
            skuAppList.add(skuAppVO);
        }
        return skuAppList;
    }

    private void deleteSkuBatch(List<Long> skuIds) {
        List<Sku> skus = new ArrayList<>();
        for (Long skuId : skuIds) {
            Sku sku = new Sku();
            sku.setSkuId(skuId);
            sku.setStatus(StatusEnum.DELETE.value());
            skus.add(sku);
        }
        for (Sku sku : skus) skuMapper.update(sku);
        spuSkuAttrValueService.changeStatusBySkuId(skuIds, StatusEnum.DELETE.value());
    }

    /** Keep inventory rows locked while checking both current reservations and order references. */
    private long lockAndAssertRemovable(List<Long> skuIds) {
        if (CollUtil.isEmpty(skuIds)) return 0L;
        long actualStock = 0L;
        List<Long> orderedIds = skuIds.stream().distinct().sorted().toList();
        for (Long skuId : orderedIds) {
            SkuStock stock = skuStockMapper.getBySkuIdForUpdate(skuId);
            if (stock == null || stock.getActualStock() == null || stock.getLockStock() == null || stock.getStock() == null) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            if (stock.getLockStock() != 0) throw ApiV1Exception.rejected("RESOURCE_IN_USE");
            actualStock += stock.getActualStock();
        }
        if (skuStockLockMapper.countActiveBySkuIds(orderedIds) > 0) {
            throw ApiV1Exception.rejected("RESOURCE_IN_USE");
        }
        return actualStock;
    }
}
