package com.marketai.backend.vo.team;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 团队详情响应体: 团队摘要 + 成员列表(active/invited)。
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class TeamDetailVO extends TeamVO {

    private List<TeamMemberVO> members;
}
