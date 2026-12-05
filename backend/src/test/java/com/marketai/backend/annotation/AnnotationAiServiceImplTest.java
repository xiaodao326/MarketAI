package com.marketai.backend.annotation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.llm.LLMFactory;
import com.marketai.backend.ai.llm.LLMProvider;
import com.marketai.backend.ai.llm.dto.ChatRequest;
import com.marketai.backend.annotation.dto.AnnotationAiResult;
import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.annotation.entity.AnnotationComment;
import com.marketai.backend.annotation.event.AnnotationEvent;
import com.marketai.backend.annotation.event.AnnotationEventPublisher;
import com.marketai.backend.annotation.mapper.AnnotationCommentMapper;
import com.marketai.backend.annotation.mapper.AnnotationMapper;
import com.marketai.backend.annotation.service.AnnotationAccessService;
import com.marketai.backend.annotation.service.AnnotationCommentService;
import com.marketai.backend.annotation.service.AnnotationService;
import com.marketai.backend.annotation.service.impl.AnnotationAiServiceImpl;
import com.marketai.backend.annotation.support.AnnotationBlockSupport;
import com.marketai.backend.annotation.support.AnnotationSuggestionCache;
import com.marketai.backend.annotation.support.CachedSuggestion;
import com.marketai.backend.annotation.vo.AiSuggestionVO;
import com.marketai.backend.annotation.vo.AnnotationCommentVO;
import com.marketai.backend.annotation.vo.AnnotationVO;
import com.marketai.backend.annotation.vo.ApplySuggestionVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.ReportVersion;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.ReportVersionMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.service.report.ReportBlockValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 批注 AI 服务单元测试：手动建议、自动共识触发、Redis 锁与 7018。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("批注 AI 服务")
class AnnotationAiServiceImplTest {

    private static final Long ANNOTATION_ID = 700L;
    private static final Long REPORT_ID = 900L;
    private static final Long TEAM_ID = 10L;
    private static final Long USER_ID = 1L;
    private static final Long OTHER_USER_ID = 2L;
    private static final Long COMMENT_ID = 800L;

    @Mock
    private AnnotationAccessService annotationAccessService;

    @Mock
    private ReportMapper reportMapper;

    @Mock
    private AnnotationCommentMapper commentMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private ReportBlockValidator blockValidator;

    @Mock
    private AnnotationBlockSupport blockSupport;

    @Mock
    private AnnotationSuggestionCache suggestionCache;

    @Mock
    private AnnotationCommentService annotationCommentService;

    @Mock
    private LLMFactory llmFactory;

    @Mock
    private LLMProvider provider;

    @Mock
    private AnnotationMapper annotationMapper;

    @Mock
    private ReportVersionMapper reportVersionMapper;

    @Mock
    private AnnotationService annotationService;

    @Mock
    private AnnotationEventPublisher eventPublisher;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private AnnotationAiServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AnnotationAiServiceImpl(annotationAccessService, reportMapper, commentMapper,
                userMapper, blockValidator, blockSupport, suggestionCache, annotationCommentService,
                llmFactory, objectMapper, annotationMapper, reportVersionMapper, annotationService,
                eventPublisher);
    }

    @Test
    @DisplayName("手动建议调用 LLM 并插入 AI 评论、写入缓存")
    void suggestCallsLlmAndInsertsAiComment() {
        stubManualContext();
        when(commentMapper.selectList(any())).thenReturn(List.of(
                comment(COMMENT_ID, USER_ID, "我觉得这段需要补充数据", false),
                comment(COMMENT_ID + 1, OTHER_USER_ID, "同意，建议补充市场规模", false)));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(USER_ID, "张三"), user(OTHER_USER_ID, "李四")));
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(AnnotationAiResult.class)))
                .thenReturn(result(true, "讨论已达成共识", "建议补充市场规模数据", "<p>补充后的正文</p>"));
        AnnotationCommentVO aiComment = AnnotationCommentVO.builder()
                .id(COMMENT_ID + 2)
                .annotationId(ANNOTATION_ID)
                .content("建议补充市场规模数据")
                .aiGenerated(true)
                .build();
        when(annotationCommentService.createAiComment(USER_ID, ANNOTATION_ID, "建议补充市场规模数据"))
                .thenReturn(aiComment);

        AiSuggestionVO vo = service.suggest(USER_ID, ANNOTATION_ID);

        assertThat(vo.getSuggestion()).isEqualTo("建议补充市场规模数据");
        assertThat(vo.getModifiedBlockContent()).isEqualTo("<p>补充后的正文</p>");
        assertThat(vo.getComment()).isSameAs(aiComment);

        // Prompt 应包含报告标题、选中文本与讨论内容
        ArgumentCaptor<ChatRequest> requestCaptor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(provider).chatStructured(requestCaptor.capture(), eq(AnnotationAiResult.class));
        String prompt = requestCaptor.getValue().getMessages().get(1).getContent();
        assertThat(prompt).contains("季度报告").contains("选中的一句话")
                .contains("补充数据").contains("市场规模");

        ArgumentCaptor<CachedSuggestion> cacheCaptor = ArgumentCaptor.forClass(CachedSuggestion.class);
        verify(suggestionCache).save(eq(ANNOTATION_ID), cacheCaptor.capture());
        assertThat(cacheCaptor.getValue().getSuggestion()).isEqualTo("建议补充市场规模数据");
        assertThat(cacheCaptor.getValue().getModifiedBlockContent()).isEqualTo("<p>补充后的正文</p>");
        assertThat(cacheCaptor.getValue().getBlockId()).isEqualTo("block-a");
        assertThat(cacheCaptor.getValue().getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("缓存写入失败仍返回建议与 AI 评论且不重复插入")
    void suggestCacheFailureStillReturnsSuggestion() {
        stubManualContext();
        when(commentMapper.selectList(any())).thenReturn(List.of());
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(AnnotationAiResult.class)))
                .thenReturn(result(true, "已达成共识", "建议补充数据", "<p>补充后的正文</p>"));
        AnnotationCommentVO aiComment = AnnotationCommentVO.builder()
                .id(COMMENT_ID + 2)
                .annotationId(ANNOTATION_ID)
                .content("建议补充数据")
                .aiGenerated(true)
                .build();
        when(annotationCommentService.createAiComment(USER_ID, ANNOTATION_ID, "建议补充数据"))
                .thenReturn(aiComment);
        doThrow(new RuntimeException("Redis 连接失败"))
                .when(suggestionCache).save(eq(ANNOTATION_ID), any(CachedSuggestion.class));

        AiSuggestionVO vo = service.suggest(USER_ID, ANNOTATION_ID);

        assertThat(vo.getSuggestion()).isEqualTo("建议补充数据");
        assertThat(vo.getModifiedBlockContent()).isEqualTo("<p>补充后的正文</p>");
        assertThat(vo.getComment()).isSameAs(aiComment);
        // 缓存失败不应触发重试或二次插入 AI 评论
        verify(annotationCommentService).createAiComment(USER_ID, ANNOTATION_ID, "建议补充数据");
    }

    @Test
    @DisplayName("viewer 不能生成 AI 建议，返回 8004")
    void suggestRejectsViewer() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> service.suggest(USER_ID, ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8004));
        verifyNoInteractions(llmFactory, provider, suggestionCache, annotationCommentService);
    }

    @Test
    @DisplayName("LLM 调用失败返回 7018")
    void suggestLlmFailureReturns7018() {
        stubManualContext();
        when(commentMapper.selectList(any())).thenReturn(List.of());
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(AnnotationAiResult.class)))
                .thenThrow(new RuntimeException("LLM 超时"));

        assertThatThrownBy(() -> service.suggest(USER_ID, ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(7018));
        verify(annotationCommentService, never()).createAiComment(any(), any(), any());
        verify(suggestionCache, never()).save(any(), any());
    }

    @Test
    @DisplayName("LLM 返回空白建议返回 7018")
    void suggestBlankSuggestionReturns7018() {
        stubManualContext();
        when(commentMapper.selectList(any())).thenReturn(List.of());
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(AnnotationAiResult.class)))
                .thenReturn(result(false, "无", "   ", "<p>正文</p>"));

        assertThatThrownBy(() -> service.suggest(USER_ID, ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(7018));
        verify(annotationCommentService, never()).createAiComment(any(), any(), any());
        verify(suggestionCache, never()).save(any(), any());
    }

    @Test
    @DisplayName("评论不足 3 条时不触发自动分析")
    void autoSkipsWhenFewerThanThreeComments() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        when(commentMapper.selectList(any())).thenReturn(List.of(
                comment(COMMENT_ID, USER_ID, "第一条", false),
                comment(COMMENT_ID + 1, OTHER_USER_ID, "第二条", false)));

        service.handleCommentCreated(ANNOTATION_ID);

        verifyNoInteractions(suggestionCache, llmFactory, provider, annotationCommentService);
    }

    @Test
    @DisplayName("最后一条是 AI 评论时不重复触发")
    void autoSkipsWhenLastCommentIsAi() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        when(commentMapper.selectList(any())).thenReturn(List.of(
                comment(COMMENT_ID, USER_ID, "第一条", false),
                comment(COMMENT_ID + 1, OTHER_USER_ID, "第二条", false),
                comment(COMMENT_ID + 2, USER_ID, "AI 建议", true)));

        service.handleCommentCreated(ANNOTATION_ID);

        verifyNoInteractions(suggestionCache, llmFactory, provider, annotationCommentService);
    }

    @Test
    @DisplayName("共识为 false 时不插入 AI 评论但仍释放锁")
    void autoInsertsOnlyWhenConsensusTrue() {
        stubAutoContext(List.of(
                comment(COMMENT_ID, USER_ID, "第一条", false),
                comment(COMMENT_ID + 1, OTHER_USER_ID, "第二条", false),
                comment(COMMENT_ID + 2, USER_ID, "第三条", false)));
        when(suggestionCache.tryLock(ANNOTATION_ID)).thenReturn(true);
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(AnnotationAiResult.class)))
                .thenReturn(result(false, "仍有分歧", "建议再看看", "<p>正文</p>"));

        service.handleCommentCreated(ANNOTATION_ID);

        verify(annotationCommentService, never()).createAiComment(any(), any(), any());
        verify(suggestionCache, never()).save(any(), any());
        verify(suggestionCache).releaseLock(ANNOTATION_ID);
    }

    @Test
    @DisplayName("共识为 true 时以批注作者身份插入 AI 评论并缓存")
    void autoInsertsAiCommentWhenConsensusTrue() {
        stubAutoContext(List.of(
                comment(COMMENT_ID, USER_ID, "第一条", false),
                comment(COMMENT_ID + 1, OTHER_USER_ID, "第二条", false),
                comment(COMMENT_ID + 2, OTHER_USER_ID, "第三条", false)));
        when(suggestionCache.tryLock(ANNOTATION_ID)).thenReturn(true);
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(AnnotationAiResult.class)))
                .thenReturn(result(true, "已达成共识", "统一修改为结论先行", "<p>结论先行</p>"));

        service.handleCommentCreated(ANNOTATION_ID);

        // 自动评论的 user_id 取批注作者，而不是最新评论作者
        verify(annotationCommentService).createAiComment(USER_ID, ANNOTATION_ID, "统一修改为结论先行");
        ArgumentCaptor<CachedSuggestion> cacheCaptor = ArgumentCaptor.forClass(CachedSuggestion.class);
        verify(suggestionCache).save(eq(ANNOTATION_ID), cacheCaptor.capture());
        assertThat(cacheCaptor.getValue().getModifiedBlockContent()).isEqualTo("<p>结论先行</p>");
        verify(suggestionCache).releaseLock(ANNOTATION_ID);
    }

    @Test
    @DisplayName("未获取到 Redis 锁时跳过分析")
    void autoLockPreventsDuplicateAiComments() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        when(commentMapper.selectList(any())).thenReturn(List.of(
                comment(COMMENT_ID, USER_ID, "第一条", false),
                comment(COMMENT_ID + 1, OTHER_USER_ID, "第二条", false),
                comment(COMMENT_ID + 2, USER_ID, "第三条", false)));
        when(suggestionCache.tryLock(ANNOTATION_ID)).thenReturn(false);

        service.handleCommentCreated(ANNOTATION_ID);

        verify(provider, never()).chatStructured(any(ChatRequest.class), any());
        verify(suggestionCache, never()).releaseLock(ANNOTATION_ID);
        verify(annotationCommentService, never()).createAiComment(any(), any(), any());
    }

    @Test
    @DisplayName("自动分析失败只记日志并释放锁")
    void autoReleasesLockOnFailure() {
        stubAutoContext(List.of(
                comment(COMMENT_ID, USER_ID, "第一条", false),
                comment(COMMENT_ID + 1, OTHER_USER_ID, "第二条", false),
                comment(COMMENT_ID + 2, USER_ID, "第三条", false)));
        when(suggestionCache.tryLock(ANNOTATION_ID)).thenReturn(true);
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(AnnotationAiResult.class)))
                .thenThrow(new RuntimeException("LLM 不可用"));

        assertThatCode(() -> service.handleCommentCreated(ANNOTATION_ID)).doesNotThrowAnyException();

        verify(suggestionCache).releaseLock(ANNOTATION_ID);
        verify(annotationCommentService, never()).createAiComment(any(), any(), any());
    }

    @Test
    @DisplayName("应用 rich_text 建议时净化脚本并递增报告版本")
    @SuppressWarnings("unchecked")
    void applyRichTextSanitizesHtmlAndBumpsVersion() {
        ReportBlock block = richTextBlock("<p>旧内容</p>");
        stubApplySuccess(block, cached("<script>x</script><p>新内容</p>", "block-a"));

        ApplySuggestionVO vo = service.apply(USER_ID, ANNOTATION_ID);

        // AI 输出按不可信 HTML 处理：脚本标签必须被清除
        ArgumentCaptor<List<ReportBlock>> blocksCaptor = ArgumentCaptor.forClass(List.class);
        verify(blockValidator).writeBlocks(blocksCaptor.capture());
        Object html = blocksCaptor.getValue().get(0).getConfig().get("html");
        assertThat(String.valueOf(html)).doesNotContain("<script").contains("新内容");

        ArgumentCaptor<Report> reportCaptor = ArgumentCaptor.forClass(Report.class);
        verify(reportMapper).updateById(reportCaptor.capture());
        assertThat(reportCaptor.getValue().getVersion()).isEqualTo(4);
        assertThat(reportCaptor.getValue().getBlocks()).isEqualTo("NEW_BLOCKS");
        assertThat(vo.getBlockId()).isEqualTo("block-a");
        assertThat(vo.getVersion()).isEqualTo(4);
        assertThat(vo.getAnnotation().getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("应用 ai_insight 建议时替换纯文本 content")
    @SuppressWarnings("unchecked")
    void applyAiInsightReplacesContent() {
        ReportBlock block = aiInsightBlock("旧结论");
        stubApplySuccess(block, cached("新的洞察结论", "block-a"));

        service.apply(USER_ID, ANNOTATION_ID);

        ArgumentCaptor<List<ReportBlock>> blocksCaptor = ArgumentCaptor.forClass(List.class);
        verify(blockValidator).writeBlocks(blocksCaptor.capture());
        Map<String, Object> config = blocksCaptor.getValue().get(0).getConfig();
        assertThat(config.get("content")).isEqualTo("新的洞察结论");
        assertThat(config).doesNotContainKey("html");
    }

    @Test
    @DisplayName("不支持的 block 类型返回 7019")
    void applyUnsupportedBlockReturns7019() {
        ReportBlock block = ReportBlock.builder()
                .id("block-a")
                .type("table")
                .order(0)
                .config(new LinkedHashMap<>())
                .build();
        stubApplyBase(block, cached("表格内容", "block-a"));

        assertApplyCode(7019);

        verify(reportMapper, never()).updateById(any());
        verify(reportVersionMapper, never()).insert(any());
        verify(suggestionCache, never()).evict(any());
    }

    @Test
    @DisplayName("缓存缺失、内容为空或 blockId 不一致返回 7017")
    void applyWithoutCacheReturns7017() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());

        when(suggestionCache.get(ANNOTATION_ID)).thenReturn(null);
        assertApplyCode(7017);

        when(suggestionCache.get(ANNOTATION_ID)).thenReturn(cached("   ", "block-a"));
        assertApplyCode(7017);

        when(suggestionCache.get(ANNOTATION_ID)).thenReturn(cached("内容", "other-block"));
        assertApplyCode(7017);

        verify(reportMapper, never()).updateById(any());
        verify(reportVersionMapper, never()).insert(any());
    }

    @Test
    @DisplayName("viewer 不能应用 AI 建议，返回 8004")
    void applyRejectsViewer() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertApplyCode(8004);

        // 角色不足时不能读取缓存或写任何数据
        verifyNoInteractions(suggestionCache, reportMapper, reportVersionMapper,
                annotationMapper, annotationService, eventPublisher);
    }

    @Test
    @DisplayName("已解决或已转任务的批注不能应用建议，返回 400")
    void applyRejectsNonOpenAnnotation() {
        Annotation resolved = annotation();
        resolved.setStatus("resolved");
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(resolved);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());

        assertApplyCode(400);

        Annotation converted = annotation();
        converted.setStatus("converted_to_task");
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(converted);
        assertApplyCode(400);

        verifyNoInteractions(suggestionCache, reportMapper, reportVersionMapper,
                annotationMapper, annotationService, eventPublisher);
    }

    @Test
    @DisplayName("应用建议后批注置为已解决并清除缓存")
    void applyResolvesAnnotationAndEvictsCache() {
        ReportBlock block = richTextBlock("<p>旧内容</p>");
        stubApplySuccess(block, cached("<p>新内容</p>", "block-a"));

        service.apply(USER_ID, ANNOTATION_ID);

        ArgumentCaptor<Annotation> annotationCaptor = ArgumentCaptor.forClass(Annotation.class);
        verify(annotationMapper).updateById(annotationCaptor.capture());
        Annotation updated = annotationCaptor.getValue();
        assertThat(updated.getStatus()).isEqualTo("resolved");
        assertThat(updated.getResolvedByUserId()).isEqualTo(USER_ID);
        assertThat(updated.getResolvedAt()).isNotNull();
        assertThat(updated.getUpdatedAt()).isNotNull();
        verify(suggestionCache).evict(ANNOTATION_ID);

        ArgumentCaptor<AnnotationEvent> eventCaptor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher).publish(eventCaptor.capture());
        AnnotationEvent event = eventCaptor.getValue();
        assertThat(event.getType()).isEqualTo("annotation_updated");
        assertThat(event.getReportId()).isEqualTo(REPORT_ID);
        assertThat(event.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(event.getActorUserId()).isEqualTo(USER_ID);
    }

    @Test
    @DisplayName("应用建议写入 changed_by=ai 的版本快照")
    void applyCreatesVersionWithChangedByAi() {
        ReportBlock block = richTextBlock("<p>旧内容</p>");
        stubApplySuccess(block, cached("<p>新内容</p>", "block-a"));

        service.apply(USER_ID, ANNOTATION_ID);

        ArgumentCaptor<ReportVersion> versionCaptor = ArgumentCaptor.forClass(ReportVersion.class);
        verify(reportVersionMapper).insert(versionCaptor.capture());
        ReportVersion version = versionCaptor.getValue();
        assertThat(version.getReportId()).isEqualTo(REPORT_ID);
        assertThat(version.getVersion()).isEqualTo(4);
        // 版本快照与写入报告的 blocks 必须一致
        assertThat(version.getBlocks()).isEqualTo("NEW_BLOCKS");
        assertThat(version.getChangedBy()).isEqualTo("ai");
        assertThat(version.getCreatedByUserId()).isEqualTo(USER_ID);
        assertThat(version.getCreatedAt()).isNotNull();
        assertThat(version.getChangeDescription()).contains(String.valueOf(ANNOTATION_ID));
    }

    private void stubApplyBase(ReportBlock block, CachedSuggestion cached) {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        Report report = report();
        report.setVersion(3);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);
        when(suggestionCache.get(ANNOTATION_ID)).thenReturn(cached);
        when(blockValidator.parseBlocks(any())).thenReturn(List.of(block));
    }

    private void stubApplySuccess(ReportBlock block, CachedSuggestion cached) {
        stubApplyBase(block, cached);
        when(blockSupport.supportsAiApply(block.getType())).thenReturn(true);
        when(blockValidator.writeBlocks(any())).thenReturn("NEW_BLOCKS");
        // 真实实现会重新查询落库后的批注（updated_at 由数据库 ON UPDATE 刷新）
        when(annotationService.get(ANNOTATION_ID)).thenReturn(AnnotationVO.builder()
                .id(ANNOTATION_ID)
                .status("resolved")
                .updatedAt(LocalDateTime.now())
                .build());
    }

    private ReportBlock richTextBlock(String html) {
        return ReportBlock.builder()
                .id("block-a")
                .type("rich_text")
                .order(0)
                .config(new LinkedHashMap<>(Map.of("html", html)))
                .build();
    }

    private ReportBlock aiInsightBlock(String content) {
        return ReportBlock.builder()
                .id("block-a")
                .type("ai_insight")
                .order(0)
                .config(new LinkedHashMap<>(Map.of("content", content)))
                .build();
    }

    private CachedSuggestion cached(String content, String blockId) {
        return CachedSuggestion.builder()
                .suggestion("建议")
                .modifiedBlockContent(content)
                .blockId(blockId)
                .createdAt(LocalDateTime.now())
                .build();
    }

    private void assertApplyCode(int code) {
        assertThatThrownBy(() -> service.apply(USER_ID, ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(code));
    }

    private void stubManualContext() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());
        when(blockValidator.parseBlocks(any())).thenReturn(List.of(block()));
        when(blockSupport.extractText(any())).thenReturn("当前内容");
    }

    private void stubAutoContext(List<AnnotationComment> comments) {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        when(commentMapper.selectList(any())).thenReturn(comments);
        when(reportMapper.selectById(REPORT_ID)).thenReturn(report());
        when(blockValidator.parseBlocks(any())).thenReturn(List.of(block()));
        when(blockSupport.extractText(any())).thenReturn("当前内容");
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(USER_ID, "张三"), user(OTHER_USER_ID, "李四")));
    }

    private Annotation annotation() {
        return Annotation.builder()
                .id(ANNOTATION_ID)
                .reportId(REPORT_ID)
                .userId(USER_ID)
                .blockId("block-a")
                .selection("{\"startOffset\":0,\"endOffset\":6,\"text\":\"选中的一句话\"}")
                .status("open")
                .build();
    }

    private Report report() {
        return Report.builder()
                .id(REPORT_ID)
                .teamId(TEAM_ID)
                .title("季度报告")
                .blocks("[]")
                .build();
    }

    private ReportBlock block() {
        return ReportBlock.builder()
                .id("block-a")
                .type("rich_text")
                .order(0)
                .config(Map.of("html", "<p>当前内容</p>"))
                .build();
    }

    private AnnotationComment comment(Long id, Long userId, String content, boolean aiGenerated) {
        return AnnotationComment.builder()
                .id(id)
                .annotationId(ANNOTATION_ID)
                .userId(userId)
                .content(content)
                .aiGenerated(aiGenerated)
                .createdAt(LocalDateTime.of(2026, 1, 1, 10, 0, 0).plusMinutes(id))
                .build();
    }

    private User user(Long id, String nickname) {
        return User.builder().id(id).nickname(nickname).build();
    }

    private AnnotationAiResult result(boolean consensus, String reason, String suggestion,
                                      String modifiedContent) {
        return AnnotationAiResult.builder()
                .consensus(consensus)
                .reason(reason)
                .suggestion(suggestion)
                .modifiedContent(modifiedContent)
                .build();
    }
}
