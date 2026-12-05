package com.marketai.backend.annotation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.annotation.dto.CreateAnnotationRequest;
import com.marketai.backend.annotation.dto.SelectionInfo;
import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.annotation.entity.AnnotationComment;
import com.marketai.backend.annotation.event.AnnotationEvent;
import com.marketai.backend.annotation.event.AnnotationEventPublisher;
import com.marketai.backend.annotation.mapper.AnnotationCommentMapper;
import com.marketai.backend.annotation.mapper.AnnotationMapper;
import com.marketai.backend.annotation.service.AnnotationAccessService;
import com.marketai.backend.annotation.service.AnnotationCommentService;
import com.marketai.backend.annotation.service.AnnotationService;
import com.marketai.backend.annotation.support.AnnotationSuggestionCache;
import com.marketai.backend.annotation.vo.AnnotationCommentVO;
import com.marketai.backend.annotation.vo.AnnotationSelectionVO;
import com.marketai.backend.annotation.vo.AnnotationVO;
import com.marketai.backend.annotation.vo.ConvertTaskVO;
import com.marketai.backend.board.dto.CreateBoardTaskRequest;
import com.marketai.backend.board.service.BoardTaskService;
import com.marketai.backend.board.vo.BoardTaskVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.common.vo.UserBriefVO;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.service.report.ReportBlockValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 报告批注服务实现。
 * <p>列表接口一次返回批注及其评论：批注按创建时间升序，评论按 annotationId 分组、
 * 作者与提及用户批量加载；selection/mentioned_users 为数据库 JSON 列，解析失败
 * 时降级为 null/空列表，避免单条脏数据导致整个列表 500。</p>
 * <p>写操作先通过 {@link AnnotationAccessService} 加载批注（不存在 7015）并校验团队角色，
 * 成功后发布 {@link AnnotationEvent} 供 WebSocket 广播。</p>
 */
@Service
@RequiredArgsConstructor
public class AnnotationServiceImpl implements AnnotationService {

    private static final int SELECTION_TEXT_MAX_LENGTH = 2000;

    private static final int SELECTION_CONTEXT_MAX_LENGTH = 32;

    private static final String HIGHLIGHT_DISCUSSION = "discussion";

    private static final String HIGHLIGHT_INFO = "info";

    private static final String STATUS_OPEN = "open";

    private static final String STATUS_RESOLVED = "resolved";

    private static final String STATUS_CONVERTED_TO_TASK = "converted_to_task";

    /** 转任务标题最大长度 */
    private static final int TASK_TITLE_MAX_LENGTH = 80;

    /** 任务描述中最多附带的评论条数 */
    private static final int TASK_DISCUSSION_MAX_COMMENTS = 5;

    /** 任务描述中选中文本的字符上限 */
    private static final int TASK_SELECTION_MAX_LENGTH = 500;

    /** 任务描述中单条评论文本的字符上限 */
    private static final int TASK_COMMENT_MAX_LENGTH = 300;

    /** 任务描述整体字符上限，远低于 board_tasks.description(TEXT) 的 65535 字节 */
    private static final int TASK_DESCRIPTION_MAX_LENGTH = 20_000;

    private static final String DEFAULT_TASK_TITLE = "批注跟进";

    private final AnnotationMapper annotationMapper;
    private final AnnotationCommentMapper commentMapper;
    private final UserMapper userMapper;
    private final AnnotationAccessService annotationAccessService;
    private final AnnotationCommentService annotationCommentService;
    private final ReportBlockValidator blockValidator;
    private final AnnotationEventPublisher eventPublisher;
    private final BoardTaskService boardTaskService;
    private final ObjectMapper objectMapper;
    private final AnnotationSuggestionCache suggestionCache;

    @Override
    public List<AnnotationVO> list(Long reportId) {
        // 查看批注至少需要 viewer
        annotationAccessService.requireReport(reportId, Role.VIEWER);

        List<Annotation> annotations = annotationMapper.selectList(new LambdaQueryWrapper<Annotation>()
                .eq(Annotation::getReportId, reportId)
                .orderByAsc(Annotation::getCreatedAt)
                .orderByAsc(Annotation::getId));
        if (annotations == null || annotations.isEmpty()) {
            return List.of();
        }

        // 兜底排序，保证任何数据来源下都按 created_at、id 升序
        List<Annotation> sortedAnnotations = annotations.stream()
                .sorted(Comparator.comparing(Annotation::getCreatedAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Annotation::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();

        List<Long> annotationIds = sortedAnnotations.stream()
                .map(Annotation::getId)
                .filter(Objects::nonNull)
                .toList();

        // 一次 IN 查询取出全部评论；批注为空时上面已提前返回，不会产生空 IN
        List<AnnotationComment> comments = annotationIds.isEmpty()
                ? List.of()
                : commentMapper.selectList(new LambdaQueryWrapper<AnnotationComment>()
                        .in(AnnotationComment::getAnnotationId, annotationIds)
                        .orderByAsc(AnnotationComment::getCreatedAt)
                        .orderByAsc(AnnotationComment::getId));
        if (comments == null) {
            comments = List.of();
        }
        List<AnnotationComment> sortedComments = comments.stream()
                .sorted(Comparator.comparing(AnnotationComment::getCreatedAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(AnnotationComment::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();

        // 一次解析全部提及 ID 与选区，同时收集需要批量加载的用户 ID
        List<AnnotationSelectionVO> selections = new ArrayList<>(sortedAnnotations.size());
        Set<Long> userIds = new LinkedHashSet<>();
        for (Annotation annotation : sortedAnnotations) {
            selections.add(parseSelection(annotation.getSelection()));
            addIfPresent(userIds, annotation.getUserId());
            addIfPresent(userIds, annotation.getResolvedByUserId());
        }
        List<List<Long>> commentMentionIds = new ArrayList<>(sortedComments.size());
        for (AnnotationComment comment : sortedComments) {
            List<Long> mentionIds = parseMentionIds(comment.getMentionedUsers());
            commentMentionIds.add(mentionIds);
            addIfPresent(userIds, comment.getUserId());
            userIds.addAll(mentionIds);
        }
        Map<Long, User> users = loadUsers(userIds);

        // 评论按批注分组，插入顺序即 created_at、id 升序
        Map<Long, List<AnnotationCommentVO>> commentsByAnnotation = new LinkedHashMap<>();
        for (int i = 0; i < sortedComments.size(); i++) {
            AnnotationComment comment = sortedComments.get(i);
            AnnotationCommentVO vo = toCommentVO(comment, commentMentionIds.get(i), users);
            commentsByAnnotation
                    .computeIfAbsent(comment.getAnnotationId(), key -> new ArrayList<>())
                    .add(vo);
        }

        List<AnnotationVO> result = new ArrayList<>(sortedAnnotations.size());
        for (int i = 0; i < sortedAnnotations.size(); i++) {
            Annotation annotation = sortedAnnotations.get(i);
            result.add(AnnotationVO.builder()
                    .id(annotation.getId())
                    .reportId(annotation.getReportId())
                    .userId(annotation.getUserId())
                    .author(toUserVO(users.get(annotation.getUserId())))
                    .blockId(annotation.getBlockId())
                    .selection(selections.get(i))
                    .highlightType(annotation.getHighlightType())
                    .status(annotation.getStatus())
                    .resolvedBy(toUserVO(users.get(annotation.getResolvedByUserId())))
                    .resolvedAt(annotation.getResolvedAt())
                    .createdAt(annotation.getCreatedAt())
                    .updatedAt(annotation.getUpdatedAt())
                    .comments(commentsByAnnotation.getOrDefault(annotation.getId(), List.of()))
                    .build());
        }
        return result;
    }

    @Override
    public AnnotationVO get(Long annotationId) {
        // 单条批注同样需要 viewer 权限；toVO/loadCommentVOs 与列表共用
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        annotationAccessService.requireReport(annotation.getReportId(), Role.VIEWER);
        return toVO(annotation, loadCommentVOs(annotationId));
    }

    @Override
    @Transactional
    public AnnotationVO create(Long userId, Long reportId, CreateAnnotationRequest request) {
        Report report = annotationAccessService.requireReport(reportId, Role.VIEWER);
        if (request == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        String blockId = trimToNull(request.getBlockId());
        if (blockId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        requireAnnotatableBlock(report, blockId);
        validateSelection(request.getSelection());
        String highlightType = normalizeHighlightType(request.getHighlightType());

        LocalDateTime now = LocalDateTime.now();
        Annotation annotation = Annotation.builder()
                .reportId(reportId)
                .userId(userId)
                .blockId(blockId)
                .selection(writeSelection(request.getSelection()))
                .highlightType(highlightType)
                .status(STATUS_OPEN)
                .createdAt(now)
                .updatedAt(now)
                .build();
        annotationMapper.insert(annotation);

        // 可选首条评论：与批注在同一事务内创建，评论服务负责提及解析与评论事件
        AnnotationCommentVO initialComment = null;
        String initialCommentText = trimToNull(request.getInitialComment());
        if (initialCommentText != null) {
            initialComment = annotationCommentService.create(userId, annotation.getId(),
                    initialCommentText, true);
        }

        AnnotationVO vo = AnnotationVO.builder()
                .id(annotation.getId())
                .reportId(annotation.getReportId())
                .userId(annotation.getUserId())
                .author(toUserVO(userMapper.selectById(userId)))
                .blockId(annotation.getBlockId())
                .selection(toSelectionVO(request.getSelection()))
                .highlightType(annotation.getHighlightType())
                .status(annotation.getStatus())
                .createdAt(annotation.getCreatedAt())
                .updatedAt(annotation.getUpdatedAt())
                .comments(initialComment == null ? List.of() : List.of(initialComment))
                .build();
        publish(report, annotation, userId, "annotation_created", vo);
        return vo;
    }

    @Override
    @Transactional
    public AnnotationVO updateStatus(Long userId, Long annotationId, String status) {
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        Report report = annotationAccessService.requireReport(annotation.getReportId(), Role.EDITOR);

        String normalized = status == null ? null : status.trim();
        if (!STATUS_OPEN.equals(normalized) && !STATUS_RESOLVED.equals(normalized)) {
            // converted_to_task 只能由 Task 6 的转任务接口设置
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }

        // 已转任务的批注是终态：解决操作不能把它降级为 resolved
        if (STATUS_RESOLVED.equals(normalized)
                && STATUS_CONVERTED_TO_TASK.equals(annotation.getStatus())) {
            return toVO(annotation, loadCommentVOs(annotationId));
        }

        // 幂等：状态未变化时不重复更新，也不重复广播
        if (normalized.equals(annotation.getStatus())) {
            return toVO(annotation, loadCommentVOs(annotationId));
        }

        LocalDateTime now = LocalDateTime.now();
        if (STATUS_RESOLVED.equals(normalized)) {
            annotation.setStatus(STATUS_RESOLVED);
            annotation.setResolvedByUserId(userId);
            annotation.setResolvedAt(now);
        } else {
            annotation.setStatus(STATUS_OPEN);
            annotation.setResolvedByUserId(null);
            annotation.setResolvedAt(null);
        }
        annotationMapper.updateById(annotation);
        // 数据库 updated_at 由 ON UPDATE 维护，响应实体显式补上当前时间
        annotation.setUpdatedAt(now);
        // 状态变化后旧的 AI 建议不再适用，清理缓存避免继续 apply
        suggestionCache.evict(annotationId);

        AnnotationVO vo = toVO(annotation, loadCommentVOs(annotationId));
        publish(report, annotation, userId, "annotation_updated", vo);
        return vo;
    }

    @Override
    @Transactional
    public AnnotationVO resolve(Long userId, Long annotationId) {
        return updateStatus(userId, annotationId, STATUS_RESOLVED);
    }

    @Override
    @Transactional
    public ConvertTaskVO convertToTask(Long userId, Long annotationId) {
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        // 转任务会创建看板任务，要求 editor 及以上；先做团队/角色校验，避免跨团队泄露批注状态
        Report report = annotationAccessService.requireReport(annotation.getReportId(), Role.EDITOR);
        if (STATUS_CONVERTED_TO_TASK.equals(annotation.getStatus())) {
            // 已是终态：重复转换会创建重复任务并覆盖解决人
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "该批注已转为任务");
        }
        if (report.getProjectId() == null) {
            // 看板任务必须归属项目；历史报告缺项目时无法转换
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }

        AnnotationSelectionVO selection = parseSelection(annotation.getSelection());
        String selectionText = selection == null ? null : selection.getText();
        List<AnnotationCommentVO> comments = loadCommentVOs(annotationId);

        CreateBoardTaskRequest request = new CreateBoardTaskRequest();
        request.setProjectId(report.getProjectId());
        request.setTitle(buildTaskTitle(selectionText));
        request.setDescription(buildTaskDescription(report, selectionText, comments));
        request.setStatus("todo");
        request.setCategory("report");
        request.setPriority("normal");
        request.setRelatedReportId(report.getId());
        request.setAiAssisted(false);
        BoardTaskVO task = boardTaskService.create(userId, request);

        // 与任务创建处于同一事务：任务创建失败时这里不会执行，整体回滚
        LocalDateTime now = LocalDateTime.now();
        annotation.setStatus(STATUS_CONVERTED_TO_TASK);
        annotation.setResolvedByUserId(userId);
        annotation.setResolvedAt(now);
        // 数据库 updated_at 由 ON UPDATE 维护，响应实体显式补上当前时间
        annotation.setUpdatedAt(now);
        annotationMapper.updateById(annotation);
        // 已转任务，后续不能再应用该批注的 AI 建议
        suggestionCache.evict(annotationId);

        AnnotationVO vo = toVO(annotation, comments);
        publish(report, annotation, userId, "annotation_updated", vo);
        return ConvertTaskVO.builder()
                .taskId(task.getId())
                .annotation(vo)
                .build();
    }

    @Override
    @Transactional
    public void delete(Long userId, Long annotationId) {
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        Report report = annotationAccessService.requireReport(annotation.getReportId(), Role.EDITOR);

        // 先删评论再删批注；数据库外键同时配置了级联删除，这里显式删除便于审计与测试
        commentMapper.delete(new LambdaQueryWrapper<AnnotationComment>()
                .eq(AnnotationComment::getAnnotationId, annotationId));
        annotationMapper.deleteById(annotationId);
        suggestionCache.evict(annotationId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", annotationId);
        data.put("reportId", annotation.getReportId());
        publish(report, annotation, userId, "annotation_deleted", data);
    }

    /**
     * 报告 blocks 中必须存在该 blockId，且分页块不允许批注。
     */
    private void requireAnnotatableBlock(Report report, String blockId) {
        List<ReportBlock> blocks = blockValidator.parseBlocks(report.getBlocks());
        ReportBlock target = blocks.stream()
                .filter(block -> Objects.equals(block.getId(), blockId))
                .findFirst()
                .orElse(null);
        if (target == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        if ("page_break".equals(target.getType())) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
    }

    /**
     * 校验选区：偏移合法、文本非空且 ≤2000、上下文 ≤32。
     */
    private void validateSelection(SelectionInfo selection) {
        if (selection == null
                || selection.getStartOffset() == null || selection.getStartOffset() < 0
                || selection.getEndOffset() == null
                || selection.getEndOffset() <= selection.getStartOffset()) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        String text = selection.getText();
        if (text == null || text.trim().isEmpty() || text.length() > SELECTION_TEXT_MAX_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        if (tooLong(selection.getPrefix()) || tooLong(selection.getSuffix())) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
    }

    private boolean tooLong(String context) {
        return context != null && context.length() > SELECTION_CONTEXT_MAX_LENGTH;
    }

    /**
     * 高亮类型：缺省 discussion，仅允许 discussion/info。
     */
    private String normalizeHighlightType(String highlightType) {
        String normalized = trimToNull(highlightType);
        if (normalized == null) {
            return HIGHLIGHT_DISCUSSION;
        }
        if (!HIGHLIGHT_DISCUSSION.equals(normalized) && !HIGHLIGHT_INFO.equals(normalized)) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        return normalized;
    }

    private String writeSelection(SelectionInfo selection) {
        try {
            return objectMapper.writeValueAsString(selection);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR);
        }
    }

    private AnnotationSelectionVO toSelectionVO(SelectionInfo selection) {
        return AnnotationSelectionVO.builder()
                .startOffset(selection.getStartOffset())
                .endOffset(selection.getEndOffset())
                .text(selection.getText())
                .prefix(selection.getPrefix())
                .suffix(selection.getSuffix())
                .build();
    }

    /**
     * 读取单条批注的全部评论并组装 VO，用于状态更新后的响应。
     */
    private List<AnnotationCommentVO> loadCommentVOs(Long annotationId) {
        List<AnnotationComment> comments = commentMapper.selectList(
                new LambdaQueryWrapper<AnnotationComment>()
                        .eq(AnnotationComment::getAnnotationId, annotationId)
                        .orderByAsc(AnnotationComment::getCreatedAt)
                        .orderByAsc(AnnotationComment::getId));
        if (comments == null || comments.isEmpty()) {
            return List.of();
        }

        List<List<Long>> mentionIds = new ArrayList<>(comments.size());
        Set<Long> userIds = new LinkedHashSet<>();
        for (AnnotationComment comment : comments) {
            List<Long> ids = parseMentionIds(comment.getMentionedUsers());
            mentionIds.add(ids);
            addIfPresent(userIds, comment.getUserId());
            userIds.addAll(ids);
        }
        Map<Long, User> users = loadUsers(userIds);

        List<AnnotationCommentVO> result = new ArrayList<>(comments.size());
        for (int i = 0; i < comments.size(); i++) {
            result.add(toCommentVO(comments.get(i), mentionIds.get(i), users));
        }
        return result;
    }

    /**
     * 组装批注 VO；作者与解决人按需查询。
     */
    private AnnotationVO toVO(Annotation annotation, List<AnnotationCommentVO> comments) {
        User author = annotation.getUserId() == null
                ? null : userMapper.selectById(annotation.getUserId());
        User resolvedBy = annotation.getResolvedByUserId() == null
                ? null : userMapper.selectById(annotation.getResolvedByUserId());
        return AnnotationVO.builder()
                .id(annotation.getId())
                .reportId(annotation.getReportId())
                .userId(annotation.getUserId())
                .author(toUserVO(author))
                .blockId(annotation.getBlockId())
                .selection(parseSelection(annotation.getSelection()))
                .highlightType(annotation.getHighlightType())
                .status(annotation.getStatus())
                .resolvedBy(toUserVO(resolvedBy))
                .resolvedAt(annotation.getResolvedAt())
                .createdAt(annotation.getCreatedAt())
                .updatedAt(annotation.getUpdatedAt())
                .comments(comments)
                .build();
    }

    private void publish(Report report, Annotation annotation, Long actorUserId, String type,
                         Object data) {
        eventPublisher.publish(AnnotationEvent.builder()
                .reportId(annotation.getReportId())
                .teamId(report.getTeamId())
                .annotationId(annotation.getId())
                .actorUserId(actorUserId)
                .type(type)
                .data(data)
                .build());
    }

    /**
     * 批量加载用户信息，空集合直接返回空 Map。
     */
    private Map<Long, User> loadUsers(Collection<Long> userIds) {
        Map<Long, User> users = new HashMap<>();
        if (userIds == null || userIds.isEmpty()) {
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

    /**
     * 解析 selection JSON；非法内容降级为 null。
     */
    private AnnotationSelectionVO parseSelection(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, AnnotationSelectionVO.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /**
     * 解析 mentioned_users JSON；非法内容降级为空列表。
     */
    private List<Long> parseMentionIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Long> ids = objectMapper.readValue(json, new TypeReference<List<Long>>() {
            });
            return ids == null ? List.of() : ids;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private AnnotationCommentVO toCommentVO(AnnotationComment comment, List<Long> mentionIds,
                                            Map<Long, User> users) {
        List<UserBriefVO> mentionedUsers = new ArrayList<>(mentionIds.size());
        for (Long id : mentionIds) {
            UserBriefVO mentioned = toUserVO(users.get(id));
            if (mentioned != null) {
                mentionedUsers.add(mentioned);
            }
        }
        return AnnotationCommentVO.builder()
                .id(comment.getId())
                .annotationId(comment.getAnnotationId())
                .author(toUserVO(users.get(comment.getUserId())))
                .content(comment.getContent())
                .mentionedUsers(mentionedUsers)
                .aiGenerated(Boolean.TRUE.equals(comment.getAiGenerated()))
                .createdAt(comment.getCreatedAt())
                .updatedAt(comment.getUpdatedAt())
                .build();
    }

    private UserBriefVO toUserVO(User user) {
        if (user == null) {
            return null;
        }
        return UserBriefVO.builder()
                .id(user.getId())
                .nickname(user.getNickname())
                .avatarUrl(user.getAvatarUrl())
                .build();
    }

    private void addIfPresent(Set<Long> target, Long value) {
        if (value != null) {
            target.add(value);
        }
    }

    /**
     * 任务标题取选中文本摘要：压缩内部空白、按字符截断 80 字，空则使用默认标题。
     */
    private String buildTaskTitle(String selectionText) {
        String title = selectionText == null
                ? ""
                : selectionText.trim().replaceAll("\\s+", " ");
        if (title.isEmpty()) {
            return DEFAULT_TASK_TITLE;
        }
        return truncateCodePoints(title, TASK_TITLE_MAX_LENGTH);
    }

    /**
     * 任务描述 HTML：报告标题、选中文本、最新讨论摘要与报告链接。
     * <p>报告标题、选中文本、评论作者与内容均来自用户输入，一律 HTML 转义；
     * 选中文本与单条评论先截断再转义，避免转义放大后超过数据库 TEXT 上限。</p>
     */
    private String buildTaskDescription(Report report, String selectionText,
                                        List<AnnotationCommentVO> comments) {
        StringBuilder builder = new StringBuilder();
        builder.append("<p>报告：").append(HtmlUtils.htmlEscape(safe(report.getTitle())))
                .append("</p>");
        builder.append("<blockquote>")
                .append(HtmlUtils.htmlEscape(
                        truncateCodePoints(safe(selectionText), TASK_SELECTION_MAX_LENGTH)))
                .append("</blockquote>");
        if (comments != null && !comments.isEmpty()) {
            builder.append("<p>讨论摘要：</p><ul>");
            // 只附带最新若干条评论，避免任务描述过长
            int start = Math.max(0, comments.size() - TASK_DISCUSSION_MAX_COMMENTS);
            for (int i = start; i < comments.size(); i++) {
                AnnotationCommentVO comment = comments.get(i);
                String author = comment.getAuthor() == null
                        || comment.getAuthor().getNickname() == null
                        ? "用户"
                        : comment.getAuthor().getNickname();
                builder.append("<li><strong>").append(HtmlUtils.htmlEscape(author))
                        .append("</strong>：")
                        .append(HtmlUtils.htmlEscape(
                                truncateCodePoints(safe(comment.getContent()),
                                        TASK_COMMENT_MAX_LENGTH)))
                        .append("</li>");
            }
            builder.append("</ul>");
        }
        String link = "/reports/" + report.getId() + "/edit";
        builder.append("<p>报告链接：<a href=\"").append(link).append("\">")
                .append(link).append("</a></p>");
        return limitHtmlLength(builder.toString());
    }

    /**
     * 描述整体超限时截断到上限字符；若截断点落在标签中间则回退到该标签的 '<' 之前，
     * 保证不产生半个 HTML 标签。
     */
    private String limitHtmlLength(String html) {
        if (html.length() <= TASK_DESCRIPTION_MAX_LENGTH) {
            return html;
        }
        String truncated = html.substring(0, TASK_DESCRIPTION_MAX_LENGTH);
        int lastOpen = truncated.lastIndexOf('<');
        int lastClose = truncated.lastIndexOf('>');
        return lastOpen > lastClose ? truncated.substring(0, lastOpen) : truncated;
    }

    /**
     * 按 Unicode code point 截断，避免把 emoji 等代理对切成半个字符。
     */
    private String truncateCodePoints(String value, int maxCodePoints) {
        if (value == null) {
            return null;
        }
        if (value.codePointCount(0, value.length()) <= maxCodePoints) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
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
