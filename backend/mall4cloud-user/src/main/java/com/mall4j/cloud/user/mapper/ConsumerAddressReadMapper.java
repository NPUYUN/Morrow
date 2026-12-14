package com.mall4j.cloud.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mall4j.cloud.user.model.ConsumerAddressRow;

/** Used by the production consumer address-list endpoint, not by address mutation paths. */
public interface ConsumerAddressReadMapper extends BaseMapper<ConsumerAddressRow> { }
