package com.marketai.backend.common.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 用户简要信息，供看板、批注等模块返回作者/提及用户。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserBriefVO {

    private Long id;

    private String nickname;

    private String avatarUrl;
}
