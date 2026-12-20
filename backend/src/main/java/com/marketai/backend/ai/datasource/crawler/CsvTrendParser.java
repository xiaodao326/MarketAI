package com.marketai.backend.ai.datasource.crawler;

import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 自定义 CSV 趋势数据解析器
 *
 * 支持标准表头: keyword,metric_type,value,data_date[,confidence]
 * 兼容 UTF-8 BOM、带引号字段以及常见日期格式 (yyyy-MM-dd / yyyy/MM/dd)
 */
@Component
public class CsvTrendParser {

    private static final Set<String> VALID_METRICS = Set.of(
            "search_volume", "social_mentions", "review_count", "sentiment_score"
    );

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("yyyy/MM/dd"),
            DateTimeFormatter.ofPattern("yyyy/M/d"),
            DateTimeFormatter.ofPattern("yyyy-M-d")
    );

    public record ParseResult(List<TrendDataPoint> points, int skippedCount, List<String> warnings) {}

    public ParseResult parse(InputStream inputStream, Long projectId, Long sourceId) throws IOException {
        List<TrendDataPoint> points = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int skipped = 0;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null || headerLine.isBlank()) {
                warnings.add("CSV 文件为空");
                return new ParseResult(points, 0, warnings);
            }

            // 去除 UTF-8 BOM (Excel 导出常见)
            if (headerLine.startsWith("\uFEFF")) {
                headerLine = headerLine.substring(1);
            }

            List<String> headers = splitCsvLine(headerLine);
            Map<String, Integer> colIndex = new HashMap<>();
            for (int i = 0; i < headers.size(); i++) {
                colIndex.put(headers.get(i).trim().toLowerCase(), i);
            }

            int kwIdx = findCol(colIndex, "keyword", "关键词");
            int metricIdx = findCol(colIndex, "metric_type", "metric", "指标类型");
            int valueIdx = findCol(colIndex, "value", "数值");
            int dateIdx = findCol(colIndex, "data_date", "date", "日期");
            int confIdx = findCol(colIndex, "confidence", "可信度");

            if (kwIdx < 0 || valueIdx < 0 || dateIdx < 0) {
                warnings.add("缺少必需列, 请至少包含: keyword, value, data_date (可选 metric_type, confidence)");
                return new ParseResult(points, 0, warnings);
            }

            String line;
            int lineNum = 1;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (line.isBlank()) continue;

                List<String> cols = splitCsvLine(line);
                String keyword = getCol(cols, kwIdx);
                String rawValue = getCol(cols, valueIdx);
                String rawDate = getCol(cols, dateIdx);
                String metricType = metricIdx >= 0 ? getCol(cols, metricIdx) : "search_volume";
                String rawConf = confIdx >= 0 ? getCol(cols, confIdx) : "";

                if (keyword.isEmpty() || rawValue.isEmpty() || rawDate.isEmpty()) {
                    skipped++;
                    addWarning(warnings, "第 " + lineNum + " 行存在空字段, 已跳过");
                    continue;
                }

                if (metricType.isEmpty()) {
                    metricType = "search_volume";
                } else if (!VALID_METRICS.contains(metricType)) {
                    skipped++;
                    addWarning(warnings, "第 " + lineNum + " 行 metric_type 非法(" + metricType + "), 已跳过");
                    continue;
                }

                BigDecimal value;
                try {
                    value = new BigDecimal(rawValue.replace(",", ""));
                } catch (NumberFormatException e) {
                    skipped++;
                    addWarning(warnings, "第 " + lineNum + " 行数值格式错误(" + rawValue + "), 已跳过");
                    continue;
                }

                LocalDate date = parseDate(rawDate);
                if (date == null) {
                    skipped++;
                    addWarning(warnings, "第 " + lineNum + " 行日期格式错误(" + rawDate + "), 已跳过");
                    continue;
                }

                BigDecimal confidence = BigDecimal.ONE;
                if (!rawConf.isEmpty()) {
                    try {
                        BigDecimal parsed = new BigDecimal(rawConf);
                        if (parsed.compareTo(BigDecimal.ZERO) >= 0 && parsed.compareTo(BigDecimal.ONE) <= 0) {
                            confidence = parsed;
                        }
                    } catch (NumberFormatException ignored) {
                        // 忽略非法可信度, 回退 1.00
                    }
                }

                points.add(TrendDataPoint.builder()
                        .projectId(projectId)
                        .sourceId(sourceId)
                        .keyword(keyword)
                        .source("custom_upload")
                        .metricType(metricType)
                        .value(value)
                        .confidence(confidence)
                        .dataDate(date)
                        .rawData(Map.of("origin", "csv_upload", "line", lineNum))
                        .build());
            }
        }

        return new ParseResult(points, skipped, warnings);
    }

    public String sampleTemplate() {
        LocalDate today = LocalDate.now();
        return "keyword,metric_type,value,data_date,confidence\n"
                + "AI客服,search_volume,12500," + today.minusDays(2) + ",1.00\n"
                + "AI客服,social_mentions,3400," + today.minusDays(1) + ",0.95\n"
                + "智能营销,review_count,420," + today + ",1.00\n";
    }

    private int findCol(Map<String, Integer> map, String... names) {
        for (String name : names) {
            Integer idx = map.get(name);
            if (idx != null) return idx;
        }
        return -1;
    }

    private String getCol(List<String> cols, int idx) {
        if (idx < 0 || idx >= cols.size()) return "";
        return cols.get(idx).trim();
    }

    private LocalDate parseDate(String raw) {
        for (DateTimeFormatter fmt : DATE_FORMATS) {
            try {
                return LocalDate.parse(raw, fmt);
            } catch (DateTimeParseException ignored) {
                // 尝试下一种格式
            }
        }
        return null;
    }

    private void addWarning(List<String> warnings, String msg) {
        if (warnings.size() < 20) {
            warnings.add(msg);
        }
    }

    /** RFC-4180 简化版单行 CSV 拆分, 正确处理双引号包裹与转义双引号 */
    List<String> splitCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cur.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    out.add(cur.toString());
                    cur.setLength(0);
                } else {
                    cur.append(c);
                }
            }
        }
        out.add(cur.toString());
        return out;
    }
}
