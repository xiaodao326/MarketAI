package com.marketai.backend.annotation;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.annotation.entity.AnnotationComment;
import com.marketai.backend.annotation.event.AnnotationCommentCreatedEvent;
import com.marketai.backend.annotation.event.AnnotationEvent;
import com.marketai.backend.annotation.event.AnnotationEventPublisher;
import com.marketai.backend.annotation.mapper.AnnotationCommentMapper;
import com.marketai.backend.annotation.service.AnnotationAccessService;
import com.marketai.backend.annotation.service.impl.AnnotationCommentServiceImpl;
import com.marketai.backend.annotation.vo.AnnotationCommentVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.common.mention.MentionParser;
import com.marketai.backend.common.vo.UserBriefVO;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批注评论服务单元测试：覆盖 @ 提及解析、事件发布、作者/admin 编辑删除权限与 7016。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("批注评论服务")
class AnnotationCommentServiceImplTest {

    private static final Long REPORT_ID = 900L;
    private static final Long TEAM_ID = 10L;
    private static final Long USER_ID = 1L;
    private static final Long OTHER_USER_ID = 2L;
    private static final Long ANNOTATION_ID = 700L;
    private static final Long COMMENT_ID = 800L;

    @Mock
    private AnnotationCommentMapper commentMapper;

    @Mock
    private AnnotationAccessService annotationAccessService;

    @Mock
    private TeamMemberMapper teamMemberMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private ReportMapper reportMapper;

    @Mock
    private AnnotationEventPublisher eventPublisher;

    @Mock
    private ApplicationEventPublisher applicationEventPublisher;

    private final MentionParser mentionParser = new MentionParser();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private AnnotationCommentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AnnotationCommentServiceImpl(commentMapper, annotationAccessService,
                teamMemberMapper, userMapper, reportMapper, eventPublisher, applicationEventPublisher,
                mentionParser, objectMapper);
    }

    @Test
    @DisplayName("viewer 可评论，提及包含作者且保存提及 JSON")
    void createAllowsViewerAndParsesMentions() throws Exception {
        stubCreateContext();
        when(teamMemberMapper.selectList(any()))
                .thenReturn(List.of(member(USER_ID), member(OTHER_USER_ID)));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(USER_ID, "作者", "author@example.com"),
                user(OTHER_USER_ID, "张三", "zhang@example.com")));
        stubInsertCommentId();

        AnnotationCommentVO vo = service.create(USER_ID, ANNOTATION_ID, "  @作者 请看 @张三  ", true);

        ArgumentCaptor<AnnotationComment> captor = ArgumentCaptor.forClass(AnnotationComment.class);
        verify(commentMapper).insert(captor.capture());
        AnnotationComment inserted = captor.getValue();
        assertThat(inserted.getContent()).isEqualTo("@作者 请看 @张三");
        List<Long> mentioned = objectMapper.readValue(inserted.getMentionedUsers(),
                new TypeReference<List<Long>>() {
                });
        // 提及包含作者自己
        assertThat(mentioned).containsExactly(USER_ID, OTHER_USER_ID);
        assertThat(inserted.getAiGenerated()).isFalse();
        assertThat(inserted.getCreatedAt()).isNotNull();
        assertThat(inserted.getUpdatedAt()).isNotNull();
        assertThat(vo.getAuthor().getId()).isEqualTo(USER_ID);
        assertThat(vo.getMentionedUsers()).extracting(UserBriefVO::getId)
                .containsExactly(USER_ID, OTHER_USER_ID);
    }

    @Test
    @DisplayName("创建评论发布 comment_added 与 mention 事件，通知列表排除作者")
    void createPublishesCommentAndMentionEvents() {
        stubCreateContext();
        when(teamMemberMapper.selectList(any()))
                .thenReturn(List.of(member(USER_ID), member(OTHER_USER_ID)));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(USER_ID, "作者", "author@example.com"),
                user(OTHER_USER_ID, "张三", "zhang@example.com")));
        stubInsertCommentId();

        service.create(USER_ID, ANNOTATION_ID, "@作者 @张三 请看", true);

        ArgumentCaptor<AnnotationEvent> captor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher, org.mockito.Mockito.times(2)).publish(captor.capture());
        List<AnnotationEvent> events = captor.getAllValues();

        AnnotationEvent commentEvent = events.stream()
                .filter(event -> "comment_added".equals(event.getType()))
                .findFirst().orElseThrow();
        assertThat(commentEvent.getReportId()).isEqualTo(REPORT_ID);
        assertThat(commentEvent.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(commentEvent.getAnnotationId()).isEqualTo(ANNOTATION_ID);
        assertThat(commentEvent.getActorUserId()).isEqualTo(USER_ID);
        assertThat(commentEvent.getData()).isInstanceOf(AnnotationCommentVO.class);

        AnnotationEvent mentionEvent = events.stream()
                .filter(event -> "mention".equals(event.getType()))
                .findFirst().orElseThrow();
        assertThat(mentionEvent.getMentionedUserIds()).containsExactly(OTHER_USER_ID);
    }

    @Test
    @DisplayName("创建评论总是发布批注评论创建事件（用于自动 AI）")
    void createTriggersCommentCreatedEvent() {
        stubCreateContext();
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(member(USER_ID)));
        when(userMapper.selectBatchIds(anyCollection()))
                .thenReturn(List.of(user(USER_ID, "作者", "author@example.com")));
        stubInsertCommentId();

        service.create(USER_ID, ANNOTATION_ID, "普通评论", true);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(applicationEventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue()).isInstanceOfSatisfying(AnnotationCommentCreatedEvent.class,
                event -> assertThat(event.getAnnotationId()).isEqualTo(ANNOTATION_ID));
    }

    @Test
    @DisplayName("AI 评论标记 is_ai_generated 且不触发评论创建事件")
    void createAiCommentPublishesAiEventOnly() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID)).thenReturn(annotation());
        stubInsertCommentId();
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "作者", null));
        when(reportMapper.selectById(REPORT_ID)).thenReturn(report());

        AnnotationCommentVO vo = service.createAiComment(USER_ID, ANNOTATION_ID, "  建议内容  ");

        ArgumentCaptor<AnnotationComment> captor = ArgumentCaptor.forClass(AnnotationComment.class);
        verify(commentMapper).insert(captor.capture());
        AnnotationComment inserted = captor.getValue();
        assertThat(inserted.getContent()).isEqualTo("建议内容");
        assertThat(inserted.getAiGenerated()).isTrue();
        assertThat(inserted.getMentionedUsers()).isNull();
        assertThat(vo.isAiGenerated()).isTrue();
        assertThat(vo.getAuthor().getId()).isEqualTo(USER_ID);

        ArgumentCaptor<AnnotationEvent> eventCaptor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getType()).isEqualTo("ai_comment_added");
        // AI 评论不能再次触发自动共识分析
        verify(applicationEventPublisher, never()).publishEvent(any());
    }

    @Test
    @DisplayName("作者可编辑自己的评论")
    void updateAllowsAuthor() {
        stubUpdateContext();
        AnnotationComment comment = comment(COMMENT_ID, USER_ID, "旧内容");
        when(commentMapper.selectById(COMMENT_ID)).thenReturn(comment);
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "作者", null));

        AnnotationCommentVO vo = service.update(USER_ID, ANNOTATION_ID, COMMENT_ID, "  新内容  ");

        assertThat(vo.getContent()).isEqualTo("新内容");
        assertThat(comment.getContent()).isEqualTo("新内容");
        assertThat(vo.getUpdatedAt()).isNotNull();
        verify(commentMapper).updateById(comment);

        ArgumentCaptor<AnnotationEvent> captor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher).publish(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo("comment_updated");
    }

    @Test
    @DisplayName("非作者的 editor 不能编辑他人评论")
    void updateRejectsNonAuthorEditor() {
        stubUpdateContext();
        AnnotationComment comment = comment(COMMENT_ID, OTHER_USER_ID, "他人评论");
        when(commentMapper.selectById(COMMENT_ID)).thenReturn(comment);
        when(annotationAccessService.requireReport(REPORT_ID, Role.ADMIN))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> service.update(USER_ID, ANNOTATION_ID, COMMENT_ID, "篡改"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8004));
        verify(commentMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("团队 admin 可编辑他人评论")
    void updateAllowsAdmin() {
        stubUpdateContext();
        AnnotationComment comment = comment(COMMENT_ID, OTHER_USER_ID, "他人评论");
        when(commentMapper.selectById(COMMENT_ID)).thenReturn(comment);
        when(annotationAccessService.requireReport(REPORT_ID, Role.ADMIN)).thenReturn(report());
        when(userMapper.selectById(OTHER_USER_ID)).thenReturn(user(OTHER_USER_ID, "原作者", null));

        AnnotationCommentVO vo = service.update(USER_ID, ANNOTATION_ID, COMMENT_ID, "管理员修改");

        assertThat(vo.getContent()).isEqualTo("管理员修改");
        // admin 代为编辑时返回的仍是评论原作者，而不是操作人
        assertThat(vo.getAuthor().getId()).isEqualTo(OTHER_USER_ID);
        verify(commentMapper).updateById(comment);
    }

    @Test
    @DisplayName("编辑评论会重新解析 @ 提及并写回 mentioned_users")
    void updateReparsesMentions() throws Exception {
        stubUpdateContext();
        AnnotationComment comment = comment(COMMENT_ID, USER_ID, "旧内容 @张三");
        comment.setMentionedUsers("[2]");
        when(commentMapper.selectById(COMMENT_ID)).thenReturn(comment);
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());
        when(teamMemberMapper.selectList(any()))
                .thenReturn(List.of(member(USER_ID), member(OTHER_USER_ID)));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(USER_ID, "作者", "author@example.com"),
                user(OTHER_USER_ID, "张三", "zhang@example.com")));
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "作者", "author@example.com"));

        AnnotationCommentVO vo = service.update(USER_ID, ANNOTATION_ID, COMMENT_ID, "@作者 新内容");

        // 旧提及 @张三 已移除，新提及 @作者 写回 JSON
        List<Long> mentioned = objectMapper.readValue(comment.getMentionedUsers(),
                new TypeReference<List<Long>>() {
                });
        assertThat(mentioned).containsExactly(USER_ID);
        assertThat(vo.getMentionedUsers()).extracting(UserBriefVO::getId).containsExactly(USER_ID);
        verify(commentMapper).updateById(comment);

        // 编辑不广播 mention，只发布 comment_updated
        ArgumentCaptor<AnnotationEvent> captor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher).publish(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo("comment_updated");
    }

    @Test
    @DisplayName("AI 建议评论不可编辑")
    void updateRejectsAiGeneratedComment() {
        stubUpdateContext();
        AnnotationComment aiComment = comment(COMMENT_ID, USER_ID, "AI 建议");
        aiComment.setAiGenerated(true);
        when(commentMapper.selectById(COMMENT_ID)).thenReturn(aiComment);

        assertThatThrownBy(() -> service.update(USER_ID, ANNOTATION_ID, COMMENT_ID, "篡改建议"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("AI 建议评论不可修改/删除");
                });
        verify(commentMapper, never()).updateById(any());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    @DisplayName("AI 建议评论不可删除")
    void deleteRejectsAiGeneratedComment() {
        stubUpdateContext();
        AnnotationComment aiComment = comment(COMMENT_ID, USER_ID, "AI 建议");
        aiComment.setAiGenerated(true);
        when(commentMapper.selectById(COMMENT_ID)).thenReturn(aiComment);

        assertThatThrownBy(() -> service.delete(USER_ID, ANNOTATION_ID, COMMENT_ID))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("AI 建议评论不可修改/删除");
                });
        verify(commentMapper, never()).deleteById(COMMENT_ID);
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    @DisplayName("作者或 admin 可删除评论")
    void deleteAllowsAuthorOrAdmin() {
        stubUpdateContext();
        AnnotationComment authorComment = comment(COMMENT_ID, USER_ID, "作者评论");
        AnnotationComment otherComment = comment(COMMENT_ID + 1, OTHER_USER_ID, "他人评论");
        when(commentMapper.selectById(COMMENT_ID)).thenReturn(authorComment);
        when(commentMapper.selectById(COMMENT_ID + 1)).thenReturn(otherComment);
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());
        when(annotationAccessService.requireReport(REPORT_ID, Role.ADMIN)).thenReturn(report());

        service.delete(USER_ID, ANNOTATION_ID, COMMENT_ID);
        service.delete(USER_ID, ANNOTATION_ID, COMMENT_ID + 1);

        verify(commentMapper).deleteById(COMMENT_ID);
        verify(commentMapper).deleteById(COMMENT_ID + 1);
        ArgumentCaptor<AnnotationEvent> captor = ArgumentCaptor.forClass(AnnotationEvent.class);
        verify(eventPublisher, org.mockito.Mockito.times(2)).publish(captor.capture());
        assertThat(captor.getAllValues()).extracting(AnnotationEvent::getType)
                .containsOnly("comment_deleted");
    }

    @Test
    @DisplayName("评论不存在或不属于该批注返回 7016")
    void commentNotFoundReturns7016() {
        stubUpdateContext();
        when(commentMapper.selectById(COMMENT_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.update(USER_ID, ANNOTATION_ID, COMMENT_ID, "内容"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(7016));

        AnnotationComment otherAnnotationComment = comment(COMMENT_ID + 1, USER_ID, "别的批注");
        otherAnnotationComment.setAnnotationId(ANNOTATION_ID + 1);
        when(commentMapper.selectById(COMMENT_ID + 1)).thenReturn(otherAnnotationComment);

        assertThatThrownBy(() -> service.update(USER_ID, ANNOTATION_ID, COMMENT_ID + 1, "内容"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(7016));
    }

    private void stubCreateContext() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID))
                .thenReturn(annotation());
        when(annotationAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());
    }

    private void stubUpdateContext() {
        when(annotationAccessService.requireAnnotation(ANNOTATION_ID))
                .thenReturn(annotation());
    }

    private void stubInsertCommentId() {
        doAnswer(invocation -> {
            AnnotationComment inserted = invocation.getArgument(0);
            inserted.setId(COMMENT_ID);
            return 1;
        }).when(commentMapper).insert(any(AnnotationComment.class));
    }

    private Annotation annotation() {
        return Annotation.builder()
                .id(ANNOTATION_ID)
                .reportId(REPORT_ID)
                .userId(USER_ID)
                .blockId("block-a")
                .status("open")
                .build();
    }

    private Report report() {
        return Report.builder().id(REPORT_ID).teamId(TEAM_ID).build();
    }

    private AnnotationComment comment(Long id, Long userId, String content) {
        return AnnotationComment.builder()
                .id(id)
                .annotationId(ANNOTATION_ID)
                .userId(userId)
                .content(content)
                .aiGenerated(false)
                .createdAt(LocalDateTime.of(2026, 1, 1, 10, 0, 0))
                .build();
    }

    private TeamMember member(Long userId) {
        return TeamMember.builder()
                .teamId(TEAM_ID)
                .userId(userId)
                .role("viewer")
                .status("active")
                .build();
    }

    private User user(Long id, String nickname, String email) {
        return User.builder().id(id).nickname(nickname).email(email).build();
    }
}
