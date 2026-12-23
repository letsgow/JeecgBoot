package org.jeecg.modules.system.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.jeecg.common.api.CommonAPI;
import org.jeecg.common.constant.enums.RoleIndexConfigEnum;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.common.system.vo.DynamicDataSourceModel;
import org.jeecg.common.util.SpringContextUtils;
import org.jeecg.common.util.dynamic.db.DataSourceCachePool;
import org.jeecg.common.util.dynamic.db.DynamicDBUtil;
import org.jeecg.modules.system.entity.SysDataSource;
import org.jeecg.modules.system.entity.SysRoleIndex;
import org.jeecg.modules.system.mapper.SysUserRoleMapper;
import org.jeecg.modules.system.service.ISysDataSourceService;
import org.jeecg.modules.system.service.ISysRoleIndexService;
import org.jeecg.modules.system.service.impl.SysBaseApiImpl;
import org.jeecg.modules.system.service.impl.SysRoleIndexServiceImpl;
import org.jeecg.modules.system.service.impl.SysUserServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AiFlowSystemContractTest {
    @Test
    void exposesOnlyThePermissionProtectedSelector() throws Exception {
        var type = SysDataSourceController.class;
        assertArrayEquals(new String[]{"/sys/dataSource"}, type.getAnnotation(RequestMapping.class).value());
        assertEquals(List.of("/list"), mappings(type));
        var method = type.getMethod("queryPageList", SysDataSource.class, Integer.class, Integer.class,
                jakarta.servlet.http.HttpServletRequest.class);
        assertNotNull(method.getAnnotation(GetMapping.class));
        assertArrayEquals(new String[]{"system:datasource:list"}, method.getAnnotation(RequiresPermissions.class).value());
    }

    @Test
    void returnsSelectorRecordsAndTotalWithoutSelectingCredentials() {
        var controller = new SysDataSourceController();
        var service = mock(ISysDataSourceService.class);
        ReflectionTestUtils.setField(controller, "sysDataSourceService", service);
        var source = new SysDataSource().setCode("books").setName("教材");
        when(service.page(any(Page.class), any())).thenAnswer(call -> {
            Page<SysDataSource> page = call.getArgument(0);
            QueryWrapper<SysDataSource> query = call.getArgument(1);
            assertEquals(2, page.getCurrent());
            assertEquals(5, page.getSize());
            assertEquals("id,code,name,db_type,db_name,remark", query.getSqlSelect());
            page.setTotal(6);
            page.setRecords(List.of(source));
            return page;
        });
        var request = new MockHttpServletRequest();
        var previous = RequestContextHolder.getRequestAttributes();
        var attributes = new ServletRequestAttributes(request);
        try {
            RequestContextHolder.setRequestAttributes(attributes);
            var result = controller.queryPageList(new SysDataSource(), 2, 5, request);
            var page = assertInstanceOf(Page.class, result.getResult());
            assertEquals(6, page.getTotal());
            assertEquals(List.of(source), page.getRecords());
        } finally {
            RequestContextHolder.setRequestAttributes(previous);
            attributes.requestCompleted();
        }
    }

    @Test
    void resolvesTheMethodsLinkedByTheAiFlowJarWithoutOpeningAConnection() throws Exception {
        assertEquals(DynamicDataSourceModel.class, DataSourceCachePool.class
                .getMethod("getCacheDynamicDataSourceModel", String.class).getReturnType());
        assertEquals(List.class, DynamicDBUtil.class
                .getMethod("findListByHash", String.class, String.class, HashMap.class).getReturnType());
        assertEquals(int.class, DynamicDBUtil.class
                .getMethod("updateByHash", String.class, String.class, HashMap.class).getReturnType());
        CommonAPI api = new SysBaseApiImpl();
        var service = mock(ISysDataSourceService.class);
        ReflectionTestUtils.setField(api, "dataSourceService", service);
        when(service.getOne(any())).thenReturn(new SysDataSource().setCode("books").setDbType("postgresql"));
        var model = api.getDynamicDbSourceByCode("books");
        assertEquals("books", model.getCode());
        assertEquals("postgresql", model.getDbType());
    }

    @Test
    void missingDataSourceFailsBeforeTheCacheCanStoreAnEmptyModel() {
        var api = new SysBaseApiImpl();
        ReflectionTestUtils.setField(api, "dataSourceService", mock(ISysDataSourceService.class));
        assertThrows(JeecgBootException.class, () -> api.getDynamicDbSourceByCode("missing"));
    }

    @Test
    void emptyLegacyCacheDoesNotHideMissingOrNewlyConfiguredSource() {
        var api = new SysBaseApiImpl();
        var service = mock(ISysDataSourceService.class);
        ReflectionTestUtils.setField(api, "dataSourceService", service);
        when(service.getOne(any())).thenReturn(null, new SysDataSource().setCode("books"));
        var redis = mock(RedisTemplate.class);
        var values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(redis.hasKey(anyString())).thenReturn(true, false);
        when(values.get(anyString())).thenReturn(new DynamicDataSourceModel());
        var previous = ReflectionTestUtils.getField(DataSourceCachePool.class, "redisTemplate");
        try (var spring = mockStatic(SpringContextUtils.class)) {
            ReflectionTestUtils.setField(DataSourceCachePool.class, "redisTemplate", redis);
            spring.when(() -> SpringContextUtils.getBean(CommonAPI.class)).thenReturn(api);
            assertThrows(JeecgBootException.class, () -> DataSourceCachePool.getCacheDynamicDataSourceModel("books"));
            verify(values, never()).set(anyString(), any());
            var loaded = DataSourceCachePool.getCacheDynamicDataSourceModel("books");
            assertEquals("books", loaded.getCode());
            verify(values).set(anyString(), same(loaded));
        } finally {
            ReflectionTestUtils.setField(DataSourceCachePool.class, "redisTemplate", previous);
        }
    }

    @Test
    void rolelessUserNeverQueriesUnrestrictedRoleHomes() {
        var homes = mock(ISysRoleIndexService.class);
        var roles = mock(SysUserRoleMapper.class);
        var users = userService(homes, roles);
        var fallback = new SysRoleIndexServiceImpl().initDefaultIndex();
        when(homes.queryDefaultIndex()).thenReturn(fallback);
        when(roles.getRoleByUserName("reader")).thenReturn(List.of());
        when(homes.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(), List.of(new SysRoleIndex("another-role")));
        assertSame(fallback, users.getDynamicIndexByUserRole("reader", "v3"));
        verify(homes, times(1)).list(any(LambdaQueryWrapper.class));
    }

    @Test
    void personalHomePrecedesRoleHomeAndRoleHomePrecedesDefault() {
        var homes = mock(ISysRoleIndexService.class);
        var roles = mock(SysUserRoleMapper.class);
        var users = userService(homes, roles);
        var personal = new SysRoleIndex("personal");
        var role = new SysRoleIndex("teacher");
        when(homes.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(personal), List.of(), List.of(role));
        when(roles.getRoleByUserName("teacher")).thenReturn(List.of("teacher"));
        assertSame(personal, users.getDynamicIndexByUserRole("reader", "v3"));
        verify(roles, never()).getRoleByUserName("reader");
        assertSame(role, users.getDynamicIndexByUserRole("teacher", "v3"));
        verify(homes, never()).queryDefaultIndex();
    }

    private static SysUserServiceImpl userService(ISysRoleIndexService homes, SysUserRoleMapper roles) {
        var users = new SysUserServiceImpl();
        ReflectionTestUtils.setField(users, "sysRoleIndexService", homes);
        ReflectionTestUtils.setField(users, "sysUserRoleMapper", roles);
        return users;
    }

    @Test
    void onlyTenantSwitcherRemains() {
        assertEquals(List.of("/getCurrentUserTenant"), mappings(SysTenantController.class));
        var userActions = mappings(SysUserController.class);
        assertFalse(userActions.contains("/addTenantUser"));
        assertFalse(userActions.contains("/editTenantUser"));
        assertTrue(userActions.containsAll(List.of("/add", "/edit", "/changeLoginTenantId")));
    }

    @Test
    void defaultsToAiAndKeepsOnlyRoleAndMenuHomeActions() {
        var home = new SysRoleIndexServiceImpl().initDefaultIndex();
        assertEquals("/ai", home.getUrl());
        assertEquals("dashboard/ai/index", home.getComponent());
        assertTrue(home.getRoute());
        assertEquals("dashboard/ai/index", RoleIndexConfigEnum.getIndexByRoles(List.of("RoleIndexConfigEnumDefault")));
        assertEquals(List.of("/add", "/cleanDefaultIndexCache", "/edit", "/queryByCode", "/queryDefIndex", "/updateDefIndex"),
                mappings(SysRoleIndexController.class));
    }

    private static List<String> mappings(Class<?> type) {
        return Arrays.stream(type.getMethods())
                .map(method -> AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class))
                .filter(Objects::nonNull).flatMap(mapping -> Arrays.stream(mapping.value())).sorted().toList();
    }
}
