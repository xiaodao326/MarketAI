package com.marketai.backend.service.report;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/**
 * 报告内容块、封面与展示设置校验器。
 */
@Component
public class ReportBlockValidator {

    private static final int MAX_BLOCKS = 200;
    private static final int MAX_BLOCKS_BYTES = 1_048_576;
    private static final int MAX_BLOCK_ID_LENGTH = 64;
    private static final String BRAND_COLOR_REGEX = "^#[0-9A-Fa-f]{6}$";

    private static final Set<String> ALLOWED_TYPES = Set.of(
            "cover", "score", "trend_chart", "bar_chart", "pie_chart", "radar",
            "table", "persona", "pain_points", "opportunity_grid",
            "ai_insight", "rich_text", "page_break");

    private final ObjectMapper objectMapper;

    public ReportBlockValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 校验内容块列表，返回归一化后的副本（null 的 config/data 补为空 Map）。
     */
    public List<ReportBlock> validateBlocks(List<ReportBlock> blocks) {
        if (blocks == null) {
            return new ArrayList<>();
        }
        List<ReportBlock> result = new ArrayList<>(blocks);
        if (result.size() > MAX_BLOCKS) {
            throw blockInvalid("内容块数量不能超过200个");
        }

        Set<String> ids = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        for (int i = 0; i < result.size(); i++) {
            int position = i + 1;
            ReportBlock block = result.get(i);
            if (block == null) {
                throw blockInvalid("第 " + position + " 个内容块不能为空");
            }

            String id = block.getId() == null ? null : block.getId().trim();
            if (id == null || id.isEmpty()) {
                throw blockInvalid("第 " + position + " 个内容块缺少 id");
            }
            if (id.length() > MAX_BLOCK_ID_LENGTH) {
                throw blockInvalid("第 " + position + " 个内容块 id 不能超过64个字符");
            }
            block.setId(id);

            if (block.getType() == null || !ALLOWED_TYPES.contains(block.getType())) {
                throw blockInvalid("第 " + position + " 个内容块类型不支持: " + block.getType());
            }
            if (block.getOrder() == null) {
                throw blockInvalid("第 " + position + " 个内容块缺少 order");
            }
            if (block.getOrder() < 0) {
                throw blockInvalid("第 " + position + " 个内容块 order 不能为负数");
            }
            if (!ids.add(id)) {
                throw blockInvalid("内容块 id 重复: " + id);
            }
            if (!orders.add(block.getOrder())) {
                throw blockInvalid("内容块 order 重复: " + block.getOrder());
            }

            if (block.getConfig() == null) {
                block.setConfig(new LinkedHashMap<>());
            }
            if (block.getData() == null) {
                block.setData(new LinkedHashMap<>());
            }
        }

        try {
            int bytes = objectMapper.writeValueAsBytes(result).length;
            if (bytes > MAX_BLOCKS_BYTES) {
                throw blockInvalid("报告内容块总大小不能超过1MB");
            }
        } catch (JsonProcessingException e) {
            throw blockInvalid("报告内容块序列化失败");
        }
        return result;
    }

    /**
     * 解析内容块 JSON，null/空白返回空列表。
     */
    public List<ReportBlock> parseBlocks(String json) {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            List<ReportBlock> parsed = objectMapper.readValue(
                    json, new TypeReference<List<ReportBlock>>() { });
            return validateBlocks(parsed);
        } catch (JsonProcessingException e) {
            throw blockInvalid("报告内容块 JSON 解析失败");
        }
    }

    /**
     * 校验后序列化内容块列表。
     */
    public String writeBlocks(List<ReportBlock> blocks) {
        List<ReportBlock> validated = validateBlocks(blocks);
        try {
            return objectMapper.writeValueAsString(validated);
        } catch (JsonProcessingException e) {
            throw blockInvalid("报告内容块序列化失败");
        }
    }

    /**
     * 校验封面配置，空白字符串归一化为 null。
     */
    public CoverConfig validateCoverConfig(CoverConfig coverConfig) {
        if (coverConfig == null) {
            return new CoverConfig();
        }
        coverConfig.setSubtitle(normalizeBlank(coverConfig.getSubtitle()));
        coverConfig.setBrandLogo(normalizeBlank(coverConfig.getBrandLogo()));
        coverConfig.setBrandColor(normalizeBlank(coverConfig.getBrandColor()));

        if (coverConfig.getSubtitle() != null && coverConfig.getSubtitle().length() > 200) {
            throw paramError("封面副标题最长200个字符");
        }
        if (coverConfig.getBrandLogo() != null && coverConfig.getBrandLogo().length() > 500) {
            throw paramError("品牌 Logo URL 最长500个字符");
        }
        if (coverConfig.getBrandColor() != null
                && !coverConfig.getBrandColor().matches(BRAND_COLOR_REGEX)) {
            throw paramError("brandColor 必须为 #RRGGBB");
        }
        return coverConfig;
    }

    /**
     * 校验展示设置，缺失的布尔字段补 true。
     */
    public ReportSettings validateSettings(ReportSettings settings) {
        ReportSettings result = new ReportSettings();
        if (settings == null) {
            result.setShowDataSources(true);
            result.setShowCharts(true);
            result.setShowLogo(true);
            return result;
        }
        result.setShowDataSources(settings.getShowDataSources() != null ? settings.getShowDataSources() : true);
        result.setShowCharts(settings.getShowCharts() != null ? settings.getShowCharts() : true);
        result.setShowLogo(settings.getShowLogo() != null ? settings.getShowLogo() : true);
        return result;
    }

    /**
     * 校验后序列化封面配置，三个字段都为空时返回 "{}"。
     */
    public String writeCoverConfig(CoverConfig coverConfig) {
        CoverConfig validated = validateCoverConfig(coverConfig);
        if (validated.getSubtitle() == null && validated.getBrandLogo() == null
                && validated.getBrandColor() == null) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(validated);
        } catch (JsonProcessingException e) {
            throw blockInvalid("封面配置序列化失败");
        }
    }

    /**
     * 校验后序列化展示设置，始终包含三个布尔值。
     */
    public String writeSettings(ReportSettings settings) {
        ReportSettings validated = validateSettings(settings);
        try {
            return objectMapper.writeValueAsString(validated);
        } catch (JsonProcessingException e) {
            throw blockInvalid("报告展示设置序列化失败");
        }
    }

    /**
     * 解析封面配置，null/空白返回默认对象。
     */
    public CoverConfig readCoverConfig(String json) {
        if (json == null || json.isBlank()) {
            return new CoverConfig();
        }
        try {
            return objectMapper.readValue(json, CoverConfig.class);
        } catch (JsonProcessingException e) {
            throw blockInvalid("封面配置解析失败");
        }
    }

    /**
     * 解析展示设置，null/空白返回默认对象（三个字段均为 true）。
     */
    public ReportSettings readSettings(String json) {
        if (json == null || json.isBlank()) {
            return validateSettings(null);
        }
        try {
            return objectMapper.readValue(json, ReportSettings.class);
        } catch (JsonProcessingException e) {
            throw blockInvalid("报告展示设置解析失败");
        }
    }

    private String normalizeBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private BusinessException blockInvalid(String message) {
        return new BusinessException(ResultCode.REPORT_BLOCK_INVALID.getCode(), message);
    }

    private BusinessException paramError(String message) {
        return new BusinessException(ResultCode.PARAM_ERROR.getCode(), message);
    }
}
