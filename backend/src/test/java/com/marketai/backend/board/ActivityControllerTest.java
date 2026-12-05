package com.marketai.backend.board;

import com.marketai.backend.board.controller.ActivityController;
import com.marketai.backend.board.service.ActivityService;
import com.marketai.backend.board.vo.ActivityLogVO;
import com.marketai.backend.common.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 活动流控制器单元测试：覆盖 limit 截断、默认分页与 hasMore 计算口径。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("活动流控制器")
class ActivityControllerTest {

    private static final Long TEAM_ID = 10L;

    @Mock
    private ActivityService activityService;

    private ActivityController controller;

    @BeforeEach
    void setUp() {
        controller = new ActivityController(activityService);
    }

    @Test
    @DisplayName("limit=500 截断为 100，满页返回 hasMore=true")
    void listCapsLimitAndComputesHasMore() {
        when(activityService.list(TEAM_ID, 100, null, null, null)).thenReturn(items(100));

        Result<Map<String, Object>> result = controller.listActivities(TEAM_ID, 500, null, null, null);

        verify(activityService).list(TEAM_ID, 100, null, null, null);
        assertThat(result.getCode()).isZero();
        assertThat((List<?>) result.getData().get("items")).hasSize(100);
        assertThat(result.getData().get("hasMore")).isEqualTo(true);
    }

    @Test
    @DisplayName("limit=0 截断为 1")
    void listClampsZeroLimitToOne() {
        when(activityService.list(TEAM_ID, 1, null, null, null)).thenReturn(items(1));

        Result<Map<String, Object>> result = controller.listActivities(TEAM_ID, 0, null, null, null);

        verify(activityService).list(TEAM_ID, 1, null, null, null);
        assertThat(result.getData().get("hasMore")).isEqualTo(true);
    }

    @Test
    @DisplayName("limit 缺省值为 20，满页时 hasMore=true")
    void listUsesDefaultLimitTwenty() throws Exception {
        Method method = ActivityController.class.getMethod("listActivities",
                Long.class, int.class, Long.class, String.class, Long.class);
        RequestParam limitParam = method.getParameters()[1].getAnnotation(RequestParam.class);
        assertThat(limitParam.defaultValue()).isEqualTo("20");

        when(activityService.list(TEAM_ID, 20, null, null, null)).thenReturn(items(20));

        Result<Map<String, Object>> result = controller.listActivities(TEAM_ID, 20, null, null, null);

        verify(activityService).list(TEAM_ID, 20, null, null, null);
        assertThat(result.getData().get("hasMore")).isEqualTo(true);
    }

    private List<ActivityLogVO> items(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> ActivityLogVO.builder().id((long) i).build())
                .toList();
    }
}
