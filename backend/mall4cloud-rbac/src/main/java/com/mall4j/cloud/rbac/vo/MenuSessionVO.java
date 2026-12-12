package com.mall4j.cloud.rbac.vo;

import java.util.ArrayList;
import java.util.List;

public class MenuSessionVO {
    private String parentId;
    private String name;
    private String title;
    private String path;
    private String component;
    private String permission;
    private Integer hidden;
    private Integer seq;
    private Integer status;
    private Integer sysType;
    private String menuId;
    private Integer version;
    private List<MenuSessionVO> children = new ArrayList<>();
    private List<String> permissions = new ArrayList<>();

    public String getParentId() { return parentId; }
    public void setParentId(String parentId) { this.parentId = parentId; }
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
    public String getMenuId() { return menuId; }
    public void setMenuId(String menuId) { this.menuId = menuId; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public List<MenuSessionVO> getChildren() { return children; }
    public void setChildren(List<MenuSessionVO> children) { this.children = children; }
    public List<String> getPermissions() { return permissions; }
    public void setPermissions(List<String> permissions) { this.permissions = permissions; }
}
