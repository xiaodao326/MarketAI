package com.marketai.backend.service.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.dto.export.ReportSnapshot;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.entity.Report;
import com.marketai.backend.service.report.ReportBlockValidator;
import com.marketai.backend.vo.export.ReportRenderVO;
import com.marketai.backend.vo.export.ShareRenderVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

/**
 * ReportRenderService 单元测试：校验设置合并与分享渲染。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ReportRenderService 单元测试")
class ReportRenderServiceTest {

    @Mock
    private ReportDataResolver resolver;

    private ReportBlockValidator validator;
    private ReportRenderService renderService;
    private int order;

    @BeforeEach
    void setUp() {
        validator = new ReportBlockValidator(new ObjectMapper());
        renderService = new ReportRenderService(resolver, validator, new ObjectMapper());
        order = 0;
    }

    private ReportBlock block(String type, Map<String, Object> config) {
        return ReportBlock.builder()
                .id(type + "_" + order)
                .type(type)
                .order(order++)
                .config(config == null ? new LinkedHashMap<>() : new LinkedHashMap<>(config))
                .data(new LinkedHashMap<>())
                .build();
    }

    private ReportSnapshot snapshot(ReportSettings settings, List<ReportBlock> blocks) {
        CoverConfig coverConfig = new CoverConfig();
        coverConfig.setSubtitle("副标题");
        coverConfig.setBrandLogo("https://example.com/logo.png");
        return ReportSnapshot.builder()
                .reportId(1L)
                .projectId(2L)
                .title("测试报告")
                .description("描述")
                .coverConfig(coverConfig)
                .settings(settings)
                .blocks(blocks)
                .version(3)
                .build();
    }

    private ReportSettings settings(boolean showDataSources, boolean showCharts, boolean showLogo) {
        ReportSettings settings = new ReportSettings();
        settings.setShowDataSources(showDataSources);
        settings.setShowCharts(showCharts);
        settings.setShowLogo(showLogo);
        return settings;
    }

    private List<String> blockTypes(ReportRenderVO vo) {
        return vo.getBlocks().stream().map(ReportBlock::getType).toList();
    }

    @Test
    @DisplayName("options 显式值覆盖 settings，并过滤图表 block / 清空品牌 Logo")
    void shouldOverrideSettingsWithExplicitOptions() {
        List<ReportBlock> blocks = List.of(block("trend_chart", Map.of()), block("rich_text", Map.of()));
        ReportSnapshot snapshot = snapshot(settings(true, true, true), blocks);
        ReportExportOptions options = ReportExportOptions.builder()
                .showDataSources(false)
                .showCharts(false)
                .showLogo(false)
                .includeRawAppendix(true)
                .build();

        ReportRenderVO vo = renderService.render(snapshot, options);

        assertThat(vo.getSettings().getShowDataSources()).isFalse();
        assertThat(vo.getSettings().getShowCharts()).isFalse();
        assertThat(vo.getSettings().getShowLogo()).isFalse();
        assertThat(blockTypes(vo)).containsExactly("rich_text");
        assertThat(vo.getCoverConfig().getBrandLogo()).isNull();
        assertThat(vo.getId()).isEqualTo(1L);
        assertThat(vo.getProjectId()).isEqualTo(2L);
        assertThat(vo.getVersion()).isEqualTo(3);
        verify(resolver).resolve(any(), anyList());
    }

    @Test
    @DisplayName("options 未传时回退 settings")
    void shouldFallbackToSettingsWhenOptionsNull() {
        ReportSnapshot snapshot = snapshot(settings(false, false, true),
                List.of(block("pie_chart", Map.of()), block("table", Map.of())));

        ReportRenderVO vo = renderService.render(snapshot, ReportExportOptions.builder().build());

        assertThat(vo.getSettings().getShowDataSources()).isFalse();
        assertThat(vo.getSettings().getShowCharts()).isFalse();
        assertThat(vo.getSettings().getShowLogo()).isTrue();
        assertThat(blockTypes(vo)).containsExactly("table");
    }

    @Test
    @DisplayName("深拷贝 — 渲染不修改原 snapshot 的 blocks / coverConfig")
    void shouldNotMutateSnapshot() {
        List<ReportBlock> blocks = List.of(block("trend_chart", Map.of()));
        ReportSnapshot snapshot = snapshot(settings(true, true, true), blocks);
        doAnswer(invocation -> {
            List<ReportBlock> passed = invocation.getArgument(1);
            passed.forEach(b -> b.getData().put("categories", List.of("2026-01-01")));
            return null;
        }).when(resolver).resolve(any(), anyList());

        ReportRenderVO vo = renderService.render(snapshot,
                ReportExportOptions.builder().showCharts(false).showLogo(false).build());

        assertThat(vo.getBlocks()).isEmpty();
        assertThat(snapshot.getBlocks()).hasSize(1);
        assertThat(snapshot.getBlocks().get(0).getData()).isEmpty();
        assertThat(snapshot.getCoverConfig().getBrandLogo()).isNotNull();
    }

    @Test
    @DisplayName("renderForShare — permission=view、watermark 正确且不含编辑字段")
    void shouldRenderForShare() {
        List<ReportBlock> blocks = List.of(block("trend_chart", Map.of()), block("ai_insight", Map.of()));
        Report report = Report.builder()
                .id(7L)
                .userId(99L)
                .projectId(2L)
                .title("分享报告")
                .description("分享描述")
                .coverConfig(validator.writeCoverConfig(cover("https://example.com/logo.png")))
                .blocks(validator.writeBlocks(blocks))
                .settings(validator.writeSettings(settings(true, true, true)))
                .status("published")
                .shareToken("token-abc")
                .sharePermission("edit")
                .version(5)
                .createdAt(LocalDateTime.of(2026, 1, 1, 10, 0))
                .updatedAt(LocalDateTime.of(2026, 1, 2, 10, 0))
                .build();

        ShareRenderVO vo = renderService.renderForShare(report, validator);

        assertThat(vo.getId()).isEqualTo(7L);
        assertThat(vo.getTitle()).isEqualTo("分享报告");
        assertThat(vo.getPermission()).isEqualTo("view");
        assertThat(vo.getWatermark()).isEqualTo("由 MarketAI 生成");
        assertThat(vo.getVersion()).isEqualTo(5);
        assertThat(vo.getCreatedAt()).isEqualTo(report.getCreatedAt());
        assertThat(vo.getUpdatedAt()).isEqualTo(report.getUpdatedAt());
        assertThat(vo.getBlocks()).extracting(ReportBlock::getType)
                .containsExactly("trend_chart", "ai_insight");
    }

    private CoverConfig cover(String brandLogo) {
        CoverConfig coverConfig = new CoverConfig();
        coverConfig.setBrandLogo(brandLogo);
        return coverConfig;
    }
}
