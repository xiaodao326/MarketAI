package com.marketai.backend.board.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 看板中的用户简要信息。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BoardUserVO {

    private Long id;

    private String nickname;

    private String avatarUrl;
}
