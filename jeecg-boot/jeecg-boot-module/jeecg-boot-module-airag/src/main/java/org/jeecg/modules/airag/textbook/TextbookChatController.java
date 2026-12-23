package org.jeecg.modules.airag.textbook;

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
 * 当前为开发调试用途，使用 {@code @IgnoreAuth} 免登录；上线前必须补鉴权。</p>
 */
@Slf4j
@RestController
@RequestMapping("/airag/textbook")
public class TextbookChatController {

    @Autowired
    private TextbookChatService textbookChatService;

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
    @PostMapping("/chat/complete")
    public SseEmitter chat(@RequestBody TextbookAskParams params) {
        return textbookChatService.ask(params);
    }

    /** 网页接入：与 /chat/complete 共用问答流程，仅省略 intent 和 tool 事件。 */
    @IgnoreAuth
    @PostMapping("/chat")
    public SseEmitter simpleChat(@RequestBody TextbookAskParams params) {
        return textbookChatService.ask(params, false);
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
    @GetMapping(value = "/chunk")
    public Result<Map<String, Object>> chunk(@RequestParam("knowledgeId") String knowledgeId,
                                             @RequestParam("chunkId") String chunkId,
                                             @RequestParam(value = "importId", required = false) String importId) {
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
