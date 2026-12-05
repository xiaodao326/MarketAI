package com.marketai.backend.annotation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.annotation.dto.CreateAnnotationRequest;
import com.marketai.backend.board.dto.CreateBoardTaskRequest;
import com.marketai.backend.board.service.BoardTaskService;
import com.marketai.backend.board.vo.BoardTaskVO;
import com.marketai.backend.annotation.dto.SelectionInfo;
import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.annotation.entity.AnnotationComment;
import com.marketai.backend.annotation.event.AnnotationEvent;
import com.marketai.backend.annotation.event.AnnotationEventPublisher;
import com.marketai.backend.annotation.mapper.AnnotationCommentMapper;
import com.marketai.backend.annotation.mapper.AnnotationMapper;
import com.marketai.backend.annotation.service.AnnotationAccessService;
import com.marketai.backend.annotation.service.AnnotationCommentService;
import com.marketai.backend.annotation.service.impl.AnnotationServiceImpl;
import com.marketai.backend.annotation.support.AnnotationSuggestionCache;
import com.marketai.backend.annotation.vo.AnnotationCommentVO;
import com.marketai.backend.annotation.vo.AnnotationSelectionVO;
import com.marketai.backend.annotation.vo.AnnotationVO;
import com.marketai.backend.annotation.vo.ConvertTaskVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.common.vo.UserBriefVO;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.User;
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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批注服务单元测试：覆盖列表查询、创建校验、状态流转、删除与权限事件。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("批注服务")
class AnnotationServiceImplTest {

    private static final Long REPORT_ID = 900L;
    private static final Long TEAM_ID = 10L;
    private static final Long PROJECT_ID = 50L;
    private static final Long USER_ID = 1L;
    private static final Long ANNOTATION_ID = 700L;

    private static final String RICH_TEXT_BLOCKS =
            "[{\"id\":\"block-a\",\"type\":\"rich_text\",\"order\":0,\"config\":{},\"data\":{}}]";
    private static final String PAGE_BREAK_BLOCKS =
            "[{\"id\":\"page-a\",\"type\":\"page_break\",\"order\":0,\"config\":{},\"data\":{}}]";

    @Mock
    private AnnotationMapper annotationMapper;

    @Mock
    private AnnotationCommentMapper commentMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private AnnotationAccessService annotationAccessService;

    @Mock
    private AnnotationCommentService annotationCommentService;

    @Mock
    private AnnotationEventPublisher eventPublisher;

    @Mock
    private BoardTaskService boardTaskService;

    @Mock
    private AnnotationSuggestionCache suggestionCache;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ReportBlockValidator blockValidator = new ReportBlockValidator(objectMapper);

    private AnnotationServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AnnotationServiceImpl(annotationMapper, commentMapper, userMapper,
                annotationAccessService, annotationCommentService, blockValidator,
                eventPublisher, boardTaskService, objectMapper, suggestionCache);
    }

    @Test
    @DisplayName("列表按创建时间排序并按批注分组评论")
    void listReturnsAnnotationsWithCommentsGrouped() throws Exception {
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());

        // 故意打乱输入顺序，服务层需要兜底排序
        Annotation second = annotation(2L, "block-b", at(10, 0, 2), null, null);
        Annotation first = annotation(1L, "block-a", at(10, 0, 0), 5L, at(11, 0, 0));
        when(annotationMapper.selectList(any())).thenReturn(List.of(second, first));

        AnnotationComment firstComment = comment(11L, 1L, 2L, "第一条", null, false, at(10, 0, 5));
        AnnotationComment secondComment = comment(12L, 1L, 3L, "第二条 @张三", "[5]", false, at(10, 0, 6));
        AnnotationComment aiComment = comment(13L, 2L, 4L, "AI 建议", null, true, at(10, 0, 7));
        when(commentMapper.selectList(any()))
                .thenReturn(List.of(secondComment, aiComment, firstComment));

        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(USER_ID, "创建者", "a.png"),
                user(2L, "甲", null),
                user(3L, "乙", null),
                user(4L, "AI", null),
                user(5L, "张三", null)));

        List<AnnotationVO> result = service.list(REPORT_ID);

        assertThat(result).extracting(AnnotationVO::getId).containsExactly(1L, 2L);

        AnnotationVO firstVo = result.get(0);
        assertThat(firstVo.getAuthor().getId()).isEqualTo(USER_ID);
        assertThat(firstVo.getAuthor().getAvatarUrl()).isEqualTo("a.png");
        assertThat(firstVo.getResolvedBy().getId()).isEqualTo(5L);
        assertThat(firstVo.getSelection().getText()).isEqualTo("选中文本");
        assertThat(firstVo.getComments()).extracting(AnnotationCommentVO::getId)
                .containsExactly(11L, 12L);
        assertThat(firstVo.getComments().get(1).getMentionedUsers())
                .extracting(UserBriefVO::getId).containsExactly(5L);
        assertThat(firstVo.getComments().get(1).getMentionedUsers().get(0).getNickname())
                .isEqualTo("张三");

        AnnotationVO secondVo = result.get(1);
        assertThat(secondVo.getResolvedBy()).isNull();
        assertThat(secondVo.getComments()).hasSize(1);
        assertThat(secondVo.getComments().get(0).isAiGenerated()).isTrue();
        assertThat(secondVo.getComments().get(0).getAuthor().getNickname()).isEqualTo("AI");
    }

    @Test
    @DisplayName("跨团队报告返回 8002")
    void listRejectsCrossTeamReport() {
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.list(REPORT_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8002));
        verify(annotationMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("没有批注时返回空列表且不查询评论")
    void listReturnsEmptyForReportWithoutAnnotations() {
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());
        when(annotationMapper.selectList(any())).thenReturn(List.of());

        assertThat(service.list(REPORT_ID)).isEmpty();
        verify(commentMapper, never()).selectList(any());
        verify(userMapper, never()).selectBatchIds(anyCollection());
    }

    @Test
    @DisplayName("JSON 解析失败时降级为空值而不是抛错")
    void listDegradesMalformedJson() {
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());

        Annotation broken = Annotation.builder()
                .id(1L)
                .reportId(REPORT_ID)
                .userId(USER_ID)
                .blockId("block-a")
                .selection("{not-json}")
                .highlightType("discussion")
                .status("open")
                .createdAt(at(10, 0, 0))
                .build();
        when(annotationMapper.selectList(any())).thenReturn(List.of(broken));

        AnnotationComment comment = AnnotationComment.builder()
                .id(11L)
                .annotationId(1L)
                .userId(USER_ID)
                .content("内容")
                .mentionedUsers("{not-json}")
                .aiGenerated(false)
                .createdAt(at(10, 0, 1))
                .build();
        when(commentMapper.selectList(any())).thenReturn(List.of(comment));
        when(userMapper.selectBatchIds(anyCollection()))
                .thenReturn(List.of(user(USER_ID, "创建者", null)));

        List<AnnotationVO> result = service.list(REPORT_ID);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getSelection()).isNull();
        assertThat(result.get(0).getComments()).hasSize(1);
        assertThat(result.get(0).getComments().get(0).getMentionedUsers()).isEmpty();
    }

    @Test
    @DisplayName("viewer 可创建批注，highlightType 默认 discussion 并发布创建事件")
    void createAcceptsViewerAndDefaultsHighlightType() {
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenReturn(reportWithBlocks(RICH_TEXT_BLOCKS));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "创建者", null));
        stubInsertAnnotationId();

        AnnotationVO vo = service.create(USER_ID, REPORT_ID,
                createRequest("block-a", selection(0, 4, "选中文本")));

        ArgumentCaptor<Annotation> annotationCaptor = ArgumentCaptor.forClass(Annotation.class);
        verify(annotationMapper).insert(annotationCaptor.capture());
        Annotation inserted = annotationCaptor.getValue();
        assertThat(inserted.getReportId()).isEqualTo(REPORT_ID);
        assertThat(inserted.getUserId()).isEqualTo(USER_ID);
        assertThat(inserted.getBlockId()).isEqualTo("block-a");
        assertThat(inserted.getHighlightType()).isEqualTo("discussion");
        assertThat(inserted.getStatus()).isEqualTo("open");
        assertThat(inserted.getCreatedAt()).isNotNull();
        assertThat(inserted.getUpdatedAt()).isNotNull();

        assertThat(vo.getId()).isEqualTo(ANNOTATION_ID);
        assertThat(vo.getAuthor().getId()).isEqualTo(USER_ID);
        assertThat(vo.getSelection().getText()).isEqualTo("选中文本");
        assertThat(vo.getComments()).isEmpty();

        ArgumentCaptor<AnnotationEvent> eventCaptor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher).publish(eventCaptor.capture());
        AnnotationEvent event = eventCaptor.getValue();
        assertThat(event.getType()).isEqualTo("annotation_created");
        assertThat(event.getReportId()).isEqualTo(REPORT_ID);
        assertThat(event.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(event.getAnnotationId()).isEqualTo(ANNOTATION_ID);
        assertThat(event.getActorUserId()).isEqualTo(USER_ID);
    }

    @Test
    @DisplayName("block 不存在时创建返回参数错误")
    void createRejectsUnknownBlock() {
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenReturn(reportWithBlocks(RICH_TEXT_BLOCKS));

        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID,
                createRequest("missing-block", selection(0, 4, "选中文本"))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
        verify(annotationMapper, never()).insert(any());
    }

    @Test
    @DisplayName("分页块不允许批注")
    void createRejectsPageBreakBlock() {
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenReturn(reportWithBlocks(PAGE_BREAK_BLOCKS));

        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID,
                createRequest("page-a", selection(0, 4, "选中文本"))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
        verify(annotationMapper, never()).insert(any());
    }

    @Test
    @DisplayName("非法选区返回参数错误")
    void createRejectsInvalidSelection() {
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenReturn(reportWithBlocks(RICH_TEXT_BLOCKS));

        // end <= start
        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID,
                createRequest("block-a", selection(4, 4, "选中文本"))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
        // 选中文本为空
        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID,
                createRequest("block-a", selection(0, 4, "   "))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
        // 选中文本超过 2000 字符
        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID,
                createRequest("block-a", selection(0, 2001, "x".repeat(2001)))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
        verify(annotationMapper, never()).insert(any());
    }

    @Test
    @DisplayName("带首条评论创建时返回评论并委托评论服务发布事件")
    void createWithInitialCommentReturnsItAndPublishesCommentEvent() {
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenReturn(reportWithBlocks(RICH_TEXT_BLOCKS));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "创建者", null));
        stubInsertAnnotationId();

        AnnotationCommentVO initial = AnnotationCommentVO.builder()
                .id(501L)
                .annotationId(ANNOTATION_ID)
                .content("首条评论")
                .author(UserBriefVO.builder().id(USER_ID).nickname("创建者").build())
                .createdAt(at(10, 0, 1))
                .build();
        when(annotationCommentService.create(USER_ID, ANNOTATION_ID, "首条评论", true))
                .thenReturn(initial);

        CreateAnnotationRequest request = createRequest("block-a", selection(0, 4, "选中文本"));
        request.setInitialComment("首条评论");
        AnnotationVO vo = service.create(USER_ID, REPORT_ID, request);

        verify(annotationCommentService).create(USER_ID, ANNOTATION_ID, "首条评论", true);
        assertThat(vo.getComments()).hasSize(1);
        assertThat(vo.getComments().get(0).getId()).isEqualTo(501L);
        assertThat(vo.getComments().get(0).getContent()).isEqualTo("首条评论");
    }

    @Test
    @DisplayName("标记已解决写入解决人与时间")
    void updateStatusResolvedSetsResolverAndTimestamp() throws Exception {
        Annotation open = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(open);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "创建者", null));
        when(commentMapper.selectList(any())).thenReturn(List.of());

        AnnotationVO vo = service.updateStatus(USER_ID, ANNOTATION_ID, "resolved");

        assertThat(vo.getStatus()).isEqualTo("resolved");
        assertThat(vo.getResolvedBy().getId()).isEqualTo(USER_ID);
        assertThat(vo.getResolvedAt()).isNotNull();
        assertThat(vo.getUpdatedAt()).isNotNull();
        verify(annotationMapper).updateById(open);
        verify(suggestionCache).evict(ANNOTATION_ID);

        ArgumentCaptor<AnnotationEvent> eventCaptor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getType()).isEqualTo("annotation_updated");
    }

    @Test
    @DisplayName("重新打开清空解决人与时间")
    void updateStatusOpenClearsResolverAndTimestamp() throws Exception {
        Annotation resolved = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0),
                USER_ID, at(11, 0, 0));
        resolved.setStatus("resolved");
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(resolved);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "创建者", null));
        when(commentMapper.selectList(any())).thenReturn(List.of());

        AnnotationVO vo = service.updateStatus(USER_ID, ANNOTATION_ID, "open");

        assertThat(vo.getStatus()).isEqualTo("open");
        assertThat(vo.getResolvedBy()).isNull();
        assertThat(vo.getResolvedAt()).isNull();
        verify(annotationMapper).updateById(resolved);
        verify(suggestionCache).evict(ANNOTATION_ID);
    }

    @Test
    @DisplayName("resolve 成功后清理 AI 建议缓存")
    void resolveEvictsSuggestionCache() throws Exception {
        Annotation open = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(open);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "创建者", null));
        when(commentMapper.selectList(any())).thenReturn(List.of());

        AnnotationVO vo = service.resolve(USER_ID, ANNOTATION_ID);

        assertThat(vo.getStatus()).isEqualTo("resolved");
        verify(suggestionCache).evict(ANNOTATION_ID);
    }

    @Test
    @DisplayName("resolve 不会把 converted_to_task 降级为 resolved")
    void resolveKeepsConvertedStatus() throws Exception {
        Annotation converted = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0),
                USER_ID, at(11, 0, 0));
        converted.setStatus("converted_to_task");
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(converted);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());
        when(commentMapper.selectList(any())).thenReturn(List.of());

        AnnotationVO vo = service.resolve(USER_ID, ANNOTATION_ID);

        assertThat(vo.getStatus()).isEqualTo("converted_to_task");
        verify(annotationMapper, never()).updateById(any());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    @DisplayName("converted_to_task 不能通过状态接口设置")
    void updateStatusRejectsConverted() throws Exception {
        Annotation open = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(open);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());

        assertThatThrownBy(() -> service.updateStatus(USER_ID, ANNOTATION_ID, "converted_to_task"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
        verify(annotationMapper, never()).updateById(any());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    @DisplayName("resolve 对已解决批注幂等，不重复更新与发事件")
    void resolveIsIdempotent() throws Exception {
        Annotation resolved = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0),
                USER_ID, at(11, 0, 0));
        resolved.setStatus("resolved");
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(resolved);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());
        when(commentMapper.selectList(any())).thenReturn(List.of());

        AnnotationVO vo = service.resolve(USER_ID, ANNOTATION_ID);

        assertThat(vo.getStatus()).isEqualTo("resolved");
        verify(annotationMapper, never()).updateById(any());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    @DisplayName("删除批注先删评论再删批注并发布删除事件")
    void deleteRemovesCommentsAndPublishesDeleted() throws Exception {
        Annotation annotation = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());

        service.delete(USER_ID, ANNOTATION_ID);

        verify(commentMapper).delete(any());
        verify(annotationMapper).deleteById(ANNOTATION_ID);
        verify(suggestionCache).evict(ANNOTATION_ID);
        ArgumentCaptor<AnnotationEvent> eventCaptor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getType()).isEqualTo("annotation_deleted");
        assertThat(eventCaptor.getValue().getAnnotationId()).isEqualTo(ANNOTATION_ID);
    }

    @Test
    @DisplayName("viewer 不能解决或删除批注")
    void viewerCannotResolveOrDelete() throws Exception {
        Annotation annotation = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> service.resolve(USER_ID, ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8004));
        assertThatThrownBy(() -> service.delete(USER_ID, ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8004));
        verify(annotationMapper, never()).updateById(any());
        verify(annotationMapper, never()).deleteById(ANNOTATION_ID);
    }

    @Test
    @DisplayName("获取单条批注返回评论并校验 viewer 权限")
    void getReturnsAnnotationWithComments() throws Exception {
        Annotation annotation = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());
        AnnotationComment comment = comment(11L, ANNOTATION_ID, USER_ID, "评论", null, false, at(10, 0, 1));
        when(commentMapper.selectList(any())).thenReturn(List.of(comment));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(user(USER_ID, "创建者", null)));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "创建者", null));

        AnnotationVO vo = service.get(ANNOTATION_ID);

        assertThat(vo.getId()).isEqualTo(ANNOTATION_ID);
        assertThat(vo.getComments()).extracting(AnnotationCommentVO::getId).containsExactly(11L);
        verify(annotationAccessService).requireReport(REPORT_ID, Role.VIEWER);
    }

    @Test
    @DisplayName("获取批注时跨团队返回 8002")
    void getRejectsCrossTeamReport() throws Exception {
        Annotation annotation = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.get(ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8002));
        verify(commentMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("转任务创建关联报告的看板任务并附加讨论摘要")
    void convertCreatesBoardTaskLinkedToReport() throws Exception {
        Annotation annotation = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenReturn(reportWithProject("市场 & 竞品"));

        // 6 条评论只取最新 5 条；作者与内容都需要 HTML 转义
        List<AnnotationComment> comments = List.of(
                comment(11L, ANNOTATION_ID, 2L, "第一条", null, false, at(10, 0, 1)),
                comment(12L, ANNOTATION_ID, 3L, "第二条", null, false, at(10, 0, 2)),
                comment(13L, ANNOTATION_ID, 4L, "第三条", null, false, at(10, 0, 3)),
                comment(14L, ANNOTATION_ID, 5L, "第四条", null, false, at(10, 0, 4)),
                comment(15L, ANNOTATION_ID, 6L, "第五条", null, false, at(10, 0, 5)),
                comment(16L, ANNOTATION_ID, 7L, "最后 <讨论>", null, false, at(10, 0, 6)));
        when(commentMapper.selectList(any())).thenReturn(comments);
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(2L, "甲", null), user(3L, "乙", null), user(4L, "丙", null),
                user(5L, "丁", null), user(6L, "戊", null), user(7L, "乙&丙", null)));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "创建者", null));
        when(boardTaskService.create(eq(USER_ID), any(CreateBoardTaskRequest.class)))
                .thenReturn(BoardTaskVO.builder().id(8001L).build());

        ConvertTaskVO result = service.convertToTask(USER_ID, ANNOTATION_ID);

        assertThat(result.getTaskId()).isEqualTo(8001L);

        ArgumentCaptor<CreateBoardTaskRequest> requestCaptor =
                ArgumentCaptor.forClass(CreateBoardTaskRequest.class);
        verify(boardTaskService).create(eq(USER_ID), requestCaptor.capture());
        CreateBoardTaskRequest request = requestCaptor.getValue();
        assertThat(request.getProjectId()).isEqualTo(PROJECT_ID);
        assertThat(request.getCategory()).isEqualTo("report");
        assertThat(request.getPriority()).isEqualTo("normal");
        assertThat(request.getStatus()).isEqualTo("todo");
        assertThat(request.getRelatedReportId()).isEqualTo(REPORT_ID);
        assertThat(request.getAiAssisted()).isFalse();
        assertThat(request.getTitle()).isEqualTo("选中文本");

        String description = request.getDescription();
        assertThat(description).contains("市场 &amp; 竞品");
        assertThat(description).contains("<blockquote>选中文本</blockquote>");
        assertThat(description).contains("/reports/900/edit");
        assertThat(description).contains("乙&amp;丙");
        assertThat(description).contains("最后 &lt;讨论&gt;");
        // 仅保留最新 5 条评论
        assertThat(description).contains("第五条");
        assertThat(description).doesNotContain("第一条");
    }

    @Test
    @DisplayName("转任务后将批注置为 converted_to_task 并写入解决人")
    void convertSetsStatusAndResolvedFields() throws Exception {
        Annotation annotation = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenReturn(reportWithProject("报告标题"));
        when(commentMapper.selectList(any())).thenReturn(List.of());
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "创建者", null));
        when(boardTaskService.create(eq(USER_ID), any(CreateBoardTaskRequest.class)))
                .thenReturn(BoardTaskVO.builder().id(8001L).build());

        ConvertTaskVO result = service.convertToTask(USER_ID, ANNOTATION_ID);

        assertThat(annotation.getStatus()).isEqualTo("converted_to_task");
        assertThat(annotation.getResolvedByUserId()).isEqualTo(USER_ID);
        assertThat(annotation.getResolvedAt()).isNotNull();
        verify(annotationMapper).updateById(annotation);
        verify(suggestionCache).evict(ANNOTATION_ID);

        assertThat(result.getAnnotation().getStatus()).isEqualTo("converted_to_task");
        assertThat(result.getAnnotation().getResolvedBy().getId()).isEqualTo(USER_ID);
        assertThat(result.getAnnotation().getResolvedAt()).isNotNull();

        ArgumentCaptor<AnnotationEvent> eventCaptor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getType()).isEqualTo("annotation_updated");
        assertThat(eventCaptor.getValue().getAnnotationId()).isEqualTo(ANNOTATION_ID);
    }

    @Test
    @DisplayName("viewer 不能转任务")
    void convertRejectsViewer() throws Exception {
        Annotation annotation = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> service.convertToTask(USER_ID, ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8004));
        verify(boardTaskService, never()).create(any(), any());
        verify(annotationMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("报告未关联项目时转任务返回参数错误")
    void convertRejectsReportWithoutProject() throws Exception {
        Annotation annotation = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());

        assertThatThrownBy(() -> service.convertToTask(USER_ID, ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
        verify(boardTaskService, never()).create(any(), any());
        verify(annotationMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("任务创建失败时不更新批注")
    void convertRollsBackWhenTaskCreationFails() throws Exception {
        Annotation annotation = annotation(ANNOTATION_ID, "block-a", at(10, 0, 0), null, null);
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenReturn(reportWithProject("报告标题"));
        when(commentMapper.selectList(any())).thenReturn(List.of());
        when(boardTaskService.create(eq(USER_ID), any(CreateBoardTaskRequest.class)))
                .thenThrow(new IllegalStateException("任务创建失败"));

        assertThatThrownBy(() -> service.convertToTask(USER_ID, ANNOTATION_ID))
                .isInstanceOf(IllegalStateException.class);
        verify(annotationMapper, never()).updateById(any());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    @DisplayName("已转为任务的批注不能重复转任务")
    void convertRejectsAlreadyConvertedAnnotation() throws Exception {
        Annotation converted = annotationWithSelectionText("选中文本", "converted_to_task");
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(converted);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenReturn(reportWithProject("报告标题"));

        assertThatThrownBy(() -> service.convertToTask(USER_ID, ANNOTATION_ID))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("该批注已转为任务");
                });
        verify(boardTaskService, never()).create(any(), any());
        verify(annotationMapper, never()).updateById(any());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    @DisplayName("选中文本为空时任务标题回退为批注跟进")
    void convertUsesDefaultTitleWhenSelectionBlank() throws Exception {
        Annotation blank = annotationWithSelectionText("   ");
        stubConvertDependencies(blank, reportWithProject("报告标题"), List.of());

        ConvertTaskVO result = service.convertToTask(USER_ID, ANNOTATION_ID);

        assertThat(result.getTaskId()).isEqualTo(8001L);
        ArgumentCaptor<CreateBoardTaskRequest> requestCaptor =
                ArgumentCaptor.forClass(CreateBoardTaskRequest.class);
        verify(boardTaskService).create(eq(USER_ID), requestCaptor.capture());
        assertThat(requestCaptor.getValue().getTitle()).isEqualTo("批注跟进");
    }

    @Test
    @DisplayName("任务标题压缩内部空白并按字符截断80字")
    void convertNormalizesAndTruncatesLongTitle() throws Exception {
        Annotation longText = annotationWithSelectionText("  市场   机会\n" + "长".repeat(100));
        stubConvertDependencies(longText, reportWithProject("报告标题"), List.of());

        service.convertToTask(USER_ID, ANNOTATION_ID);

        ArgumentCaptor<CreateBoardTaskRequest> requestCaptor =
                ArgumentCaptor.forClass(CreateBoardTaskRequest.class);
        verify(boardTaskService).create(eq(USER_ID), requestCaptor.capture());
        String title = requestCaptor.getValue().getTitle();
        assertThat(title).startsWith("市场 机会 ");
        assertThat(title).doesNotContain("\n").doesNotContain("  ");
        assertThat(title.codePointCount(0, title.length())).isEqualTo(80);
    }

    @Test
    @DisplayName("超长选中文本与评论截断后仍能成功转任务")
    void convertTruncatesOversizedContent() throws Exception {
        // 选中文本 1000 字、每条评论 5000 字、报告标题 18500 字，整体超过 20000 字符的描述上限
        Annotation annotation = annotationWithSelectionText("选".repeat(1000));
        List<AnnotationComment> comments = List.of(
                comment(11L, ANNOTATION_ID, 2L, "评".repeat(5000), null, false, at(10, 0, 1)),
                comment(12L, ANNOTATION_ID, 3L, "评".repeat(5000), null, false, at(10, 0, 2)),
                comment(13L, ANNOTATION_ID, 4L, "评".repeat(5000), null, false, at(10, 0, 3)),
                comment(14L, ANNOTATION_ID, 5L, "评".repeat(5000), null, false, at(10, 0, 4)),
                comment(15L, ANNOTATION_ID, 6L, "评".repeat(5000), null, false, at(10, 0, 5)));
        stubConvertDependencies(annotation, reportWithProject("标".repeat(18500)), comments,
                List.of(user(2L, "甲", null), user(3L, "乙", null), user(4L, "丙", null),
                        user(5L, "丁", null), user(6L, "戊", null)));

        ConvertTaskVO result = service.convertToTask(USER_ID, ANNOTATION_ID);

        assertThat(result.getTaskId()).isEqualTo(8001L);
        ArgumentCaptor<CreateBoardTaskRequest> requestCaptor =
                ArgumentCaptor.forClass(CreateBoardTaskRequest.class);
        verify(boardTaskService).create(eq(USER_ID), requestCaptor.capture());
        CreateBoardTaskRequest request = requestCaptor.getValue();
        assertThat(request.getTitle()).isEqualTo("选".repeat(80));

        String description = request.getDescription();
        // 选中文本截断到 500 字、每条评论截断到 300 字、整体不超过 20000 字符
        assertThat(description).contains("选".repeat(500));
        assertThat(description).doesNotContain("选".repeat(501));
        assertThat(description).contains("评".repeat(300));
        assertThat(description).doesNotContain("评".repeat(301));
        assertThat(description.length()).isLessThanOrEqualTo(20_000);
        // 截断不能留下半个 HTML 标签
        assertThat(description.lastIndexOf('<')).isLessThanOrEqualTo(description.lastIndexOf('>'));
        assertThat(result.getAnnotation().getStatus()).isEqualTo("converted_to_task");
    }

    /**
     * 转任务依赖的统一桩：批注、报告、评论作者与任务服务。
     */
    private void stubConvertDependencies(Annotation annotation, Report report,
                                         List<AnnotationComment> comments) throws Exception {
        stubConvertDependencies(annotation, report, comments, List.of());
    }

    private void stubConvertDependencies(Annotation annotation, Report report,
                                         List<AnnotationComment> comments,
                                         List<User> commentAuthors) throws Exception {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation);
        when(annotationAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);
        when(commentMapper.selectList(any())).thenReturn(comments);
        if (!commentAuthors.isEmpty()) {
            when(userMapper.selectBatchIds(anyCollection())).thenReturn(commentAuthors);
        }
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "创建者", null));
        when(boardTaskService.create(eq(USER_ID), any(CreateBoardTaskRequest.class)))
                .thenReturn(BoardTaskVO.builder().id(8001L).build());
    }

    /**
     * 构造带指定选中文本与状态的批注，用于标题/截断场景。
     */
    private Annotation annotationWithSelectionText(String text, String status) throws Exception {
        AnnotationSelectionVO selection = AnnotationSelectionVO.builder()
                .startOffset(0)
                .endOffset(Math.max(1, text.length()))
                .text(text)
                .prefix("前文")
                .suffix("后文")
                .build();
        return Annotation.builder()
                .id(ANNOTATION_ID)
                .reportId(REPORT_ID)
                .userId(USER_ID)
                .blockId("block-a")
                .selection(objectMapper.writeValueAsString(selection))
                .highlightType("discussion")
                .status(status)
                .createdAt(at(10, 0, 0))
                .build();
    }

    private Annotation annotationWithSelectionText(String text) throws Exception {
        return annotationWithSelectionText(text, "open");
    }

    private void stubInsertAnnotationId() {
        doAnswer(invocation -> {
            Annotation inserted = invocation.getArgument(0);
            inserted.setId(ANNOTATION_ID);
            return 1;
        }).when(annotationMapper).insert(any(Annotation.class));
    }

    private CreateAnnotationRequest createRequest(String blockId, SelectionInfo selection) {
        CreateAnnotationRequest request = new CreateAnnotationRequest();
        request.setBlockId(blockId);
        request.setSelection(selection);
        return request;
    }

    private SelectionInfo selection(int start, int end, String text) {
        SelectionInfo selection = new SelectionInfo();
        selection.setStartOffset(start);
        selection.setEndOffset(end);
        selection.setText(text);
        selection.setPrefix("前文");
        selection.setSuffix("后文");
        return selection;
    }

    private Report report() {
        return Report.builder().id(REPORT_ID).teamId(TEAM_ID).build();
    }

    private Report reportWithBlocks(String blocks) {
        return Report.builder().id(REPORT_ID).teamId(TEAM_ID).blocks(blocks).build();
    }

    private Report reportWithProject(String title) {
        return Report.builder().id(REPORT_ID).teamId(TEAM_ID).projectId(PROJECT_ID)
                .title(title).build();
    }

    private LocalDateTime at(int hour, int minute, int second) {
        return LocalDateTime.of(2026, 1, 1, hour, minute, second);
    }

    private Annotation annotation(Long id, String blockId, LocalDateTime createdAt,
                                  Long resolvedByUserId, LocalDateTime resolvedAt) throws Exception {
        AnnotationSelectionVO selection = AnnotationSelectionVO.builder()
                .startOffset(0)
                .endOffset(4)
                .text("选中文本")
                .prefix("前文")
                .suffix("后文")
                .build();
        return Annotation.builder()
                .id(id)
                .reportId(REPORT_ID)
                .userId(USER_ID)
                .blockId(blockId)
                .selection(objectMapper.writeValueAsString(selection))
                .highlightType("discussion")
                .status("open")
                .resolvedByUserId(resolvedByUserId)
                .resolvedAt(resolvedAt)
                .createdAt(createdAt)
                .build();
    }

    private AnnotationComment comment(Long id, Long annotationId, Long userId, String content,
                                      String mentionedUsers, boolean aiGenerated,
                                      LocalDateTime createdAt) {
        return AnnotationComment.builder()
                .id(id)
                .annotationId(annotationId)
                .userId(userId)
                .content(content)
                .mentionedUsers(mentionedUsers)
                .aiGenerated(aiGenerated)
                .createdAt(createdAt)
                .build();
    }

    private User user(Long id, String nickname, String avatarUrl) {
        return User.builder().id(id).nickname(nickname).avatarUrl(avatarUrl).build();
    }
}

