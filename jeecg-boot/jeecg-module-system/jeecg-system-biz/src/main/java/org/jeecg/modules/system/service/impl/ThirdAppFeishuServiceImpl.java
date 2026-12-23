package org.jeecg.modules.system.service.impl;

import cn.hutool.core.util.ObjectUtil;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang.StringUtils;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import com.xkcoding.justauth.autoconfigure.JustAuthProperties;
import me.zhyd.oauth.config.AuthConfig;
import org.jeecg.common.config.TenantContext;
import org.jeecg.common.constant.CommonConstant;
import org.jeecg.common.constant.enums.MessageTypeEnum;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.common.util.oConvertUtils;
import org.jeecg.config.mybatis.MybatisPlusSaasConfig;
import org.jeecg.modules.system.entity.*;
import org.jeecg.modules.system.mapper.SysThirdAppConfigMapper;
import org.jeecg.modules.system.mapper.SysTenantMapper;
import org.jeecg.modules.system.model.ThirdLoginModel;
import org.jeecg.modules.system.service.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.util.*;

//update-begin---author:jeecg ---date:2026-05-13  for：【QQYUN-12767】飞书集成-----------
/**
 * 第三方App对接：飞书实现类
 *
 * @author jeecg-boot
 * @date 2026-05-13
 */
@Slf4j
@Service
public class ThirdAppFeishuServiceImpl {

    // ==================== 飞书 OpenAPI 常量 ====================

    private static final String FEISHU_BASE = "https://open.feishu.cn";
    /** 获取应用 app_access_token（用于 OAuth2 登录时换取用户 token） */
    private static final String APP_ACCESS_TOKEN_URL = FEISHU_BASE + "/open-apis/auth/v3/app_access_token/internal";
    /** 获取应用 tenant_access_token（用于通讯录同步、消息发送等企业级接口） */
    private static final String APP_TOKEN_URL     = FEISHU_BASE + "/open-apis/auth/v3/tenant_access_token/internal";
    /** OAuth2 code 换 user_access_token（新版 OIDC 接口，Authorization: Bearer app_access_token） */
    private static final String USER_TOKEN_URL    = FEISHU_BASE + "/open-apis/authen/v1/oidc/access_token";
    /** 获取已登录用户信息 */
    private static final String USER_INFO_URL     = FEISHU_BASE + "/open-apis/authen/v1/user_info";
    /** OAuth2 授权地址（新版，替代已废弃的 /authen/v1/index） */
    private static final String AUTHORIZE_URL     = FEISHU_BASE + "/open-apis/authen/v1/authorize";
    /** 发送消息（单发，receive_id_type=open_id） */
    private static final String SEND_MSG_URL      = FEISHU_BASE + "/open-apis/im/v1/messages";
    /** 获取子部门列表（分页） */
    private static final String DEPT_CHILDREN_URL = FEISHU_BASE + "/open-apis/contact/v3/departments/%s/children";
    /** 获取单个部门详情（用于获取根部门 open_department_id） */
    private static final String DEPT_DETAIL_URL   = FEISHU_BASE + "/open-apis/contact/v3/departments/%s";
    /** 获取租户信息（含公司名称，虚拟根部门"0"本身无名称，需从此接口取公司名） */
    private static final String TENANT_INFO_URL   = FEISHU_BASE + "/open-apis/tenant/v2/tenant/query";
    /** 获取部门下直属用户（分页） */
    private static final String DEPT_USERS_URL    = FEISHU_BASE + "/open-apis/contact/v3/users";
    //update-begin---author:jeecg ---date:2026-05-15  for：【QQYUN-12767】飞书集成，改用feishuIdentifier字段存储部门ID，废弃memo前缀方案-----------
    //update-end---author:jeecg ---date:2026-05-15  for：【QQYUN-12767】飞书集成，改用feishuIdentifier字段存储部门ID，废弃memo前缀方案-----------

    /** 第三方类别固定值，对应 sys_third_app_config.third_type */
    public static final String THIRD_TYPE = MessageTypeEnum.FS.getType();

    // ==================== 依赖注入 ====================

    @Autowired
    private SysThirdAppConfigMapper configMapper;
    @Autowired
    private SysTenantMapper tenantMapper;
    @Autowired
    private ISysThirdAccountService sysThirdAccountService;
    @Autowired
    private ISysUserService sysUserService;
    //update-begin---author:jeecg ---date:2026-05-15  for：【QQYUN-12767】飞书集成，注入公告发送记录mapper-----------
    //update-end---author:jeecg ---date:2026-05-15  for：【QQYUN-12767】飞书集成，注入公告发送记录mapper-----------
    //update-begin---author:jeecg ---date:2026-05-18  for：【QQYUN-12767】飞书集成，注入justauth配置用于yml fallback-----------
    @Autowired(required = false)
    private JustAuthProperties justAuthProperties;
    //update-end---author:jeecg ---date:2026-05-18  for：【QQYUN-12767】飞书集成，注入justauth配置用于yml fallback-----------

    // ==================== IThirdAppService 接口实现 ====================

    public String getAccessToken() {
        //update-begin---author:jeecg ---date:2026-05-15  for：【QQYUN-12767】飞书集成，改用统一配置获取方法-----------
        SysThirdAppConfig config = getFeishuThirdAppConfig();
        //update-end---author:jeecg ---date:2026-05-15  for：【QQYUN-12767】飞书集成，改用统一配置获取方法-----------
        if (config != null) {
            return getTenantAccessToken(config);
        }
        log.warn("当前租户未配置飞书应用");
        return null;
    }

    // ==================== 飞书 OAuth2 登录 ====================

    /**
     * 构建飞书 OAuth2 扫码登录授权地址（新版 /authen/v1/authorize）
     * <p>替代 JustAuth 1.16.1 使用的已废弃 /authen/v1/index 端点</p>
     *
     * @param config      数据库中的飞书应用配置
     * @param redirectUri 回调地址（须与飞书开发者后台安全设置一致）
     * @param state       随机状态值，用于防 CSRF 及透传租户信息
     * @return 飞书授权页面 URL
     */
    public String buildAuthorizeUrl(SysThirdAppConfig config, String redirectUri, String state) {
        try {
            return AUTHORIZE_URL
                    + "?app_id=" + URLEncoder.encode(config.getClientId(), "UTF-8")
                    + "&redirect_uri=" + URLEncoder.encode(redirectUri, "UTF-8")
                    + "&state=" + URLEncoder.encode(state, "UTF-8");
        } catch (Exception e) {
            log.error("构建飞书授权地址失败", e);
            return null;
        }
    }

    /**
     * 飞书 OAuth2 登录主流程：code → user_access_token → 用户信息 → 系统用户绑定
     * <p>直接调用飞书新版 API，绕过 JustAuth 1.16.1 中已废弃的接口</p>
     *
     * @param code        飞书回调返回的授权码
     * @param tenantId    当前租户 ID
     * @param redirectUri 回调地址（须与授权请求中一致）
     * @return 绑定的系统用户
     */
    public SysUser oauth2Login(String code, Integer tenantId, String redirectUri) {
        //update-begin---author:liusq ---date:2026-05-15  for：【QQYUN-12767】飞书扫码登录改用yml配置，委托给带配置参数的重载方法（null=读数据库）-----------
        return oauth2Login(code, tenantId, redirectUri, null);
        //update-end---author:liusq ---date:2026-05-15  for：【QQYUN-12767】飞书扫码登录改用yml配置，委托给带配置参数的重载方法（null=读数据库）-----------
    }

    //update-begin---author:liusq ---date:2026-05-15  for：【QQYUN-12767】飞书扫码登录改用yml配置，新增重载方法支持外部传入配置-----------
    /**
     * 飞书 OAuth2 登录主流程：支持外部传入应用配置
     * <p>扫码登录传入从 yml 读取的配置；OAuth2 内嵌登录传 null，自动从 sys_third_app_config 查询</p>
     *
     * @param code           飞书回调返回的授权码
     * @param tenantId       当前租户 ID
     * @param redirectUri    回调地址（须与授权请求中一致）
     * @param externalConfig 外部传入配置（null 时从数据库查询）
     * @return 绑定的系统用户
     */
    public SysUser oauth2Login(String code, Integer tenantId, String redirectUri, SysThirdAppConfig externalConfig) {
        SysThirdAppConfig config = (externalConfig != null) ? externalConfig : configMapper.getThirdConfigByThirdType(tenantId, THIRD_TYPE);
        if (config == null) {
            throw new JeecgBootException("飞书应用未配置，请联系管理员");
        }
        // Step1: code 换 user_access_token
        String userAccessToken = getUserAccessToken(config, code, redirectUri);
        if (userAccessToken == null) {
            throw new JeecgBootException("飞书获取 user_access_token 失败，请检查应用配置及回调地址");
        }
        // Step2: 获取用户信息
        JSONObject userInfo = getFeishuUserInfo(userAccessToken);
        if (userInfo == null) {
            throw new JeecgBootException("飞书获取用户信息失败，请检查应用权限");
        }
        String openId = userInfo.getString("open_id");
        String name   = userInfo.getString("name");
        String avatar = userInfo.getString("avatar_url");
        log.info("【飞书】OAuth2 登录，用户: openId={}, name={}", openId, name);

        // Step3: 检查租户有效性
        if (MybatisPlusSaasConfig.OPEN_SYSTEM_TENANT_CONTROL) {
            Long count = tenantMapper.tenantIzExist(tenantId);
            if (ObjectUtil.isEmpty(count) || 0 == count) {
                throw new JeecgBootException("租户不存在！");
            }
        }
        // Step4: 查找或创建第三方账号记录
        LambdaQueryWrapper<SysThirdAccount> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(SysThirdAccount::getThirdType, THIRD_TYPE);
        queryWrapper.eq(SysThirdAccount::getTenantId, tenantId);
        queryWrapper.and(w -> w.eq(SysThirdAccount::getThirdUserUuid, openId)
                .or().eq(SysThirdAccount::getThirdUserId, openId));
        List<SysThirdAccount> accountList = sysThirdAccountService.list(queryWrapper);
        SysThirdAccount thirdAccount = accountList != null && !accountList.isEmpty() ? accountList.get(0) : null;
        if (thirdAccount == null) {
            ThirdLoginModel tlm = new ThirdLoginModel(THIRD_TYPE, openId, name, avatar);
            thirdAccount = sysThirdAccountService.saveThirdUser(tlm, tenantId);
        }
        // Step5: 检查是否已绑定系统用户
        if (StringUtils.isEmpty(thirdAccount.getSysUserId())) {
            throw new JeecgBootException("该飞书账号尚未绑定系统用户，请先同步或绑定！openId=" + openId);
        }
        SysUser sysUser = sysUserService.getById(thirdAccount.getSysUserId());
        if (sysUser == null || sysUser.getStatus() == null || sysUser.getStatus() == 2) {
            throw new JeecgBootException("对应系统用户已停用或不存在，请联系管理员");
        }
        return sysUser;
    }
    //update-end---author:liusq ---date:2026-05-15  for：【QQYUN-12767】飞书扫码登录改用yml配置，新增重载方法支持外部传入配置-----------

    /**
     * 用授权码换取 user_access_token（飞书新版 OIDC 接口）
     * <p>飞书要求：Authorization: Bearer app_access_token（先获取 app_access_token，再换用户 token）</p>
     */
    private String getUserAccessToken(SysThirdAppConfig config, String code, String redirectUri) {
        // Step1: 获取 app_access_token（应用身份 token，区别于 tenant_access_token）
        String appAccessToken = getAppAccessToken(config);
        if (appAccessToken == null) {
            log.error("飞书获取 app_access_token 失败，无法换取用户 token");
            return null;
        }
        // Step2: 用 app_access_token 换取 user_access_token
        JSONObject body = new JSONObject();
        body.put("grant_type", "authorization_code");
        body.put("code", code);
        if (StringUtils.isNotEmpty(redirectUri)) {
            body.put("redirect_uri", redirectUri);
        }
        try (CloseableHttpClient httpClient = HttpClients.createDefault()) {
            HttpPost httpPost = new HttpPost(USER_TOKEN_URL);
            httpPost.setHeader("Content-Type", "application/json; charset=utf-8");
            httpPost.setHeader("Authorization", "Bearer " + appAccessToken);
            httpPost.setEntity(new StringEntity(body.toJSONString(), ContentType.APPLICATION_JSON));
            try (CloseableHttpResponse response = httpClient.execute(httpPost)) {
                String responseBody = EntityUtils.toString(response.getEntity(), "UTF-8");
                log.debug("飞书 user_access_token 响应: {}", responseBody);
                JSONObject result = JSON.parseObject(responseBody);
                if (result != null && result.getIntValue("code") == 0) {
                    JSONObject data = result.getJSONObject("data");
                    return data != null ? data.getString("access_token") : null;
                }
                log.error("飞书获取 user_access_token 失败: {}", responseBody);
                return null;
            }
        } catch (Exception e) {
            log.error("飞书获取 user_access_token 异常", e);
            return null;
        }
    }

    /**
     * 获取飞书应用级 app_access_token（用于 OAuth2 登录换用户 token）
     */
    private String getAppAccessToken(SysThirdAppConfig config) {
        JSONObject body = new JSONObject();
        body.put("app_id", config.getClientId());
        body.put("app_secret", config.getClientSecret());
        JSONObject result = doPost(APP_ACCESS_TOKEN_URL, null, body.toJSONString());
        if (result != null && result.getIntValue("code") == 0) {
            return result.getString("app_access_token");
        }
        log.error("飞书获取 app_access_token 失败: {}", result);
        return null;
    }

    /**
     * 用 user_access_token 获取当前登录用户信息
     */
    private JSONObject getFeishuUserInfo(String userAccessToken) {
        JSONObject result = doGet(USER_INFO_URL, userAccessToken);
        if (result != null && result.getIntValue("code") == 0) {
            return result.getJSONObject("data");
        }
        log.error("飞书获取用户信息失败: {}", result);
        return null;
    }

    // ==================== 飞书 API 工具方法 ====================

    //update-begin---author:jeecg ---date:2026-05-15  for：【QQYUN-12767】飞书集成，统一获取飞书配置，未开启多租户时使用默认租户-----------
    /**
     * 根据当前租户获取飞书配置。
     * <p>未开启多租户（OPEN_SYSTEM_TENANT_CONTROL=false）时，固定使用 tenantId=0 查询默认配置，
     * 对齐钉钉 getDingThirdAppConfig() / 企业微信 getWeChatThirdAppConfig() 的处理方式。</p>
     * <p>若数据库中不存在配置，则 fallback 到 justauth yml 中的 FEISHU 配置项（client-id/client-secret）。</p>
     */
    private SysThirdAppConfig getFeishuThirdAppConfig() {
        int tenantId = MybatisPlusSaasConfig.OPEN_SYSTEM_TENANT_CONTROL
                ? oConvertUtils.getInt(TenantContext.getTenant(), 0)
                : 0;
        SysThirdAppConfig config = configMapper.getThirdConfigByThirdType(tenantId, THIRD_TYPE);
        //update-begin---author:jeecg ---date:2026-05-18  for：【QQYUN-12767】飞书集成，数据库无配置时fallback到yml配置项-----------
        if (config == null) {
            config = buildFeishuConfigFromYaml();
        }
        //update-end---author:jeecg ---date:2026-05-18  for：【QQYUN-12767】飞书集成，数据库无配置时fallback到yml配置项-----------
        return config;
    }

    /**
     * 从 justauth yml 配置中读取飞书 app_id/app_secret，构建临时 SysThirdAppConfig。
     * client-id 为空或为占位符 "??" 时返回 null。
     */
    private SysThirdAppConfig buildFeishuConfigFromYaml() {
        if (justAuthProperties == null || justAuthProperties.getType() == null) {
            return null;
        }
        AuthConfig authConfig = justAuthProperties.getType().get(CommonConstant.FEISHU);
        if (authConfig == null || authConfig.getClientId() == null || "??".equals(authConfig.getClientId().trim())) {
            return null;
        }
        SysThirdAppConfig config = new SysThirdAppConfig();
        config.setClientId(authConfig.getClientId());
        config.setClientSecret(authConfig.getClientSecret());
        config.setTenantId(CommonConstant.TENANT_ID_DEFAULT_VALUE);
        return config;
    }
    //update-end---author:jeecg ---date:2026-05-18  for：【QQYUN-12767】飞书集成，新增HTML转飞书post富文本工具方法-----------

    /**
     * 获取飞书应用级 tenant_access_token（用于通讯录同步、消息发送等应用身份接口）
     */
    public String getTenantAccessToken(SysThirdAppConfig config) {
        if (config == null) {
            return null;
        }
        JSONObject body = new JSONObject();
        body.put("app_id", config.getClientId());
        body.put("app_secret", config.getClientSecret());
        JSONObject result = doPost(APP_TOKEN_URL, null, body.toJSONString());
        if (result != null && result.getIntValue("code") == 0) {
            return result.getString("tenant_access_token");
        }
        log.error("飞书获取 tenant_access_token 失败: {}", result);
        return null;
    }

    // ==================== HTTP 工具方法（供同步/消息使用）====================

    /**
     * POST 请求（JSON body），bearerToken 为空时不携带 Authorization 头
     */
    private JSONObject doPost(String url, String bearerToken, String jsonBody) {
        try (CloseableHttpClient httpClient = HttpClients.createDefault()) {
            HttpPost httpPost = new HttpPost(url);
            httpPost.setHeader("Content-Type", "application/json; charset=utf-8");
            if (StringUtils.isNotEmpty(bearerToken)) {
                httpPost.setHeader("Authorization", "Bearer " + bearerToken);
            }
            httpPost.setEntity(new StringEntity(jsonBody, ContentType.APPLICATION_JSON));
            try (CloseableHttpResponse response = httpClient.execute(httpPost)) {
                String responseBody = EntityUtils.toString(response.getEntity(), "UTF-8");
                log.debug("飞书 POST {} 响应: {}", url, responseBody);
                return JSON.parseObject(responseBody);
            }
        } catch (Exception e) {
            log.error("飞书 POST 请求异常: url={}", url, e);
            return null;
        }
    }
    //update-end---author:jeecg ---date:2026-05-15  for：【QQYUN-12767】飞书集成，新增公告消息发送方法，对齐钉钉sendActionCardMessage和企业微信sendTextCardMessage-----------

    /**
     * GET 请求，bearerToken 为空时不携带 Authorization 头
     */
    private JSONObject doGet(String url, String bearerToken) {
        try (CloseableHttpClient httpClient = HttpClients.createDefault()) {
            HttpGet httpGet = new HttpGet(url);
            httpGet.setHeader("Content-Type", "application/json; charset=utf-8");
            if (StringUtils.isNotEmpty(bearerToken)) {
                httpGet.setHeader("Authorization", "Bearer " + bearerToken);
            }
            try (CloseableHttpResponse response = httpClient.execute(httpGet)) {
                String responseBody = EntityUtils.toString(response.getEntity(), "UTF-8");
                log.debug("飞书 GET {} 响应: {}", url, responseBody);
                return JSON.parseObject(responseBody);
            }
        } catch (Exception e) {
            log.error("飞书 GET 请求异常: url={}", url, e);
            return null;
        }
    }
}
//update-end---author:jeecg ---date:2026-05-13  for：【QQYUN-12767】飞书集成-----------
