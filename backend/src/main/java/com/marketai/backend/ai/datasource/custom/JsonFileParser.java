package com.marketai.backend.ai.datasource.custom;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * JSON 上传解析器。
 * <p>
 * 接受顶层数组或 {@code {"data":[...]}} 包装对象；数组元素必须是对象，
 * 列名取第一个对象的键；值统一转字符串（null 记空串）；最多 50,000 行。
 */
@Component
public class JsonFileParser implements CustomFileParser {

    /** 默认数据行上限 */
    static final int DEFAULT_MAX_ROWS = 50_000;

    /** 列数上限，防止首个对象键过多造成内存放大 */
    static final int MAX_COLUMNS = 200;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Override
    public boolean supports(String filename) {
        return filename != null && filename.toLowerCase(Locale.ROOT).endsWith(".json");
    }

    @Override
    public ParsedFile parse(InputStream in, String filename) {
        if (!supports(filename)) {
            throw new IllegalArgumentException("不支持的 JSON 文件名: " + filename);
        }

        JsonNode root;
        try {
            root = OBJECT_MAPPER.readTree(in);
        } catch (IOException e) {
            throw new IllegalArgumentException("JSON 解析失败: " + e.getMessage(), e);
        }
        if (root == null) {
            throw new IllegalArgumentException("JSON 文件为空");
        }

        JsonNode array;
        if (root.isArray()) {
            array = root;
        } else if (root.isObject() && root.path("data").isArray()) {
            array = root.get("data");
        } else {
            throw new IllegalArgumentException("JSON 顶层必须是数组或包含 data 数组的对象");
        }

        if (array.size() > DEFAULT_MAX_ROWS) {
            throw new IllegalArgumentException("JSON 数据行数超过上限 " + DEFAULT_MAX_ROWS);
        }

        List<String> columns = new ArrayList<>();
        boolean columnsInitialized = false;
        List<Map<String, String>> rows = new ArrayList<>();
        for (JsonNode element : array) {
            if (!element.isObject()) {
                throw new IllegalArgumentException("JSON 数组元素必须是对象");
            }
            if (!columnsInitialized) {
                if (element.size() > MAX_COLUMNS) {
                    throw new IllegalArgumentException("JSON 列数超过上限 " + MAX_COLUMNS);
                }
                Iterator<String> fieldNames = element.fieldNames();
                fieldNames.forEachRemaining(columns::add);
                columnsInitialized = true;
            }
            Map<String, String> row = new LinkedHashMap<>();
            for (String column : columns) {
                JsonNode value = element.get(column);
                // 值统一转字符串; null 或缺失记空串
                row.put(column, value == null || value.isNull() ? "" : value.asText());
            }
            rows.add(row);
        }

        return ParsedFile.builder()
                .fileType("json")
                .columns(columns)
                .rows(rows)
                .totalRows(rows.size())
                .build();
    }
}
