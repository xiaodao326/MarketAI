package com.marketai.backend.common;

import lombok.Getter;

@Getter
public enum ResultCode {

    SUCCESS(0, "success"),

    // 通用错误
    PARAM_ERROR(400, "参数错误"),
    UNAUTHORIZED(401, "未登录或Token已过期"),
    FORBIDDEN(403, "无权限"),
    NOT_FOUND(404, "资源不存在"),
    INTERNAL_ERROR(500, "服务器内部错误"),

    // 认证模块 1xxx
    EMAIL_EXISTS(1001, "邮箱已被注册"),
    INVALID_EMAIL(1002, "邮箱格式不正确"),
    INVALID_PASSWORD(1003, "密码长度至少8位"),
    INVALID_NICKNAME(1004, "昵称长度2-20个字符"),
    AUTH_FAILED(1005, "账号或密码错误"),
    TOKEN_INVALID(1006, "Token无效或已过期"),

    // 项目模块 2xxx
    PROJECT_NOT_FOUND(2001, "项目不存在"),
    PROJECT_FORBIDDEN(2002, "无权操作该项目"),
    KEYWORD_LIMIT(2003, "项目关键词总数不能超过20个"),

    // 洞察分析模块 3xxx
    INSIGHT_TASK_NOT_FOUND(3001, "分析任务不存在"),
    INSIGHT_REPORT_NOT_FOUND(3002, "洞察报告不存在"),
    INSIGHT_TASK_LIMIT(429, "并发分析任务已达上限(3个)，请等待当前任务完成后再提交"),

    // 用户画像模块 4xxx
    PERSONA_NOT_FOUND(4001, "用户画像不存在"),
    PERSONA_TASK_NOT_FOUND(4002, "画像生成任务不存在"),
    PERSONA_TASK_LIMIT(4003, "并发画像生成任务已达上限(3个)，请稍后再试"),
    PERSONA_COUNT_INVALID(4004, "生成数量应在 3-5 之间"),

    // 竞品分析模块 5xxx
    COMPETITOR_NOT_FOUND(5001, "竞品不存在"),
    COMPETITOR_TASK_NOT_FOUND(5002, "竞品分析任务不存在"),
    COMPETITOR_TASK_LIMIT(5003, "并发竞品分析任务已达上限(3个)，请稍后再试"),
    COMPETITOR_LIST_EMPTY(5004, "项目尚未配置竞品名单，请先在项目设置中添加竞品"),

    // 数据源模块 6xxx
    DATASOURCE_NOT_FOUND(6001, "数据源不存在"),
    DATASOURCE_CONNECTOR_MISSING(6002, "该数据源连接器尚未实现"),
    DATASOURCE_CONFIG_INVALID(6003, "数据源配置不合法"),
    DATASOURCE_SYNC_RUNNING(6004, "该数据源正在同步中"),
    DATASOURCE_CRYPTO_ERROR(6005, "数据源配置加解密失败"),
    DATASOURCE_DISABLED(6006, "数据源已禁用"),

    // 报告模块 7xxx
    REPORT_NOT_FOUND(7001, "报告不存在"),
    REPORT_FORBIDDEN(7002, "无权操作该报告"),
    REPORT_TEMPLATE_NOT_FOUND(7003, "报告模板不存在"),
    REPORT_TEMPLATE_CODE_EXISTS(7004, "模板编码已存在"),
    REPORT_TEMPLATE_BUILTIN_DELETE(7005, "内置模板不可删除"),
    REPORT_TEMPLATE_IN_USE(7006, "模板仍被报告使用，无法删除"),
    REPORT_BLOCK_INVALID(7007, "报告内容块不合法"),

    // 报告导出与分享 7xxx
    SHARE_NOT_FOUND(7008, "分享链接不存在或已关闭"),
    SHARE_PASSWORD_REQUIRED(7009, "该分享需要密码"),
    SHARE_PASSWORD_INVALID(7010, "分享密码错误"),
    EXPORT_TASK_NOT_FOUND(7011, "导出任务不存在"),
    EXPORT_DOWNLOAD_EXPIRED(7012, "下载链接已过期"),
    EXPORT_GENERATION_FAILED(7013, "报告导出失败"),
    EXPORT_FORMAT_INVALID(7014, "不支持的导出格式"),

    // 报告批注 7xxx
    ANNOTATION_NOT_FOUND(7015, "批注不存在"),
    ANNOTATION_COMMENT_NOT_FOUND(7016, "批注评论不存在"),
    ANNOTATION_AI_SUGGESTION_NOT_FOUND(7017, "AI 建议不存在或已过期"),
    ANNOTATION_AI_SUGGESTION_FAILED(7018, "AI 建议生成失败"),
    ANNOTATION_BLOCK_NOT_SUPPORTED(7019, "该内容块不支持自动应用修改"),

    // 团队协作模块 8xxx
    TEAM_NOT_FOUND(8001, "团队不存在"),
    TEAM_FORBIDDEN(8002, "无权访问该团队"),
    TEAM_MEMBER_NOT_FOUND(8003, "团队成员不存在"),
    TEAM_ROLE_FORBIDDEN(8004, "当前团队角色无权执行此操作"),
    TEAM_OWNER_CANNOT_LEAVE(8005, "团队所有者不能退出团队"),
    INVITATION_NOT_FOUND(8006, "邀请不存在"),
    INVITATION_EXPIRED(8007, "邀请已过期"),
    INVITATION_EMAIL_MISMATCH(8008, "邀请邮箱与当前账号不一致"),
    INVITATION_ALREADY_USED(8009, "邀请已被使用或撤销"),
    TEAM_REQUIRED(8010, "请先选择或创建团队"),
    TEAM_MEMBER_EXISTS(8011, "该用户已是团队成员"),
    TEAM_OWNER_IMMUTABLE(8012, "团队所有者不可被修改或移除"),
    TEAM_SELF_REMOVE(8013, "请使用退出团队接口"),

    // 看板模块 8xxx
    BOARD_TASK_NOT_FOUND(8014, "看板任务不存在"),
    BOARD_TASK_CONFLICT(8015, "任务已被其他成员移动，请刷新后重试");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}