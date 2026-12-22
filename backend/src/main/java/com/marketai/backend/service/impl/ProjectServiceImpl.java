package com.marketai.backend.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.project.AddKeywordsRequest;
import com.marketai.backend.dto.project.CreateProjectRequest;
import com.marketai.backend.dto.project.UpdateProjectRequest;
import com.marketai.backend.entity.CompetitorApp;
import com.marketai.backend.entity.Project;
import com.marketai.backend.event.ProjectCreatedEvent;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.security.TeamContextHolder;
import com.marketai.backend.service.ProjectService;
import com.marketai.backend.vo.project.ProjectVO;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class ProjectServiceImpl extends ServiceImpl<ProjectMapper, Project> implements ProjectService {

    private final TeamAccessService teamAccessService;

    private final ApplicationEventPublisher eventPublisher;

    /** 项目关键词上限 */
    private static final int MAX_KEYWORDS = 20;

    /** 项目竞品 app 上限 */
    private static final int MAX_COMPETITOR_APPS = 20;

    /** App Store appId: 6-12 位数字 */
    private static final Pattern APP_ID_PATTERN = Pattern.compile("\\d{6,12}");

    @Override
    public ProjectVO create(Long userId, CreateProjectRequest request) {
        // 项目归属当前团队, 创建者 userId 仅作为审计信息保留
        Long teamId = TeamContextHolder.currentTeamId();
        // 创建属于写操作, Service 层再校验一次编辑者角色
        if (!TeamContextHolder.currentRole().atLeast(Role.EDITOR)) {
            throw new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN);
        }
        int initialStatus = 0;
        if (request.getStatus() != null) {
            if (request.getStatus() != 0 && request.getStatus() != 1) {
                throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "创建项目仅支持草稿(0)或活跃(1)");
            }
            initialStatus = request.getStatus();
        }
        Project project = Project.builder()
                .userId(userId)
                .teamId(teamId)
                .name(request.getName())
                .description(request.getDescription())
                .industry(request.getIndustry())
                .targetMarket(request.getTargetMarket())
                .keywords(request.getKeywords() != null ? request.getKeywords() : List.of())
                .competitors(request.getCompetitors() != null ? request.getCompetitors() : List.of())
                .competitorApps(validateCompetitorApps(request.getCompetitorApps()))
                .status(initialStatus)
                .build();
        save(project);
        // 项目创建后异步触发一次全数据源采集，避免新项目等待下一个数据源调度周期
        eventPublisher.publishEvent(new ProjectCreatedEvent(project.getId()));
        return toVO(project);
    }

    @Override
    public Page<ProjectVO> listProjects(Long userId, int page, int size, Integer status, String keyword) {
        // 项目按当前团队隔离, 不再按创建者过滤
        LambdaQueryWrapper<Project> wrapper = new LambdaQueryWrapper<Project>()
                .eq(Project::getTeamId, TeamContextHolder.currentTeamId())
                .eq(status != null, Project::getStatus, status)
                .and(keyword != null && !keyword.isBlank(), w -> w
                        .like(Project::getName, keyword)
                        .or()
                        .like(Project::getDescription, keyword))
                .orderByDesc(Project::getCreatedAt);

        Page<Project> pageResult = page(new Page<>(page, size), wrapper);

        // 将 Page<Project> 转换为 Page<ProjectVO>
        Page<ProjectVO> voPage = new Page<>(page, size, pageResult.getTotal());
        voPage.setRecords(pageResult.getRecords().stream().map(this::toVO).toList());
        return voPage;
    }

    @Override
    public ProjectVO getDetail(Long userId, Long projectId) {
        Project project = teamAccessService.requireProject(projectId, Role.VIEWER);
        return toVO(project);
    }

    @Override
    public ProjectVO update(Long userId, Long projectId, UpdateProjectRequest request) {
        Project project = teamAccessService.requireProject(projectId, Role.EDITOR);

        if (request.getName() != null) project.setName(request.getName());
        if (request.getDescription() != null) project.setDescription(request.getDescription());
        if (request.getIndustry() != null) project.setIndustry(request.getIndustry());
        if (request.getTargetMarket() != null) project.setTargetMarket(request.getTargetMarket());
        if (request.getKeywords() != null) project.setKeywords(request.getKeywords());
        if (request.getCompetitors() != null) project.setCompetitors(request.getCompetitors());
        if (request.getCompetitorApps() != null) {
            project.setCompetitorApps(validateCompetitorApps(request.getCompetitorApps()));
        }
        if (request.getStatus() != null) {
            int nextStatus = request.getStatus();
            if (nextStatus < 0 || nextStatus > 2) {
                throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "项目状态值不合法");
            }
            if (nextStatus == 2 && !TeamContextHolder.currentRole().atLeast(Role.ADMIN)) {
                throw new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN);
            }
            project.setStatus(nextStatus);
        }

        updateById(project);
        return toVO(getById(projectId));
    }

    @Override
    public void softDelete(Long userId, Long projectId) {
        // 归档属于管理操作, 需要管理员角色
        Project project = teamAccessService.requireProject(projectId, Role.ADMIN);
        project.setStatus(2); // 归档
        updateById(project);
    }

    @Override
    public ProjectVO addKeywords(Long userId, Long projectId, AddKeywordsRequest request) {
        Project project = teamAccessService.requireProject(projectId, Role.EDITOR);

        List<String> existing = project.getKeywords() != null ? project.getKeywords() : new ArrayList<>();
        for (String kw : request.getKeywords()) {
            if (!existing.contains(kw)) {
                existing.add(kw);
            }
        }
        if (existing.size() > MAX_KEYWORDS) {
            throw new BusinessException(ResultCode.KEYWORD_LIMIT);
        }
        project.setKeywords(existing);
        updateById(project);
        return toVO(getById(projectId));
    }

    @Override
    public ProjectVO removeKeyword(Long userId, Long projectId, String keyword) {
        Project project = teamAccessService.requireProject(projectId, Role.EDITOR);

        List<String> existing = project.getKeywords() != null ? new ArrayList<>(project.getKeywords()) : new ArrayList<>();
        existing.remove(keyword);
        project.setKeywords(existing);
        updateById(project);
        return toVO(getById(projectId));
    }

    /**
     * 校验并规范化竞品 app 映射: null 视为空; 最多 20 个; name 非空且不超过 100 字符;
     * appId 必须为 6-12 位数字; 按 appId 与 name 去重并保留第一个。
     * <p>name 会作为采集 keyword，同名 app 会在 uk_trend_data 上冲突，因此也要去重。</p>
     */
    private List<CompetitorApp> validateCompetitorApps(List<CompetitorApp> apps) {
        if (apps == null || apps.isEmpty()) {
            return new ArrayList<>();
        }
        if (apps.size() > MAX_COMPETITOR_APPS) {
            throw invalidCompetitorApps();
        }
        List<CompetitorApp> result = new ArrayList<>();
        Set<String> seenAppIds = new HashSet<>();
        Set<String> seenNames = new HashSet<>();
        for (CompetitorApp app : apps) {
            if (app == null) {
                throw invalidCompetitorApps();
            }
            String name = app.getName();
            String appId = app.getAppId();
            if (name == null || name.isBlank() || name.length() > 100) {
                throw invalidCompetitorApps();
            }
            if (appId == null || !APP_ID_PATTERN.matcher(appId).matches()) {
                throw invalidCompetitorApps();
            }
            // 只有 appId 与 name 都未见过才保留，且此时才写入 seen，
            // 避免被丢弃的重复项污染集合后误删后续唯一项（如 [{A,111111},{A,222222},{B,222222}]）
            if (!seenAppIds.contains(appId) && !seenNames.contains(name)) {
                seenAppIds.add(appId);
                seenNames.add(name);
                result.add(app);
            }
        }
        return result;
    }

    private BusinessException invalidCompetitorApps() {
        return new BusinessException(ResultCode.PARAM_ERROR.getCode(), "竞品 app 配置不合法");
    }

    private ProjectVO toVO(Project project) {
        return ProjectVO.builder()
                .id(project.getId())
                .userId(project.getUserId())
                .teamId(project.getTeamId())
                .name(project.getName())
                .description(project.getDescription())
                .industry(project.getIndustry())
                .targetMarket(project.getTargetMarket())
                .keywords(project.getKeywords())
                .competitors(project.getCompetitors())
                .competitorApps(project.getCompetitorApps())
                .status(project.getStatus())
                .createdAt(project.getCreatedAt())
                .updatedAt(project.getUpdatedAt())
                .build();
    }
}
