package org.jeecg.modules.airag.textbook;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.config.shiro.IgnoreAuth;
import org.jeecg.modules.airag.textbook.session.TextbookSessionException;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService;
import org.springframework.web.bind.annotation.*;

import java.util.function.Supplier;

/**
 * 教材会话历史。当前为已确认的内部免登录调试入口。
 * userId 现状：可选、不做任何校验，只作为业务归属标识原样落库；传空则视为不限制归属。
 * 正式对外接入前，须在接入层统一补上可信身份校验并恢复严格归属匹配。
 */
@Slf4j
@Tag(name = "教材会话历史", description = "教材 AI 多轮问答的会话与消息历史（内部免登录调试入口）。"
        + " userId 可选且不校验，只作为业务归属标识原样落库，传空表示不限制归属。")
@RestController
@RequestMapping("/airag/textbook/session")
public class TextbookSessionController {
    private final TextbookSessionService sessions;

    public TextbookSessionController(TextbookSessionService sessions) {
        this.sessions = sessions;
    }

    public record OpenRequest(String sessionId, String userId, String appId, String knowledgeId) { }
    public record DeleteRequest(String sessionId, String userId) { }

    @IgnoreAuth
    @Operation(summary = "打开或恢复会话", description = "sessionId 为空时新建会话并返回服务端生成的 ID；"
            + "knowledgeId 可不传，服务端按 appId 取应用绑定的第一个知识库，返回结果里带实际使用的 knowledgeId；"
            + "传入已存在的 ID 时会校验归属，并拒绝复用「换了 appId 或 knowledgeId」的会话。")
    @PostMapping("/open")
    public Result<TextbookSessionService.SessionView> open(@RequestBody OpenRequest request) {
        return execute(() -> sessions.open(request.sessionId(), request.userId(), request.appId(), request.knowledgeId()));
    }

    @IgnoreAuth
    @Operation(summary = "按轮分页回溯历史", description = "按轮次返回问答记录并支持向上翻页。"
            + " nextBeforeTurnIndex 非空时可直接作为下一次的 beforeTurnIndex。")
    @GetMapping("/history")
    public Result<TextbookSessionService.HistoryPage> history(
            @Parameter(description = "会话 ID", required = true) @RequestParam String sessionId,
            @Parameter(description = "用户标识，可选；传了才比对归属") @RequestParam(required = false) String userId,
            @Parameter(description = "只返回轮次序号小于该值的记录，用于向上翻页") @RequestParam(required = false) Integer beforeTurnIndex,
            @Parameter(description = "每页轮次数") @RequestParam(defaultValue = "20") int pageSize) {
        return execute(() -> sessions.history(sessionId, userId, beforeTurnIndex, pageSize));
    }

    @IgnoreAuth
    @Operation(summary = "按用户或应用分页列出会话", description = "userId 与 appId 均为可选筛选条件，都不传则返回全部。")
    @GetMapping("/list")
    public Result<TextbookSessionService.SessionPage> list(
            @Parameter(description = "用户标识，可选") @RequestParam(required = false) String userId,
            @Parameter(description = "教材 Agent 应用 ID，可选") @RequestParam(required = false) String appId,
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") int pageNo,
            @Parameter(description = "每页条数") @RequestParam(defaultValue = "20") int pageSize) {
        return execute(() -> sessions.list(userId, appId, pageNo, pageSize));
    }

    @IgnoreAuth
    @Operation(summary = "逻辑删除会话", description = "逻辑删除会话，消息记录保留；逻辑删除后会话 ID 不可复用。")
    @PostMapping("/delete")
    public Result<Boolean> delete(@RequestBody DeleteRequest request) {
        return execute(() -> {
            sessions.delete(request.sessionId(), request.userId());
            return true;
        });
    }

    private <T> Result<T> execute(Supplier<T> action) {
        try {
            return Result.OK(action.get());
        } catch (TextbookSessionException e) {
            return Result.error(e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.error("教材会话操作失败", e);
            return Result.error("会话操作失败，请查看后台日志");
        }
    }
}
