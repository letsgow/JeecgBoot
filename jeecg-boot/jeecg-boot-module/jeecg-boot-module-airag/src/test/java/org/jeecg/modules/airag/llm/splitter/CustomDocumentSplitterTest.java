package org.jeecg.modules.airag.llm.splitter;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.segment.TextSegment;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CustomDocumentSplitterTest {

    /**
     * 问答文档：每个问答之间用两个换行分隔。
     */
    private static final String QA_TEXT = "问题一？\n答案一的内容。\n\n问题二？\n答案二的内容。\n\n问题三？\n答案三的内容。";

    private static final String PARAGRAPH_SEPARATOR = "\n\n";

    @Test
    void strictSegmentSplitsOneSegmentPerSeparator() {
        CustomDocumentSplitter splitter = new CustomDocumentSplitter(null, PARAGRAPH_SEPARATOR, 3000, 0, true);

        List<TextSegment> segments = splitter.split(Document.from(QA_TEXT));

        assertEquals(3, segments.size());
        assertEquals("问题一？\n答案一的内容。", segments.get(0).text());
        assertEquals("问题二？\n答案二的内容。", segments.get(1).text());
        assertEquals("问题三？\n答案三的内容。", segments.get(2).text());
    }

    @Test
    void strictSegmentKeepsOversizedPartWhole() {
        String longAnswer = "问题？\n" + "很长的答案内容。".repeat(20);
        CustomDocumentSplitter splitter = new CustomDocumentSplitter(null, PARAGRAPH_SEPARATOR, 20, 0, true);

        List<TextSegment> segments = splitter.split(Document.from(longAnswer + "\n\n下一个问题？\n短答案。"));

        assertEquals(2, segments.size());
        assertEquals(longAnswer, segments.get(0).text());
        assertEquals("下一个问题？\n短答案。", segments.get(1).text());
    }

    @Test
    void strictSegmentSkipsBlankParts() {
        CustomDocumentSplitter splitter = new CustomDocumentSplitter(null, PARAGRAPH_SEPARATOR, 3000, 0, true);

        List<TextSegment> segments = splitter.split(Document.from("问题一？\n\n\n\n问题二？"));

        assertEquals(2, segments.size());
        assertEquals("问题一？", segments.get(0).text());
        assertEquals("问题二？", segments.get(1).text());
    }

    @Test
    void defaultModeMergesAdjacentPartsUntilMaxSegment() {
        CustomDocumentSplitter splitter = new CustomDocumentSplitter(null, PARAGRAPH_SEPARATOR, 3000, 0);

        List<TextSegment> segments = splitter.split(Document.from(QA_TEXT));

        // 非严格模式下，三段内容会被合并成一个分片，因为总长度没有超过 3000
        assertEquals(1, segments.size());
    }

    @Test
    void defaultModeStillCombinesPartsWhenMaxSegmentIsSmall() {
        CustomDocumentSplitter splitter = new CustomDocumentSplitter(null, PARAGRAPH_SEPARATOR, 12, 0);

        List<TextSegment> segments = splitter.split(Document.from("问题一？\n\n问题二？\n\n问题三？"));

        // 非严格模式以最大长度为准，相邻问答会被切碎/合并
        assertEquals(2, segments.size());
    }
}
