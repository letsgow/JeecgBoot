package org.jeecg.modules.system.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.aspect.annotation.AutoLog;
import org.jeecg.common.constant.CommonConstant;
import org.jeecg.common.util.oConvertUtils;
import org.jeecg.modules.system.entity.SysRoleIndex;
import org.jeecg.modules.system.service.ISysRoleIndexService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;


/**
 * @Description: 角色首页配置
 * @Author: jeecg-boot
 * @Date: 2022-03-25
 * @Version: V1.0
 */
@Tag(name = "角色首页配置")
@RestController
@RequestMapping("/sys/sysRoleIndex")
public class SysRoleIndexController {
    @Autowired
    private ISysRoleIndexService sysRoleIndexService;

    /**
     * 添加
     *
     * @param sysRoleIndex
     * @return
     */
    @RequiresPermissions("system:roleindex:add")
    @AutoLog(value = "角色首页配置-添加")
    @Operation(summary = "角色首页配置-添加")
    @PostMapping(value = "/add")
    public Result<?> add(@RequestBody SysRoleIndex sysRoleIndex,HttpServletRequest request) {
        String relationType = sysRoleIndex.getRelationType();
        if(oConvertUtils.isEmpty(relationType)){
            sysRoleIndex.setRelationType(CommonConstant.HOME_RELATION_ROLE);
        }
        sysRoleIndexService.save(sysRoleIndex);
        //更新其他全局配置的状态
        sysRoleIndexService.updateOtherDefaultStatus(sysRoleIndex.getRoleCode(),sysRoleIndex.getStatus(),sysRoleIndex.getId());
        sysRoleIndexService.cleanDefaultIndexCache();
        return Result.OK("添加成功！");
    }

    /**
     * 编辑
     *
     * @param sysRoleIndex
     * @return
     */
    @RequiresPermissions("system:roleindex:edit")
    @AutoLog(value = "角色首页配置-编辑")
    @Operation(summary = "角色首页配置-编辑")
    @RequestMapping(value = "/edit", method = {RequestMethod.PUT, RequestMethod.POST})
    public Result<?> edit(@RequestBody SysRoleIndex sysRoleIndex,HttpServletRequest request) {
        String relationType = sysRoleIndex.getRelationType();
        if(oConvertUtils.isEmpty(relationType)){
            sysRoleIndex.setRelationType(CommonConstant.HOME_RELATION_ROLE);
        }
        sysRoleIndexService.updateById(sysRoleIndex);
        //更新其他全局配置的状态
        sysRoleIndexService.updateOtherDefaultStatus(sysRoleIndex.getRoleCode(),sysRoleIndex.getStatus(),sysRoleIndex.getId());
        sysRoleIndexService.cleanDefaultIndexCache();
        return Result.OK("编辑成功!");
    }

    /**
     * 通过code查询
     *
     * @param roleCode
     * @return
     */
    @AutoLog(value = "角色首页配置-通过code查询")
    @Operation(summary = "角色首页配置-通过code查询")
    @GetMapping(value = "/queryByCode")
    public Result<?> queryByCode(@RequestParam(name = "roleCode", required = true) String roleCode,HttpServletRequest request) {
        SysRoleIndex sysRoleIndex = sysRoleIndexService.getOne(new LambdaQueryWrapper<SysRoleIndex>().eq(SysRoleIndex::getRoleCode, roleCode));
        return Result.OK(sysRoleIndex);
    }

    /**
     * 查询默认首页配置
     */
    @GetMapping("/queryDefIndex")
    public Result<SysRoleIndex> queryDefIndex() {
        SysRoleIndex defIndexCfg = sysRoleIndexService.queryDefaultIndex();
        return Result.OK(defIndexCfg);
    }

    /**
     * 更新默认首页配置
     */
    @RequiresPermissions("system:permission:setDefIndex")
    @PutMapping("/updateDefIndex")
    public Result<?> updateDefIndex(
            @RequestParam("url") String url,
            @RequestParam("component") String component,
            @RequestParam("isRoute") Boolean isRoute
    ) {
        boolean success = sysRoleIndexService.updateDefaultIndex(url, component, isRoute);
        if (success) {
            return Result.OK("设置成功");
        } else {
            return Result.error("设置失败");
        }
    }

    /**
     * 清除缓存
     *
     * @return
     */
    @GetMapping("/cleanDefaultIndexCache")
    public Result<?> cleanDefaultIndexCache(HttpServletRequest request) {
        sysRoleIndexService.cleanDefaultIndexCache();
        return Result.OK();
    }
}
