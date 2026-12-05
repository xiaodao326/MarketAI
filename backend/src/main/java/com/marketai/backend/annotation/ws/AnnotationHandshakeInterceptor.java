package com.marketai.backend.annotation.ws;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.ai.datasource.ws.WebSocketAuthInterceptor;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 批注 WebSocket 握手拦截器。
 *
 * <p>位于 {@link WebSocketAuthInterceptor} 之后执行, 复用其写入的 {@code userId};
 * 从 {@code /ws/report-annotations/{reportId}} 解析报告 ID, 要求报告存在且当前用户是报告所属
 * 团队的 active 成员。任意一步失败都拒绝握手, 通过后写入报告与团队属性供处理器按报告分组。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnnotationHandshakeInterceptor implements HandshakeInterceptor {

    /** 握手成功后写入会话属性的报告 ID key */
    public static final String ATTR_REPORT_ID = "reportId";

    /** 握手成功后写入会话属性的团队 ID key */
    public static final String ATTR_TEAM_ID = "teamId";

    /** 批注端点路径: /ws/report-annotations/{reportId} */
    private static final Pattern PATH_PATTERN = Pattern.compile("^/ws/report-annotations/(\\d+)$");

    private static final String ACTIVE_STATUS = "active";

    private final ReportMapper reportMapper;
    private final TeamMemberMapper teamMemberMapper;

    @Override
    public boolean beforeHandshake(ServerHttpRequest request,
                                   ServerHttpResponse response,
                                   WebSocketHandler wsHandler,
                                   Map<String, Object> attributes) {
        Long userId = userId(attributes);
        if (userId == null) {
            log.debug("[批注] WebSocket 握手缺少认证用户, 拒绝连接");
            return false;
        }

        Long reportId = parseReportId(request);
        if (reportId == null) {
            log.debug("[批注] WebSocket 握手路径不合法: {}", request.getURI().getPath());
            return false;
        }

        try {
            Report report = reportMapper.selectById(reportId);
            if (report == null || report.getTeamId() == null) {
                return false;
            }
            // 团队成员关系在握手阶段校验；广播时还会按 active 成员重新校验
            Long count = teamMemberMapper.selectCount(new LambdaQueryWrapper<TeamMember>()
                    .eq(TeamMember::getTeamId, report.getTeamId())
                    .eq(TeamMember::getUserId, userId)
                    .eq(TeamMember::getStatus, ACTIVE_STATUS));
            if (count == null || count <= 0) {
                return false;
            }
            attributes.put(ATTR_REPORT_ID, reportId);
            attributes.put(ATTR_TEAM_ID, report.getTeamId());
            return true;
        } catch (Exception e) {
            // 校验异常一律拒绝握手, 避免把内部错误暴露给客户端
            log.debug("[批注] WebSocket 握手校验失败: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request,
                               ServerHttpResponse response,
                               WebSocketHandler wsHandler,
                               Exception exception) {
        // 握手完成后无需额外处理
    }

    /**
     * 从 URI 路径解析报告 ID; 路径不匹配或数字溢出时返回 null。
     */
    private Long parseReportId(ServerHttpRequest request) {
        Matcher matcher = PATH_PATTERN.matcher(request.getURI().getPath());
        if (!matcher.matches()) {
            return null;
        }
        try {
            return Long.valueOf(matcher.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 读取认证拦截器写入的 userId; 属性缺失或类型异常时返回 null。
     */
    private Long userId(Map<String, Object> attributes) {
        if (attributes == null) {
            return null;
        }
        Object value = attributes.get(WebSocketAuthInterceptor.ATTR_USER_ID);
        if (value instanceof Number number) {
            return number.longValue();
        }
        return null;
    }
}
