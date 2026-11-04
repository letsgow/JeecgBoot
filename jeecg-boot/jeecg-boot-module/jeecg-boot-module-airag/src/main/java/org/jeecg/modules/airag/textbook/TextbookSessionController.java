package org.jeecg.modules.airag.textbook;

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
    @PostMapping("/open")
    public Result<TextbookSessionService.SessionView> open(@RequestBody OpenRequest request) {
        return execute(() -> sessions.open(request.sessionId(), request.userId(), request.appId(), request.knowledgeId()));
    }

    @IgnoreAuth
    @GetMapping("/history")
    public Result<TextbookSessionService.HistoryPage> history(
            @RequestParam String sessionId, @RequestParam(required = false) String userId,
            @RequestParam(required = false) Integer beforeTurnIndex,
            @RequestParam(defaultValue = "20") int pageSize) {
        return execute(() -> sessions.history(sessionId, userId, beforeTurnIndex, pageSize));
    }

    @IgnoreAuth
    @GetMapping("/list")
    public Result<TextbookSessionService.SessionPage> list(
            @RequestParam(required = false) String userId, @RequestParam(required = false) String appId,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return execute(() -> sessions.list(userId, appId, pageNo, pageSize));
    }

    @IgnoreAuth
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
