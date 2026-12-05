package com.marketai.backend.service.export;

import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.util.ChartImageGenerator;
import com.marketai.backend.vo.export.ReportRenderVO;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.io.File;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * PDF 导出器：Thymeleaf 渲染 HTML，OpenHTMLToPDF 转为 PDF。
 * 图表先由 {@link ChartImageGenerator} 生成 PNG，再以 base64 data URL 内嵌；中文字体随 PDF 嵌入。
 */
@Slf4j
@Component
public class PdfExporter implements ReportExporter {

    private static final String DEFAULT_BRAND_COLOR = "#315F92";

    private static final Set<String> CHART_TYPES =
            Set.of("trend_chart", "bar_chart", "pie_chart", "radar");

    private static final Pattern BRAND_COLOR_PATTERN = Pattern.compile("^#[0-9A-Fa-f]{6}$");

    private static final DateTimeFormatter COVER_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy年M月d日");

    private final TemplateEngine reportTemplateEngine;
    private final ChartImageGenerator chartImageGenerator;
    private final ReportFontProvider fontProvider;

    public PdfExporter(@Qualifier("reportTemplateEngine") TemplateEngine reportTemplateEngine,
                       ChartImageGenerator chartImageGenerator,
                       ReportFontProvider fontProvider) {
        this.reportTemplateEngine = reportTemplateEngine;
        this.chartImageGenerator = chartImageGenerator;
        this.fontProvider = fontProvider;
    }

    @Override
    public String format() {
        return "pdf";
    }

    @Override
    public String extension() {
        return "pdf";
    }

    @Override
    public void export(ReportRenderVO report, ReportExportOptions options,
                       Path target, ProgressCallback progress) throws Exception {
        String brandColor = resolveBrandColor(report);
        boolean showCharts = resolveShowCharts(report, options);
        boolean showLogo = resolveShowLogo(report, options);
        boolean showDataSources = resolveShowDataSources(report, options);

        progress.update(30);
        List<Map<String, Object>> blocks = buildBlocks(report, brandColor, showCharts);
        progress.update(60);

        Context context = new Context();
        context.setVariable("report", report);
        context.setVariable("blocks", blocks);
        context.setVariable("brandColor", brandColor);
        context.setVariable("fontCss", "'" + fontProvider.familyName() + "', sans-serif");
        context.setVariable("logoDataUrl", showLogo ? dataImageOrNull(report.getCoverConfig()) : null);
        context.setVariable("coverDate", coverDate(report));
        context.setVariable("showDataSources", showDataSources);

        String html = reportTemplateEngine.process("report/export", context);
        progress.update(90);

        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        File fontFile = fontProvider.fontFile();
        try (OutputStream out = Files.newOutputStream(target)) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            builder.useFont(fontFile, fontProvider.familyName());
            builder.withProducer("MarketAI");
            builder.withHtmlContent(html, null);
            builder.toStream(out);
            builder.run();
        }
        progress.update(100);
    }

    /**
     * 逐块整理模板模型：图表生成 base64 图片，其余 block 原样传入。
     */
    private List<Map<String, Object>> buildBlocks(ReportRenderVO report, String brandColor, boolean showCharts) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (report == null || report.getBlocks() == null) {
            return items;
        }
        for (ReportBlock block : report.getBlocks()) {
            if (block == null || block.getType() == null) {
                continue;
            }
            if (!showCharts && CHART_TYPES.contains(block.getType())) {
                continue;
            }
            if (block.getConfig() == null) {
                block.setConfig(new LinkedHashMap<>());
            }
            if (block.getData() == null) {
                block.setData(new LinkedHashMap<>());
            }

            String imageDataUrl = null;
            if (CHART_TYPES.contains(block.getType())) {
                byte[] png = chartImageGenerator.render(block, brandColor);
                if (png != null) {
                    imageDataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
                }
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("block", block);
            item.put("imageDataUrl", imageDataUrl);
            items.add(item);
        }
        return items;
    }

    private String resolveBrandColor(ReportRenderVO report) {
        CoverConfig cover = report != null ? report.getCoverConfig() : null;
        String configured = cover != null ? cover.getBrandColor() : null;
        if (configured != null && BRAND_COLOR_PATTERN.matcher(configured).matches()) {
            return configured;
        }
        return DEFAULT_BRAND_COLOR;
    }

    private boolean resolveShowCharts(ReportRenderVO report, ReportExportOptions options) {
        Boolean value = options != null ? options.getShowCharts() : null;
        return value != null ? value : settingValue(report, Setting.SHOW_CHARTS);
    }

    private boolean resolveShowLogo(ReportRenderVO report, ReportExportOptions options) {
        Boolean value = options != null ? options.getShowLogo() : null;
        return value != null ? value : settingValue(report, Setting.SHOW_LOGO);
    }

    private boolean resolveShowDataSources(ReportRenderVO report, ReportExportOptions options) {
        Boolean value = options != null ? options.getShowDataSources() : null;
        return value != null ? value : settingValue(report, Setting.SHOW_DATA_SOURCES);
    }

    private boolean settingValue(ReportRenderVO report, Setting setting) {
        ReportSettings settings = report != null ? report.getSettings() : null;
        Boolean value = switch (setting) {
            case SHOW_CHARTS -> settings != null ? settings.getShowCharts() : null;
            case SHOW_LOGO -> settings != null ? settings.getShowLogo() : null;
            case SHOW_DATA_SOURCES -> settings != null ? settings.getShowDataSources() : null;
        };
        return value == null || value;
    }

    /**
     * 仅允许 data URL Logo，远程地址一律跳过以避免 SSRF。
     */
    private String dataImageOrNull(CoverConfig cover) {
        String logo = cover != null ? cover.getBrandLogo() : null;
        if (logo == null) {
            return null;
        }
        String trimmed = logo.trim();
        return trimmed.startsWith("data:image/") && trimmed.contains(";base64,") ? trimmed : null;
    }

    private String coverDate(ReportRenderVO report) {
        LocalDateTime timestamp = null;
        if (report != null) {
            timestamp = report.getUpdatedAt() != null ? report.getUpdatedAt() : report.getCreatedAt();
        }
        LocalDate date = timestamp != null ? timestamp.toLocalDate() : LocalDate.now();
        return date.format(COVER_DATE_FORMAT);
    }

    private enum Setting {
        SHOW_CHARTS,
        SHOW_LOGO,
        SHOW_DATA_SOURCES
    }
}
