package com.mall4j.cloud.platform.mapper;

import com.mall4j.cloud.platform.model.SysUser;
import com.mall4j.cloud.platform.vo.SysUserVO;
import com.mall4j.cloud.platform.vo.SysUserSimpleVO;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * @author lhd
 * @date 2020/12/22
 */
public interface SysUserMapper {
    @org.apache.ibatis.annotations.Insert("INSERT INTO morrow_operation_audit(actor_id,sys_type,tenant_id,action,resource_type,resource_id,result,reason,request_id) VALUES(#{actor},2,#{tenant},CONCAT('STAFF_',#{action}),'STAFF',CAST(#{employee} AS CHAR),'SUCCEEDED',CONCAT('员工修订 ',#{version}),UUID())")
    void auditProjection(@Param("employee") Long employee,@Param("actor") Long actor,@Param("action") String action,@Param("version") Integer version,@Param("tenant") Long tenant);

    @org.apache.ibatis.annotations.Insert("INSERT INTO morrow_staff_audit(employee_id,actor_id,action,version) VALUES(#{employee},#{actor},#{action},#{version})")
    void audit(@Param("employee") Long employee, @Param("actor") Long actor, @Param("action") String action, @Param("version") Integer version);

    SysUserVO lockByUserId(@Param("userId") Long userId);

    /**
     * 根据用户id获取当前登陆的商家用户信息
     *
     * @param userId 用户id
     * @return 商家用户信息
     */
    SysUserSimpleVO getSimpleByUserId(@Param("userId") Long userId);

    /**
     * 获取平台用户列表
     *
     * @param shopId   平台id
     * @param nickName 昵称
     * @return 平台用户列表
     */
    List<SysUserVO> listByShopId(@Param("shopId") Long shopId, @Param("nickName") String nickName);

    /**
     * 根据用户id获取商家用户信息
     *
     * @param userId 用户id
     * @return 商家用户信息
     */
    SysUserVO getByUserId(@Param("userId") Long userId);

    /**
     * 保存商家用户信息
     *
     * @param sysUser
     */
    void save(@Param("sysUser") SysUser sysUser);

    /**
     * 更新平台用户信息
     *
     * @param sysUser
     */
    void update(@Param("sysUser") SysUser sysUser);

    /**
     * 根据平台用户id删除平台用户
     * @param sysUserId
     */
    void deleteById(@Param("sysUserId") Long sysUserId);
}
