package com.marketai.backend.service.export;

import com.fasterxml.jackson.core.type.TypeReference;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 报告渲染服务：合并展示设置、过滤内容块、深拷贝并填充 block 数据。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportRenderService {

    /** 图表类 block，showCharts=false 时整体省略 */
    private static final Set<String> CHART_TYPES =
            Set.of("trend_chart", "bar_chart", "pie_chart", "radar");

    private static final String SHARE_PERMISSION = "view";
    private static final String SHARE_WATERMARK = "由 MarketAI 生成";

    private final ReportDataResolver dataResolver;
    private final ReportBlockValidator blockValidator;
    private final ObjectMapper objectMapper;

    /**
     * 渲染导出用报告：options 中非 null 的字段覆盖报告设置。
     */
    public ReportRenderVO render(ReportSnapshot snapshot, ReportExportOptions options) {
        ReportSettings settings = mergeSettings(snapshot.getSettings(), options);

        List<ReportBlock> blocks = deepCopy(snapshot.getBlocks());
        if (!Boolean.TRUE.equals(settings.getShowCharts())) {
            blocks = blocks.stream()
                    .filter(block -> block == null || !CHART_TYPES.contains(block.getType()))
                    .toList();
        }

        CoverConfig coverConfig = copyCoverConfig(snapshot.getCoverConfig());
        if (!Boolean.TRUE.equals(settings.getShowLogo()) && coverConfig != null) {
            coverConfig.setBrandLogo(null);
        }

        dataResolver.resolve(snapshot, blocks);

        return ReportRenderVO.builder()
                .id(snapshot.getReportId())
                .projectId(snapshot.getProjectId())
                .title(snapshot.getTitle())
                .description(snapshot.getDescription())
                .coverConfig(coverConfig)
                .settings(settings)
                .blocks(blocks)
                .version(snapshot.getVersion())
                .build();
    }

    /**
     * 渲染公开分享页：使用报告自身设置，固定只读权限并添加水印。
     */
    public ShareRenderVO renderForShare(Report report, ReportBlockValidator validator) {
        ReportSnapshot snapshot = ReportSnapshot.from(report, validator);
        ReportExportOptions options = ReportExportOptions.fromSettings(snapshot.getSettings());
        ReportRenderVO rendered = render(snapshot, options);

        return ShareRenderVO.builder()
                .id(rendered.getId())
                .title(rendered.getTitle())
                .description(rendered.getDescription())
                .coverConfig(rendered.getCoverConfig())
                .settings(rendered.getSettings())
                .blocks(rendered.getBlocks())
                .permission(SHARE_PERMISSION)
                .version(rendered.getVersion())
                .createdAt(report.getCreatedAt())
                .updatedAt(report.getUpdatedAt())
                .watermark(SHARE_WATERMARK)
                .build();
    }

    /**
     * 以报告设置为基准，options 中显式非 null 的字段覆盖。
     */
    private ReportSettings mergeSettings(ReportSettings settings, ReportExportOptions options) {
        ReportSettings merged = blockValidator.validateSettings(settings);
        if (options == null) {
            return merged;
        }
        if (options.getShowDataSources() != null) {
            merged.setShowDataSources(options.getShowDataSources());
        }
        if (options.getShowCharts() != null) {
            merged.setShowCharts(options.getShowCharts());
        }
        if (options.getShowLogo() != null) {
            merged.setShowLogo(options.getShowLogo());
        }
        return merged;
    }

    private List<ReportBlock> deepCopy(List<ReportBlock> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return new ArrayList<>();
        }
        try {
            return objectMapper.readValue(objectMapper.writeValueAsBytes(blocks),
                    new TypeReference<List<ReportBlock>>() { });
        } catch (IOException e) {
            throw new IllegalStateException("报告内容块深拷贝失败", e);
        }
    }

    private CoverConfig copyCoverConfig(CoverConfig source) {
        if (source == null) {
            return new CoverConfig();
        }
        CoverConfig copy = new CoverConfig();
        copy.setSubtitle(source.getSubtitle());
        copy.setBrandLogo(source.getBrandLogo());
        copy.setBrandColor(source.getBrandColor());
        return copy;
    }
}
