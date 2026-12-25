package org.jeecg.modules.airag.textbook;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.config.shiro.IgnoreAuth;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * 教材问答调试接口。
 *
 * <p>独立于现有 AI 应用对话接口，读写教材专用会话表，供直接调试整条链路。
 * 网页问答独立校验 Portal 登录态；调试入口仍需限制在内网。</p>
 */
@Slf4j
@Tag(name = "教材问答", description = "教材 AI 问答（SSE 流式）与分片正文查询。"
        + " /chat 走学生端 Portal 令牌校验，/chat/complete 为内网调试入口，/chunk 免登录。")
@RestController
@RequestMapping("/airag/textbook")
public class TextbookChatController {

    @Autowired
    private TextbookChatService textbookChatService;

    @Autowired
    private PortalLoginVerifier portalLoginVerifier;

    @Autowired
    private TextbookAgentResolver agentResolver;

    @Autowired
    private Environment environment;

    /**
     * 教材问答，SSE 流式返回。
     *
     * <p>事件类型：session（会话与轮次标识）、intent（路由提示）、tool（工具调用与分片标识）、
     * message（回答片段）、done（完成）、error（错误）。</p>
     *
     * <p>注意：这里不能声明 produces=text/event-stream。一旦预置该 Content-Type，
     * 异步派发或异常处理时 Spring 会试图用它序列化 Result，导致
     * "No converter for ... with preset Content-Type" 二次报错。
     * SseEmitter 本身会正确设置响应类型，与现有对话接口保持一致即可。</p>
     */
    @IgnoreAuth
    @Operation(summary = "教材问答（调试）", description = "内网调试接口，不走学生 Token 校验，需显式传 knowledgeId；"
            + "额外返回 intent、tool 调试事件，不要暴露给公网。响应为 text/event-stream。")
    @PostMapping("/chat/complete")
    public SseEmitter chat(@RequestBody TextbookAskParams params) {
        return textbookChatService.ask(params);
    }

    /** 仅跳过 Jeecg 登录；校验 Portal 身份后才允许创建或恢复会话。 */
    @IgnoreAuth
    @Operation(summary = "教材问答（网页端）", description = "学生端网页问答，需带 Authorization: Bearer <学习令牌>，"
            + "服务端用 Token 的 sub 覆盖 userId。知识库由应用绑定决定，可不传 knowledgeId。响应为 text/event-stream，"
            + "只下发 session / message / done / error 事件。401=令牌不合法，403=无权限或应用绑定不符，503=服务端公钥未配置。")
    @PostMapping("/chat")
    public SseEmitter simpleChat(@RequestBody TextbookAskParams params, HttpServletRequest request,
                                 HttpServletResponse response) {
        if (!portalLoginVerifier.configured()) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return null;
        }
        var verified = portalLoginVerifier.verify(request);
        if (verified.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return null;
        }
        var study = verified.get();
        if (!study.allowed()) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return null;
        }
        var resolved = agentResolver.resolveStudy(params.getAppId(), study.textbookId(), params.getKnowledgeId());
        if (resolved.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return null;
        }
        params.setUserId(study.accountId());
        params.setKnowledgeId(resolved.get().knowledgeId());
        return textbookChatService.askAuthenticated(params, resolved.get().agent());
    }

    /**
     * 按分片 ID 查询分片详情。
     *
     * <p>问答的 SSE 事件里只带分片标识（chunkId/titlePath/score），
     * 调试面板需要看正文时按需调用本接口，避免把正文塞进 SSE 事件。</p>
     *
     * @param knowledgeId 知识库 ID
     * @param chunkId     分片 ID，来自 tool 事件的 hits[].chunkId
     */
    @IgnoreAuth
    @Operation(summary = "查询分片正文", description = "按分片 ID 查询教材分片详情。问答 SSE 事件只带分片标识，"
            + "调试面板需要看正文时按需调用本接口。")
    @GetMapping(value = "/chunk")
    public Result<Map<String, Object>> chunk(
            @Parameter(description = "知识库 ID，原始十进制字符串") @RequestParam("knowledgeId") String knowledgeId,
            @Parameter(description = "分片 ID，来自 SSE tool/done 事件的 hits[].chunkId") @RequestParam("chunkId") String chunkId,
            @Parameter(description = "导入批次 ID，可选") @RequestParam(value = "importId", required = false) String importId) {
        if (knowledgeId == null || !knowledgeId.matches("[0-9]{1,32}")) {
            return Result.error("知识库 ID 必须是原始十进制字符串");
        }
        if (chunkId == null || chunkId.isBlank()) {
            return Result.error("分片 ID 不能为空");
        }
        try (TextbookImportService service = new TextbookImportService(
                TextbookConfigLoader.fromEnvironment(environment), knowledgeId)) {
            return Result.OK(service.chunkDetail(chunkId, importId));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("查询教材分片失败", e);
            return Result.error("查询分片失败，请查看后台日志");
        }
    }
}
