package com.marketai.backend.board;

import com.marketai.backend.board.support.BoardMentionParser;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @ 提及解析单元测试：覆盖昵称、邮箱、边界与重复场景。
 */
@DisplayName("@ 提及解析")
class BoardMentionParserTest {

    private final BoardMentionParser parser = new BoardMentionParser();

    @Test
    @DisplayName("同时匹配昵称与邮箱")
    void matchesNicknameAndEmail() {
        User user = User.builder()
                .id(1L)
                .nickname("张三")
                .email("zhang@example.com")
                .build();

        List<Long> ids = parser.parse("@张三 请看 @zhang@example.com 的结论",
                List.of(member(1L)), Map.of(1L, user));

        assertThat(ids).containsExactly(1L);
    }

    @Test
    @DisplayName("昵称后紧跟更长的词时不匹配")
    void doesNotMatchLongerNickname() {
        User user = User.builder().id(1L).nickname("Ann").build();

        List<Long> ids = parser.parse("@Anna 你好",
                List.of(member(1L)), Map.of(1L, user));

        assertThat(ids).isEmpty();
    }

    @Test
    @DisplayName("忽略非成员并对重复提及去重")
    void ignoresNonMembersAndDuplicates() {
        List<TeamMember> members = List.of(member(1L), member(2L));
        Map<Long, User> users = Map.of(
                1L, User.builder().id(1L).nickname("张三").build(),
                2L, User.builder().id(2L).nickname("李四").build());

        List<Long> ids = parser.parse("@张三 @王五 @张三 @李四",
                members, users);

        assertThat(ids).containsExactly(1L, 2L);
    }

    @Test
    @DisplayName("邮箱前缀在团队内不唯一时忽略该前缀")
    void ignoresAmbiguousEmailLocalPart() {
        List<TeamMember> members = List.of(member(1L), member(2L));
        Map<Long, User> users = Map.of(
                1L, User.builder().id(1L).email("zhang@a.com").build(),
                2L, User.builder().id(2L).email("zhang@b.com").build());

        List<Long> ids = parser.parse("@zhang 你好", members, users);

        assertThat(ids).isEmpty();
    }

    private TeamMember member(Long userId) {
        return TeamMember.builder().userId(userId).status("active").build();
    }
}
