package com.marketai.backend.board;

import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.listener.BoardActivityListener;
import com.marketai.backend.board.service.ActivityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

/**
 * 看板活动监听器单元测试：记录成功与异常吞掉两种路径。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("看板活动监听器")
class BoardActivityListenerTest {

    @Mock
    private ActivityService activityService;

    private BoardActivityListener listener;

    @BeforeEach
    void setUp() {
        listener = new BoardActivityListener(activityService);
    }

    @Test
    @DisplayName("活动落库失败时只记日志，不向调用方抛出")
    void listenerSwallowsRecordFailure() {
        BoardActivityEvent event = BoardActivityEvent.builder()
                .teamId(10L)
                .actorUserId(1L)
                .entityId(50L)
                .action("updated")
                .build();
        doThrow(new RuntimeException("数据库异常")).when(activityService).record(event);

        assertThatCode(() -> listener.onBoardActivity(event)).doesNotThrowAnyException();
        verify(activityService).record(event);
    }
}
