package org.jeecg.modules.system.mapper;

import java.util.List;

import org.jeecg.modules.system.vo.SysUserTenantIdVo;

import org.apache.ibatis.annotations.Param;
import org.jeecg.modules.system.entity.SysTenant;
import org.jeecg.modules.system.entity.SysUserTenant;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.jeecg.modules.system.vo.thirdapp.JwUserDepartVo;

/**
 * @Description: sys_user_tenant_relation
 * @Author: jeecg-boot
 * @Date:   2022-12-23
 * @Version: V1.0
 */
public interface SysUserTenantMapper extends BaseMapper<SysUserTenant> {

    /**
     * 根据租户id获取用户ids
     * @param tenantId
     * @return
     */
    List<String> getUserIdsByTenantId(@Param("tenantId") Integer tenantId);

    /**
     * 通过用户id获取租户ids
     * @param userId
     * @return
     */
    List<Integer> getTenantIdsByUserId(@Param("userId") String userId);
    /**
     * 根据用户id获取租户id，没有状态值(如获取租户已经存在，只不过是被拒绝或者审批中)
     * @param userId
     * @return
     */
    List<Integer> getTenantIdsNoStatus(@Param("userId") String userId);
    /**
     * 取消离职
     * @param userIds
     * @param tenantId
     */
    void putCancelQuit(@Param("userIds") List<String> userIds, @Param("tenantId") Integer tenantId);

    /**
     * 判断当前用户是否已在该租户下面
     * @param userId
     * @param tenantId
     */
    Integer userTenantIzExist(@Param("userId") String userId, @Param("tenantId") int tenantId);

    /**
     * 查询未被注销的租户
     * @param userId
     * @return
     */
    List<SysTenant> getTenantNoCancel(@Param("userId") String userId);
    /**
     * 根据租户id和名称获取用户数据
     * @param tenantId
     * @return
     */
    List<JwUserDepartVo> getUsersByTenantIdAndName(@Param("tenantId") Integer tenantId);
    /**
     * 批量查询多个用户的租户IDs（含用户ID映射，跨数据库兼容，消除N+1查询）
     * @author scott
     * @since 2026-07-01 listAll接口N+1查询改造
     * @param userIds 用户ID列表
     * @return 每条含 userId 和 tenantId
     */
    List<SysUserTenantIdVo> getTenantIdVosByUserIds(@Param("userIds") List<String> userIds);
}
