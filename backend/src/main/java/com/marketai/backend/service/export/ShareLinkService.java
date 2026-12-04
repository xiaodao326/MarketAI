package com.marketai.backend.service.export;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.config.ShareLinkProperties;
import com.marketai.backend.dto.export.ShareCreateRequest;
import com.marketai.backend.dto.export.ShareUpdateRequest;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.ReportShareAccessLog;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.ReportShareAccessLogMapper;
import com.marketai.backend.service.report.ReportBlockValidator;
import com.marketai.backend.vo.export.ShareAccessLogVO;
import com.marketai.backend.vo.export.ShareRenderVO;
import com.marketai.backend.vo.export.ShareSettingsVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Objects;

/**
 * 分享链接服务：token 生成、密码管理、公开访问校验与访问日志。
 *
 * <p>分享权限本阶段固定为只读 view；未知 token 与归档报告统一返回 7008，
 * 且不写访问日志，避免未认证请求造成日志膨胀。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShareLinkService {

    private static final String VIEW_PERMISSION = "view";
    private static final String ARCHIVED_STATUS = "archived";

    private static final String STATUS_SUCCESS = "success";
    private static final String STATUS_PASSWORD_REQUIRED = "password_required";
    private static final String STATUS_PASSWORD_INVALID = "password_invalid";

    private static final int TOKEN_BYTES = 32;
    private static final int TOKEN_MAX_ATTEMPTS = 3;
    private static final int PASSWORD_MIN_LENGTH = 4;
    private static final int PASSWORD_MAX_LENGTH = 64;
    private static final int IP_MAX_LENGTH = 45;
    private static final int TEXT_MAX_LENGTH = 500;
    private static final int MAX_PAGE_SIZE = 100;

    private final ReportMapper reportMapper;
    private final ReportRenderService renderService;
    private final ReportShareAccessLogMapper accessLogMapper;
    private final PasswordEncoder passwordEncoder;
    private final SharePasswordRateLimiter rateLimiter;
    private final ShareLinkProperties properties;
    private final ReportBlockValidator blockValidator;

    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * 创建分享：已存在 token 时直接返回现有设置；归档报告拒绝。
     */
    public ShareSettingsVO create(Long userId, Long reportId, ShareCreateRequest request) {
        Report report = getAndCheckOwnership(userId, reportId);
        if (ARCHIVED_STATUS.equals(report.getStatus())) {
            throw new BusinessException(ResultCode.SHARE_NOT_FOUND);
        }
        String permission = request == null ? null : request.getPermission();
        validatePermission(permission);

        // 已分享时不重复生成 token，设置变更走 update
        if (StringUtils.hasText(report.getShareToken())) {
            return toSettingsVO(report);
        }

        String password = request == null ? null : request.getPassword();
        report.setSharePermission(VIEW_PERMISSION);
        report.setSharePassword(encodePassword(password));
        assignTokenWithRetry(report);
        return toSettingsVO(report);
    }

    /**
     * 更新分享：permission null 保持，密码 null 保持、空清除、非空替换。
     */
    public ShareSettingsVO update(Long userId, Long reportId, ShareUpdateRequest request) {
        Report report = getAndCheckOwnership(userId, reportId);
        if (ARCHIVED_STATUS.equals(report.getStatus())) {
            throw new BusinessException(ResultCode.SHARE_NOT_FOUND);
        }
        if (!StringUtils.hasText(report.getShareToken())) {
            throw new BusinessException(ResultCode.SHARE_NOT_FOUND);
        }

        if (request != null) {
            if (request.getPermission() != null && !request.getPermission().isBlank()) {
                validatePermission(request.getPermission());
                report.setSharePermission(VIEW_PERMISSION);
            }
            if (request.getPassword() != null) {
                report.setSharePassword(request.getPassword().isEmpty()
                        ? null
                        : encodePassword(request.getPassword()));
            }
        }

        reportMapper.updateById(report);
        return toSettingsVO(report);
    }

    /**
     * 关闭分享：清空 token 与密码，权限回到 view。幂等。
     */
    public void disable(Long userId, Long reportId) {
        Report report = getAndCheckOwnership(userId, reportId);
        report.setShareToken(null);
        report.setSharePassword(null);
        report.setSharePermission(VIEW_PERMISSION);
        reportMapper.updateById(report);
    }

    /**
     * 公开访问分享链接：校验密码并渲染只读报告。
     *
     * @param token  分享 token
     * @param password 请求头 X-Share-Password，可为空
     * @param ip     访问 IP
     * @param userAgent User-Agent，可为空
     * @param referer 来源页，可为空
     */
    public ShareRenderVO renderPublic(String token, String password, String ip,
                                      String userAgent, String referer) {
        if (!StringUtils.hasText(token)) {
            throw new BusinessException(ResultCode.SHARE_NOT_FOUND);
        }
        Report report = reportMapper.selectOne(
                new LambdaQueryWrapper<Report>().eq(Report::getShareToken, token));
        // 未知 token 与归档报告统一 7008，且不写日志
        if (report == null || ARCHIVED_STATUS.equals(report.getStatus())) {
            throw new BusinessException(ResultCode.SHARE_NOT_FOUND);
        }

        if (report.getSharePassword() != null) {
            if (!StringUtils.hasText(password)) {
                // 缺少密码只记录访问意图，不计入失败尝试
                writeLog(report, token, ip, userAgent, referer, STATUS_PASSWORD_REQUIRED);
                throw new BusinessException(ResultCode.SHARE_PASSWORD_REQUIRED);
            }
            rateLimiter.checkAllowed(token, ip);
            // 设置密码时已去除首尾空白，校验时保持一致
            if (!passwordEncoder.matches(password.trim(), report.getSharePassword())) {
                rateLimiter.recordFailure(token, ip);
                writeLog(report, token, ip, userAgent, referer, STATUS_PASSWORD_INVALID);
                throw new BusinessException(ResultCode.SHARE_PASSWORD_INVALID);
            }
        }

        ShareRenderVO rendered = renderService.renderForShare(report, blockValidator);
        rateLimiter.clear(token, ip);
        writeLog(report, token, ip, userAgent, referer, STATUS_SUCCESS);
        return rendered;
    }

    /**
     * 分页查询访问日志，仅报告所有者可见。
     */
    public Page<ShareAccessLogVO> listLogs(Long userId, Long reportId, int page, int size) {
        getAndCheckOwnership(userId, reportId);
        int current = Math.max(page, 1);
        int pageSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);

        Page<ReportShareAccessLog> result = accessLogMapper.selectPage(
                new Page<>(current, pageSize),
                new LambdaQueryWrapper<ReportShareAccessLog>()
                        .eq(ReportShareAccessLog::getReportId, reportId)
                        .orderByDesc(ReportShareAccessLog::getCreatedAt));

        Page<ShareAccessLogVO> voPage = new Page<>(
                result.getCurrent(), result.getSize(), result.getTotal());
        voPage.setRecords(result.getRecords().stream().map(this::toLogVO).toList());
        return voPage;
    }

    /** 查询报告并校验归属，不存在返回 7001、非本人返回 7002。 */
    private Report getAndCheckOwnership(Long userId, Long reportId) {
        Report report = reportMapper.selectById(reportId);
        if (report == null) {
            throw new BusinessException(ResultCode.REPORT_NOT_FOUND);
        }
        if (!Objects.equals(report.getUserId(), userId)) {
            throw new BusinessException(ResultCode.REPORT_FORBIDDEN);
        }
        return report;
    }

    private void validatePermission(String permission) {
        if (permission != null && !permission.isBlank() && !VIEW_PERMISSION.equals(permission)) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(),
                    "分享权限当前仅支持只读(view)");
        }
    }

    /**
     * 校验并 BCrypt 编码密码；空/null 表示不设密码。
     */
    private String encodePassword(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        // 统一去除首尾空白，纯空白密码等价于空密码会创建永远无法打开的分享，直接拒绝
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(),
                    "分享密码不能为空白字符");
        }
        if (trimmed.length() < PASSWORD_MIN_LENGTH || trimmed.length() > PASSWORD_MAX_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(),
                    "分享密码长度应为 4-64 个字符");
        }
        return passwordEncoder.encode(trimmed);
    }

    /**
     * 生成 token 并落库，唯一索引冲突时重试（最多 3 次）。
     */
    private void assignTokenWithRetry(Report report) {
        for (int attempt = 1; attempt <= TOKEN_MAX_ATTEMPTS; attempt++) {
            report.setShareToken(generateToken());
            try {
                reportMapper.updateById(report);
                return;
            } catch (DuplicateKeyException e) {
                log.warn("[分享] token 唯一索引冲突，重试 {}/{}: reportId={}",
                        attempt, TOKEN_MAX_ATTEMPTS, report.getId());
            }
        }
        report.setShareToken(null);
        throw new BusinessException(ResultCode.INTERNAL_ERROR.getCode(), "生成分享链接失败，请稍后重试");
    }

    /** 32 字节随机 token，Base64 URL 安全编码（无填充），长度为 43。 */
    private String generateToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private ShareSettingsVO toSettingsVO(Report report) {
        return ShareSettingsVO.builder()
                .shareUrl(buildShareUrl(report.getShareToken()))
                .token(report.getShareToken())
                .permission(StringUtils.hasText(report.getSharePermission())
                        ? report.getSharePermission() : VIEW_PERMISSION)
                .hasPassword(report.getSharePassword() != null)
                .build();
    }

    private String buildShareUrl(String token) {
        String base = properties.getBaseUrl() == null ? "" : properties.getBaseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/share/" + token;
    }

    /**
     * 写入访问日志；日志失败只 WARN，不影响分享访问。
     */
    private void writeLog(Report report, String token, String ip, String userAgent,
                          String referer, String status) {
        try {
            accessLogMapper.insert(ReportShareAccessLog.builder()
                    .reportId(report.getId())
                    .shareToken(token)
                    .ip(truncate(ip, IP_MAX_LENGTH))
                    .userAgent(truncate(userAgent, TEXT_MAX_LENGTH))
                    .referer(truncate(referer, TEXT_MAX_LENGTH))
                    .status(status)
                    .createdAt(LocalDateTime.now())
                    .build());
        } catch (Exception e) {
            log.warn("[分享] 访问日志写入失败: reportId={}, status={}, error={}",
                    report.getId(), status, e.getMessage());
        }
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private ShareAccessLogVO toLogVO(ReportShareAccessLog log) {
        return ShareAccessLogVO.builder()
                .id(log.getId())
                .ip(log.getIp())
                .userAgent(log.getUserAgent())
                .referer(log.getReferer())
                .status(log.getStatus())
                .createdAt(log.getCreatedAt())
                .build();
    }
}
