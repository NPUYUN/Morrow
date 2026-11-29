package com.mall4j.cloud.product.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.constant.Constant;
import com.mall4j.cloud.common.cache.util.RedisUtil;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.util.PageAdapter;
import com.mall4j.cloud.common.database.util.PageUtil;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.constant.Constant;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.product.constant.AttrType;
import com.mall4j.cloud.product.dto.AttrDTO;
import com.mall4j.cloud.product.model.Attr;
import com.mall4j.cloud.product.mapper.AttrMapper;
import com.mall4j.cloud.product.service.*;
import com.mall4j.cloud.api.product.vo.AttrVO;
import com.mall4j.cloud.api.product.vo.CategoryVO;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 属性信息
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:23
 */
@Service
public class AttrServiceImpl implements AttrService {

    @Autowired
    private AttrMapper attrMapper;
    @Autowired
    private AttrCategoryService attrCategoryService;
    @Autowired
    private AttrValueService attrValueService;
    @Autowired
    private CategoryService categoryService;
    @Autowired
    private SpuAttrValueService spuAttrValueService;

    @Override
    public PageVO<AttrVO> page(PageDTO pageDTO, AttrDTO attrDTO) {
        PageVO<AttrVO> pageVO = new PageVO<>();
        attrDTO.setShopId(currentShopId());
        pageVO.setList(attrMapper.list(new PageAdapter(pageDTO), attrDTO));
        pageVO.setTotal(attrMapper.countAttr(attrDTO));
        pageVO.setPages(PageUtil.getPages(pageVO.getTotal(), pageDTO.getPageSize()));
        return pageVO;
    }

    @Override
    public AttrVO getByAttrId(Long attrId) {
        AttrVO attrVO = attrMapper.getByAttrId(attrId);
        if (Objects.isNull(attrVO)) {
            throw new Mall4cloudException("属性不存在或已删除");
        }
        if (Objects.equals(attrVO.getAttrType(), AttrType.BASIC.value())) {
            attrVO.setCategories(attrCategoryService.listByAttrId(attrId));
            categoryService.getPathNames(attrVO.getCategories());
        }
        return attrVO;
    }

    @Override
    public AttrVO getByAttrIdForShop(Long attrId, Long shopId) {
        AttrVO attr = getByAttrId(attrId);
        if (!Objects.equals(attr.getShopId(), shopId)) {
            throw new Mall4cloudException("属性不存在或不可访问");
        }
        return attr;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void save(Attr attr, List<Long> categoryIds) {
        Long shopId = currentShopId();
        attr.setShopId(shopId);
        validateCategoryIds(categoryIds, shopId);
        attrMapper.save(attr);
        // 保存属性值
        attrValueService.saveByAttrValuesAndAttrId(attr.getAttrValues(), attr.getAttrId());
        // 基本属性关联分类
        if (Objects.equals(AttrType.BASIC.value(), attr.getAttrType())) {
            // 保存属性分类关联信息
            attrCategoryService.save(attr.getAttrId(), categoryIds);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Attr attr, List<Long> categoryIds) {
        AttrVO dbAttr = attrMapper.getByAttrId(attr.getAttrId());
        Long shopId = currentShopId();
        if (dbAttr == null || !Objects.equals(dbAttr.getShopId(), shopId)) {
            throw new Mall4cloudException("属性不存在或不可访问");
        }
        validateCategoryIds(categoryIds, shopId);
        // 属性名、描述相等，则设为null，不进行修改操作
        if (Objects.equals(attr.getName(), dbAttr.getName())) {
            attr.setName(null);
        }
        if (Objects.equals(attr.getDesc(), dbAttr.getDesc())) {
            attr.setDesc(null);
        }
        // 保存属性值
        attrValueService.update(attr, dbAttr);
        attrMapper.update(attr);
        if (Objects.equals(dbAttr.getAttrType(), AttrType.BASIC.value())) {
            // 更新属性分类关联信息
            List<Long> ids = attrCategoryService.update(attr.getAttrId(), categoryIds);
            // 清除取消关联的分类的数据
            spuAttrValueService.deleteByAttIdAndCategoryIds(attr.getAttrId(), null, ids);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteById(Long attrId) {
        AttrVO dbAttr = getByAttrIdForShop(attrId, currentShopId());
        if (Objects.isNull(dbAttr)) {
            throw new Mall4cloudException("该属性已删除或不存在");
        }
        if (Objects.equals(dbAttr.getAttrType(), AttrType.BASIC.value())) {
            List<Long> categoryIds = dbAttr.getCategories().stream().map(CategoryVO::getCategoryId).collect(Collectors.toList());
            spuAttrValueService.deleteByAttIdAndCategoryIds(attrId, null, categoryIds);
        }
        attrMapper.deleteAttrCategoryLinksByAttrId(attrId);
        attrMapper.deleteAttrValuesByAttrId(attrId);
        if (attrMapper.deleteAttrById(attrId) != 1) {
            throw new Mall4cloudException("属性已变化，请刷新后重试");
        }
    }

    @Override
    @Cacheable(cacheNames = CacheNames.ATTRS_BY_CATEGORY_KEY, key = "#categoryId")
    public List<AttrVO> getAttrsByCategoryIdAndAttrType(Long categoryId) {
        Long shopId = currentShopId();
        categoryService.getByIdForShop(categoryId, shopId, true);
        return attrMapper.getAttrsByCategoryIdAndAttrType(categoryId);
    }

    @Override
    public List<Long> getAttrOfCategoryIdByAttrId(Long attrId) {
        AttrVO attr = attrMapper.getByAttrId(attrId);
        if (Objects.isNull(attr)) {
            throw new Mall4cloudException("属性不存在");
        }
        if (CollUtil.isEmpty(attr.getCategories())) {
            return new ArrayList<>();
        }
        return attr.getCategories().stream().map(CategoryVO::getCategoryId).collect(Collectors.toList());
    }

    @Override
    public void removeAttrByCategoryId(List<Long> categoryIds) {
        if (CollUtil.isEmpty(categoryIds)) {
            return;
        }
        List<String> keys = new ArrayList<>();
        for (Long categoryId : categoryIds) {
            keys.add(CacheNames.ATTRS_BY_CATEGORY_KEY + CacheNames.UNION + categoryId);
        }
        RedisUtil.deleteBatch(keys);
    }

    @Override
    public List<AttrVO> getShopAttrs(Long shopId) {
        return attrMapper.getShopAttrs(shopId);
    }

    private Long currentShopId() {
        if (AuthUserContext.get() == null || AuthUserContext.get().getSysType() == null) {
            throw new Mall4cloudException("当前账号缺少店铺归属");
        }
        if (Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.PLATFORM.value())) return Constant.PLATFORM_SHOP_ID;
        if (Objects.equals(AuthUserContext.get().getSysType(), SysTypeEnum.MULTISHOP.value())
                && AuthUserContext.get().getTenantId() != null) return AuthUserContext.get().getTenantId();
        throw new Mall4cloudException("当前账号缺少店铺归属");
    }

    private void validateCategoryIds(List<Long> categoryIds, Long shopId) {
        if (CollUtil.isEmpty(categoryIds)) return;
        for (Long categoryId : categoryIds) {
            categoryService.getByIdForShop(categoryId, shopId, true);
        }
    }
}
