package org.jeecg.modules.airag.app.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.constant.CommonConstant;
import org.jeecg.common.exception.JeecgBoot401Exception;
import org.jeecg.common.system.vo.LoginUser;
import org.jeecg.config.mybatis.MybatisPlusSaasConfig;
import org.jeecg.modules.airag.app.history.ChatHistoryQueryService;
import org.jeecg.modules.airag.app.history.ChatHistoryQueryService.DailyCount;
import org.jeecg.modules.airag.app.history.ChatHistoryQueryService.SessionDetail;
import org.jeecg.modules.airag.app.history.ChatHistoryQueryService.SessionSummary;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.List;

import static org.jeecg.modules.airag.app.history.ChatHistoryQueryService.DEFAULT_PAGE_NO;
import static org.jeecg.modules.airag.app.history.ChatHistoryQueryService.DEFAULT_PAGE_SIZE;
import static org.jeecg.modules.airag.app.history.ChatHistoryQueryService.MAX_PAGE_SIZE;

@Slf4j
@Tag(name = "AI 对话历史", description = "管理后台接口：须登录并具有 airag:chat:history:view 权限，仅查询当前租户的 MySQL 归档")
@RestController
@RequestMapping("/airag/chat/history")
@RequiresPermissions("airag:chat:history:view")
public class AiragChatHistoryController {
    private final ChatHistoryQueryService history;

    public AiragChatHistoryController(ChatHistoryQueryService history) {
        this.history = history;
    }

    @GetMapping("/daily")
    @Operation(summary = "按天统计会话数量", description = "当前租户内每个不同 conversationId 只计一个会话，不按问答轮数计数，跨应用也不重复计数。"
            + "按整个会话首条已归档问答的北京时间归日，一个会话只计入一天。"
            + "起止日期均含当天，空值不限制对应边界，不默认查询最近七天。结果按日期倒序，无记录日期不返回。")
    public Result<List<DailyCount>> daily(
            @Parameter(description = "起始日期，可空；yyyy-MM-dd", example = "2026-11-12")
            @RequestParam(name = "startDate", required = false) String startDate,
            @Parameter(description = "结束日期，可空；yyyy-MM-dd", example = "2026-11-18")
            @RequestParam(name = "endDate", required = false) String endDate,
            @Parameter(description = "应用 ID，可空；传入时筛选包含该应用问答的会话，但归日仍按整个会话首轮计算")
            @RequestParam(name = "appId", required = false) String appId,
            @Parameter(description = "当前租户 ID；有租户的登录用户必传")
            @RequestHeader(name = CommonConstant.TENANT_ID, required = false) String tenantId) {
        return Result.OK(history.daily(currentTenant(tenantId), appId, startDate, endDate));
    }

    @GetMapping("/list")
    @Operation(summary = "分页查询会话", description = "每个 conversationId 返回一条会话摘要，firstQuestion、firstAnswer 为同一首轮的完整问答，不截断。"
            + "首轮按整个会话的 createTime、历史 ID 正序确定；按首轮归档问答的北京时间筛选。"
            + "不传日期则查询所有日期；total 为筛选后的会话总数，超出末页时 records 为空。"
            + "先对筛选出的全部会话排序，再分页，不改变日期筛选和按天统计口径。")
    public Result<Page<SessionSummary>> list(
            @Parameter(description = "会话起始日期，可空；yyyy-MM-dd", example = "2026-11-18")
            @RequestParam(name = "date", required = false) String date,
            @Parameter(description = "应用 ID，可空；筛选包含该应用问答的会话。首轮及轮数仍包含同一会话的其他应用记录")
            @RequestParam(name = "appId", required = false) String appId,
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(name = "pageNo", defaultValue = DEFAULT_PAGE_NO) int pageNo,
            @Parameter(description = "每页 1 到 " + MAX_PAGE_SIZE + " 条")
            @RequestParam(name = "pageSize", defaultValue = DEFAULT_PAGE_SIZE) int pageSize,
            @Parameter(description = "排序字段，可空：firstTime 首轮时间（默认）、lastTime 最近轮时间、"
                    + "turnCount 归档轮数", schema = @Schema(allowableValues = {"firstTime", "lastTime", "turnCount"}))
            @RequestParam(name = "sortField", required = false) String sortField,
            @Parameter(description = "排序方向，可空：desc 倒序（默认）、asc 正序",
                    schema = @Schema(allowableValues = {"desc", "asc"}))
            @RequestParam(name = "sortOrder", required = false) String sortOrder,
            @Parameter(description = "当前租户 ID；有租户的登录用户必传")
            @RequestHeader(name = CommonConstant.TENANT_ID, required = false) String tenantId,
            HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return Result.OK(history.page(currentTenant(tenantId), appId, date, pageNo, pageSize, sortField, sortOrder));
    }

    @GetMapping("/detail")
    @Operation(summary = "查询会话历史详情", description = "按 conversationId 返回会话全部已归档轮次，含跨应用、跨天记录，按时间、历史 ID 正序。"
            + "数据为两层：turns[] 每轮包含完整 question/answer，turns[].chunks[] 为该轮召回分片，"
            + "分片携带知识库、文档、正文、分数及检索标识，不再嵌套检索层。无分片返回 []，请结合 retrievalCaptureStatus 判断采集完整性。"
            + "仅查询 MySQL 归档快照；会话不存在、不属于当前租户或不满足 appId 筛选时返回业务 code 404。")
    public Result<SessionDetail> detail(
            @Parameter(description = "可空；若传入，仅校验会话包含该应用，仍返回整个会话")
            @RequestParam(name = "appId", required = false) String appId,
            @Parameter(description = "列表返回的会话 ID") @RequestParam("conversationId") String conversationId,
            @Parameter(description = "当前租户 ID；有租户的登录用户必传")
            @RequestHeader(name = CommonConstant.TENANT_ID, required = false) String tenantId,
            HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return Result.OK(history.detail(currentTenant(tenantId), appId, conversationId));
    }

    /**
     * 归档租户取自应用；非 SaaS 模式下应用没有租户，归档一律写空串。
     * 查询必须与归档同口径，否则登录用户自带的租户会查不到无租户归档。
     */
    boolean tenantControlEnabled() {
        return MybatisPlusSaasConfig.OPEN_SYSTEM_TENANT_CONTROL;
    }

    private String currentTenant(String requestedTenant) {
        var subject = SecurityUtils.getSubject();
        if (!subject.isAuthenticated() || !(subject.getPrincipal() instanceof LoginUser user)) {
            throw new JeecgBoot401Exception("请先登录");
        }
        if (!tenantControlEnabled()) {
            return "";
        }
        String memberships = user.getRelTenantIds();
        boolean noTenantRequested = requestedTenant == null || requestedTenant.isBlank() || "0".equals(requestedTenant);
        if (memberships == null || memberships.isBlank()) {
            if (noTenantRequested) {
                return ""; // 与归档记录的无租户标识一致，不表示不限制租户。
            }
        } else if (!noTenantRequested && Arrays.stream(memberships.split(",")).anyMatch(requestedTenant::equals)) {
            return requestedTenant;
        }
        throw new UnauthorizedException("未选择有效的所属租户");
    }

    @ExceptionHandler({ServletRequestBindingException.class, MethodArgumentTypeMismatchException.class})
    public Result<?> invalidParameter() {
        return Result.error(400, "缺少必传参数或参数格式不正确，请检查接口说明");
    }

    @ExceptionHandler(DataAccessException.class)
    public Result<?> databaseError(DataAccessException error) {
        log.error("读取 AI 对话归档失败，异常类型：{}", error.getClass().getSimpleName());
        return Result.error("查询对话历史失败，请联系管理员");
    }
}
