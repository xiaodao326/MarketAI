package com.marketai.backend.service.export;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.config.ShareLinkProperties;
import com.marketai.backend.dto.export.ShareCreateRequest;
import com.marketai.backend.dto.export.ShareUpdateRequest;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.ReportShareAccessLog;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.ReportShareAccessLogMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.security.TeamContextHolder;
import com.marketai.backend.service.report.ReportBlockValidator;
import com.marketai.backend.vo.export.ShareAccessLogVO;
import com.marketai.backend.vo.export.ShareRenderVO;
import com.marketai.backend.vo.export.ShareSettingsVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 分享链接服务单元测试：token 生成、密码 BCrypt、归档/归属校验、公开访问密码与限流、访问日志。
 *
 * <p>Mapper、密码编码器与限流器全部 Mock，不启动 Spring 上下文。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("分享链接服务")
class ShareLinkServiceTest {

    private static final Long USER_ID = 1L;
    private static final Long TEAM_ID = 10L;
    private static final Long REPORT_ID = 10L;
    private static final String BASE_URL = "https://app.marketai.test";
    private static final String TOKEN = "existing-share-token";
    private static final String PASSWORD_HASH = "$2a$10$hash";
    private static final String IP = "203.0.113.7";

    @Mock
    private ReportMapper reportMapper;

    @Mock
    private ReportRenderService renderService;

    @Mock
    private ReportShareAccessLogMapper accessLogMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private SharePasswordRateLimiter rateLimiter;

    @Mock
    private TeamAccessService teamAccessService;

    private ShareLinkService service;

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper 需要实体列缓存，这里手动初始化涉及的两个实体
        MybatisConfiguration configuration = new MybatisConfiguration();
        GlobalConfigUtils.setGlobalConfig(configuration,
                new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()));
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, Report.class);
        TableInfoHelper.initTableInfo(assistant, ReportShareAccessLog.class);
    }

    @BeforeEach
    void setUp() {
        ReportBlockValidator blockValidator = new ReportBlockValidator(new ObjectMapper());
        ShareLinkProperties properties = new ShareLinkProperties();
        properties.setBaseUrl(BASE_URL);
        properties.setPasswordMaxAttempts(10);
        properties.setPasswordWindowMinutes(15);
        service = new ShareLinkService(reportMapper, renderService, accessLogMapper,
                passwordEncoder, rateLimiter, properties, blockValidator, teamAccessService);
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.EDITOR));
    }

    @AfterEach
    void tearDown() {
        TeamContextHolder.clear();
    }

    @Test
    @DisplayName("创建分享生成 43 字符 token 与完整分享地址")
    void shouldCreateTokenAndReturnUrl() {
        Report report = report();
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        ShareCreateRequest request = new ShareCreateRequest();
        request.setPermission("view");

        ShareSettingsVO vo = service.create(USER_ID, REPORT_ID, request);

        assertThat(vo.getToken()).hasSize(43);
        assertThat(vo.getShareUrl()).isEqualTo(BASE_URL + "/share/" + vo.getToken());
        assertThat(vo.getPermission()).isEqualTo("view");
        assertThat(vo.isHasPassword()).isFalse();
        assertThat(report.getShareToken()).isEqualTo(vo.getToken());
        assertThat(report.getSharePermission()).isEqualTo("view");
        verify(reportMapper).updateById(report);
    }

    @Test
    @DisplayName("设置密码时使用 BCrypt 编码且响应只返回 hasPassword")
    void shouldHashPassword() {
        Report report = report();
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);
        when(passwordEncoder.encode("secret")).thenReturn(PASSWORD_HASH);

        ShareCreateRequest request = new ShareCreateRequest();
        request.setPermission("view");
        request.setPassword("secret");

        ShareSettingsVO vo = service.create(USER_ID, REPORT_ID, request);

        assertThat(vo.isHasPassword()).isTrue();
        assertThat(report.getSharePassword()).isEqualTo(PASSWORD_HASH);
        verify(passwordEncoder).encode("secret");
    }

    @Test
    @DisplayName("password 长度必须在 4-64 之间")
    void shouldRejectInvalidPasswordLength() {
        Report report = report();
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);

        ShareCreateRequest tooShort = new ShareCreateRequest();
        tooShort.setPassword("abc");
        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID, tooShort))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 400);

        ShareCreateRequest tooLong = new ShareCreateRequest();
        tooLong.setPassword("x".repeat(65));
        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID, tooLong))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 400);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("纯空白密码返回 400，避免创建永远无法打开的分享")
    void shouldRejectWhitespaceOnlyPassword() {
        Report report = report();
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);

        ShareCreateRequest request = new ShareCreateRequest();
        request.setPassword("    ");

        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 400);

        verify(passwordEncoder, never()).encode(anyString());
        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("设置密码时去除首尾空白后再 BCrypt 编码")
    void shouldTrimPasswordBeforeEncoding() {
        Report report = report();
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);
        when(passwordEncoder.encode("secret")).thenReturn(PASSWORD_HASH);

        ShareCreateRequest request = new ShareCreateRequest();
        request.setPassword("  secret  ");

        service.create(USER_ID, REPORT_ID, request);

        verify(passwordEncoder).encode("secret");
    }

    @Test
    @DisplayName("校验密码时同样去除首尾空白")
    void shouldTrimPasswordBeforeMatch() {
        when(reportMapper.selectOne(any())).thenReturn(sharedReport(true));
        when(passwordEncoder.matches("secret", PASSWORD_HASH)).thenReturn(true);
        when(renderService.renderForShare(any(Report.class), any(ReportBlockValidator.class)))
                .thenReturn(ShareRenderVO.builder().id(REPORT_ID).build());

        service.renderPublic(TOKEN, "  secret  ", IP, "ua", "referer");

        verify(passwordEncoder).matches("secret", PASSWORD_HASH);
    }

    @Test
    @DisplayName("权限非 view 时返回 400")
    void shouldRejectNonViewPermission() {
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report());

        ShareCreateRequest edit = new ShareCreateRequest();
        edit.setPermission("edit");
        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID, edit))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 400);

        ShareCreateRequest comment = new ShareCreateRequest();
        comment.setPermission("comment");
        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID, comment))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 400);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("归档报告不允许创建分享，返回 7008")
    void shouldRejectArchivedReport() {
        Report report = report();
        report.setStatus("archived");
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);

        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID, new ShareCreateRequest()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7008);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("跨团队创建分享返回 8002")
    void shouldRejectCrossTeamShare() {
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID, new ShareCreateRequest()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8002);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("viewer 不能创建分享，返回 8004")
    void shouldRejectViewerShare() {
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> service.create(USER_ID, REPORT_ID, new ShareCreateRequest()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8004);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("已分享时重复创建返回原有 token 且不重新生成")
    void shouldReturnSameTokenWhenAlreadyShared() {
        Report report = report();
        report.setShareToken(TOKEN);
        report.setSharePassword(PASSWORD_HASH);
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);

        ShareSettingsVO vo = service.create(USER_ID, REPORT_ID, new ShareCreateRequest());

        assertThat(vo.getToken()).isEqualTo(TOKEN);
        assertThat(vo.getShareUrl()).isEqualTo(BASE_URL + "/share/" + TOKEN);
        assertThat(vo.isHasPassword()).isTrue();
        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("更新时空字符串清除密码")
    void shouldUpdateAndClearPassword() {
        Report report = report();
        report.setShareToken(TOKEN);
        report.setSharePassword(PASSWORD_HASH);
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        ShareUpdateRequest request = new ShareUpdateRequest();
        request.setPassword("");

        ShareSettingsVO vo = service.update(USER_ID, REPORT_ID, request);

        assertThat(report.getSharePassword()).isNull();
        assertThat(vo.isHasPassword()).isFalse();
        assertThat(report.getShareToken()).isEqualTo(TOKEN);
        verify(passwordEncoder, never()).encode(anyString());
    }

    @Test
    @DisplayName("更新时 null 密码保持原值")
    void shouldKeepPasswordWhenUpdatePasswordNull() {
        Report report = report();
        report.setShareToken(TOKEN);
        report.setSharePassword(PASSWORD_HASH);
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        service.update(USER_ID, REPORT_ID, new ShareUpdateRequest());

        assertThat(report.getSharePassword()).isEqualTo(PASSWORD_HASH);
    }

    @Test
    @DisplayName("更新时非空密码重新 BCrypt 编码")
    void shouldReplacePasswordWhenNonEmpty() {
        Report report = report();
        report.setShareToken(TOKEN);
        report.setSharePassword(PASSWORD_HASH);
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);
        when(passwordEncoder.encode("newpass")).thenReturn("$2a$10$new");

        ShareUpdateRequest request = new ShareUpdateRequest();
        request.setPassword("newpass");

        service.update(USER_ID, REPORT_ID, request);

        assertThat(report.getSharePassword()).isEqualTo("$2a$10$new");
        verify(passwordEncoder).encode("newpass");
    }

    @Test
    @DisplayName("关闭分享清空 token 与密码并回到 view 权限")
    void shouldDisableShare() {
        Report report = report();
        report.setShareToken(TOKEN);
        report.setSharePassword(PASSWORD_HASH);
        report.setSharePermission("view");
        when(teamAccessService.requireReport(REPORT_ID, Role.EDITOR)).thenReturn(report);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        service.disable(USER_ID, REPORT_ID);

        assertThat(report.getShareToken()).isNull();
        assertThat(report.getSharePassword()).isNull();
        assertThat(report.getSharePermission()).isEqualTo("view");
        verify(reportMapper).updateById(report);
    }

    @Test
    @DisplayName("有密码但未提供时返回 7009，记录 password_required 且不计入限流")
    void shouldRequirePassword() {
        when(reportMapper.selectOne(any())).thenReturn(sharedReport(true));

        assertThatThrownBy(() -> service.renderPublic(TOKEN, null, IP, "ua", "referer"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7009);

        ArgumentCaptor<ReportShareAccessLog> captor =
                ArgumentCaptor.forClass(ReportShareAccessLog.class);
        verify(accessLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("password_required");
        assertThat(captor.getValue().getReportId()).isEqualTo(REPORT_ID);
        assertThat(captor.getValue().getShareToken()).isEqualTo(TOKEN);
        assertThat(captor.getValue().getIp()).isEqualTo(IP);
        verify(rateLimiter, never()).recordFailure(anyString(), anyString());
        verify(rateLimiter, never()).checkAllowed(anyString(), anyString());
    }

    @Test
    @DisplayName("密码错误返回 7010，记录 password_invalid 并计入限流")
    void shouldRejectWrongPassword() {
        when(reportMapper.selectOne(any())).thenReturn(sharedReport(true));
        when(passwordEncoder.matches("wrong", PASSWORD_HASH)).thenReturn(false);

        assertThatThrownBy(() -> service.renderPublic(TOKEN, "wrong", IP, "ua", "referer"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7010);

        ArgumentCaptor<ReportShareAccessLog> captor =
                ArgumentCaptor.forClass(ReportShareAccessLog.class);
        verify(accessLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("password_invalid");
        verify(rateLimiter).recordFailure(TOKEN, IP);
        verify(rateLimiter, never()).clear(TOKEN, IP);
    }

    @Test
    @DisplayName("连续 10 次密码错误后第 11 次返回 429")
    void shouldRateLimitAfter10WrongAttempts() {
        when(reportMapper.selectOne(any())).thenReturn(sharedReport(true));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        AtomicInteger failures = new AtomicInteger();
        doAnswer(invocation -> {
            if (failures.get() >= 10) {
                throw new BusinessException(429, "分享密码尝试次数过多");
            }
            return null;
        }).when(rateLimiter).checkAllowed(anyString(), anyString());
        doAnswer(invocation -> {
            failures.incrementAndGet();
            return null;
        }).when(rateLimiter).recordFailure(anyString(), anyString());

        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> service.renderPublic(TOKEN, "wrong", IP, "ua", "referer"))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", 7010);
        }

        assertThatThrownBy(() -> service.renderPublic(TOKEN, "wrong", IP, "ua", "referer"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 429);
    }

    @Test
    @DisplayName("密码正确时渲染报告、记录 success 并清零限流")
    void shouldRenderAndLogSuccessWhenPasswordMatches() {
        Report report = sharedReport(true);
        when(reportMapper.selectOne(any())).thenReturn(report);
        when(passwordEncoder.matches("secret", PASSWORD_HASH)).thenReturn(true);
        ShareRenderVO rendered = ShareRenderVO.builder().id(REPORT_ID).title("报告").build();
        when(renderService.renderForShare(any(Report.class), any(ReportBlockValidator.class)))
                .thenReturn(rendered);

        ShareRenderVO result = service.renderPublic(TOKEN, "secret", IP, "ua", "referer");

        assertThat(result).isSameAs(rendered);
        verify(rateLimiter).clear(TOKEN, IP);
        ArgumentCaptor<ReportShareAccessLog> captor =
                ArgumentCaptor.forClass(ReportShareAccessLog.class);
        verify(accessLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("success");
    }

    @Test
    @DisplayName("未知 token 返回 7008 且不写访问日志")
    void shouldNotLogUnknownToken() {
        when(reportMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.renderPublic("unknown", null, IP, "ua", "referer"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7008);

        verify(accessLogMapper, never()).insert(any());
    }

    @Test
    @DisplayName("归档报告的分享链接返回 7008 且不写访问日志")
    void shouldRejectArchivedShareWithoutLog() {
        Report report = sharedReport(false);
        report.setStatus("archived");
        when(reportMapper.selectOne(any())).thenReturn(report);

        assertThatThrownBy(() -> service.renderPublic(TOKEN, null, IP, "ua", "referer"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7008);

        verify(accessLogMapper, never()).insert(any());
    }

    @Test
    @DisplayName("访问日志的 User-Agent 与 Referer 截断到 500 字符")
    void shouldTruncateLongUserAgentAndReferer() {
        when(reportMapper.selectOne(any())).thenReturn(sharedReport(true));

        assertThatThrownBy(() -> service.renderPublic(TOKEN, null, IP, "u".repeat(600), "r".repeat(600)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7009);

        ArgumentCaptor<ReportShareAccessLog> captor =
                ArgumentCaptor.forClass(ReportShareAccessLog.class);
        verify(accessLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getUserAgent()).hasSize(500);
        assertThat(captor.getValue().getReferer()).hasSize(500);
    }

    @Test
    @DisplayName("团队 viewer 可以查询访问日志")
    void shouldListLogsForTeamViewer() {
        when(teamAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());
        ReportShareAccessLog log = ReportShareAccessLog.builder()
                .id(100L)
                .reportId(REPORT_ID)
                .shareToken(TOKEN)
                .ip(IP)
                .userAgent("ua")
                .referer("referer")
                .status("success")
                .createdAt(LocalDateTime.now())
                .build();
        Page<ReportShareAccessLog> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(log));
        when(accessLogMapper.selectPage(any(Page.class), any())).thenReturn(page);

        Page<ShareAccessLogVO> result = service.listLogs(USER_ID, REPORT_ID, 1, 10);

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getRecords()).hasSize(1);
        ShareAccessLogVO vo = result.getRecords().get(0);
        assertThat(vo.getId()).isEqualTo(100L);
        assertThat(vo.getIp()).isEqualTo(IP);
        assertThat(vo.getUserAgent()).isEqualTo("ua");
        assertThat(vo.getReferer()).isEqualTo("referer");
        assertThat(vo.getStatus()).isEqualTo("success");
        verify(teamAccessService).requireReport(REPORT_ID, Role.VIEWER);
    }

    @Test
    @DisplayName("跨团队查询访问日志返回 8002")
    void shouldRejectCrossTeamLogs() {
        when(teamAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.listLogs(USER_ID, REPORT_ID, 1, 10))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8002);

        verify(accessLogMapper, never()).selectPage(any(Page.class), any());
    }

    private Report report() {
        return Report.builder()
                .id(REPORT_ID)
                .userId(USER_ID)
                .projectId(2L)
                .title("报告")
                .status("draft")
                .sharePermission("view")
                .build();
    }

    private Report sharedReport(boolean withPassword) {
        Report report = report();
        report.setShareToken(TOKEN);
        if (withPassword) {
            report.setSharePassword(PASSWORD_HASH);
        }
        return report;
    }
}
