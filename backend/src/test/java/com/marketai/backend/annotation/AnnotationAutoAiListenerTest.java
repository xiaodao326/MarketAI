package com.marketai.backend.annotation;

import com.marketai.backend.annotation.event.AnnotationCommentCreatedEvent;
import com.marketai.backend.annotation.listener.AnnotationAutoAiListener;
import com.marketai.backend.annotation.service.AnnotationAiService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

/**
 * 自动 AI 共识监听器测试：事件转调与异常吞掉。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("批注自动 AI 监听器")
class AnnotationAutoAiListenerTest {

    private static final Long ANNOTATION_ID = 700L;

    @Mock
    private AnnotationAiService annotationAiService;

    @InjectMocks
    private AnnotationAutoAiListener listener;

    @Test
    @DisplayName("评论创建事件转调自动共识分析")
    void onCommentCreatedDelegatesToService() {
        listener.onCommentCreated(AnnotationCommentCreatedEvent.builder()
                .annotationId(ANNOTATION_ID)
                .build());

        verify(annotationAiService).handleCommentCreated(ANNOTATION_ID);
    }

    @Test
    @DisplayName("自动分析异常不影响评论写入")
    void onCommentCreatedSwallowsException() {
        doThrow(new RuntimeException("AI 不可用"))
                .when(annotationAiService).handleCommentCreated(ANNOTATION_ID);

        assertThatCode(() -> listener.onCommentCreated(AnnotationCommentCreatedEvent.builder()
                .annotationId(ANNOTATION_ID)
                .build())).doesNotThrowAnyException();
    }
}
