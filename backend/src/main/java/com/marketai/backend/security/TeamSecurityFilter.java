package com.marketai.backend.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Constants;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.config.TeamProperties;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.TeamMemberMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 在 JWT 认证之后解析当前请求的团队上下文。
 * 解析顺序: X-Team-Id → Redis active_team:{userId} → 用户首个 active 团队。
 * 校验失败按仓库约定返回 HTTP 200 + Result JSON, 避免前端把 403 当作登录失效。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TeamSecurityFilter extends OncePerRequestFilter {

    /** 前端传递团队 ID 的请求头 */
    public static final String TEAM_HEADER = "X-Team-Id";

    private static final String ACTIVE_STATUS = "active";
    private static final Pattern TEAM_PATH_PATTERN =
            Pattern.compile("^/api/v2/teams/(\\d+)(/.*)?$");

    /** 公开或非团队能力路径, 直接跳过过滤 (边界安全, 不会把 /api/v2/shareXYZ 当作分享路径) */
    private static final List<String> SKIP_PREFIXES = List.of(
            "/api/v1/auth",
            "/api/v2/invitations",
            "/api/v2/share",
            "/api/v2/reports/exports",
            "/api/v1/llm",
            "/swagger",
            "/v3/api-docs",
            "/actuator",
            "/ws"
    );

    /** 需要团队上下文的资源路径 */
    private static final List<String> RESOURCE_PREFIXES = List.of(
            "/api/v1/projects",
            "/api/v1/dashboard",
            "/api/v1/insights",
            "/api/v1/personas",
            "/api/v1/competitors",
            "/api/v1/reports",
            "/api/v2/reports",
            "/api/v1/datasource/collect",
            "/api/v2/datasources/custom",
            "/api/v2/board",
            "/api/v2/activities",
            "/api/v2/annotations"
    );

    private static final String DATASOURCES_PREFIX = "/api/v2/datasources";
    private static final String CUSTOM_DATASOURCES_PREFIX = "/api/v2/datasources/custom";
    private static final String SYNC_LOGS_PATH = "/api/v2/datasources/sync-logs";
    private static final String DATASOURCE_STATUS_PREFIX = "/api/v1/datasource/status";
    private static final String PROJECT_ID_PARAM = "projectId";

    private final TeamMemberMapper teamMemberMapper;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;

    /** 团队配置, 预留给后续团队级策略; 当前过滤器不读取配置项。 */
    private final TeamProperties teamProperties;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        // 数据源管理是全局/用户级能力, 但自定义上传及带 projectId 的同步/日志需要团队上下文
        if (isPathWithin(path, DATASOURCES_PREFIX) && !isPathWithin(path, CUSTOM_DATASOURCES_PREFIX)) {
            return !isProjectScopedDatasourceRequest(request, path);
        }
        if (isPathWithin(path, DATASOURCE_STATUS_PREFIX)) {
            return true;
        }
        return SKIP_PREFIXES.stream().anyMatch(prefix -> isPathWithin(path, prefix));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        User user = currentUser();
        // 未认证请求交给 Spring Security 处理
        if (user == null) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            String path = request.getRequestURI();
            Matcher teamPathMatcher = TEAM_PATH_PATTERN.matcher(path);
            if (teamPathMatcher.matches()) {
                try {
                    Long teamId = Long.valueOf(teamPathMatcher.group(1));
                    TeamMember member = findActiveMember(user.getId(), teamId);
                    if (member == null) {
                        throw new BusinessException(ResultCode.TEAM_FORBIDDEN);
                    }
                    TeamContextHolder.set(toContext(user.getId(), member));
                } catch (NumberFormatException | BusinessException e) {
                    // 路径 teamId 非法、非成员或角色数据非法, 统一按团队无权限处理
                    writeFailure(response, ResultCode.TEAM_FORBIDDEN);
                    return;
                }
                filterChain.doFilter(request, response);
                return;
            }

            if (RESOURCE_PREFIXES.stream().noneMatch(prefix -> isPathWithin(path, prefix))
                    && !isProjectScopedDatasourceRequest(request, path)) {
                filterChain.doFilter(request, response);
                return;
            }

            TeamMember member;
            try {
                member = resolveMember(request, user.getId());
            } catch (NumberFormatException | BusinessException e) {
                writeFailure(response, ResultCode.TEAM_FORBIDDEN);
                return;
            }
            if (member == null) {
                writeFailure(response, ResultCode.TEAM_REQUIRED);
                return;
            }
            try {
                TeamContextHolder.set(toContext(user.getId(), member));
            } catch (BusinessException e) {
                // 角色数据非法时按无权访问处理, 不让过滤异常冒泡成 500
                writeFailure(response, ResultCode.TEAM_FORBIDDEN);
                return;
            }
            filterChain.doFilter(request, response);
        } finally {
            TeamContextHolder.clear();
        }
    }

    /**
     * 解析资源请求对应的团队成员关系。
     * Header 存在时必须以该团队的 active 成员身份通过, 不回退; Header 缺失时依次回退 Redis 与首个团队。
     */
    private TeamMember resolveMember(HttpServletRequest request, Long userId) {
        String header = request.getHeader(TEAM_HEADER);
        if (StringUtils.hasText(header)) {
            Long teamId;
            try {
                teamId = Long.valueOf(header.trim());
            } catch (NumberFormatException e) {
                log.warn("非法的 {} 请求头: {}", TEAM_HEADER, header);
                throw new BusinessException(ResultCode.TEAM_FORBIDDEN);
            }
            TeamMember member = findActiveMember(userId, teamId);
            if (member == null) {
                throw new BusinessException(ResultCode.TEAM_FORBIDDEN);
            }
            return member;
        }

        Long redisTeamId = readActiveTeamId(userId);
        if (redisTeamId != null) {
            TeamMember member = findActiveMember(userId, redisTeamId);
            if (member != null) {
                return member;
            }
            log.debug("Redis 激活团队 {} 对用户 {} 已无效, 回退首个 active 团队", redisTeamId, userId);
        }
        return findFirstActiveMember(userId);
    }

    private TeamMember findActiveMember(Long userId, Long teamId) {
        return teamMemberMapper.selectOne(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, teamId)
                .eq(TeamMember::getUserId, userId)
                .eq(TeamMember::getStatus, ACTIVE_STATUS));
    }

    private TeamMember findFirstActiveMember(Long userId) {
        List<TeamMember> members = teamMemberMapper.selectList(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getUserId, userId)
                .eq(TeamMember::getStatus, ACTIVE_STATUS)
                .orderByAsc(TeamMember::getId)
                .last("LIMIT 1"));
        return members.isEmpty() ? null : members.get(0);
    }

    private Long readActiveTeamId(Long userId) {
        Object value = redisTemplate.opsForValue().get(Constants.ACTIVE_TEAM_PREFIX + userId);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.valueOf(value.toString().trim());
        } catch (NumberFormatException e) {
            log.warn("Redis 激活团队值非法: {}", value);
            return null;
        }
    }

    private TeamContextHolder.TeamContext toContext(Long userId, TeamMember member) {
        return new TeamContextHolder.TeamContext(userId, member.getTeamId(), Role.fromDbValue(member.getRole()));
    }

    private User currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof User user) {
            return user;
        }
        return null;
    }

    private void writeFailure(HttpServletResponse response, ResultCode resultCode) throws IOException {
        writeFailure(response, resultCode.getCode(), resultCode.getMessage());
    }

    private void writeFailure(HttpServletResponse response, int code, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        objectMapper.writeValue(response.getWriter(), Result.fail(code, message));
    }

    /**
     * 数据源路径中只有「项目级同步」与「带 projectId 的同步日志」需要团队上下文。
     * 无 projectId 的管理接口保持全局/用户级语义, 继续跳过过滤器。
     */
    private boolean isProjectScopedDatasourceRequest(HttpServletRequest request, String path) {
        String projectId = request.getParameter(PROJECT_ID_PARAM);
        if (!StringUtils.hasText(projectId)) {
            return false;
        }
        return isPathWithin(path, SYNC_LOGS_PATH) || path.endsWith("/sync");
    }

    /** 路径等于前缀或位于前缀子路径下, 避免 /a 误匹配 /ab。 */
    private static boolean isPathWithin(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }
}
