package com.mall4j.cloud.rbac.mapper;

import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface PermissionVersionMapper {
    Integer get(@Param("userId") Long userId, @Param("sysType") Integer sysType,
                @Param("tenantId") Long tenantId);
    int increment(@Param("userId") Long userId, @Param("sysType") Integer sysType,
                  @Param("tenantId") Long tenantId);
    int incrementForUsers(@Param("userIds") List<Long> userIds, @Param("sysType") Integer sysType,
                          @Param("tenantId") Long tenantId);
}
