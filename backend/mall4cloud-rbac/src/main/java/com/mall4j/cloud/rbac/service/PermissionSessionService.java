package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.rbac.mapper.PermissionSessionMapper;
import com.mall4j.cloud.rbac.mapper.PermissionSessionMapper.SessionMenuPermissionRow;
import com.mall4j.cloud.rbac.mapper.PermissionSessionMapper.SessionMenuRow;
import com.mall4j.cloud.rbac.mapper.PermissionVersionMapper;
import com.mall4j.cloud.rbac.mapper.UserRoleMapper;
import com.mall4j.cloud.rbac.vo.MenuSessionVO;
import com.mall4j.cloud.rbac.vo.PermissionSessionVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class PermissionSessionService {
    private final PermissionSessionMapper mapper;
    private final UserRoleMapper userRoleMapper;
    private final PermissionVersionMapper versionMapper;

    public PermissionSessionService(PermissionSessionMapper mapper, UserRoleMapper userRoleMapper,
                                   PermissionVersionMapper versionMapper) {
        this.mapper = mapper;
        this.userRoleMapper = userRoleMapper;
        this.versionMapper = versionMapper;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PermissionSessionVO current(UserInfoInTokenBO identity) {
        if (identity == null || identity.getUserId() == null || identity.getUserId() <= 0
                || identity.getSysType() == null || !Set.of(0, 1, 2).contains(identity.getSysType())) {
            throw ApiV1Exception.rejected("A00004");
        }
        Integer sysType = identity.getSysType();
        Long tenantId = identity.getTenantId();
        if (Objects.equals(sysType, SysTypeEnum.MULTISHOP.value()) && (tenantId == null || tenantId <= 0)) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        if (Objects.equals(sysType, SysTypeEnum.PLATFORM.value()) && tenantId != null) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }

        PermissionSessionVO session = new PermissionSessionVO();
        session.setSysType(sysType);
        session.setTenantId(tenantId == null ? "0" : Long.toString(tenantId));
        session.setEmployeeId(Long.toString(identity.getUserId()));
        Integer version = versionMapper.get(identity.getUserId(), sysType, tenantId);
        session.setPermissionVersion(version == null ? 1 : version);

        if (Objects.equals(sysType, SysTypeEnum.ORDINARY.value())) {
            session.setRoleIds(List.of()); session.setMenus(List.of()); session.setPermissions(List.of());
            return session;
        }
        List<Long> roleIds = userRoleMapper.getRoleIdsByScope(identity.getUserId(), sysType, tenantId);
        session.setRoleIds(roleIds == null ? List.of() : roleIds.stream().map(String::valueOf).toList());
        boolean admin = Objects.equals(identity.getIsAdmin(), 1);
        // Versions, roles, permissions and menu grants use one database snapshot.
        // A Redis hit must not combine a rolled-back grant with an older version.
        List<SessionMenuPermissionRow> permissionRows = admin ? mapper.listAllMenuPermissions(sysType)
                : mapper.listGrantedMenuPermissions(identity.getUserId(), sysType, tenantId);
        if (permissionRows == null) permissionRows = List.of();
        session.setPermissions(permissionRows.stream().map(SessionMenuPermissionRow::getPermission)
                .filter(Objects::nonNull).distinct().sorted().toList());
        session.setMenus(buildMenus(identity, tenantId, admin, permissionRows));
        return session;
    }

    private List<MenuSessionVO> buildMenus(UserInfoInTokenBO identity, Long tenantId, boolean admin,
                                         List<SessionMenuPermissionRow> permissionRows) {
        Integer sysType = identity.getSysType();
        List<SessionMenuRow> allRows = mapper.listEnabledMenus(sysType);
        if (allRows == null || allRows.isEmpty()) return List.of();
        Map<Long, List<String>> permissionsByMenu = new HashMap<>();
        if (permissionRows != null) for (SessionMenuPermissionRow row : permissionRows) {
            if (row.getMenuId() != null && row.getPermission() != null) {
                permissionsByMenu.computeIfAbsent(row.getMenuId(), ignored -> new ArrayList<>()).add(row.getPermission());
            }
        }

        Map<Long, SessionMenuRow> rowsById = allRows.stream().collect(Collectors.toMap(
                SessionMenuRow::getMenuId, row -> row, (left, right) -> left, LinkedHashMap::new));
        Set<Long> visibleIds;
        if (admin) {
            visibleIds = new LinkedHashSet<>(rowsById.keySet());
        } else {
            visibleIds = new LinkedHashSet<>();
            List<Long> granted = mapper.listGrantedMenuIds(identity.getUserId(), sysType, tenantId);
            if (granted != null) for (Long menuId : granted) {
                Long current = menuId;
                Set<Long> path = new HashSet<>();
                while (current != null && path.add(current)) {
                    SessionMenuRow row = rowsById.get(current);
                    if (row == null) break;
                    visibleIds.add(current);
                    current = row.getParentId();
                    if (current != null && current == 0L) break;
                }
            }
        }

        Map<Long, MenuSessionVO> nodes = new LinkedHashMap<>();
        for (SessionMenuRow row : allRows) {
            if (!visibleIds.contains(row.getMenuId())) continue;
            MenuSessionVO node = new MenuSessionVO();
            node.setMenuId(String.valueOf(row.getMenuId()));
            node.setParentId(row.getParentId() == null ? "0" : String.valueOf(row.getParentId()));
            node.setName(row.getName()); node.setTitle(row.getTitle()); node.setPath(row.getPath());
            node.setComponent(row.getComponent()); node.setPermission(row.getPermission());
            node.setHidden(row.getHidden()); node.setSeq(row.getSeq()); node.setStatus(row.getStatus());
            node.setSysType(row.getSysType()); node.setVersion(row.getVersion());
            node.setPermissions(permissionsByMenu.getOrDefault(row.getMenuId(), List.of()).stream().distinct().sorted().toList());
            nodes.put(row.getMenuId(), node);
        }
        List<MenuSessionVO> roots = new ArrayList<>();
        for (SessionMenuRow row : allRows) {
            MenuSessionVO node = nodes.get(row.getMenuId());
            if (node == null) continue;
            MenuSessionVO parent = row.getParentId() == null || row.getParentId() == 0L ? null : nodes.get(row.getParentId());
            if (parent == null) roots.add(node);
            else parent.getChildren().add(node);
        }
        return roots;
    }
}
