package com.mall4j.cloud.auth.mapper;

import org.apache.ibatis.annotations.Param;

public interface AdminScopeGuardMapper {
    int touch(@Param("sysType") Integer sysType, @Param("tenantId") Long tenantId);
}
