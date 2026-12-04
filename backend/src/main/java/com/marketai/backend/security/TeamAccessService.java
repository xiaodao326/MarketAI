package com.marketai.backend.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 团队资源权限校验。
 * Filter 负责解析并写入当前团队上下文, 这里作为 Service 层的第二道防线校验资源归属与角色。
 */
@Service
@RequiredArgsConstructor
public class TeamAccessService {

    private final ProjectMapper projectMapper;
    private final ReportMapper reportMapper;
    private final TeamMemberMapper teamMemberMapper;

    /**
     * 校验用户是指定团队的 active 成员。
     * 团队与成员不匹配统一返回 8002, 避免泄露团队/资源存在性。
     */
    public TeamMember requireMember(Long teamId, Long userId) {
        TeamMember member = teamMemberMapper.selectOne(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, teamId)
                .eq(TeamMember::getUserId, userId)
                .eq(TeamMember::getStatus, "active"));
        if (member == null) {
            throw new BusinessException(ResultCode.TEAM_FORBIDDEN);
        }
        return member;
    }

    /**
     * 校验当前上下文属于指定团队且角色不低于 minRole。
     */
    public TeamMember requireTeamRole(Long teamId, Role minRole) {
        TeamContextHolder.TeamContext context = requireContext();
        if (!Objects.equals(teamId, context.teamId())) {
            throw new BusinessException(ResultCode.TEAM_FORBIDDEN);
        }
        requireRole(context, minRole);
        return requireMember(teamId, context.userId());
    }

    /**
     * 校验项目存在且属于当前团队, 角色不低于 minRole。
     */
    public Project requireProject(Long projectId, Role minRole) {
        Project project = projectMapper.selectById(projectId);
        if (project == null) {
            throw new BusinessException(ResultCode.PROJECT_NOT_FOUND);
        }
        TeamContextHolder.TeamContext context = requireContext();
        if (!Objects.equals(project.getTeamId(), context.teamId())) {
            throw new BusinessException(ResultCode.TEAM_FORBIDDEN);
        }
        requireRole(context, minRole);
        return project;
    }

    /**
     * 校验报告存在且属于当前团队, 角色不低于 minRole。
     */
    public Report requireReport(Long reportId, Role minRole) {
        Report report = reportMapper.selectById(reportId);
        if (report == null) {
            throw new BusinessException(ResultCode.REPORT_NOT_FOUND);
        }
        TeamContextHolder.TeamContext context = requireContext();
        if (!Objects.equals(report.getTeamId(), context.teamId())) {
            throw new BusinessException(ResultCode.TEAM_FORBIDDEN);
        }
        requireRole(context, minRole);
        return report;
    }

    private TeamContextHolder.TeamContext requireContext() {
        TeamContextHolder.TeamContext context = TeamContextHolder.get();
        if (context == null) {
            throw new BusinessException(ResultCode.TEAM_REQUIRED);
        }
        return context;
    }

    private void requireRole(TeamContextHolder.TeamContext context, Role minRole) {
        if (context.role() == null || !context.role().atLeast(minRole)) {
            throw new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN);
        }
    }
}
