package org.jeecg.modules.airag.textbook;

/**
 * 上传的教材 lesson 块 JSON 源文件。
 *
 * <p>页面按分类分开上传时，先用本对象把文件名与文本内容交给
 * {@link TextbookImportService#saveTextbookSources(java.util.List)} 暂存，
 * 构建时再与知识图谱合并导入。</p>
 *
 * @param filename 原始 .json 或已转换的 .md 文件名；.md 文件名须与 meta 的三个业务 ID 一致
 * @param content  完整 schemaVersion、meta 与有序 blocks JSON
 */
public record TextbookSourceInput(String filename, String content) {
}
