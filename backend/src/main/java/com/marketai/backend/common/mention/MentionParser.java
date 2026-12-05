package com.marketai.backend.common.mention;

import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 评论 @ 提及解析器（看板与报告批注共用）。
 * <p>按团队成员构造候选 token：{@code @昵称}、{@code @邮箱}；
 * 邮箱本地部分（@ 前的部分）只有在团队内唯一时才作为候选，避免把 {@code @zhang}
 * 误判为多个 {@code zhang@...} 成员。匹配要求 token 后不能再紧跟字母、数字、
 * 下划线或邮箱字符，防止 {@code @Ann} 命中 {@code @Anna}。</p>
 */
@Component
public class MentionParser {

    /** 提及 token 结束边界：后一个字符不能是词字符或邮箱字符 */
    private static final String BOUNDARY = "(?![\\p{L}\\p{N}_@.-])";

    /**
     * 解析内容中的提及，返回用户 ID 列表。
     * <p>结果按成员列表顺序去重；非 active 成员会被忽略。</p>
     */
    public List<Long> parse(String content, List<TeamMember> members, Map<Long, User> users) {
        if (content == null || content.isBlank() || members == null || members.isEmpty()
                || users == null) {
            return List.of();
        }

        // 统计邮箱本地部分出现次数，只有团队内唯一时才允许 {@code @localPart} 匹配
        Map<String, Long> localPartCounts = new HashMap<>();
        for (TeamMember member : members) {
            User user = users.get(member.getUserId());
            String email = user == null ? null : trimToNull(user.getEmail());
            if (email == null) {
                continue;
            }
            int at = email.indexOf('@');
            if (at > 0) {
                localPartCounts.merge(email.substring(0, at).toLowerCase(Locale.ROOT), 1L, Long::sum);
            }
        }

        Set<Long> matched = new HashSet<>();
        List<Long> result = new ArrayList<>();
        for (TeamMember member : members) {
            Long userId = member.getUserId();
            if (userId == null || matched.contains(userId)) {
                continue;
            }
            // 服务层已按 active 过滤；这里兼容未携带状态的调用方
            if (member.getStatus() != null && !"active".equals(member.getStatus())) {
                continue;
            }
            User user = users.get(userId);
            if (user == null) {
                continue;
            }
            List<String> tokens = candidateTokens(user, localPartCounts);
            if (tokens.stream().anyMatch(token -> contains(content, token))) {
                matched.add(userId);
                result.add(userId);
            }
        }
        return result;
    }

    /**
     * 构造某成员的候选 token 列表。
     */
    private List<String> candidateTokens(User user, Map<String, Long> localPartCounts) {
        List<String> tokens = new ArrayList<>();
        String nickname = trimToNull(user.getNickname());
        if (nickname != null) {
            tokens.add("@" + nickname);
        }
        String email = trimToNull(user.getEmail());
        if (email != null) {
            tokens.add("@" + email);
            int at = email.indexOf('@');
            if (at > 0) {
                String localPart = email.substring(0, at);
                Long count = localPartCounts.get(localPart.toLowerCase(Locale.ROOT));
                if (count != null && count == 1L) {
                    tokens.add("@" + localPart);
                }
            }
        }
        return tokens;
    }

    /**
     * 内容是否包含完整 token（大小写不敏感，且后续字符满足边界要求）。
     */
    private boolean contains(String content, String token) {
        Pattern pattern = Pattern.compile(Pattern.quote(token) + BOUNDARY,
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        return pattern.matcher(content).find();
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
