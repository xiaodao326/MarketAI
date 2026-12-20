package com.marketai.backend.ai.datasource.crawler;

import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("CsvTrendParser 单元测试")
class CsvTrendParserTest {

    private final CsvTrendParser parser = new CsvTrendParser();

    @Test
    @DisplayName("解析带 BOM、引号和多日期格式的标准 CSV")
    void parse_validCsvWithBom() throws Exception {
        String csv = "\uFEFFkeyword,metric_type,value,data_date,confidence\n"
                + "\"AI,客服\",search_volume,12500.5,2026-05-01,0.95\n"
                + "智能营销,social_mentions,\"3,400\",2026/05/02,1.0\n"
                + "SaaS,,500,2026-5-3,\n";

        CsvTrendParser.ParseResult res = parser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), 10L, 9L);

        assertThat(res.skippedCount()).isZero();
        assertThat(res.warnings()).isEmpty();
        assertThat(res.points()).hasSize(3);

        TrendDataPoint first = res.points().get(0);
        assertThat(first.getProjectId()).isEqualTo(10L);
        assertThat(first.getSourceId()).isEqualTo(9L);
        assertThat(first.getKeyword()).isEqualTo("AI,客服");
        assertThat(first.getSource()).isEqualTo("custom_upload");
        assertThat(first.getMetricType()).isEqualTo("search_volume");
        assertThat(first.getValue()).isEqualByComparingTo("12500.5");
        assertThat(first.getDataDate()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(first.getConfidence()).isEqualByComparingTo("0.95");

        assertThat(res.points().get(1).getValue()).isEqualByComparingTo("3400");
        assertThat(res.points().get(2).getMetricType()).isEqualTo("search_volume");
    }

    @Test
    @DisplayName("异常行跳过并记录警告, 有效行正常返回")
    void parse_skipsInvalidRowsWithWarnings() throws Exception {
        String csv = "keyword,metric_type,value,data_date\n"
                + "有效词,search_volume,100,2026-05-01\n"
                + "非法指标,bad_metric,100,2026-05-01\n"
                + "非法数值,search_volume,abc,2026-05-01\n"
                + "非法日期,search_volume,100,not-a-date\n";

        CsvTrendParser.ParseResult res = parser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), 1L, 2L);

        assertThat(res.points()).hasSize(1);
        assertThat(res.skippedCount()).isEqualTo(3);
        assertThat(res.warnings()).hasSize(3);
    }

    @Test
    @DisplayName("生成的示例模板可直接被解析通过")
    void sampleTemplate_roundTripsCleanly() throws Exception {
        String tpl = parser.sampleTemplate();
        CsvTrendParser.ParseResult res = parser.parse(
                new ByteArrayInputStream(tpl.getBytes(StandardCharsets.UTF_8)), 1L, 9L);

        assertThat(res.points()).hasSize(3);
        assertThat(res.skippedCount()).isZero();
        assertThat(res.warnings()).isEmpty();
    }
}
