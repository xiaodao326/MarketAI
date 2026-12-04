package com.marketai.backend.vo.team;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 团队品牌配置, 本期只存储与展示, 不覆盖报告级封面配置。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TeamBrandConfig {

    @Size(max = 500, message = "Logo URL 最长500个字符")
    private String logo;

    @Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "primaryColor 必须为 #RRGGBB")
    private String primaryColor;

    @Size(max = 200, message = "水印文字最长200个字符")
    private String watermark;
}
