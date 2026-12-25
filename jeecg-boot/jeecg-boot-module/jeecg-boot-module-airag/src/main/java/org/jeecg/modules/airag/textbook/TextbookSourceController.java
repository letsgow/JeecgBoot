package org.jeecg.modules.airag.textbook;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.config.shiro.IgnoreAuth;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 教材知识库的「教材 / 知识图谱」分类上传与构建接口。
 *
 * <p>与命令行导入共用同一套解析与入库逻辑（{@link TextbookImportService}）：
 * 教材块 JSON 与知识图谱 graph.json 分开上传暂存，用户点「构建」时再合并成
 * 一个导入版本并构建向量索引。教材问答链路直接读取构建结果。</p>
 *
 * <p>当前为开发接入阶段，沿用教材模块的 {@code @IgnoreAuth} 免登录；上线前必须补鉴权。</p>
 */
@Slf4j
@Tag(name = "教材来源上传", description = "教材块 JSON / Markdown 与知识图谱 graph.json 的暂存上传与构建（开发接入阶段，免登录，上线前须补鉴权）。")
@RestController
@RequestMapping("/airag/textbook/source")
public class TextbookSourceController {

    @Autowired
    private Environment environment;

    /**
     * 上传单个课时的块 JSON 或 Markdown 源文件。
     *
     * <p>浏览器一次只能可靠地提交一个文件，页面按文件夹批量选择时逐个调用本接口。</p>
     */
    @IgnoreAuth
    @Operation(summary = "上传教材源文件", description = "上传单个课时的块 JSON 或 Markdown 源文件，服务端统一转成块 JSON 暂存；"
            + "页面按文件夹批量选择时逐个调用本接口。只接受 .json 与 .md。")
    @PostMapping("/uploadTextbook")
    public Result<?> uploadTextbook(
            @Parameter(description = "知识库 ID，原始十进制字符串", required = true) @RequestParam("knowledgeId") String knowledgeId,
            @Parameter(description = "教材源文件，.json 或 .md", required = true) @RequestParam("file") MultipartFile file) {
        return execute(knowledgeId, service -> {
            if (file == null || file.getOriginalFilename() == null) {
                throw new IllegalArgumentException("教材上传仅接受 .json 或 .md 文件");
            }
            String filename = file.getOriginalFilename().replace('\\', '/');
            filename = filename.substring(filename.lastIndexOf('/') + 1);
            String suffix = filename.toLowerCase(Locale.ROOT);
            if (!suffix.endsWith(".json") && !suffix.endsWith(".md")) {
                throw new IllegalArgumentException("教材上传仅接受 .json 或 .md 文件");
            }
            String content = read(file);
            if (suffix.endsWith(".md")) {
                try {
                    content = new TextbookMarkdownToBlockConverter().convert(filename, content);
                } catch (java.io.IOException error) {
                    throw new IllegalArgumentException(filename + "：" + error.getMessage(), error);
                }
            }
            List<TextbookSourceInput> files = new ArrayList<>();
            files.add(new TextbookSourceInput(filename, content));
            List<Map<String, Object>> sources = service.saveTextbookSources(files);
            return Result.OK("教材文件已上传", sources);
        });
    }

    /** 上传知识图谱 graph.json（每本教材只保留一份）。 */
    @IgnoreAuth
    @Operation(summary = "上传知识图谱", description = "上传 graph.json，每本教材只保留一份，会覆盖已有暂存图谱。")
    @PostMapping("/uploadGraph")
    public Result<?> uploadGraph(
            @Parameter(description = "知识库 ID，原始十进制字符串", required = true) @RequestParam("knowledgeId") String knowledgeId,
            @Parameter(description = "图谱文件 graph.json", required = true) @RequestParam("file") MultipartFile file,
            @Parameter(description = "教材 ID，可选") @RequestParam(value = "textbookId", required = false) String textbookId) {
        return execute(knowledgeId, service ->
                Result.OK("知识图谱已上传", service.saveGraphSource(file.getOriginalFilename(), read(file), textbookId)));
    }

    /**
     * 查询暂存文件清单。
     *
     * @param category {@code textbook}、{@code graph} 或空（返回全部）
     */
    @IgnoreAuth
    @Operation(summary = "查询暂存文件清单", description = "列出当前已暂存的教材块文件与图谱文件。")
    @GetMapping("/list")
    public Result<?> list(
            @Parameter(description = "知识库 ID，原始十进制字符串", required = true) @RequestParam("knowledgeId") String knowledgeId,
            @Parameter(description = "分类：textbook / graph，留空返回全部") @RequestParam(value = "category", required = false) String category,
            @Parameter(description = "教材 ID，可选") @RequestParam(value = "textbookId", required = false) String textbookId) {
        return execute(knowledgeId, service -> Result.OK(service.listSources(category, textbookId)));
    }

    @IgnoreAuth
    @Operation(summary = "查询暂存文件详情", description = "按暂存记录 ID 读取单个文件的内容详情。")
    @GetMapping("/detail")
    public Result<?> detail(
            @Parameter(description = "知识库 ID，原始十进制字符串", required = true) @RequestParam("knowledgeId") String knowledgeId,
            @Parameter(description = "暂存记录 ID", required = true) @RequestParam("id") String id) {
        return execute(knowledgeId, service -> Result.OK(service.sourceDetail(id)));
    }

    /** 删除指定的暂存文件，ids 为逗号分隔的暂存记录 id。 */
    @IgnoreAuth
    @Operation(summary = "删除暂存文件", description = "按逗号分隔的暂存记录 ID 批量删除。")
    @PostMapping("/delete")
    public Result<?> delete(
            @Parameter(description = "知识库 ID，原始十进制字符串", required = true) @RequestParam("knowledgeId") String knowledgeId,
            @Parameter(description = "逗号分隔的暂存记录 ID", required = true) @RequestParam("ids") String ids) {
        return execute(knowledgeId, service -> {
            List<String> idList = Arrays.stream(ids.split(",")).map(String::trim)
                    .filter(id -> !id.isEmpty()).toList();
            service.deleteSources(idList);
            return Result.OK("删除成功", service.listSources(null));
        });
    }

    /** 清空某分类的暂存文件；category 为空时清空全部。 */
    @IgnoreAuth
    @Operation(summary = "清空暂存文件", description = "清空指定分类的暂存文件；category 留空时清空全部。请谨慎调用。")
    @PostMapping("/clear")
    public Result<?> clear(
            @Parameter(description = "知识库 ID，原始十进制字符串", required = true) @RequestParam("knowledgeId") String knowledgeId,
            @Parameter(description = "分类：textbook / graph，留空清空全部") @RequestParam(value = "category", required = false) String category,
            @Parameter(description = "教材 ID，可选") @RequestParam(value = "textbookId", required = false) String textbookId) {
        return execute(knowledgeId, service -> {
            service.clearSources(category, textbookId);
            return Result.OK("已清空", service.listSources(null, textbookId));
        });
    }

    /**
     * 把当前暂存的「教材 + 知识图谱」合并构建成一个可用导入版本。
     *
     * <p>构建包含远端向量化，耗时取决于教材规模，页面需按长时间请求处理。</p>
     */
    @IgnoreAuth
    @Operation(summary = "构建教材索引", description = "把当前暂存的「教材 + 知识图谱」合并构建成一个可用导入版本，含远端向量化，"
            + "耗时取决于教材规模，客户端需按长时间请求处理。")
    @PostMapping("/build")
    public Result<?> build(
            @Parameter(description = "知识库 ID，原始十进制字符串", required = true) @RequestParam("knowledgeId") String knowledgeId,
            @Parameter(description = "教材 ID，可选") @RequestParam(value = "textbookId", required = false) String textbookId) {
        return execute(knowledgeId, service -> Result.OK("教材索引构建完成", service.buildFromSources(textbookId)));
    }

    /** 统一校验知识库 ID、管理服务生命周期并把异常转成 Result。 */
    private Result<?> execute(String knowledgeId, ServiceAction action) {
        if (knowledgeId == null || !knowledgeId.matches("[0-9]{1,32}")) {
            return Result.error("知识库 ID 必须是原始十进制字符串");
        }
        try (TextbookImportService service = new TextbookImportService(
                TextbookConfigLoader.fromEnvironment(environment), knowledgeId)) {
            return action.apply(service);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Result.error(e.getMessage() == null ? "参数或状态不合法" : e.getMessage());
        } catch (Exception e) {
            log.error("教材来源操作失败，knowledgeId={}", knowledgeId, e);
            return Result.error("操作失败，请查看后台日志");
        }
    }

    /** 以 UTF-8 读取上传文件文本，超长内容由 MySQL LONGTEXT 承接。 */
    private static String read(MultipartFile file) throws java.io.IOException {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("上传文件不能为空");
        return new String(file.getBytes(), StandardCharsets.UTF_8);
    }

    /** 便于统一 try-with-resources 的服务操作函数式接口。 */
    @FunctionalInterface
    private interface ServiceAction {
        Result<?> apply(TextbookImportService service) throws Exception;
    }
}
