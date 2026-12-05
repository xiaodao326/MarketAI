package com.marketai.backend.annotation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.annotation.entity.AnnotationComment;
import com.marketai.backend.annotation.mapper.AnnotationCommentMapper;
import com.marketai.backend.annotation.mapper.AnnotationMapper;
import com.marketai.backend.annotation.service.impl.AnnotationServiceImpl;
import com.marketai.backend.annotation.vo.AnnotationCommentVO;
import com.marketai.backend.annotation.vo.AnnotationSelectionVO;
import com.marketai.backend.annotation.vo.AnnotationVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.common.vo.UserBriefVO;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批注服务单元测试：覆盖列表排序、评论分组、作者/提及信息批量填充与跨团队校验。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("批注服务")
class AnnotationServiceImplTest {

    private static final Long REPORT_ID = 900L;
    private static final Long TEAM_ID = 10L;
    private static final Long USER_ID = 1L;

    @Mock
    private AnnotationMapper annotationMapper;

    @Mock
    private AnnotationCommentMapper commentMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private TeamAccessService teamAccessService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private AnnotationServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AnnotationServiceImpl(annotationMapper, commentMapper, userMapper,
                teamAccessService, objectMapper);
    }

    @Test
    @DisplayName("列表按创建时间排序并按批注分组评论")
    void listReturnsAnnotationsWithCommentsGrouped() throws Exception {
        when(teamAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());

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
        when(teamAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.list(REPORT_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8002));
        verify(annotationMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("没有批注时返回空列表且不查询评论")
    void listReturnsEmptyForReportWithoutAnnotations() {
        when(teamAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());
        when(annotationMapper.selectList(any())).thenReturn(List.of());

        assertThat(service.list(REPORT_ID)).isEmpty();
        verify(commentMapper, never()).selectList(any());
        verify(userMapper, never()).selectBatchIds(anyCollection());
    }

    @Test
    @DisplayName("JSON 解析失败时降级为空值而不是抛错")
    void listDegradesMalformedJson() {
        when(teamAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());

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

    private Report report() {
        return Report.builder().id(REPORT_ID).teamId(TEAM_ID).build();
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
