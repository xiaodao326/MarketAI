package com.marketai.backend.dto.report;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 报告封面配置。
 */
@Data
public class CoverConfig {

    @Size(max = 200, message = "封面副标题最长200个字符")
    private String subtitle;

    @Size(max = 500, message = "品牌 Logo URL 最长500个字符")
    private String brandLogo;

    @Pattern(regexp = "^\\s*$|^#[0-9A-Fa-f]{6}$", message = "brandColor 必须为 #RRGGBB")
    private String brandColor;
}
