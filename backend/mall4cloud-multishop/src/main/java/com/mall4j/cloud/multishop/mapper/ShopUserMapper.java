package com.mall4j.cloud.multishop.mapper;

import com.mall4j.cloud.multishop.model.ShopUser;
import com.mall4j.cloud.multishop.vo.ShopUserVO;
import com.mall4j.cloud.multishop.vo.ShopUserSimpleVO;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * @author FrozenWatermelon
 * @date 2020/09/03
 */
public interface ShopUserMapper {
    @org.apache.ibatis.annotations.Insert("INSERT INTO morrow_operation_audit(actor_id,sys_type,tenant_id,action,resource_type,resource_id,result,reason,request_id) VALUES(#{actor},1,#{tenant},CONCAT('STAFF_',#{action}),'STAFF',CAST(#{employee} AS CHAR),'SUCCEEDED',CONCAT('员工修订 ',#{version}),UUID())")
    void auditProjection(@Param("employee") Long employee,@Param("actor") Long actor,@Param("action") String action,@Param("version") Integer version,@Param("tenant") Long tenant);

    @org.apache.ibatis.annotations.Insert("INSERT INTO morrow_staff_audit(employee_id,actor_id,action,version) VALUES(#{employee},#{actor},#{action},#{version})")
    void audit(@Param("employee") Long employee, @Param("actor") Long actor, @Param("action") String action, @Param("version") Integer version);

    ShopUserVO lockByUserId(@Param("userId") Long userId, @Param("shopId") Long shopId);

    /**
     * 根据用户id获取当前登陆的商家用户信息
     *
     * @param userId 用户id
     * @return 商家用户信息
     */
    ShopUserSimpleVO getSimpleByUserId(@Param("userId") Long userId);

    /** Resolve the shop attached to a merchant identity for token tenant ownership checks. */
    Long getShopIdByUserId(@Param("userId") Long userId);

    /**
     * 获取店铺用户列表
     *
     * @param shopId   店铺id
     * @param nickName 昵称
     * @return 店铺用户列表
     */
    List<ShopUserVO> listByShopId(@Param("shopId") Long shopId, @Param("nickName") String nickName);

    /**
     * 根据用户id获取商家用户信息
     *
     * @param userId 用户id
     * @return 商家用户信息
     */
    ShopUserVO getByUserId(@Param("userId") Long userId, @Param("shopId") Long shopId);

    /**
     * 保存商家用户信息
     *
     * @param shopUser
     */
    void save(@Param("shopUser") ShopUser shopUser);

    /**
     * 更新店铺用户信息
     *
     * @param shopUser
     */
    void update(@Param("shopUser") ShopUser shopUser);

    /**
     * 根据店铺用户id删除店铺用户
     *
     * @param shopUserId
     */
    void deleteById(@Param("shopUserId") Long shopUserId, @Param("shopId") Long shopId);

    /**
     * 获取店主账号的用户id-第一个创建的账号（仅用于审核店铺）
     *
     * @param shopId
     * @return
     */
    Long getUserIdByShopId(@Param("shopId") Long shopId);

    /**
     * 查询店铺管理员账号
     *
     * @param shopId
     * @return
     */
    ShopUserVO getShopAdminUser(@Param("shopId") Long shopId);
}
