package com.marketai.backend.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 项目级竞品 app 映射: 竞品名称 + App Store appId
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CompetitorApp {

    /** 竞品名称, 同时作为采集关键词 */
    private String name;

    /** App Store 数字 appId, 长度 6-12 */
    private String appId;
}
