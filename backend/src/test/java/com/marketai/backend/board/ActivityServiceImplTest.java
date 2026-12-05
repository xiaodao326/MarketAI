package com.marketai.backend.board;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.board.entity.ActivityLog;
import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.mapper.ActivityLogMapper;
import com.marketai.backend.board.service.impl.ActivityServiceImpl;
import com.marketai.backend.board.vo.ActivityLogVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.User;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 活动流服务单元测试：覆盖事件落库映射、默认值、limit 截断、游标筛选与团队权限。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("活动流服务")
class ActivityServiceImplTest {

    private static final Long TEAM_ID = 10L;
    private static final Long USER_ID = 1L;
    private static final Long TASK_ID = 50L;

    @Mock
    private ActivityLogMapper activityLogMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private TeamAccessService teamAccessService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private ActivityServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ActivityServiceImpl(activityLogMapper, userMapper, teamAccessService, objectMapper);
    }

    @Test
    @DisplayName("记录活动映射全部字段并序列化 metadata")
    void recordMapsFieldsAndSerializesMetadata() throws Exception {
        when(activityLogMapper.insert(any(ActivityLog.class))).thenAnswer(invocation -> {
            ActivityLog log = invocation.getArgument(0);
            log.setId(700L);
            return 1;
        });
        when(userMapper.selectById(USER_ID)).thenReturn(user(USER_ID, "张三"));

        BoardActivityEvent event = BoardActivityEvent.builder()
                .teamId(TEAM_ID)
                .actorUserId(USER_ID)
                .entityId(TASK_ID)
                .action("updated")
                .metadata(Map.of("oldStatus", "todo"))
                .build();

        ActivityLogVO vo = service.record(event);

        ArgumentCaptor<ActivityLog> captor = ArgumentCaptor.forClass(ActivityLog.class);
        verify(activityLogMapper).insert(captor.capture());
        ActivityLog saved = captor.getValue();
        assertThat(saved.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(saved.getUserId()).isEqualTo(USER_ID);
        assertThat(saved.getActorType()).isEqualTo("user");
        assertThat(saved.getAction()).isEqualTo("updated");
        assertThat(saved.getEntityType()).isEqualTo("task");
        assertThat(saved.getEntityId()).isEqualTo(TASK_ID);
        assertThat(saved.getCreatedAt()).isNotNull();
        Map<String, Object> stored = objectMapper.readValue(saved.getMetadata(),
                new TypeReference<Map<String, Object>>() {
                });
        assertThat(stored).containsEntry("oldStatus", "todo");

        assertThat(vo.getId()).isEqualTo(700L);
        assertThat(vo.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(vo.getActorId()).isEqualTo(USER_ID);
        assertThat(vo.getActorType()).isEqualTo("user");
        assertThat(vo.getAction()).isEqualTo("updated");
        assertThat(vo.getEntityType()).isEqualTo("task");
        assertThat(vo.getEntityId()).isEqualTo(TASK_ID);
        assertThat(vo.getMetadata()).containsEntry("oldStatus", "todo");
        assertThat(vo.getCreatedAt()).isNotNull();
        assertThat(vo.getActor()).isNotNull();
        assertThat(vo.getActor().getId()).isEqualTo(USER_ID);
    }

    @Test
    @DisplayName("actorType 缺省为 user，entityType 缺省为 task")
    void recordDefaultsActorTypeToUser() {
        BoardActivityEvent event = BoardActivityEvent.builder()
                .teamId(TEAM_ID)
                .entityId(TASK_ID)
                .action("deleted")
                .build();

        service.record(event);

        ArgumentCaptor<ActivityLog> captor = ArgumentCaptor.forClass(ActivityLog.class);
        verify(activityLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getActorType()).isEqualTo("user");
        assertThat(captor.getValue().getEntityType()).isEqualTo("task");
        assertThat(captor.getValue().getMetadata()).isNull();
        // 无 actorUserId 时不查询用户
        verify(userMapper, never()).selectById(any());
    }

    @Test
    @DisplayName("limit=0 截断为 1，limit=500 截断为 100，默认传 20 保持不变")
    void listClampsLimitAndDefaultsTo20() {
        when(activityLogMapper.selectFeed(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of());

        service.list(TEAM_ID, 0, null, null, null);
        service.list(TEAM_ID, 500, null, null, null);
        service.list(TEAM_ID, 20, null, null, null);

        verify(activityLogMapper).selectFeed(TEAM_ID, null, null, null, 1);
        verify(activityLogMapper).selectFeed(TEAM_ID, null, null, null, 100);
        verify(activityLogMapper).selectFeed(TEAM_ID, null, null, null, 20);
    }

    @Test
    @DisplayName("列表透传游标与实体筛选，并解析 metadata、批量加载 actor")
    void listPassesCursorAndEntityFilters() throws Exception {
        when(activityLogMapper.selectFeed(TEAM_ID, "task", TASK_ID, 99L, 20))
                .thenReturn(List.of(ActivityLog.builder()
                        .id(88L)
                        .teamId(TEAM_ID)
                        .userId(USER_ID)
                        .actorType("user")
                        .action("commented")
                        .entityType("task")
                        .entityId(TASK_ID)
                        .metadata(objectMapper.writeValueAsString(Map.of("title", "测试任务")))
                        .createdAt(LocalDateTime.of(2026, 12, 5, 10, 0))
                        .build()));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(user(USER_ID, "张三")));

        List<ActivityLogVO> items = service.list(TEAM_ID, 20, 99L, "task", TASK_ID);

        assertThat(items).hasSize(1);
        ActivityLogVO vo = items.get(0);
        assertThat(vo.getId()).isEqualTo(88L);
        assertThat(vo.getActorId()).isEqualTo(USER_ID);
        assertThat(vo.getActor().getNickname()).isEqualTo("张三");
        assertThat(vo.getMetadata()).containsEntry("title", "测试任务");
        assertThat(vo.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("跨团队查询透传 8002")
    void listRejectsCrossTeam() {
        when(teamAccessService.requireTeamRole(TEAM_ID, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.list(TEAM_ID, 20, null, null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(8002));

        verify(activityLogMapper, never()).selectFeed(any(), any(), any(), any(), anyInt());
    }

    private User user(Long id, String nickname) {
        return User.builder()
                .id(id)
                .nickname(nickname)
                .avatarUrl("avatar.png")
                .build();
    }
}
