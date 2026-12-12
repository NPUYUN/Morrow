package com.mall4j.cloud.api.rbac.dto;

public class AdminRoleSafetyRequest {
    private Long userId;
    private Integer sysType;
    private Long tenantId;

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Integer getSysType() { return sysType; }
    public void setSysType(Integer sysType) { this.sysType = sysType; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
}
