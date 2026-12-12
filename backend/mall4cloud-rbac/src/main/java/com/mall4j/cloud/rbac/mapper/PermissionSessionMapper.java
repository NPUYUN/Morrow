package com.mall4j.cloud.rbac.mapper;

import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface PermissionSessionMapper {
    List<SessionMenuRow> listEnabledMenus(@Param("sysType") Integer sysType);
    List<Long> listGrantedMenuIds(@Param("userId") Long userId, @Param("sysType") Integer sysType,
                                  @Param("tenantId") Long tenantId);
    List<SessionMenuPermissionRow> listGrantedMenuPermissions(@Param("userId") Long userId,
                                                              @Param("sysType") Integer sysType,
                                                              @Param("tenantId") Long tenantId);
    List<SessionMenuPermissionRow> listAllMenuPermissions(@Param("sysType") Integer sysType);

    class SessionMenuRow {
        private Long menuId;
        private Long parentId;
        private String name;
        private String title;
        private String path;
        private String component;
        private String permission;
        private Integer hidden;
        private Integer seq;
        private Integer status;
        private Integer sysType;
        private Integer version;
        public Long getMenuId() { return menuId; }
        public void setMenuId(Long menuId) { this.menuId = menuId; }
        public Long getParentId() { return parentId; }
        public void setParentId(Long parentId) { this.parentId = parentId; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getPath() { return path; }
        public void setPath(String path) { this.path = path; }
        public String getComponent() { return component; }
        public void setComponent(String component) { this.component = component; }
        public String getPermission() { return permission; }
        public void setPermission(String permission) { this.permission = permission; }
        public Integer getHidden() { return hidden; }
        public void setHidden(Integer hidden) { this.hidden = hidden; }
        public Integer getSeq() { return seq; }
        public void setSeq(Integer seq) { this.seq = seq; }
        public Integer getStatus() { return status; }
        public void setStatus(Integer status) { this.status = status; }
        public Integer getSysType() { return sysType; }
        public void setSysType(Integer sysType) { this.sysType = sysType; }
        public Integer getVersion() { return version; }
        public void setVersion(Integer version) { this.version = version; }
    }

    class SessionMenuPermissionRow {
        private Long menuId;
        private String permission;
        public Long getMenuId() { return menuId; }
        public void setMenuId(Long menuId) { this.menuId = menuId; }
        public String getPermission() { return permission; }
        public void setPermission(String permission) { this.permission = permission; }
    }
}
