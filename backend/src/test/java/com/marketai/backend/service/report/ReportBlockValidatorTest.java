package com.marketai.backend.service.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("ReportBlockValidator 单元测试")
class ReportBlockValidatorTest {

    private ReportBlockValidator validator;

    @BeforeEach
    void setUp() {
        validator = new ReportBlockValidator(new ObjectMapper());
    }

    private ReportBlock block(String id, String type, Integer order) {
        return ReportBlock.builder().id(id).type(type).order(order).build();
    }

    @Test
    @DisplayName("id 重复 — 抛出 REPORT_BLOCK_INVALID(7007)")
    void shouldRejectDuplicateId() {
        ReportBlock a = block("cover", "cover", 0);
        ReportBlock b = block("cover", "rich_text", 1);
        assertThatThrownBy(() -> validator.validateBlocks(List.of(a, b)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7007);
    }

    @Test
    @DisplayName("序列化后超过 1 MiB — 抛出 REPORT_BLOCK_INVALID(7007)")
    void shouldRejectOversizedJson() {
        ReportBlock b = block("text", "rich_text", 0);
        b.setConfig(Map.of("html", "x".repeat(1_100_000)));
        assertThatThrownBy(() -> validator.validateBlocks(List.of(b)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7007);
    }

    @Test
    @DisplayName("非法 JSON — 抛出 REPORT_BLOCK_INVALID(7007)")
    void shouldRejectMalformedJson() {
        assertThatThrownBy(() -> validator.parseBlocks("{not-json"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7007);
    }

    @Test
    @DisplayName("设置缺省值 — 缺失字段补 true")
    void shouldFillMissingSettingsWithTrue() {
        ReportSettings input = new ReportSettings();
        input.setShowLogo(false);
        ReportSettings out = validator.validateSettings(input);
        assertThat(out.getShowDataSources()).isTrue();
        assertThat(out.getShowCharts()).isTrue();
        assertThat(out.getShowLogo()).isFalse();
    }

    @Test
    @DisplayName("config/data 为 null — 归一化为空 Map")
    void shouldNormalizeNullConfigAndData() {
        ReportBlock b = block("text", "rich_text", 0);
        assertThat(b.getConfig()).isNull();
        assertThat(b.getData()).isNull();

        List<ReportBlock> result = validator.validateBlocks(List.of(b));

        assertThat(result.get(0).getConfig()).isNotNull().isEmpty();
        assertThat(result.get(0).getData()).isNotNull().isEmpty();
    }

    @Test
    @DisplayName("未知类型 — 抛出 REPORT_BLOCK_INVALID(7007)")
    void shouldRejectUnknownType() {
        ReportBlock b = block("b1", "unknown", 0);
        assertThatThrownBy(() -> validator.validateBlocks(List.of(b)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7007);
    }

    @Test
    @DisplayName("order 重复 — 抛出 REPORT_BLOCK_INVALID(7007)")
    void shouldRejectDuplicateOrder() {
        ReportBlock a = block("a", "rich_text", 0);
        ReportBlock b = block("b", "rich_text", 0);
        assertThatThrownBy(() -> validator.validateBlocks(List.of(a, b)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7007);
    }

    @Test
    @DisplayName("order 为负数 — 抛出 REPORT_BLOCK_INVALID(7007)")
    void shouldRejectNegativeOrder() {
        ReportBlock b = block("b1", "rich_text", -1);
        assertThatThrownBy(() -> validator.validateBlocks(List.of(b)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7007);
    }

    @Test
    @DisplayName("id 为空白 — 抛出 REPORT_BLOCK_INVALID(7007)")
    void shouldRejectBlankId() {
        ReportBlock b = block(" ", "rich_text", 0);
        assertThatThrownBy(() -> validator.validateBlocks(List.of(b)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7007);
    }

    @Test
    @DisplayName("超过 200 个内容块 — 抛出 REPORT_BLOCK_INVALID(7007)")
    void shouldRejectMoreThan200Blocks() {
        List<ReportBlock> blocks = new ArrayList<>();
        for (int i = 0; i <= 200; i++) {
            blocks.add(block("b" + i, "rich_text", i));
        }
        assertThatThrownBy(() -> validator.validateBlocks(blocks))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7007);
    }

    @Test
    @DisplayName("brandColor 不合法 — 抛出 PARAM_ERROR(400)")
    void shouldRejectInvalidBrandColor() {
        CoverConfig cover = new CoverConfig();
        cover.setBrandColor("red");
        assertThatThrownBy(() -> validator.validateCoverConfig(cover))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 400);
    }

    @Test
    @DisplayName("空白 brandColor 归一化为 null")
    void shouldNormalizeBlankBrandColor() {
        CoverConfig cover = new CoverConfig();
        cover.setBrandColor("   ");

        assertThat(validator.writeCoverConfig(cover)).isEqualTo("{}");
    }

    @Test
    @DisplayName("writeBlocks 后再 parseBlocks — 字段保持一致")
    void shouldRoundTripBlocks() {
        ReportBlock b = block("b1", "rich_text", 0);
        b.setConfig(Map.of("html", "<p>hello</p>"));
        b.setData(Map.of("source", "insight"));

        String json = validator.writeBlocks(List.of(b));
        List<ReportBlock> parsed = validator.parseBlocks(json);

        assertThat(parsed).hasSize(1);
        assertThat(parsed.get(0).getId()).isEqualTo("b1");
        assertThat(parsed.get(0).getType()).isEqualTo("rich_text");
        assertThat(parsed.get(0).getOrder()).isZero();
        assertThat(parsed.get(0).getConfig()).isEqualTo(Map.of("html", "<p>hello</p>"));
        assertThat(parsed.get(0).getData()).isEqualTo(Map.of("source", "insight"));
    }

    @Test
    @DisplayName("blocks 为 null — 返回空列表")
    void shouldDefaultNullBlocksToEmptyList() {
        assertThat(validator.validateBlocks(null)).isEmpty();
    }
}
