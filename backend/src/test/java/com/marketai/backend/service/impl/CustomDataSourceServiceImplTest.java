package com.marketai.backend.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.SyncLogger;
import com.marketai.backend.ai.datasource.custom.CsvFileParser;
import com.marketai.backend.ai.datasource.custom.ExcelFileParser;
import com.marketai.backend.ai.datasource.custom.JsonFileParser;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.TrendData;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.TrendDataMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.vo.datasource.CustomParseResultVO;
import com.marketai.backend.vo.datasource.CustomUploadResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 自定义上传服务单元测试。
 * <p>
 * 使用真实的 CSV/JSON 解析器，Mapper 全部 Mock；不启动 Spring 上下文、不访问数据库。
 */
@DisplayName("自定义上传服务")
@ExtendWith(MockitoExtension.class)
class CustomDataSourceServiceImplTest {

    private static final long PROJECT_ID = 10L;
    private static final long OWNER_ID = 1L;
    private static final long SOURCE_ID = 99L;

    @Mock
    private TeamAccessService teamAccessService;

    @Mock
    private DataSourceMapper dataSourceMapper;

    @Mock
    private TrendDataMapper trendDataMapper;

    @Mock
    private SyncLogger syncLogger;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private CustomDataSourceServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new CustomDataSourceServiceImpl(
                teamAccessService,
                dataSourceMapper,
                trendDataMapper,
                objectMapper,
                List.of(new CsvFileParser(), new ExcelFileParser(), new JsonFileParser()),
                syncLogger);
    }

    @Test
    @DisplayName("两行合法数据全部导入")
    @SuppressWarnings("unchecked")
    void shouldImportTwoValidRows() throws Exception {
        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList())).thenReturn(2);

        String csv = "keyword,value,date\n"
                + "AI客服,120,2026-12-01\n"
                + "AI写作,88.5,2026/12/02\n";

        CustomUploadResultVO result = service.upload(
                PROJECT_ID, csvFile(csv), mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isEqualTo(2);
        assertThat(result.getImportedRows()).isEqualTo(2);
        assertThat(result.getSkippedRows()).isZero();
        assertThat(result.getInvalidRows()).isZero();
        assertThat(result.getErrors()).isEmpty();

        ArgumentCaptor<List<TrendData>> captor = ArgumentCaptor.forClass(List.class);
        verify(trendDataMapper).insertIgnoreBatch(captor.capture());
        List<TrendData> inserted = captor.getValue();
        assertThat(inserted).hasSize(2);

        TrendData first = inserted.get(0);
        assertThat(first.getProjectId()).isEqualTo(PROJECT_ID);
        assertThat(first.getKeyword()).isEqualTo("AI客服");
        assertThat(first.getSource()).isEqualTo("custom_upload");
        assertThat(first.getSourceId()).isEqualTo(SOURCE_ID);
        assertThat(first.getMetricType()).isEqualTo("custom_metric");
        assertThat(first.getValue()).isEqualByComparingTo(new BigDecimal("120.00"));
        assertThat(first.getDataDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(first.getConfidence()).isEqualByComparingTo(new BigDecimal("1.00"));
        assertThat(first.getRawData()).contains("AI客服");
        assertThat(first.getCreatedAt()).isNotNull();

        assertThat(inserted.get(1).getDataDate()).isEqualTo(LocalDate.of(2026, 12, 2));
    }

    @Test
    @DisplayName("非法 value 与 date 计入 invalidRows，错误信息带行号")
    void shouldCountInvalidRowsWithRowNumbers() throws Exception {
        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList())).thenReturn(1);

        String csv = "keyword,value,date\n"
                + "AI客服,120,2026-12-01\n"
                + "AI写作,abc,2026-12-02\n"
                + "AI绘画,30,not-a-date\n";

        CustomUploadResultVO result = service.upload(
                PROJECT_ID, csvFile(csv), mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isEqualTo(3);
        assertThat(result.getImportedRows()).isEqualTo(1);
        assertThat(result.getInvalidRows()).isEqualTo(2);
        assertThat(result.getSkippedRows()).isZero();
        assertThat(result.getErrors()).hasSize(2);
        assertThat(result.getErrors()).extracting(CustomUploadResultVO.RowError::getRow)
                .containsExactly(2, 3);
    }

    @Test
    @DisplayName("INSERT IGNORE 跳过的重复行计入 skippedRows")
    void shouldCountSkippedDuplicates() throws Exception {
        stubProjectAndSource();
        // 两行数据但只实际插入 1 行，另一行被唯一索引忽略
        when(trendDataMapper.insertIgnoreBatch(anyList())).thenReturn(1);

        String csv = "keyword,value,date\n"
                + "AI客服,120,2026-12-01\n"
                + "AI客服,120,2026-12-01\n";

        CustomUploadResultVO result = service.upload(
                PROJECT_ID, csvFile(csv), mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isEqualTo(2);
        assertThat(result.getImportedRows()).isEqualTo(1);
        assertThat(result.getSkippedRows()).isEqualTo(1);
        assertThat(result.getInvalidRows()).isZero();
    }

    @Test
    @DisplayName("四舍五入后达到 10^13 的 value 视为非法")
    void shouldRejectValueThatRoundsToLimit() throws Exception {
        stubProjectAndSource();

        String csv = "keyword,value,date\nAI客服,9999999999999.999,2026-12-01\n";

        CustomUploadResultVO result = service.upload(
                PROJECT_ID, csvFile(csv), mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isEqualTo(1);
        assertThat(result.getImportedRows()).isZero();
        assertThat(result.getInvalidRows()).isEqualTo(1);
        verify(trendDataMapper, never()).insertIgnoreBatch(anyList());
    }

    @Test
    @DisplayName("极端指数与超长数值计入 invalidRows，不中断整批导入")
    void shouldCountExtremeNumericValuesAsInvalid() throws Exception {
        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList())).thenReturn(1);

        String csv = "keyword,value,date\n"
                + "A,1e999999999,2026-12-01\n"
                + "B,1e2147483647,2026-12-01\n"
                + "C," + "1".repeat(65) + ",2026-12-01\n"
                + "D,120,2026-12-01\n";

        CustomUploadResultVO result = service.upload(
                PROJECT_ID, csvFile(csv), mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isEqualTo(4);
        assertThat(result.getImportedRows()).isEqualTo(1);
        assertThat(result.getInvalidRows()).isEqualTo(3);
        assertThat(result.getErrors()).hasSize(3);
        assertThat(result.getErrors()).extracting(CustomUploadResultVO.RowError::getRow)
                .containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("严格日期解析：2 月 30 日与非闰年 2 月 29 日计入 invalidRows")
    void shouldRejectInvalidCalendarDates() throws Exception {
        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList())).thenReturn(1);

        String csv = "keyword,value,date\n"
                + "A,1,2026-02-30\n"
                + "B,2,2026-02-29\n"
                + "C,3,2024-02-29\n";

        CustomUploadResultVO result = service.upload(
                PROJECT_ID, csvFile(csv), mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isEqualTo(3);
        assertThat(result.getImportedRows()).isEqualTo(1);
        assertThat(result.getInvalidRows()).isEqualTo(2);
        assertThat(result.getErrors()).extracting(CustomUploadResultVO.RowError::getRow)
                .containsExactly(1, 2);
    }

    @Test
    @DisplayName("损坏的 Excel 文件映射为 6003")
    void shouldMapCorruptExcelTo6003() {
        MultipartFile file = new MockMultipartFile(
                "file", "bad.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "not-an-excel".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.parse(file))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(6003);
    }

    @Test
    @DisplayName("项目不属于当前团队返回 8002")
    void shouldRejectForeignTeamProject() throws Exception {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.upload(
                PROJECT_ID, csvFile("keyword,value,date\nA,1,2026-12-01\n"),
                mapping("keyword", "value", "date")))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(8002);

        verifyNoInteractions(trendDataMapper);
    }

    @Test
    @DisplayName("项目不存在返回 2001")
    void shouldRejectMissingProject() throws Exception {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.PROJECT_NOT_FOUND));

        assertThatThrownBy(() -> service.upload(
                PROJECT_ID, csvFile("keyword,value,date\nA,1,2026-12-01\n"),
                mapping("keyword", "value", "date")))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(2001);

        verifyNoInteractions(trendDataMapper);
    }

    @Test
    @DisplayName("列映射缺少 date 字段返回 6003")
    void shouldRejectMissingMappingField() {
        String mapping = "{\"keyword\":\"keyword\",\"value\":\"value\"}";

        assertThatThrownBy(() -> service.upload(
                PROJECT_ID, csvFile("keyword,value\nA,1\n"), mapping))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(6003);

        verifyNoInteractions(teamAccessService, dataSourceMapper, trendDataMapper);
    }

    @Test
    @DisplayName("custom_upload 数据源不存在返回 6001")
    void shouldRejectMissingCustomUploadSource() throws Exception {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenReturn(Project.builder().id(PROJECT_ID).userId(OWNER_ID).build());
        when(dataSourceMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.upload(
                PROJECT_ID, csvFile("keyword,value,date\nA,1,2026-12-01\n"),
                mapping("keyword", "value", "date")))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(6001);

        verify(trendDataMapper, never()).insertIgnoreBatch(anyList());
    }

    @Test
    @DisplayName("parse 返回列、前 10 行预览与总行数")
    void shouldPreviewFirstTenRows() {
        StringBuilder csv = new StringBuilder("keyword,value,date\n");
        for (int i = 1; i <= 12; i++) {
            csv.append("kw").append(i).append(',').append(i).append(",2026-12-01\n");
        }

        CustomParseResultVO result = service.parse(csvFile(csv.toString()));

        assertThat(result.getFileType()).isEqualTo("csv");
        assertThat(result.getColumns()).containsExactly("keyword", "value", "date");
        assertThat(result.getTotalRows()).isEqualTo(12);
        assertThat(result.getPreview()).hasSize(10);
        assertThat(result.getPreview().get(0)).containsEntry("keyword", "kw1");
    }

    @Test
    @DisplayName("parse 支持 JSON 文件")
    void shouldParseJsonFile() {
        String json = "[{\"keyword\":\"AI客服\",\"value\":120,\"date\":\"2026-12-01\"}]";
        MultipartFile file = new MockMultipartFile(
                "file", "demo.json", "application/json", json.getBytes(StandardCharsets.UTF_8));

        CustomParseResultVO result = service.parse(file);

        assertThat(result.getFileType()).isEqualTo("json");
        assertThat(result.getColumns()).containsExactly("keyword", "value", "date");
        assertThat(result.getTotalRows()).isEqualTo(1);
        assertThat(result.getPreview()).hasSize(1);
    }

    @Test
    @DisplayName("不支持的扩展名返回 6003")
    void shouldRejectUnsupportedExtension() {
        MultipartFile file = new MockMultipartFile(
                "file", "demo.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.parse(file))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(6003);
    }

    @Test
    @DisplayName("全部导入成功时写入 success 同步日志")
    void shouldWriteSuccessSyncLog() throws Exception {
        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList())).thenReturn(2);
        SyncLogger.SyncContext ctx = syncContext();
        when(syncLogger.start(SOURCE_ID, PROJECT_ID, "manual")).thenReturn(ctx);

        service.upload(PROJECT_ID,
                csvFile("keyword,value,date\nA,1,2026-12-01\nB,2,2026-12-02\n"),
                mapping("keyword", "value", "date"));

        verify(syncLogger).start(SOURCE_ID, PROJECT_ID, "manual");
        verify(syncLogger).finish(ctx, 2, "success", null);
    }

    @Test
    @DisplayName("部分行非法时写入 partial 同步日志")
    void shouldWritePartialSyncLogForInvalidRows() throws Exception {
        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList())).thenReturn(1);
        SyncLogger.SyncContext ctx = syncContext();
        when(syncLogger.start(SOURCE_ID, PROJECT_ID, "manual")).thenReturn(ctx);

        service.upload(PROJECT_ID,
                csvFile("keyword,value,date\nA,1,2026-12-01\nB,abc,2026-12-02\n"),
                mapping("keyword", "value", "date"));

        verify(syncLogger).finish(ctx, 1, "partial", "value 不是有效数字或超出范围");
    }

    @Test
    @DisplayName("重复行被跳过时写入 partial 同步日志")
    void shouldWritePartialSyncLogForSkippedRows() throws Exception {
        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList())).thenReturn(1);
        SyncLogger.SyncContext ctx = syncContext();
        when(syncLogger.start(SOURCE_ID, PROJECT_ID, "manual")).thenReturn(ctx);

        service.upload(PROJECT_ID,
                csvFile("keyword,value,date\nA,1,2026-12-01\nA,1,2026-12-01\n"),
                mapping("keyword", "value", "date"));

        verify(syncLogger).finish(ctx, 1, "partial", "1 行重复被跳过");
    }

    @Test
    @DisplayName("全部行非法时写入 failed 同步日志")
    void shouldWriteFailedSyncLogWhenAllRowsInvalid() throws Exception {
        stubProjectAndSource();
        SyncLogger.SyncContext ctx = syncContext();
        when(syncLogger.start(SOURCE_ID, PROJECT_ID, "manual")).thenReturn(ctx);

        service.upload(PROJECT_ID,
                csvFile("keyword,value,date\nA,abc,2026-12-01\nB,30,not-a-date\n"),
                mapping("keyword", "value", "date"));

        verify(syncLogger).finish(ctx, 0, "failed", "value 不是有效数字或超出范围");
    }

    @Test
    @DisplayName("空文件写入 0 条记录的 success 同步日志")
    void shouldWriteSuccessSyncLogForEmptyFile() throws Exception {
        stubProjectAndSource();
        SyncLogger.SyncContext ctx = syncContext();
        when(syncLogger.start(SOURCE_ID, PROJECT_ID, "manual")).thenReturn(ctx);

        CustomUploadResultVO result = service.upload(PROJECT_ID,
                csvFile("keyword,value,date\n"), mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isZero();
        verify(syncLogger).finish(ctx, 0, "success", null);
    }

    @Test
    @DisplayName("列映射校验失败时不写同步日志")
    void shouldNotWriteSyncLogWhenMappingInvalid() throws Exception {
        stubProjectAndSource();

        assertThatThrownBy(() -> service.upload(
                PROJECT_ID, csvFile("keyword,value,date\nA,1,2026-12-01\n"),
                mapping("keyword", "value", "missing")))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(6003);

        verifyNoInteractions(syncLogger);
    }

    private SyncLogger.SyncContext syncContext() {
        return new SyncLogger.SyncContext(SOURCE_ID, PROJECT_ID, "manual", LocalDateTime.now());
    }

    private void stubProjectAndSource() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenReturn(Project.builder().id(PROJECT_ID).userId(OWNER_ID).build());
        when(dataSourceMapper.selectOne(any()))
                .thenReturn(DataSourceInfo.builder()
                        .id(SOURCE_ID)
                        .code("custom_upload")
                        .enabled(false)
                        .build());
    }

    private MultipartFile csvFile(String content) {
        return new MockMultipartFile(
                "file", "data.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8));
    }

    private String mapping(String keyword, String value, String date) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "keyword", keyword,
                "value", value,
                "date", date));
    }
}
