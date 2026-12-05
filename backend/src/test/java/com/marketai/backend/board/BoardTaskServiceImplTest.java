package com.marketai.backend.board;

import com.marketai.backend.board.entity.BoardTask;
import com.marketai.backend.board.mapper.BoardCommentMapper;
import com.marketai.backend.board.mapper.BoardTaskMapper;
import com.marketai.backend.board.service.impl.BoardTaskServiceImpl;
import com.marketai.backend.board.vo.BoardCommentCountVO;
import com.marketai.backend.board.vo.BoardTaskVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Project;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("看板任务服务")
class BoardTaskServiceImplTest {

    private static final Long PROJECT_ID = 100L;
    private static final Long TEAM_ID = 10L;

    @Mock
    private BoardTaskMapper taskMapper;

    @Mock
    private BoardCommentMapper commentMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private TeamAccessService teamAccessService;

    private BoardTaskServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new BoardTaskServiceImpl(taskMapper, commentMapper, userMapper, teamAccessService);
    }

    @Test
    @DisplayName("列表始终返回四个固定状态键")
    void listGrouped_returnsFixedKeysEvenWhenEmpty() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of());

        Map<String, List<BoardTaskVO>> result = service.listGrouped(PROJECT_ID);

        assertThat(result.keySet()).containsExactly("todo", "in_progress", "review", "done");
        assertThat(result.values()).allMatch(List::isEmpty);
    }

    @Test
    @DisplayName("同列按 position 再按 id 升序")
    void listGrouped_sortsByPositionThenId() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project());
        // 输入置乱：todo: id=2/position=1000, id=1/position=1000, id=3/position=2000
        when(taskMapper.selectList(any())).thenReturn(List.of(
                task(2L, "todo", 1000, null),
                task(1L, "todo", 1000, null),
                task(3L, "todo", 2000, null)));

        Map<String, List<BoardTaskVO>> result = service.listGrouped(PROJECT_ID);

        assertThat(result.get("todo")).extracting(BoardTaskVO::getId)
                .containsExactly(1L, 2L, 3L);
    }

    @Test
    @DisplayName("填充负责人、创建者、评论数与子任务数")
    void listGrouped_mapsUsersAndCounts() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project());
        // 任务 A(position 1000, assignee 7) + 子任务 A2(parent=A)
        BoardTask a = task(1L, "todo", 1000, null);
        a.setAssigneeId(7L);
        a.setCreatedByUserId(8L);
        BoardTask a2 = task(2L, "todo", 2000, 1L);
        a2.setCreatedByUserId(8L);
        when(taskMapper.selectList(any())).thenReturn(List.of(a, a2));

        when(commentMapper.countByTaskIds(anyList()))
                .thenReturn(List.of(new BoardCommentCountVO(1L, 2L)));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(7L, "负责人"),
                user(8L, "创建者")));

        Map<String, List<BoardTaskVO>> result = service.listGrouped(PROJECT_ID);

        BoardTaskVO taskA = result.get("todo").stream()
                .filter(vo -> vo.getId().equals(1L))
                .findFirst()
                .orElseThrow();
        assertThat(taskA.getAssignee().getId()).isEqualTo(7L);
        assertThat(taskA.getCreatedBy().getId()).isEqualTo(8L);
        assertThat(taskA.getCommentCount()).isEqualTo(2L);
        assertThat(taskA.getSubtaskCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("跨团队项目返回 8002")
    void listGrouped_rejectsCrossTeamProject() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.listGrouped(PROJECT_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8002));
    }

    private Project project() {
        return Project.builder().id(PROJECT_ID).teamId(TEAM_ID).name("测试项目").build();
    }

    private BoardTask task(Long id, String status, int position, Long parentTaskId) {
        return BoardTask.builder()
                .id(id)
                .projectId(PROJECT_ID)
                .teamId(TEAM_ID)
                .status(status)
                .title("任务" + id)
                .position(position)
                .parentTaskId(parentTaskId)
                .build();
    }

    private com.marketai.backend.entity.User user(Long id, String nickname) {
        return com.marketai.backend.entity.User.builder()
                .id(id)
                .nickname(nickname)
                .build();
    }
}
