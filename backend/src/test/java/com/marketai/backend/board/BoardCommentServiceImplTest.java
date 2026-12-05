package com.marketai.backend.board;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.board.dto.CreateCommentRequest;
import com.marketai.backend.board.entity.BoardComment;
import com.marketai.backend.board.entity.BoardTask;
import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.event.BoardActivityPublisher;
import com.marketai.backend.board.mapper.BoardCommentMapper;
import com.marketai.backend.board.mapper.BoardTaskMapper;
import com.marketai.backend.board.service.impl.BoardCommentServiceImpl;
import com.marketai.backend.board.support.BoardMentionParser;
import com.marketai.backend.board.vo.BoardCommentVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 看板评论服务单元测试：覆盖 Markdown 原文保存、@ 提及解析、事件发布与列表排序。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("看板评论服务")
class BoardCommentServiceImplTest {

    private static final Long PROJECT_ID = 100L;
    private static final Long TEAM_ID = 10L;
    private static final Long USER_ID = 1L;
    private static final Long TASK_ID = 50L;
    private static final Long COMMENT_ID = 500L;

    @Mock
    private BoardCommentMapper commentMapper;

    @Mock
    private BoardTaskMapper taskMapper;

    @Mock
    private TeamMemberMapper teamMemberMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private TeamAccessService teamAccessService;

    @Mock
    private BoardActivityPublisher activityPublisher;

    private final BoardMentionParser mentionParser = new BoardMentionParser();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private BoardCommentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new BoardCommentServiceImpl(commentMapper, taskMapper, teamMemberMapper,
                userMapper, teamAccessService, activityPublisher, mentionParser, objectMapper);
    }

    @Test
    @DisplayName("创建评论保留 Markdown 原文并保存提及用户 JSON")
    void createStoresRawMarkdownAndMentionIds() throws Exception {
        stubCreateContext();
        when(teamMemberMapper.selectList(any()))
                .thenReturn(List.of(member(USER_ID), member(3L)));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(USER_ID, "作者", "author@example.com"),
                user(3L, "张三", "zhang@example.com")));

        BoardCommentVO vo = service.create(USER_ID, TASK_ID, request("  **请看** @张三  "));

        ArgumentCaptor<BoardComment> captor = ArgumentCaptor.forClass(BoardComment.class);
        verify(commentMapper).insert(captor.capture());
        BoardComment inserted = captor.getValue();
        assertThat(inserted.getContent()).isEqualTo("**请看** @张三");
        List<Long> mentioned = objectMapper.readValue(inserted.getMentionedUsers(),
                new TypeReference<List<Long>>() {
                });
        assertThat(mentioned).containsExactly(3L);
        assertThat(vo.getContent()).isEqualTo("**请看** @张三");
        assertThat(vo.getAuthor().getId()).isEqualTo(USER_ID);
        // POST 响应与其他客户端收到的 WS 消息必须带时间戳
        assertThat(inserted.getCreatedAt()).isNotNull();
        assertThat(inserted.getUpdatedAt()).isNotNull();
        assertThat(vo.getCreatedAt()).isNotNull();
        assertThat(vo.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("自提及时存储包含作者，但通知列表排除作者")
    void createExcludesAuthorFromNotificationList() throws Exception {
        stubCreateContext();
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(member(USER_ID)));
        when(userMapper.selectBatchIds(anyCollection()))
                .thenReturn(List.of(user(USER_ID, "自己", null)));

        service.create(USER_ID, TASK_ID, request("@自己 记录一下"));

        ArgumentCaptor<BoardComment> commentCaptor = ArgumentCaptor.forClass(BoardComment.class);
        verify(commentMapper).insert(commentCaptor.capture());
        List<Long> mentioned = objectMapper.readValue(
                commentCaptor.getValue().getMentionedUsers(), new TypeReference<List<Long>>() {
                });
        assertThat(mentioned).containsExactly(USER_ID);

        ArgumentCaptor<BoardActivityEvent> eventCaptor = ArgumentCaptor.forClass(BoardActivityEvent.class);
        verify(activityPublisher, org.mockito.Mockito.times(2)).publish(eventCaptor.capture());
        BoardActivityEvent mentionEvent = eventCaptor.getAllValues().get(1);
        assertThat(mentionEvent.getAction()).isEqualTo("mentioned");
        assertThat(mentionEvent.getMentionedUserIds()).isEmpty();
    }

    @Test
    @DisplayName("有他人提及时发布评论与提及两个事件")
    void createPublishesCommentAndMentionEvents() {
        stubCreateContext();
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(member(USER_ID), member(3L)));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(USER_ID, "作者", "author@example.com"),
                user(3L, "李四", "li@example.com")));

        BoardCommentVO vo = service.create(USER_ID, TASK_ID, request("@李四 请处理"));

        ArgumentCaptor<BoardActivityEvent> captor = ArgumentCaptor.forClass(BoardActivityEvent.class);
        verify(activityPublisher, org.mockito.Mockito.times(2)).publish(captor.capture());
        List<BoardActivityEvent> events = captor.getAllValues();

        BoardActivityEvent commentEvent = events.get(0);
        assertThat(commentEvent.getAction()).isEqualTo("commented");
        assertThat(commentEvent.getWsType()).isEqualTo("comment_added");
        assertThat(commentEvent.getEntityId()).isEqualTo(TASK_ID);
        assertThat(commentEvent.getPayload()).isSameAs(vo);
        assertThat(commentEvent.getMetadata())
                .containsEntry("commentId", COMMENT_ID)
                .containsEntry("taskId", TASK_ID)
                .containsEntry("title", "测试任务");

        BoardActivityEvent mentionEvent = events.get(1);
        assertThat(mentionEvent.getAction()).isEqualTo("mentioned");
        assertThat(mentionEvent.getWsType()).isEqualTo("mention");
        assertThat(mentionEvent.getEntityId()).isEqualTo(TASK_ID);
        assertThat(mentionEvent.getMentionedUserIds()).containsExactly(3L);
        assertThat(mentionEvent.getMentionExcerpt()).isEqualTo("@李四 请处理");
        assertThat(mentionEvent.getPayload()).isInstanceOfSatisfying(Map.class, payload ->
                assertThat(payload)
                        .containsEntry("taskId", TASK_ID)
                        .containsEntry("title", "测试任务")
                        .containsEntry("excerpt", "@李四 请处理"));
    }

    @Test
    @DisplayName("列表按创建时间与 ID 升序并补全作者")
    void listReturnsAscendingWithAuthor() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project());

        BoardComment second = comment(2L, "第二条", LocalDateTime.of(2026, 1, 1, 10, 0, 2));
        BoardComment first = comment(1L, "第一条", LocalDateTime.of(2026, 1, 1, 10, 0, 0));
        BoardComment third = comment(3L, "第三条", LocalDateTime.of(2026, 1, 1, 10, 0, 1));
        when(commentMapper.selectList(any())).thenReturn(List.of(second, first, third));
        when(userMapper.selectBatchIds(anyCollection()))
                .thenReturn(List.of(user(USER_ID, "作者", null)));

        List<BoardCommentVO> result = service.list(TASK_ID);

        assertThat(result).extracting(BoardCommentVO::getId).containsExactly(1L, 3L, 2L);
        assertThat(result).allSatisfy(vo -> assertThat(vo.getAuthor().getId()).isEqualTo(USER_ID));
    }

    @Test
    @DisplayName("跨团队任务返回 8002")
    void createRejectsCrossTeamTask() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.create(USER_ID, TASK_ID, request("你好")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8002));
        verify(commentMapper, never()).insert(any());
    }

    private void stubCreateContext() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task());
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(commentMapper.insert(any())).thenAnswer(invocation -> {
            BoardComment comment = invocation.getArgument(0);
            comment.setId(COMMENT_ID);
            return 1;
        });
    }

    private CreateCommentRequest request(String content) {
        CreateCommentRequest request = new CreateCommentRequest();
        request.setContent(content);
        return request;
    }

    private BoardTask task() {
        return BoardTask.builder()
                .id(TASK_ID)
                .teamId(TEAM_ID)
                .projectId(PROJECT_ID)
                .title("测试任务")
                .build();
    }

    private Project project() {
        return Project.builder().id(PROJECT_ID).teamId(TEAM_ID).name("测试项目").build();
    }

    private TeamMember member(Long userId) {
        return TeamMember.builder().teamId(TEAM_ID).userId(userId).status("active").build();
    }

    private User user(Long id, String nickname, String email) {
        return User.builder().id(id).nickname(nickname).email(email).build();
    }

    private BoardComment comment(Long id, String content, LocalDateTime createdAt) {
        return BoardComment.builder()
                .id(id)
                .taskId(TASK_ID)
                .userId(USER_ID)
                .content(content)
                .createdAt(createdAt)
                .build();
    }
}
