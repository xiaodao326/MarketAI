package com.marketai.backend.annotation.support;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Redis 中缓存的 AI 建议快照。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CachedSuggestion {

    private String suggestion;

    private String modifiedBlockContent;

    private String blockId;

    private LocalDateTime createdAt;
}
