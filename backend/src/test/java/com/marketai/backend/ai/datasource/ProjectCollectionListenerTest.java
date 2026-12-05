package com.marketai.backend.ai.datasource;

import com.marketai.backend.event.ProjectCreatedEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 新项目首次采集监听器测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("新项目首次采集监听器")
class ProjectCollectionListenerTest {

    @Mock
    private CollectorService collectorService;

    @Test
    @DisplayName("收到项目创建事件后触发该项目采集")
    void shouldCollectProjectOnCreatedEvent() {
        ProjectCollectionListener listener = new ProjectCollectionListener(collectorService);

        listener.onProjectCreated(new ProjectCreatedEvent(107L));

        verify(collectorService).collectForProject(107L);
    }

    @Test
    @DisplayName("事件缺少项目 ID 时不触发采集")
    void shouldIgnoreEventWithoutProjectId() {
        ProjectCollectionListener listener = new ProjectCollectionListener(collectorService);

        listener.onProjectCreated(new ProjectCreatedEvent(null));

        verifyNoInteractions(collectorService);
    }

    @Test
    @DisplayName("采集异常不影响项目创建")
    void shouldSwallowCollectionFailure() {
        ProjectCollectionListener listener = new ProjectCollectionListener(collectorService);
        org.mockito.Mockito.doThrow(new RuntimeException("网络异常"))
                .when(collectorService).collectForProject(107L);

        listener.onProjectCreated(new ProjectCreatedEvent(107L));
    }
}
