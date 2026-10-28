package org.jeecg.modules.airag.textbook;

/**
 * 上传的教材 Markdown 源文件。
 *
 * <p>页面按分类分开上传时，先用本对象把文件名与文本内容交给
 * {@link TextbookImportService#saveTextbookSources(java.util.List)} 暂存，
 * 构建时再与知识图谱合并导入。</p>
 *
 * @param filename 原始文件名，必须是「19位教材ID_19位单元ID_19位课时ID.md」
 * @param content  Markdown 文本内容
 */
public record TextbookSourceInput(String filename, String content) {
}
