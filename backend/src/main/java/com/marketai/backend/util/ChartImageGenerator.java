package com.marketai.backend.util;

import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.service.export.ReportFontProvider;
import lombok.extern.slf4j.Slf4j;
import org.jfree.chart.ChartFactory;
import org.jfree.chart.ChartUtils;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.plot.CategoryPlot;
import org.jfree.chart.plot.PiePlot;
import org.jfree.chart.plot.SpiderWebPlot;
import org.jfree.chart.renderer.category.BarRenderer;
import org.jfree.chart.renderer.category.LineAndShapeRenderer;
import org.jfree.chart.renderer.category.StandardBarPainter;
import org.jfree.chart.title.LegendTitle;
import org.jfree.chart.util.TableOrder;
import org.jfree.data.category.DefaultCategoryDataset;
import org.jfree.data.general.DefaultPieDataset;
import org.springframework.stereotype.Component;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 服务端图表生成器：把已解析的 block.data 渲染为 PNG，供 PDF / PPT 内嵌。
 * 统一使用报告字体绘制中文，宽度 800、高度 450；无有效数据时返回 null。
 */
@Slf4j
@Component
public class ChartImageGenerator {

    private static final int WIDTH = 800;
    private static final int HEIGHT = 450;

    private static final String DEFAULT_BRAND_COLOR = "#6366F1";

    /** 与前端 ReportChart 一致的系列色板 */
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
    private static final Color GRID_COLOR = new Color(0xE4, 0xE4, 0xE7);

    private final ReportFontProvider fontProvider;

    public ChartImageGenerator(ReportFontProvider fontProvider) {
        this.fontProvider = fontProvider;
    }

    /**
     * 按 block 类型生成 PNG；不支持的类型或数据为空时返回 null。
     */
    public byte[] render(ReportBlock block, String brandColor) {
        if (block == null || block.getType() == null) {
            return null;
        }
        try {
            return switch (block.getType()) {
                case "trend_chart" -> renderLine(block, brandColor);
                case "bar_chart" -> renderBar(block, brandColor);
                case "pie_chart" -> renderPie(block, brandColor);
                case "radar" -> renderRadar(block, brandColor);
                default -> null;
            };
        } catch (Exception e) {
            // 单个图表失败不影响整份报告，模板会显示“暂无图表”；
            // 但缺失 AWT/fontconfig 等环境问题必须留下 ERROR 日志，避免静默导出无图报告
            log.error("[ChartImageGenerator] 图表生成失败, blockId={}, type={}",
                    block.getId(), block.getType(), e);
            return null;
        }
    }

    private byte[] renderLine(ReportBlock block, String brandColor) throws IOException {
        DefaultCategoryDataset dataset = categoryDataset(block.getData());
        if (dataset == null) {
            return null;
        }
        JFreeChart chart = ChartFactory.createLineChart(null, null, null, dataset);
        decorateCategoryChart(chart);
        CategoryPlot plot = chart.getCategoryPlot();
        LineAndShapeRenderer renderer = (LineAndShapeRenderer) plot.getRenderer();
        renderer.setDefaultShapesVisible(true);
        renderer.setDefaultShapesFilled(true);
        for (int i = 0; i < dataset.getRowCount(); i++) {
            renderer.setSeriesPaint(i, seriesColor(i, brandColor));
            renderer.setSeriesStroke(i, new BasicStroke(2.2f));
        }
        decorateLegend(chart);
        return toPng(chart);
    }

    private byte[] renderBar(ReportBlock block, String brandColor) throws IOException {
        DefaultCategoryDataset dataset = categoryDataset(block.getData());
        if (dataset == null) {
            return null;
        }
        JFreeChart chart = ChartFactory.createBarChart(null, null, null, dataset);
        decorateCategoryChart(chart);
        BarRenderer renderer = (BarRenderer) chart.getCategoryPlot().getRenderer();
        renderer.setBarPainter(new StandardBarPainter());
        renderer.setMaximumBarWidth(0.12);
        for (int i = 0; i < dataset.getRowCount(); i++) {
            renderer.setSeriesPaint(i, seriesColor(i, brandColor));
        }
        decorateLegend(chart);
        return toPng(chart);
    }

    private byte[] renderPie(ReportBlock block, String brandColor) throws IOException {
        List<Map<String, Object>> items = records(block.getData() != null
                ? block.getData().get("series") : null);
        DefaultPieDataset<String> dataset = new DefaultPieDataset<>();
        for (Map<String, Object> item : items) {
            String name = text(item.get("name"));
            double value = number(item.get("value"), 0);
            if (!name.isEmpty() && value > 0) {
                dataset.setValue(name, value);
            }
        }
        if (dataset.getItemCount() == 0) {
            return null;
        }

        JFreeChart chart = ChartFactory.createPieChart(null, dataset);
        chart.setBackgroundPaint(Color.WHITE);
        PiePlot<?> plot = (PiePlot<?>) chart.getPlot();
        plot.setBackgroundPaint(Color.WHITE);
        plot.setOutlineVisible(false);
        plot.setLabelFont(awtFont(12f));
        plot.setLabelPaint(TEXT_COLOR);
        plot.setSimpleLabels(true);
        List<String> keys = dataset.getKeys();
        for (int i = 0; i < keys.size(); i++) {
            plot.setSectionPaint(keys.get(i), seriesColor(i, brandColor));
        }
        decorateLegend(chart);
        return toPng(chart);
    }

    private byte[] renderRadar(ReportBlock block, String brandColor) throws IOException {
        List<Map<String, Object>> indicators = records(block.getData() != null
                ? block.getData().get("indicators") : null);
        List<Map<String, Object>> series = records(block.getData() != null
                ? block.getData().get("series") : null);
        if (indicators.isEmpty() || series.isEmpty()) {
            return null;
        }

        DefaultCategoryDataset dataset = new DefaultCategoryDataset();
        double max = 100;
        for (Map<String, Object> indicator : indicators) {
            max = Math.max(max, number(indicator.get("max"), 100));
        }
        for (int i = 0; i < series.size(); i++) {
            Map<String, Object> item = series.get(i);
            String name = text(item.get("name"));
            if (name.isEmpty()) {
                name = "系列" + (i + 1);
            }
            List<?> values = item.get("values") instanceof List<?> list ? list : List.of();
            for (int j = 0; j < indicators.size(); j++) {
                String axis = text(indicators.get(j).get("name"));
                double value = j < values.size() ? number(values.get(j), 0) : 0;
                dataset.addValue(value, name, axis);
            }
        }
        if (dataset.getRowCount() == 0 || dataset.getColumnCount() == 0) {
            return null;
        }

        SpiderWebPlot plot = new SpiderWebPlot(dataset, TableOrder.BY_ROW);
        plot.setMaxValue(max);
        plot.setWebFilled(true);
        plot.setWebFillAlpha(0.22f);
        plot.setLabelFont(awtFont(12f));
        plot.setLabelPaint(TEXT_COLOR);
        plot.setAxisLinePaint(GRID_COLOR);
        for (int i = 0; i < dataset.getRowCount(); i++) {
            plot.setSeriesPaint(i, seriesColor(i, brandColor));
            plot.setSeriesOutlinePaint(i, seriesColor(i, brandColor));
            plot.setSeriesOutlineStroke(i, new BasicStroke(2f));
        }

        JFreeChart chart = new JFreeChart(null, JFreeChart.DEFAULT_TITLE_FONT, plot, true);
        chart.setBackgroundPaint(Color.WHITE);
        decorateLegend(chart);
        return toPng(chart);
    }

    private DefaultCategoryDataset categoryDataset(Map<String, Object> data) {
        List<String> categories = strings(data != null ? data.get("categories") : null);
        List<Map<String, Object>> seriesList = records(data != null ? data.get("series") : null);
        DefaultCategoryDataset dataset = new DefaultCategoryDataset();
        for (int i = 0; i < seriesList.size(); i++) {
            Map<String, Object> series = seriesList.get(i);
            String name = text(series.get("name"));
            if (name.isEmpty()) {
                name = "系列" + (i + 1);
            }
            List<?> values = series.get("data") instanceof List<?> list ? list : List.of();
            for (int j = 0; j < categories.size(); j++) {
                double value = j < values.size() ? number(values.get(j), 0) : 0;
                dataset.addValue(value, name, categories.get(j));
            }
        }
        if (dataset.getRowCount() == 0 || dataset.getColumnCount() == 0) {
            return null;
        }
        return dataset;
    }

    /** 分类图通用样式：白底、浅色网格、中文坐标轴 */
    private void decorateCategoryChart(JFreeChart chart) {
        chart.setBackgroundPaint(Color.WHITE);
        CategoryPlot plot = chart.getCategoryPlot();
        plot.setBackgroundPaint(Color.WHITE);
        plot.setOutlineVisible(false);
        plot.setDomainGridlinePaint(GRID_COLOR);
        plot.setRangeGridlinePaint(GRID_COLOR);
        plot.getDomainAxis().setTickLabelFont(awtFont(11f));
        plot.getDomainAxis().setTickLabelPaint(TEXT_COLOR);
        plot.getDomainAxis().setLabelFont(awtFont(12f));
        plot.getRangeAxis().setTickLabelFont(awtFont(11f));
        plot.getRangeAxis().setTickLabelPaint(TEXT_COLOR);
        plot.getRangeAxis().setLabelFont(awtFont(12f));
    }

    private void decorateLegend(JFreeChart chart) {
        LegendTitle legend = chart.getLegend();
        if (legend != null) {
            legend.setItemFont(awtFont(11f));
        }
    }

    private byte[] toPng(JFreeChart chart) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ChartUtils.writeChartAsPNG(out, chart, WIDTH, HEIGHT);
            return out.toByteArray();
        }
    }

    private Color seriesColor(int index, String brandColor) {
        if (index == 0 && brandColor != null && !brandColor.isBlank()) {
            return parseColor(brandColor, PALETTE[0]);
        }
        return PALETTE[index % PALETTE.length];
    }

    private Color parseColor(String value, Color fallback) {
        try {
            return Color.decode(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private Font awtFont(float size) {
        return fontProvider.awtFont(size);
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String text && !text.isBlank()) {
                result.add(text);
            }
        }
        return result;
    }

    private static List<Map<String, Object>> records(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> typed = (Map<String, Object>) map;
                result.add(typed);
            }
        }
        return result;
    }

    private static String text(Object value) {
        return value instanceof String text ? text.trim() : "";
    }

    private static double number(Object value, double fallback) {
        return value instanceof Number number ? number.doubleValue() : fallback;
    }
}
