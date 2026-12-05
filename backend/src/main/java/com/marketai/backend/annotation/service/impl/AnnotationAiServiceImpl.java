package com.marketai.backend.annotation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.llm.LLMFactory;
import com.marketai.backend.ai.llm.PromptTemplate;
import com.marketai.backend.ai.llm.dto.ChatRequest;
import com.marketai.backend.annotation.dto.AnnotationAiResult;
import com.marketai.backend.annotation.dto.SelectionInfo;
import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.annotation.entity.AnnotationComment;
import com.marketai.backend.annotation.event.AnnotationEvent;
import com.marketai.backend.annotation.event.AnnotationEventPublisher;
import com.marketai.backend.annotation.mapper.AnnotationCommentMapper;
import com.marketai.backend.annotation.mapper.AnnotationMapper;
import com.marketai.backend.annotation.service.AnnotationAccessService;
import com.marketai.backend.annotation.service.AnnotationAiService;
import com.marketai.backend.annotation.service.AnnotationCommentService;
import com.marketai.backend.annotation.service.AnnotationService;
import com.marketai.backend.annotation.support.AnnotationBlockSupport;
import com.marketai.backend.annotation.support.AnnotationSuggestionCache;
import com.marketai.backend.annotation.support.CachedSuggestion;
import com.marketai.backend.annotation.vo.AiSuggestionVO;
import com.marketai.backend.annotation.vo.AnnotationCommentVO;
import com.marketai.backend.annotation.vo.AnnotationVO;
import com.marketai.backend.annotation.vo.ApplySuggestionVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.ReportVersion;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.ReportVersionMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.service.report.ReportBlockValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 批注 AI 服务实现。
 * <p>手动建议由当前用户触发，先校验 editor 角色；任何 LLM 异常或空白结果统一映射为 7018，
 * 成功时插入一条 AI 评论并缓存建议供 apply 使用。</p>
 * <p>自动共识分析运行在 {@code AFTER_COMMIT} 异步线程，此时没有团队上下文，
 * 因此直接按批注/报告主键读取数据，不做角色校验；评论数不足、最后一条是 AI 评论或未抢到
 * Redis 锁时直接跳过。所有失败只记日志，不影响已经提交的评论。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnotationAiServiceImpl implements AnnotationAiService {

    /** 送入 Prompt 的 block 文本上限 */
    private static final int BLOCK_TEXT_MAX_LENGTH = 4000;

    /** 送入 Prompt 的评论线程上限 */
    private static final int COMMENTS_MAX_LENGTH = 6000;

    /** 自动分析最少评论数 */
    private static final int AUTO_MIN_COMMENTS = 3;

    private static final String SYSTEM_PROMPT =
            "你是报告批注 AI 助手，只返回合法 JSON，不要输出 JSON 之外的任何解释。";

    private final AnnotationAccessService annotationAccessService;
    private final ReportMapper reportMapper;
    private final AnnotationCommentMapper commentMapper;
    private final UserMapper userMapper;
    private final ReportBlockValidator blockValidator;
    private final AnnotationBlockSupport blockSupport;
    private final AnnotationSuggestionCache suggestionCache;
    private final AnnotationCommentService annotationCommentService;
    private final LLMFactory llmFactory;
    private final ObjectMapper objectMapper;
    private final AnnotationMapper annotationMapper;
    private final ReportVersionMapper reportVersionMapper;
    private final AnnotationService annotationService;
    private final AnnotationEventPublisher eventPublisher;

    @Override
    public AiSuggestionVO suggest(Long userId, Long annotationId) {
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        // 生成/应用 AI 建议会修改报告内容，要求 editor 及以上
        Report report = annotationAccessService.requireReport(annotation.getReportId(), Role.EDITOR);
        List<AnnotationComment> comments = loadComments(annotationId);

        AnnotationAiResult result;
        try {
            result = callLlm("annotation_suggestion", annotation, report, comments);
        } catch (Exception e) {
            log.warn("手动 AI 建议生成失败: annotationId={}, 原因={}", annotationId, e.getMessage(), e);
            throw new BusinessException(ResultCode.ANNOTATION_AI_SUGGESTION_FAILED);
        }

        String suggestion = trimToNull(result == null ? null : result.getSuggestion());
        String modifiedContent = trimToNull(result == null ? null : result.getModifiedContent());
        if (suggestion == null || modifiedContent == null) {
            log.warn("手动 AI 建议结果为空: annotationId={}", annotationId);
            throw new BusinessException(ResultCode.ANNOTATION_AI_SUGGESTION_FAILED);
        }

        // 手动建议同样落成 AI 评论，保证刷新后线程里仍能看到
        AnnotationCommentVO comment = annotationCommentService.createAiComment(
                userId, annotationId, suggestion);
        saveSuggestion(annotationId, annotation.getBlockId(), suggestion, result.getModifiedContent());

        return AiSuggestionVO.builder()
                .suggestion(suggestion)
                .modifiedBlockContent(result.getModifiedContent())
                .comment(comment)
                .build();
    }

    @Override
    @Transactional
    public ApplySuggestionVO apply(Long userId, Long annotationId) {
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        // 应用建议会修改报告内容，要求 editor 及以上
        Report report = annotationAccessService.requireReport(annotation.getReportId(), Role.EDITOR);
        // 只有待讨论的批注可以应用建议；已解决/已转任务的批注是终态
        if (!"open".equals(annotation.getStatus())) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "该批注已处理，无法应用建议");
        }

        CachedSuggestion cached = suggestionCache.get(annotationId);
        if (cached == null
                || cached.getModifiedBlockContent() == null
                || cached.getModifiedBlockContent().isBlank()
                || !Objects.equals(cached.getBlockId(), annotation.getBlockId())) {
            // 缓存过期、内容为空或与批注 block 不一致均视为建议不可用
            throw new BusinessException(ResultCode.ANNOTATION_AI_SUGGESTION_NOT_FOUND);
        }

        List<ReportBlock> blocks = blockValidator.parseBlocks(report.getBlocks());
        ReportBlock target = blocks.stream()
                .filter(block -> Objects.equals(block.getId(), annotation.getBlockId()))
                .findFirst()
                .orElse(null);
        if (target == null || !blockSupport.supportsAiApply(target.getType())) {
            throw new BusinessException(ResultCode.ANNOTATION_BLOCK_NOT_SUPPORTED);
        }

        // 复制 config 后再修改，避免依赖输入 Map 的可变性
        Map<String, Object> config = target.getConfig() == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(target.getConfig());
        String content = cached.getModifiedBlockContent();
        if ("rich_text".equals(target.getType())) {
            // AI 输出按不可信 HTML 处理，写入报告前净化
            config.put("html", Jsoup.clean(content, Safelist.relaxed()));
        } else {
            config.put("content", content);
        }
        target.setConfig(config);

        String newBlocks = blockValidator.writeBlocks(blocks);
        report.setBlocks(newBlocks);
        report.setVersion(report.getVersion() + 1);
        reportMapper.updateById(report);

        LocalDateTime now = LocalDateTime.now();
        // 保存应用后的完整快照，便于后续查看/回滚（本阶段暂无回滚 UI）
        reportVersionMapper.insert(ReportVersion.builder()
                .reportId(report.getId())
                .version(report.getVersion())
                .blocks(newBlocks)
                .changedBy("ai")
                .changeDescription("根据批注 #" + annotationId + " 的 AI 建议修改")
                .createdByUserId(userId)
                .createdAt(now)
                .build());

        annotation.setStatus("resolved");
        annotation.setResolvedByUserId(userId);
        annotation.setResolvedAt(now);
        // 数据库 updated_at 由 ON UPDATE 维护，这里同步内存值供响应使用
        annotation.setUpdatedAt(now);
        annotationMapper.updateById(annotation);

        // 建议已被消费，防止重复应用
        suggestionCache.evict(annotationId);

        // 复用批注服务组装带评论的 VO，避免重复实现 VO 拼装
        AnnotationVO annotationVO = annotationService.get(annotationId);
        eventPublisher.publish(AnnotationEvent.builder()
                .reportId(annotation.getReportId())
                .teamId(report.getTeamId())
                .annotationId(annotationId)
                .actorUserId(userId)
                .type("annotation_updated")
                .data(annotationVO)
                .build());

        return ApplySuggestionVO.builder()
                .blockId(annotation.getBlockId())
                .version(report.getVersion())
                .annotation(annotationVO)
                .build();
    }

    @Override
    public void handleCommentCreated(Long annotationId) {
        if (annotationId == null) {
            return;
        }
        try {
            Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
            List<AnnotationComment> comments = loadComments(annotationId);
            if (comments.size() < AUTO_MIN_COMMENTS) {
                return;
            }
            // 最后一条是 AI 评论说明已经给过建议，等待用户继续讨论即可
            if (Boolean.TRUE.equals(comments.get(comments.size() - 1).getAiGenerated())) {
                return;
            }
            if (!suggestionCache.tryLock(annotationId)) {
                log.debug("批注 {} 自动 AI 分析已在执行，跳过本次触发", annotationId);
                return;
            }

            try {
                Report report = reportMapper.selectById(annotation.getReportId());
                AnnotationAiResult result = callLlm("annotation_consensus", annotation, report, comments);
                if (result == null || !Boolean.TRUE.equals(result.getConsensus())) {
                    return;
                }
                String suggestion = trimToNull(result.getSuggestion());
                if (suggestion == null) {
                    return;
                }

                // 自动评论归属批注作者，便于线程展示与审计
                annotationCommentService.createAiComment(
                        annotation.getUserId(), annotationId, suggestion);
                saveSuggestion(annotationId, annotation.getBlockId(), suggestion,
                        result.getModifiedContent());
            } finally {
                suggestionCache.releaseLock(annotationId);
            }
        } catch (Exception e) {
            // 自动分析是尽力而为，失败不能影响评论写入
            log.warn("自动 AI 共识分析失败: annotationId={}, 原因={}", annotationId, e.getMessage(), e);
        }
    }

    /**
     * 渲染 Prompt 并调用结构化 LLM。
     */
    private AnnotationAiResult callLlm(String promptName, Annotation annotation, Report report,
                                       List<AnnotationComment> comments) {
        String userContent = PromptTemplate.load(promptName).render(Map.of(
                "reportTitle", safe(report == null ? null : report.getTitle()),
                "blockType", safe(blockType(report, annotation.getBlockId())),
                "blockText", blockText(report, annotation.getBlockId()),
                "selectionText", selectionText(annotation.getSelection()),
                "comments", commentsText(comments)));
        return llmFactory.getProvider()
                .chatStructured(ChatRequest.of(SYSTEM_PROMPT, userContent), AnnotationAiResult.class);
    }

    /**
     * 建议缓存不参与业务事务；写入失败只记日志，不影响已经生成的评论与建议。
     * <p>apply 时读不到缓存会返回 7017，用户可重新生成建议。</p>
     */
    private void saveSuggestion(Long annotationId, String blockId, String suggestion,
                                String modifiedContent) {
        try {
            suggestionCache.save(annotationId, CachedSuggestion.builder()
                    .suggestion(suggestion)
                    .modifiedBlockContent(modifiedContent)
                    .blockId(blockId)
                    .createdAt(LocalDateTime.now())
                    .build());
        } catch (Exception e) {
            log.warn("AI 建议缓存写入失败: annotationId={}, 原因={}", annotationId, e.getMessage(), e);
        }
    }

    /**
     * 按 created_at、id 升序加载评论；MyBatis 返回 null 时按空列表处理。
     */
    private List<AnnotationComment> loadComments(Long annotationId) {
        List<AnnotationComment> comments = commentMapper.selectList(
                new LambdaQueryWrapper<AnnotationComment>()
                        .eq(AnnotationComment::getAnnotationId, annotationId)
                        .orderByAsc(AnnotationComment::getCreatedAt)
                        .orderByAsc(AnnotationComment::getId));
        if (comments == null) {
            return List.of();
        }
        return comments.stream()
                .sorted(Comparator.comparing(AnnotationComment::getCreatedAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(AnnotationComment::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();
    }

    /**
     * 在报告 blocks 中定位目标 block，找不到或报告为空返回 null。
     */
    private ReportBlock findBlock(Report report, String blockId) {
        if (report == null || blockId == null) {
            return null;
        }
        return blockValidator.parseBlocks(report.getBlocks()).stream()
                .filter(block -> Objects.equals(block.getId(), blockId))
                .findFirst()
                .orElse(null);
    }

    private String blockType(Report report, String blockId) {
        ReportBlock block = findBlock(report, blockId);
        return block == null ? null : block.getType();
    }

    /**
     * 抽取 block 可读文本并截断到 4000 字符。
     */
    private String blockText(Report report, String blockId) {
        ReportBlock block = findBlock(report, blockId);
        if (block == null) {
            return "";
        }
        return truncate(safe(blockSupport.extractText(block)), BLOCK_TEXT_MAX_LENGTH);
    }

    /**
     * 解析批注选区 JSON，只把选中文本送入 Prompt。
     */
    private String selectionText(String selectionJson) {
        if (selectionJson == null || selectionJson.isBlank()) {
            return "";
        }
        try {
            SelectionInfo selection = objectMapper.readValue(selectionJson, SelectionInfo.class);
            return selection == null ? "" : safe(selection.getText());
        } catch (JsonProcessingException e) {
            return "";
        }
    }

    /**
     * 把评论线程格式化为「作者（AI 标记）: 内容」，总长度不超过 6000 字符。
     */
    private String commentsText(List<AnnotationComment> comments) {
        if (comments == null || comments.isEmpty()) {
            return "";
        }
        Map<Long, User> users = loadUsers(comments);
        StringBuilder builder = new StringBuilder();
        for (AnnotationComment comment : comments) {
            User author = users.get(comment.getUserId());
            String name = author == null || author.getNickname() == null
                    ? "用户" + comment.getUserId()
                    : author.getNickname();
            String marker = Boolean.TRUE.equals(comment.getAiGenerated()) ? "[AI] " : "";
            builder.append("- ").append(name).append(' ').append(marker)
                    .append(": ").append(safe(comment.getContent())).append('\n');
            if (builder.length() >= COMMENTS_MAX_LENGTH) {
                break;
            }
        }
        return truncate(builder.toString(), COMMENTS_MAX_LENGTH);
    }

    /**
     * 批量加载评论作者；无评论或查询为空时返回空 Map。
     */
    private Map<Long, User> loadUsers(List<AnnotationComment> comments) {
        Map<Long, User> users = new HashMap<>();
        List<Long> userIds = comments.stream()
                .map(AnnotationComment::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (userIds.isEmpty()) {
            return users;
        }
        List<User> loaded = userMapper.selectBatchIds(userIds);
        if (loaded != null) {
            for (User user : loaded) {
                users.put(user.getId(), user);
            }
        }
        return users;
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
