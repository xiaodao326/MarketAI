package com.marketai.backend.annotation.support;

import com.marketai.backend.dto.report.ReportBlock;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 报告 block 文本抽取与 AI 应用能力判断。
 * <p>AI 上下文只读取可读文本：rich_text 用 Jsoup 去掉 HTML 标签，
 * ai_insight 取 config.content，其他类型尝试常见文本字段；图表等结构化数据不进入 Prompt。</p>
 */
@Component
public class AnnotationBlockSupport {

    /** 可安全应用到报告内容的 block 类型 */
    private static final List<String> AI_APPLICABLE_TYPES = List.of("rich_text", "ai_insight");

    /** 非 rich_text/ai_insight 时可能承载可读文本的配置字段 */
    private static final List<String> TEXT_KEYS = List.of(
            "content", "text", "title", "description", "name");

    /**
     * 抽取 block 的可读文本；空 block 或无可读内容返回空字符串。
     */
    public String extractText(ReportBlock block) {
        if (block == null) {
            return "";
        }
        Map<String, Object> config = block.getConfig();
        if (config == null) {
            return "";
        }

        String type = block.getType();
        if ("rich_text".equals(type)) {
            Object html = config.get("html");
            return html == null ? "" : Jsoup.parse(String.valueOf(html)).text();
        }
        if ("ai_insight".equals(type)) {
            Object content = config.get("content");
            return content == null ? "" : String.valueOf(content);
        }

        for (String key : TEXT_KEYS) {
            Object value = config.get(key);
            if (value instanceof String text && !text.isBlank()) {
                return Jsoup.parse(text).text();
            }
        }
        return "";
    }

    /**
     * 是否支持把 AI 修改直接写回该类型的 block。
     */
    public boolean supportsAiApply(String type) {
        return type != null && AI_APPLICABLE_TYPES.contains(type);
    }
}
