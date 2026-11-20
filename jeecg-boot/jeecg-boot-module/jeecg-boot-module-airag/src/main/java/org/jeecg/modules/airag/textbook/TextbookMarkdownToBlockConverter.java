package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson2.JSON;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SourceSpan;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TextbookMarkdownToBlockConverter {
    private static final Pattern HASH = Pattern.compile("\\{data-hash\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)'|([^\\s}]+))\\s*}");
    private static final Pattern EXTENSION = Pattern.compile("^ {0,3}扩展阅读[ \\t]+(#{1,6})[ \\t]+(.+)$");
    private static final Pattern HEADING_PREFIX = Pattern.compile("^ {0,3}#{1,6}(?:[ \\t]+|$)");
    private static final Pattern HEADING_TEXT_PREFIX = Pattern.compile("^ {0,3}#+(?:[ \\t]+|$)");
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("\\|?[ \\t]*:?-{3,}:?[ \\t]*(?:\\|[ \\t]*:?-{3,}:?[ \\t]*)*\\|?");

    public String convert(String filename, String markdown) throws IOException {
        TextbookParser.MarkdownSource source = TextbookParser.markdownSource(filename, markdown);
        String body = source.body().replace("\r\n", "\n").replace('\r', '\n');
        List<String> lines = Arrays.asList(body.split("\n", -1));
        List<Map<String, Object>> blocks = new ArrayList<>();
        Node root = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build().parse(body);
        for (Node child = root.getFirstChild(); child != null; child = child.getNext()) {
            appendNode(child, lines, blocks, "paragraph");
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("textbookId", source.textbookId());
        meta.put("unitId", source.unitId());
        meta.put("lessonId", source.lessonId());
        Map<String, Object> lesson = new LinkedHashMap<>();
        lesson.put("schemaVersion", "1");
        lesson.put("meta", meta);
        lesson.put("blocks", blocks);
        return TextbookParser.validateBlockSource(new TextbookSourceInput(filename, JSON.toJSONString(lesson))).blocksJson();
    }

    private static void appendNode(Node node, List<String> lines, List<Map<String, Object>> blocks, String paragraphType) {
        if (node instanceof BulletList || node instanceof OrderedList || node instanceof ListItem) {
            for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
                appendNode(child, lines, blocks, "list_item");
            }
            return;
        }
        String raw = sourceText(node, lines);
        if (node instanceof Heading heading) {
            Matcher prefix = HEADING_PREFIX.matcher(raw);
            String title = prefix.find() ? raw.substring(prefix.end()).replaceFirst("[ \\t]+#+[ \\t]*$", "")
                    : raw.replaceFirst("\\n[ \\t]*(?:=+|-+)[ \\t]*$", "");
            append(blocks, "h" + heading.getLevel(), title.strip());
        } else if (node instanceof FencedCodeBlock || node instanceof IndentedCodeBlock) {
            append(blocks, "code", raw);
        } else if (node instanceof BlockQuote) {
            append(blocks, "quote", raw);
        } else if (node instanceof HtmlBlock) {
            append(blocks, "callout", raw);
        } else if (node instanceof Paragraph) {
            appendParagraph(blocks, paragraphType, raw);
        } else {
            append(blocks, paragraphType, raw);
        }
    }

    private static String sourceText(Node node, List<String> lines) {
        List<String> parts = new ArrayList<>();
        int previousLine = -1;
        for (SourceSpan span : node.getSourceSpans()) {
            if (previousLine >= 0) {
                for (int index = previousLine + 1; index < span.getLineIndex(); index++) parts.add(lines.get(index));
            }
            String line = lines.get(span.getLineIndex());
            parts.add(line.substring(span.getColumnIndex(), span.getColumnIndex() + span.getLength()));
            previousLine = span.getLineIndex();
        }
        return String.join("\n", parts);
    }

    private static void appendParagraph(List<Map<String, Object>> blocks, String type, String raw) {
        String[] lines = raw.split("\n", -1);
        List<String> paragraph = new ArrayList<>();
        for (int index = 0; index < lines.length; index++) {
            Matcher extension = EXTENSION.matcher(lines[index]);
            if (extension.matches()) {
                flushParagraph(blocks, type, paragraph);
                append(blocks, "h" + extension.group(1).length(),
                        extension.group(2).replaceFirst("[ \\t]+#+[ \\t]*$", ""));
            } else if (index + 1 < lines.length && lines[index].contains("|")
                    && TABLE_SEPARATOR.matcher(TextbookParser.stripDataHash(lines[index + 1]).strip()).matches()) {
                flushParagraph(blocks, type, paragraph);
                List<String> table = new ArrayList<>();
                table.add(lines[index++]);
                table.add(lines[index]);
                while (index + 1 < lines.length && lines[index + 1].contains("|")) table.add(lines[++index]);
                append(blocks, "table", String.join("\n", table));
            } else {
                paragraph.add(lines[index]);
            }
        }
        flushParagraph(blocks, type, paragraph);
    }

    private static void flushParagraph(List<Map<String, Object>> blocks, String type, List<String> paragraph) {
        if (!paragraph.isEmpty()) {
            append(blocks, type, String.join("\n", paragraph));
            paragraph.clear();
        }
    }

    private static void append(List<Map<String, Object>> blocks, String type, String raw) {
        Set<String> refs = refs(raw);
        if (refs.size() > 1) {
            for (String line : raw.split("\n", -1)) {
                if (refs(line).size() <= 1) {
                    addBlock(blocks, type, line);
                } else {
                    Matcher matcher = HASH.matcher(line);
                    int start = 0;
                    while (matcher.find()) {
                        int end = matcher.end();
                        if (!HASH.matcher(line.substring(end)).find()) end = line.length();
                        addBlock(blocks, type, line.substring(start, end));
                        start = end;
                    }
                }
            }
        } else {
            addBlock(blocks, type, raw);
        }
    }

    private static Set<String> refs(String raw) {
        Set<String> refs = new LinkedHashSet<>();
        Matcher matcher = HASH.matcher(raw);
        while (matcher.find()) {
            refs.add(matcher.group(1) != null ? matcher.group(1)
                    : matcher.group(2) != null ? matcher.group(2) : matcher.group(3));
        }
        return refs;
    }

    private static void addBlock(List<Map<String, Object>> blocks, String type, String raw) {
        if (raw.isBlank() && !type.startsWith("h")) return;
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("id", "block-" + blocks.size());
        block.put("ordinal", blocks.size());
        block.put("type", type);
        String text = TextbookParser.stripDataHash(raw);
        if (type.startsWith("h") && HEADING_TEXT_PREFIX.matcher(text).find()) {
            text = "#".repeat(type.charAt(1) - '0') + " " + text;
        }
        block.put("text", text);
        Set<String> refs = refs(raw);
        if (!refs.isEmpty()) block.put("ref", refs.iterator().next());
        blocks.add(block);
    }
}
