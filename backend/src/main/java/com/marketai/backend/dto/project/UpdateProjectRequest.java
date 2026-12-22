package com.marketai.backend.dto.project;

import com.marketai.backend.entity.CompetitorApp;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Schema(description = "更新项目请求")
@Data
public class UpdateProjectRequest {

    @Size(max = 50, message = "项目名称最长50个字符")
    @Schema(description = "项目名称", example = "智能客服市场分析 v2")
    private String name;

    @Schema(description = "项目描述")
    private String description;

    @Schema(description = "行业标签", example = "SaaS")
    private String industry;

    @Schema(description = "目标市场区域", example = "中国")
    private String targetMarket;

    @Size(max = 20, message = "关键词最多20个")
    @Schema(description = "监控关键词列表")
    private List<String> keywords;

    @Schema(description = "竞品名单")
    private List<String> competitors;

    @Size(max = 20, message = "竞品 app 最多20个")
    @Schema(description = "竞品 app 映射, appId 只允许 6-12 位数字",
            example = "[{\"name\":\"微信\",\"appId\":\"414478124\"}]")
    private List<CompetitorApp> competitorApps;

    @Min(value = 0, message = "项目状态值不合法")
    @Max(value = 2, message = "项目状态值不合法")
    @Schema(description = "项目状态: 0=草稿, 1=活跃, 2=归档", example = "1")
    private Integer status;
}
