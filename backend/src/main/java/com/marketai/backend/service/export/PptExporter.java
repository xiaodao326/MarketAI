package com.marketai.backend.service.export;

import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.util.ChartImageGenerator;
import com.marketai.backend.vo.export.ReportRenderVO;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.sl.usermodel.TextParagraph.TextAlign;
import org.apache.poi.sl.usermodel.VerticalAlignment;
import org.apache.poi.util.Units;
import org.apache.poi.xddf.usermodel.XDDFColor;
import org.apache.poi.xddf.usermodel.XDDFLineProperties;
import org.apache.poi.xddf.usermodel.XDDFSolidFillProperties;
import org.apache.poi.xddf.usermodel.chart.AxisPosition;
import org.apache.poi.xddf.usermodel.chart.BarDirection;
import org.apache.poi.xddf.usermodel.chart.BarGrouping;
import org.apache.poi.xddf.usermodel.chart.ChartTypes;
import org.apache.poi.xddf.usermodel.chart.LegendPosition;
import org.apache.poi.xddf.usermodel.chart.RadarStyle;
import org.apache.poi.xddf.usermodel.chart.XDDFBarChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFCategoryAxis;
import org.apache.poi.xddf.usermodel.chart.XDDFChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFChartLegend;
import org.apache.poi.xddf.usermodel.chart.XDDFDataPoint;
import org.apache.poi.xddf.usermodel.chart.XDDFDataSourcesFactory;
import org.apache.poi.xddf.usermodel.chart.XDDFRadarChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFValueAxis;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFAutoShape;
import org.apache.poi.xslf.usermodel.XSLFChart;
import org.apache.poi.xslf.usermodel.XSLFPictureData;
import org.apache.poi.xslf.usermodel.XSLFPictureShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextRun;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * PPT 导出器：Apache POI XSLF，16:9，每个内容块一张幻灯片。
 *
 * <p>折线/柱状/饼图/雷达图优先使用原生 {@link XSLFChart}（可在 PowerPoint 中继续编辑），
 * 原生图表创建失败时回退为 {@link ChartImageGenerator} 生成的 PNG；无数据时显示“暂无数据”。</p>
 */
@Slf4j
@Component
public class PptExporter implements ReportExporter {

    /** 16:9 幻灯片尺寸（单位：点，1 英寸 = 72 点） */
    private static final int SLIDE_WIDTH = 960;
    private static final int SLIDE_HEIGHT = 540;
    private static final double MARGIN = 40;
    private static final double CONTENT_WIDTH = SLIDE_WIDTH - MARGIN * 2;

    private static final String DEFAULT_BRAND_COLOR = "#6366F1";
    private static final String NO_DATA = "暂无数据";
    private static final String DEFAULT_TABLE_COLUMNS = "指标,数值,变化";
    /** 开启 showDataSources 时追加的来源脚注，与 PDF 模板保持一致 */
    private static final String DATA_SOURCE_NOTE = "数据来源：MarketAI 聚合数据";

    /** 表格最多展示的数据行数，避免单页溢出 */
    private static final int MAX_TABLE_ROWS = 12;

    private static final Pattern BRAND_COLOR_PATTERN = Pattern.compile("^#[0-9A-Fa-f]{6}$");

    /** 与前端图表一致的系列色板，第一个系列使用品牌色 */
    private static final Color[] PALETTE = {
            new Color(0x63, 0x66, 0xF1),
            new Color(0x06, 0xB6, 0xD4),
            new Color(0xF5, 0x9E, 0x0B),
            new Color(0x10, 0xB9, 0x81),
            new Color(0x8B, 0x5C, 0xF6),
            new Color(0xEF, 0x44, 0x44),
            new Color(0x3B, 0x82, 0xF6),
            new Color(0xEC, 0x48, 0x99)
    };

    private static final Color TEXT_COLOR = new Color(0x3F, 0x3F, 0x46);
    private static final Color SUBTLE_COLOR = new Color(0x71, 0x71, 0x7A);
    private static final Color HEADER_TEXT_COLOR = Color.WHITE;
    private static final Color TABLE_BORDER_COLOR = new Color(0xD4, 0xD4, 0xD8);

    private static final Rectangle2D TITLE_RECT =
            new Rectangle2D.Double(MARGIN, 24, CONTENT_WIDTH, 50);
    private static final Rectangle2D CHART_RECT =
            new Rectangle2D.Double(MARGIN, 92, CONTENT_WIDTH, SLIDE_HEIGHT - 132);
    /** 原生图表锚点直接按 EMU 写入，需先换算（POI addChart 不会自动转换单位） */
    private static final Rectangle2D CHART_FRAME_RECT = new Rectangle2D.Double(
            Units.toEMU(MARGIN), Units.toEMU(92),
            Units.toEMU(CONTENT_WIDTH), Units.toEMU(SLIDE_HEIGHT - 132));
    private static final Rectangle2D TABLE_RECT =
            new Rectangle2D.Double(MARGIN, 92, CONTENT_WIDTH, SLIDE_HEIGHT - 132);
    private static final Rectangle2D BODY_RECT =
            new Rectangle2D.Double(MARGIN, 92, CONTENT_WIDTH, SLIDE_HEIGHT - 132);
    /** 来源脚注放在右下角，与左侧“仅展示前 N 行”提示共享底部区域 */
    private static final Rectangle2D DATA_SOURCE_RECT =
            new Rectangle2D.Double(MARGIN + CONTENT_WIDTH / 2, SLIDE_HEIGHT - 36, CONTENT_WIDTH / 2, 24);

    private static final DateTimeFormatter COVER_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy年M月d日");

    private final ChartImageGenerator chartImageGenerator;
    private final ReportFontProvider fontProvider;

    public PptExporter(ChartImageGenerator chartImageGenerator, ReportFontProvider fontProvider) {
        this.chartImageGenerator = chartImageGenerator;
        this.fontProvider = fontProvider;
    }

    @Override
    public String format() {
        return "ppt";
    }

    @Override
    public String extension() {
        return "pptx";
    }

    @Override
    public void export(ReportRenderVO report, ReportExportOptions options,
                       Path target, ProgressCallback progress) throws Exception {
        Color brand = parseBrandColor(report != null ? report.getCoverConfig() : null);
        boolean showDataSources = resolveShowDataSources(report, options);
        progress.update(30);

        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        try (XMLSlideShow slideShow = new XMLSlideShow()) {
            slideShow.setPageSize(new Dimension(SLIDE_WIDTH, SLIDE_HEIGHT));
            buildSlides(slideShow, report, brand, showDataSources);
            progress.update(60);

            try (OutputStream out = Files.newOutputStream(target)) {
                slideShow.write(out);
            }
            progress.update(90);
        } catch (Exception e) {
            // 导出失败时清理半成品文件，清理失败不覆盖原始异常
            try {
                Files.deleteIfExists(target);
            } catch (Exception cleanupError) {
                log.warn("[PptExporter] 清理失败的导出文件时出错: {}", target, cleanupError);
            }
            throw e;
        }
        progress.update(100);
    }

    /**
     * 逐 block 生成幻灯片；cover 生成标题页，page_break 生成空白分隔页。
     */
    private void buildSlides(XMLSlideShow slideShow, ReportRenderVO report, Color brand,
                             boolean showDataSources) {
        if (report == null || report.getBlocks() == null || report.getBlocks().isEmpty()) {
            createCoverSlide(slideShow, report, brand);
            return;
        }
        for (ReportBlock block : report.getBlocks()) {
            if (block == null || block.getType() == null) {
                continue;
            }
            normalize(block);
            switch (block.getType()) {
                case "cover" -> createCoverSlide(slideShow, report, brand);
                case "page_break" -> slideShow.createSlide();
                case "trend_chart", "bar_chart", "pie_chart", "radar" ->
                        createChartSlide(slideShow, block, brand, showDataSources);
                case "table" -> createTableSlide(slideShow, block, brand, showDataSources);
                default -> createTextSlide(slideShow, block);
            }
        }
    }

    /**
     * 封面页：品牌色装饰条 + 标题 + 副标题 + 日期。
     */
    private void createCoverSlide(XMLSlideShow slideShow, ReportRenderVO report, Color brand) {
        XSLFSlide slide = slideShow.createSlide();

        XSLFAutoShape topBar = slide.createAutoShape();
        topBar.setAnchor(new Rectangle2D.Double(0, 0, SLIDE_WIDTH, 12));
        topBar.setFillColor(brand);
        topBar.setLineColor(brand);

        XSLFAutoShape accent = slide.createAutoShape();
        accent.setAnchor(new Rectangle2D.Double(MARGIN + 8, 150, 88, 6));
        accent.setFillColor(brand);
        accent.setLineColor(brand);

        String title = report != null && report.getTitle() != null ? report.getTitle() : "市场分析报告";
        addText(slide, title, new Rectangle2D.Double(MARGIN + 8, 176, CONTENT_WIDTH - 80, 120),
                38, true, TEXT_COLOR, TextAlign.LEFT);

        CoverConfig cover = report != null ? report.getCoverConfig() : null;
        String subtitle = cover != null && cover.getSubtitle() != null && !cover.getSubtitle().isBlank()
                ? cover.getSubtitle()
                : report != null ? report.getDescription() : null;
        if (subtitle != null && !subtitle.isBlank()) {
            addText(slide, subtitle, new Rectangle2D.Double(MARGIN + 8, 306, CONTENT_WIDTH - 80, 70),
                    20, false, SUBTLE_COLOR, TextAlign.LEFT);
        }

        String date = LocalDate.now().format(COVER_DATE_FORMAT);
        addText(slide, "MarketAI · " + date,
                new Rectangle2D.Double(MARGIN + 8, SLIDE_HEIGHT - 72, CONTENT_WIDTH - 80, 32),
                14, false, brand, TextAlign.LEFT);
    }

    private void createChartSlide(XMLSlideShow slideShow, ReportBlock block, Color brand,
                                  boolean showDataSources) {
        XSLFSlide slide = slideShow.createSlide();
        String title = blockTitle(block, "数据图表");
        addTitle(slide, title, brand);

        if (!hasChartData(block)) {
            addEmptyHint(slide);
            return;
        }
        // 原生图表失败时回退为服务端生成的 PNG
        boolean rendered = plotNativeChart(slideShow, slide, block, title, brand)
                || addChartImage(slideShow, slide, block, brand);
        if (rendered && showDataSources) {
            addDataSourceNote(slide);
        }
    }

    /**
     * 原生 XSLFChart：line/bar/pie/radar。任一步骤异常都返回 false，由调用方回退 PNG。
     */
    private boolean plotNativeChart(XMLSlideShow slideShow, XSLFSlide slide,
                                    ReportBlock block, String title, Color brand) {
        try {
            XSLFChart chart = slideShow.createChart();
            chart.setTitleText(title);
            chart.setTitleOverlay(false);

            switch (block.getType()) {
                case "pie_chart" -> plotPie(chart, block, brand);
                case "radar" -> plotCategorySeries(chart, block, ChartTypes.RADAR, brand);
                case "bar_chart" -> plotCategorySeries(chart, block, ChartTypes.BAR, brand);
                default -> plotCategorySeries(chart, block, ChartTypes.LINE, brand);
            }

            XDDFChartLegend legend = chart.getOrAddLegend();
            legend.setPosition(LegendPosition.BOTTOM);
            slide.addChart(chart, CHART_FRAME_RECT);
            return true;
        } catch (Exception e) {
            log.warn("[PptExporter] 原生图表生成失败，回退为图片, blockType={}, error={}",
                    block.getType(), e.getMessage());
            return false;
        }
    }

    private void plotCategorySeries(XSLFChart chart, ReportBlock block,
                                    ChartTypes chartType, Color brand) {
        boolean radarChart = "radar".equals(block.getType());
        List<String> categories = radarChart
                ? readIndicatorNames(block.getData().get("indicators"))
                : readStringList(block.getData().get("categories"));
        List<Map<String, Object>> seriesList = readMapList(block.getData().get("series"));
        if (categories.isEmpty() || seriesList.isEmpty()) {
            throw new IllegalArgumentException("图表数据为空");
        }

        XDDFCategoryAxis categoryAxis = chart.createCategoryAxis(AxisPosition.BOTTOM);
        XDDFValueAxis valueAxis = chart.createValueAxis(AxisPosition.LEFT);
        XDDFChartData data = chart.createData(chartType, categoryAxis, valueAxis);

        int index = 0;
        for (Map<String, Object> series : seriesList) {
            Object rawValues = radarChart ? series.get("values") : series.get("data");
            Double[] values = alignedValues(rawValues, categories.size());
            XDDFChartData.Series item = data.addSeries(
                    XDDFDataSourcesFactory.fromArray(categories.toArray(String[]::new)),
                    XDDFDataSourcesFactory.fromArray(values));
            item.setTitle(seriesName(series, index));
            applyColor(item, paletteColor(brand, index));
            index++;
        }

        if (data instanceof XDDFBarChartData bar) {
            bar.setBarDirection(BarDirection.COL);
            bar.setBarGrouping(BarGrouping.CLUSTERED);
        }
        if (data instanceof XDDFRadarChartData radar) {
            radar.setStyle(RadarStyle.MARKER);
        }
        chart.plot(data);
    }

    private void plotPie(XSLFChart chart, ReportBlock block, Color brand) {
        List<Map<String, Object>> series = readMapList(block.getData().get("series"));
        if (series.isEmpty()) {
            throw new IllegalArgumentException("饼图数据为空");
        }
        List<String> names = new ArrayList<>();
        Double[] values = new Double[series.size()];
        for (int i = 0; i < series.size(); i++) {
            Map<String, Object> item = series.get(i);
            names.add(value(item.get("name")));
            values[i] = toDouble(item.get("value"));
        }

        XDDFChartData data = chart.createData(ChartTypes.PIE, null, null);
        XDDFChartData.Series item = data.addSeries(
                XDDFDataSourcesFactory.fromArray(names.toArray(String[]::new)),
                XDDFDataSourcesFactory.fromArray(values));
        item.setTitle("占比");
        for (int i = 0; i < values.length; i++) {
            XDDFDataPoint point = item.getDataPoint(i);
            point.setFillProperties(solidFill(paletteColor(brand, i)));
            point.setLineProperties(new XDDFLineProperties(solidFill(Color.WHITE)));
        }
        chart.plot(data);
    }

    private boolean addChartImage(XMLSlideShow slideShow, XSLFSlide slide, ReportBlock block, Color brand) {
        byte[] png = chartImageGenerator.render(block, toHex(brand));
        if (png == null || png.length == 0) {
            addEmptyHint(slide);
            return false;
        }
        XSLFPictureData pictureData = slideShow.addPicture(png, PictureData.PictureType.PNG);
        XSLFPictureShape picture = slide.createPicture(pictureData);
        picture.setAnchor(CHART_RECT);
        return true;
    }

    private void createTableSlide(XMLSlideShow slideShow, ReportBlock block, Color brand,
                                  boolean showDataSources) {
        XSLFSlide slide = slideShow.createSlide();
        addTitle(slide, blockTitle(block, "数据表格"), brand);

        List<String> columns = readStringList(block.getConfig().get("columns"));
        if (columns.isEmpty()) {
            columns = List.of(DEFAULT_TABLE_COLUMNS.split(","));
        }
        List<Map<String, Object>> rows = readMapList(block.getData().get("rows"));
        if (rows.isEmpty()) {
            addEmptyHint(slide);
            return;
        }

        int rowCount = Math.min(rows.size(), MAX_TABLE_ROWS) + 1;
        XSLFTable table = slide.createTable(rowCount, columns.size());
        table.setAnchor(TABLE_RECT);
        double width = TABLE_RECT.getWidth() / columns.size();
        for (int col = 0; col < columns.size(); col++) {
            table.setColumnWidth(col, width);
        }
        for (int col = 0; col < columns.size(); col++) {
            styleCell(table.getCell(0, col), columns.get(col),
                    brand, HEADER_TEXT_COLOR, true, 14);
        }
        for (int rowIndex = 0; rowIndex < rowCount - 1; rowIndex++) {
            Map<String, Object> row = rows.get(rowIndex);
            for (int col = 0; col < columns.size(); col++) {
                XSLFTableCell cell = table.getCell(rowIndex + 1, col);
                styleCell(cell, value(row.get(columns.get(col))),
                        Color.WHITE, TEXT_COLOR, false, 12);
                cell.setBorderColor(org.apache.poi.sl.usermodel.TableCell.BorderEdge.bottom,
                        TABLE_BORDER_COLOR);
            }
        }
        if (rows.size() > MAX_TABLE_ROWS) {
            addText(slide, "仅展示前 " + MAX_TABLE_ROWS + " 行，完整数据请导出 Excel。",
                    new Rectangle2D.Double(MARGIN, SLIDE_HEIGHT - 36, CONTENT_WIDTH / 2, 24),
                    11, false, SUBTLE_COLOR, TextAlign.LEFT);
        }
        if (showDataSources) {
            addDataSourceNote(slide);
        }
    }

    /** 在图表/表格底部追加数据来源脚注。 */
    private void addDataSourceNote(XSLFSlide slide) {
        addText(slide, DATA_SOURCE_NOTE, DATA_SOURCE_RECT, 10, false, SUBTLE_COLOR, TextAlign.RIGHT);
    }

    /**
     * 画像 / 痛点 / 机会 / AI 洞察 / 富文本 / 评分统一放入文本框。
     */
    private void createTextSlide(XMLSlideShow slideShow, ReportBlock block) {
        XSLFSlide slide = slideShow.createSlide();
        addTitle(slide, blockTitle(block, defaultTitle(block.getType())), TEXT_COLOR);

        List<String> lines = textLines(block);
        if (lines.isEmpty()) {
            addEmptyHint(slide);
            return;
        }
        XSLFTextBox box = slide.createTextBox();
        box.setAnchor(BODY_RECT);
        box.clearText();
        box.setVerticalAlignment(VerticalAlignment.TOP);
        for (int i = 0; i < lines.size(); i++) {
            XSLFTextParagraph paragraph = box.addNewTextParagraph();
            XSLFTextRun run = paragraph.addNewTextRun();
            run.setText(lines.get(i));
            run.setFontSize(i == 0 ? 18.0 : 14.0);
            run.setBold(i == 0);
            run.setFontFamily(fontProvider.familyName());
            run.setFontColor(i == 0 ? TEXT_COLOR : SUBTLE_COLOR);
            paragraph.setSpaceAfter(6.0);
        }
    }

    private List<String> textLines(ReportBlock block) {
        List<String> lines = new ArrayList<>();
        switch (block.getType()) {
            case "persona" -> {
                for (Map<String, Object> persona : readMapList(block.getData().get("personas"))) {
                    String name = value(persona.get("name"));
                    String role = value(persona.get("role"));
                    String ageRange = value(persona.get("ageRange"));
                    String headline = name.isBlank() ? "用户画像" : name;
                    if (!role.isBlank()) {
                        headline += " · " + role;
                    }
                    if (!ageRange.isBlank()) {
                        headline += " · " + ageRange;
                    }
                    lines.add(headline);
                    List<String> tags = readStringList(persona.get("tags"));
                    if (!tags.isEmpty()) {
                        lines.add("标签：" + String.join("、", tags));
                    }
                    String quote = value(persona.get("quote"));
                    if (!quote.isBlank()) {
                        lines.add("“" + quote + "”");
                    }
                }
            }
            case "pain_points" -> {
                for (Map<String, Object> item : readMapList(block.getData().get("items"))) {
                    lines.add(value(item.get("title")) + "（严重度 "
                            + (int) toDouble(item.get("severity")) + "/5）");
                    String description = value(item.get("description"));
                    if (!description.isBlank()) {
                        lines.add(description);
                    }
                }
            }
            case "opportunity_grid" -> {
                for (Map<String, Object> item : readMapList(block.getData().get("items"))) {
                    lines.add(value(item.get("title")) + "（影响 "
                            + (int) toDouble(item.get("impact")) + " / 成本 "
                            + (int) toDouble(item.get("effort")) + "）");
                    String description = value(item.get("description"));
                    if (!description.isBlank()) {
                        lines.add(description);
                    }
                }
            }
            case "score" -> {
                Object score = block.getData().get("score");
                lines.add(score != null ? "市场契合度：" + (int) toDouble(score) + " 分"
                        : NO_DATA);
                for (Map<String, Object> item : readMapList(block.getData().get("breakdown"))) {
                    lines.add(value(item.get("name")) + "：" + value(item.get("value")));
                }
            }
            case "ai_insight" -> addPlainLines(lines, value(block.getConfig().get("content")));
            case "rich_text" -> {
                String html = value(block.getConfig().get("html"));
                if (!html.isBlank()) {
                    addPlainLines(lines, Jsoup.parse(html).text());
                }
            }
            default -> lines.add(NO_DATA);
        }
        return lines;
    }

    private void addPlainLines(List<String> lines, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (String line : text.split("\\R")) {
            if (!line.isBlank()) {
                lines.add(line.trim());
            }
        }
    }

    private void addTitle(XSLFSlide slide, String title, Color color) {
        addText(slide, title, TITLE_RECT, 24, true, color, TextAlign.LEFT);
    }

    private void addEmptyHint(XSLFSlide slide) {
        addText(slide, NO_DATA, BODY_RECT, 18, false, SUBTLE_COLOR, TextAlign.CENTER);
    }

    private void addText(XSLFSlide slide, String text, Rectangle2D anchor, double fontSize,
                         boolean bold, Color color, TextAlign align) {
        XSLFTextBox box = slide.createTextBox();
        box.setAnchor(anchor);
        box.setVerticalAlignment(VerticalAlignment.MIDDLE);
        XSLFTextRun run = box.setText(text != null ? text : "");
        run.setFontSize(fontSize);
        run.setBold(bold);
        run.setFontFamily(fontProvider.familyName());
        run.setFontColor(color);
        box.getTextParagraphs().get(0).setTextAlign(align);
    }

    private void styleCell(XSLFTableCell cell, String text, Color fill,
                           Color textColor, boolean bold, int fontSize) {
        cell.setFillColor(fill);
        cell.setVerticalAlignment(VerticalAlignment.MIDDLE);
        XSLFTextRun run = cell.setText(text);
        run.setFontSize((double) fontSize);
        run.setBold(bold);
        run.setFontFamily(fontProvider.familyName());
        run.setFontColor(textColor);
    }

    private void applyColor(XDDFChartData.Series series, Color color) {
        XDDFSolidFillProperties fill = solidFill(color);
        series.setFillProperties(fill);
        series.setLineProperties(new XDDFLineProperties(fill));
    }

    private XDDFSolidFillProperties solidFill(Color color) {
        return new XDDFSolidFillProperties(XDDFColor.from(new byte[]{
                (byte) color.getRed(), (byte) color.getGreen(), (byte) color.getBlue()}));
    }

    private Color paletteColor(Color brand, int index) {
        return index == 0 ? brand : PALETTE[index % PALETTE.length];
    }

    private void normalize(ReportBlock block) {
        if (block.getConfig() == null) {
            block.setConfig(new LinkedHashMap<>());
        }
        if (block.getData() == null) {
            block.setData(new LinkedHashMap<>());
        }
    }

    private boolean hasChartData(ReportBlock block) {
        if ("pie_chart".equals(block.getType())) {
            return !readMapList(block.getData().get("series")).isEmpty();
        }
        if ("radar".equals(block.getType())) {
            return !readIndicatorNames(block.getData().get("indicators")).isEmpty()
                    && !readMapList(block.getData().get("series")).isEmpty();
        }
        return !readStringList(block.getData().get("categories")).isEmpty()
                && !readMapList(block.getData().get("series")).isEmpty();
    }

    private String blockTitle(ReportBlock block, String fallback) {
        String configured = value(block.getConfig().get("title"));
        return configured.isBlank() ? fallback : configured;
    }

    private String defaultTitle(String type) {
        return switch (type) {
            case "persona" -> "用户画像";
            case "pain_points" -> "用户痛点";
            case "opportunity_grid" -> "市场机会";
            case "ai_insight" -> "AI 洞察";
            case "rich_text" -> "分析结论";
            case "score" -> "市场契合度";
            default -> "报告内容";
        };
    }

    private Double[] alignedValues(Object raw, int size) {
        List<Object> values = raw instanceof List<?> list ? new ArrayList<>(list) : List.of();
        Double[] result = new Double[size];
        for (int i = 0; i < size; i++) {
            result[i] = i < values.size() ? toDouble(values.get(i)) : 0d;
        }
        return result;
    }

    private String seriesName(Map<String, Object> series, int index) {
        String name = value(series.get("name"));
        return name.isBlank() ? "系列 " + (index + 1) : name;
    }

    private List<String> readIndicatorNames(Object raw) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> indicator : readMapList(raw)) {
            names.add(value(indicator.get("name")));
        }
        return names;
    }

    private List<Map<String, Object>> readMapList(Object raw) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> normalized = new LinkedHashMap<>();
                    map.forEach((key, val) -> normalized.put(String.valueOf(key), val));
                    result.add(normalized);
                }
            }
        }
        return result;
    }

    private List<String> readStringList(Object raw) {
        List<String> result = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
        }
        return result;
    }

    private String value(Object raw) {
        return raw != null ? String.valueOf(raw) : "";
    }

    private double toDouble(Object raw) {
        if (raw instanceof Number number) {
            return number.doubleValue();
        }
        if (raw instanceof String text) {
            try {
                return Double.parseDouble(text.trim());
            } catch (NumberFormatException ignored) {
                return 0d;
            }
        }
        return 0d;
    }

    /**
     * 解析是否展示数据来源：显式导出选项优先，其次报告设置，缺省视为 true。
     */
    private boolean resolveShowDataSources(ReportRenderVO report, ReportExportOptions options) {
        if (options != null && options.getShowDataSources() != null) {
            return options.getShowDataSources();
        }
        ReportSettings settings = report != null ? report.getSettings() : null;
        Boolean value = settings != null ? settings.getShowDataSources() : null;
        return value == null || value;
    }

    private Color parseBrandColor(CoverConfig cover) {
        String configured = cover != null ? cover.getBrandColor() : null;
        if (configured != null && BRAND_COLOR_PATTERN.matcher(configured).matches()) {
            return new Color(Integer.parseInt(configured.substring(1), 16));
        }
        return new Color(Integer.parseInt(DEFAULT_BRAND_COLOR.substring(1), 16));
    }

    private String toHex(Color color) {
        return String.format("#%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
    }
}
