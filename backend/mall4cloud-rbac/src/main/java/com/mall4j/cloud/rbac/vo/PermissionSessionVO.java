package com.mall4j.cloud.rbac.vo;

import java.util.List;

public class PermissionSessionVO {
    private Integer sysType;
    private String tenantId;
    private String employeeId;
    private List<String> roleIds;
    private List<MenuSessionVO> menus;
    private List<String> permissions;
    private Integer permissionVersion;

    public Integer getSysType() { return sysType; }
    public void setSysType(Integer sysType) { this.sysType = sysType; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getEmployeeId() { return employeeId; }
    public void setEmployeeId(String employeeId) { this.employeeId = employeeId; }
    public List<String> getRoleIds() { return roleIds; }
    public void setRoleIds(List<String> roleIds) { this.roleIds = roleIds; }
    public List<MenuSessionVO> getMenus() { return menus; }
    public void setMenus(List<MenuSessionVO> menus) { this.menus = menus; }
    public List<String> getPermissions() { return permissions; }
    public void setPermissions(List<String> permissions) { this.permissions = permissions; }
    public Integer getPermissionVersion() { return permissionVersion; }
    public void setPermissionVersion(Integer permissionVersion) { this.permissionVersion = permissionVersion; }
}
