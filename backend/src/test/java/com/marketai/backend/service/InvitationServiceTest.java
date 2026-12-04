package com.marketai.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Constants;
import com.marketai.backend.common.Role;
import com.marketai.backend.config.TeamProperties;
import com.marketai.backend.dto.team.InviteMembersRequest;
import com.marketai.backend.entity.Team;
import com.marketai.backend.entity.TeamInvitation;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamInvitationMapper;
import com.marketai.backend.mapper.TeamMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.security.TeamContextHolder;
import com.marketai.backend.service.impl.InvitationMailService;
import com.marketai.backend.service.impl.InvitationServiceImpl;
import com.marketai.backend.vo.team.InvitationPreviewVO;
import com.marketai.backend.vo.team.InvitationVO;
import com.marketai.backend.vo.team.InviteResultVO;
import com.marketai.backend.vo.team.TeamVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("邀请服务单元测试")
@ExtendWith(MockitoExtension.class)
class InvitationServiceTest {

    private static final Long USER_ID = 10L;
    private static final Long TEAM_ID = 1L;
    private static final Long REGISTERED_USER_ID = 20L;
    private static final Long INVITATION_ID = 100L;

    @Mock
    private TeamInvitationMapper invitationMapper;

    @Mock
    private TeamMemberMapper teamMemberMapper;

    @Mock
    private TeamMapper teamMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private ReportMapper reportMapper;

    @Mock
    private InvitationMailService invitationMailService;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ValueOperations<String, Object> valueOperations;

    @Mock
    private ObjectProvider<JavaMailSender> mailSenderProvider;

    private InvitationService invitationService;

    private TeamProperties teamProperties;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        TeamAccessService teamAccessService =
                new TeamAccessService(projectMapper, reportMapper, teamMemberMapper);
        teamProperties = new TeamProperties();
        invitationService = new InvitationServiceImpl(invitationMapper, teamMemberMapper, teamMapper,
                userMapper, teamAccessService, invitationMailService, redisTemplate,
                teamProperties, objectMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @AfterEach
    void tearDown() {
        TeamContextHolder.clear();
    }

    @Test
    @DisplayName("未注册邮箱只创建 pending 邀请, token 为 43 字符 URL-safe, 7 天过期")
    void shouldCreateInvitationForUnregisteredEmail() {
        adminContext();
        mockAdminCaller();
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(userMapper.selectById(USER_ID)).thenReturn(inviter());
        when(userMapper.selectOne(any())).thenReturn(null);
        mockInvitationInsert(INVITATION_ID);

        List<InviteResultVO> results = invitationService.invite(USER_ID, TEAM_ID,
                request(" New@Example.com ", "editor"));

        assertThat(results).hasSize(1);
        InviteResultVO result = results.get(0);
        assertThat(result.getEmail()).isEqualTo("new@example.com");
        assertThat(result.getSuccess()).isTrue();
        assertThat(result.getInvitationId()).isEqualTo(INVITATION_ID);
        String prefix = teamProperties.getInviteBaseUrl() + "?token=";
        assertThat(result.getInviteUrl()).startsWith(prefix);
        String token = result.getInviteUrl().substring(prefix.length());
        assertThat(token).hasSize(43);
        assertThat(token).matches("[A-Za-z0-9_-]+");

        ArgumentCaptor<TeamInvitation> captor = ArgumentCaptor.forClass(TeamInvitation.class);
        verify(invitationMapper).insert(captor.capture());
        TeamInvitation saved = captor.getValue();
        assertThat(saved.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(saved.getEmail()).isEqualTo("new@example.com");
        assertThat(saved.getRole()).isEqualTo("editor");
        assertThat(saved.getStatus()).isEqualTo("pending");
        assertThat(saved.getInvitedByUserId()).isEqualTo(USER_ID);
        assertThat(saved.getExpiresAt()).isAfter(LocalDateTime.now().plusDays(6));
        assertThat(saved.getExpiresAt()).isBefore(LocalDateTime.now().plusDays(8));

        verify(teamMemberMapper, never()).insert(any(TeamMember.class));
        verify(invitationMailService).sendInvitation(eq("new@example.com"), eq("团队1"),
                eq("小明"), eq("editor"), anyString());
    }

    @Test
    @DisplayName("已注册邮箱创建 invited 成员行")
    void shouldCreateInvitedMemberForRegisteredEmail() {
        adminContext();
        when(teamMemberMapper.selectOne(any())).thenReturn(caller()).thenReturn(null);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(userMapper.selectById(USER_ID)).thenReturn(inviter());
        when(userMapper.selectOne(any())).thenReturn(
                User.builder().id(REGISTERED_USER_ID).email("member@example.com").build());
        mockInvitationInsert(INVITATION_ID);

        List<InviteResultVO> results = invitationService.invite(USER_ID, TEAM_ID,
                request("member@example.com", "viewer"));

        assertThat(results.get(0).getSuccess()).isTrue();
        ArgumentCaptor<TeamMember> captor = ArgumentCaptor.forClass(TeamMember.class);
        verify(teamMemberMapper).insert(captor.capture());
        TeamMember saved = captor.getValue();
        assertThat(saved.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(saved.getUserId()).isEqualTo(REGISTERED_USER_ID);
        assertThat(saved.getRole()).isEqualTo("viewer");
        assertThat(saved.getStatus()).isEqualTo("invited");
        assertThat(saved.getInvitedAt()).isNotNull();
        assertThat(saved.getJoinedAt()).isNull();
    }

    @Test
    @DisplayName("批量邀请部分成功: active 成员该条返回 8011, 其余继续成功")
    void shouldReturnPerEmailResultWhenMemberAlreadyActive() {
        adminContext();
        TeamMember activeMember = member(TEAM_ID, REGISTERED_USER_ID, "editor", "active");
        when(teamMemberMapper.selectOne(any())).thenReturn(caller()).thenReturn(activeMember);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(userMapper.selectById(USER_ID)).thenReturn(inviter());
        when(userMapper.selectOne(any()))
                .thenReturn(User.builder().id(REGISTERED_USER_ID).email("active@example.com").build())
                .thenReturn(null);
        mockInvitationInsert(INVITATION_ID);

        InviteMembersRequest request = new InviteMembersRequest();
        request.setEmails(List.of("active@example.com", "new@example.com"));
        request.setRole("editor");

        List<InviteResultVO> results = invitationService.invite(USER_ID, TEAM_ID, request);

        assertThat(results).hasSize(2);
        assertThat(results.get(0).getSuccess()).isFalse();
        assertThat(results.get(0).getErrorCode()).isEqualTo(8011);
        assertThat(results.get(0).getInvitationId()).isNull();
        assertThat(results.get(1).getSuccess()).isTrue();
        assertThat(results.get(1).getEmail()).isEqualTo("new@example.com");
        verify(invitationMapper).insert(any(TeamInvitation.class));
    }

    @Test
    @DisplayName("重复邀请同一邮箱时旧 pending 邀请被撤销, 生成新邀请")
    void shouldRevokePreviousPendingInvitation() {
        adminContext();
        mockAdminCaller();
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(userMapper.selectById(USER_ID)).thenReturn(inviter());
        when(userMapper.selectOne(any())).thenReturn(null);
        TeamInvitation previous = invitation(INVITATION_ID, "dup@example.com", "editor",
                "pending", LocalDateTime.now().plusDays(3));
        when(invitationMapper.selectList(any())).thenReturn(List.of(previous));
        mockInvitationInsert(2L);

        List<InviteResultVO> results = invitationService.invite(USER_ID, TEAM_ID,
                request("dup@example.com", "editor"));

        assertThat(results.get(0).getSuccess()).isTrue();
        assertThat(previous.getStatus()).isEqualTo("revoked");
        verify(invitationMapper).updateById(previous);
    }

    @Test
    @DisplayName("邀请列表返回 inviteUrl 并包含团队邀请信息")
    void shouldListInvitationsWithInviteUrl() {
        adminContext();
        mockAdminCaller();
        TeamInvitation invitation = invitation(INVITATION_ID, "member@example.com", "viewer",
                "pending", LocalDateTime.now().plusDays(7));
        when(invitationMapper.selectList(any())).thenReturn(List.of(invitation));

        List<InvitationVO> list = invitationService.list(USER_ID, TEAM_ID);

        assertThat(list).hasSize(1);
        InvitationVO vo = list.get(0);
        assertThat(vo.getId()).isEqualTo(INVITATION_ID);
        assertThat(vo.getEmail()).isEqualTo("member@example.com");
        assertThat(vo.getRole()).isEqualTo("viewer");
        assertThat(vo.getStatus()).isEqualTo("pending");
        assertThat(vo.getInviteUrl()).isEqualTo(
                teamProperties.getInviteBaseUrl() + "?token=" + invitation.getToken());
    }

    @Test
    @DisplayName("公开预览返回团队名/角色/脱敏邮箱/状态/过期时间")
    void shouldPreviewInvitation() {
        TeamInvitation invitation = invitation(INVITATION_ID, "alice@example.com", "editor",
                "pending", LocalDateTime.now().plusDays(5));
        when(invitationMapper.selectOne(any())).thenReturn(invitation);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());

        InvitationPreviewVO preview = invitationService.preview(invitation.getToken());

        assertThat(preview.getTeamName()).isEqualTo("团队1");
        assertThat(preview.getRole()).isEqualTo("editor");
        assertThat(preview.getEmailMasked()).isEqualTo("a***@example.com");
        assertThat(preview.getStatus()).isEqualTo("pending");
        assertThat(preview.getExpiresAt()).isEqualTo(invitation.getExpiresAt());
    }

    @Test
    @DisplayName("接受邀请: 邮箱忽略大小写匹配, invited 成员激活并保留成员行当前角色")
    void shouldAcceptInvitationAndActivateInvitedMember() {
        TeamInvitation invitation = invitation(INVITATION_ID, "alice@example.com", "editor",
                "pending", LocalDateTime.now().plusDays(3));
        // 管理员在受邀成员接受前已把角色降为 viewer, 旧邀请中的 editor 不应覆盖
        TeamMember invited = member(TEAM_ID, USER_ID, "viewer", "invited");
        when(userMapper.selectById(USER_ID))
                .thenReturn(User.builder().id(USER_ID).email("Alice@Example.com").build());
        when(invitationMapper.selectOne(any())).thenReturn(invitation);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(teamMemberMapper.selectOne(any())).thenReturn(invited);
        when(teamMemberMapper.selectCount(any())).thenReturn(2L);

        TeamVO result = invitationService.accept(USER_ID, invitation.getToken());

        assertThat(invited.getStatus()).isEqualTo("active");
        assertThat(invited.getRole()).isEqualTo("viewer");
        assertThat(invited.getJoinedAt()).isNotNull();
        assertThat(invited.getRemovedAt()).isNull();
        assertThat(invitation.getStatus()).isEqualTo("accepted");
        assertThat(invitation.getAcceptedAt()).isNotNull();
        verify(teamMemberMapper).updateById(invited);
        verify(invitationMapper).updateById(invitation);
        verify(valueOperations).set(Constants.ACTIVE_TEAM_PREFIX + USER_ID, String.valueOf(TEAM_ID));
        assertThat(result.getId()).isEqualTo(TEAM_ID);
        assertThat(result.getRole()).isEqualTo("viewer");
        assertThat(result.getActive()).isTrue();
        assertThat(result.getMemberCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("接受邀请: 已 active 成员保持原角色不变")
    void shouldKeepActiveMemberRoleWhenAccepting() {
        TeamInvitation invitation = invitation(INVITATION_ID, "alice@example.com", "viewer",
                "pending", LocalDateTime.now().plusDays(3));
        TeamMember active = member(TEAM_ID, USER_ID, "editor", "active");
        when(userMapper.selectById(USER_ID))
                .thenReturn(User.builder().id(USER_ID).email("alice@example.com").build());
        when(invitationMapper.selectOne(any())).thenReturn(invitation);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(teamMemberMapper.selectOne(any())).thenReturn(active);
        when(teamMemberMapper.selectCount(any())).thenReturn(2L);

        TeamVO result = invitationService.accept(USER_ID, invitation.getToken());

        assertThat(active.getRole()).isEqualTo("editor");
        assertThat(invitation.getStatus()).isEqualTo("accepted");
        assertThat(result.getRole()).isEqualTo("editor");
        verify(teamMemberMapper, never()).updateById(any(TeamMember.class));
    }

    @Test
    @DisplayName("成员被移除且邀请已撤销时, 旧邀请链接返回 8009")
    void shouldRejectAcceptWhenMemberRemovedAndInvitationRevoked() {
        TeamInvitation invitation = invitation(INVITATION_ID, "alice@example.com", "editor",
                "revoked", LocalDateTime.now().plusDays(3));
        TeamMember removed = member(TEAM_ID, USER_ID, "editor", "removed");
        when(userMapper.selectById(USER_ID))
                .thenReturn(User.builder().id(USER_ID).email("alice@example.com").build());
        when(invitationMapper.selectOne(any())).thenReturn(invitation);

        BusinessException error = catchThrowableOfType(
                () -> invitationService.accept(USER_ID, invitation.getToken()), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8009);
        assertThat(removed.getStatus()).isEqualTo("removed");
        verify(teamMemberMapper, never()).updateById(any(TeamMember.class));
    }

    @Test
    @DisplayName("接受邀请: 无成员行时插入 active 成员")
    void shouldInsertActiveMemberWhenAccepting() {
        TeamInvitation invitation = invitation(INVITATION_ID, "new@example.com", "viewer",
                "pending", LocalDateTime.now().plusDays(3));
        when(userMapper.selectById(USER_ID))
                .thenReturn(User.builder().id(USER_ID).email("new@example.com").build());
        when(invitationMapper.selectOne(any())).thenReturn(invitation);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team());
        when(teamMemberMapper.selectOne(any())).thenReturn(null);
        when(teamMemberMapper.selectCount(any())).thenReturn(1L);

        invitationService.accept(USER_ID, invitation.getToken());

        ArgumentCaptor<TeamMember> captor = ArgumentCaptor.forClass(TeamMember.class);
        verify(teamMemberMapper).insert(captor.capture());
        TeamMember inserted = captor.getValue();
        assertThat(inserted.getStatus()).isEqualTo("active");
        assertThat(inserted.getRole()).isEqualTo("viewer");
        assertThat(inserted.getJoinedAt()).isNotNull();
        verify(valueOperations).set(Constants.ACTIVE_TEAM_PREFIX + USER_ID, String.valueOf(TEAM_ID));
    }

    @Test
    @DisplayName("接受邀请时邮箱不一致返回 8008")
    void shouldRejectAcceptWhenEmailMismatch() {
        TeamInvitation invitation = invitation(INVITATION_ID, "alice@example.com", "editor",
                "pending", LocalDateTime.now().plusDays(3));
        when(userMapper.selectById(USER_ID))
                .thenReturn(User.builder().id(USER_ID).email("bob@example.com").build());
        when(invitationMapper.selectOne(any())).thenReturn(invitation);

        BusinessException error = catchThrowableOfType(
                () -> invitationService.accept(USER_ID, invitation.getToken()), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8008);
        verify(invitationMapper, never()).updateById(any(TeamInvitation.class));
        verify(teamMemberMapper, never()).insert(any(TeamMember.class));
    }

    @Test
    @DisplayName("接受过期邀请返回 8007 并标记 expired")
    void shouldRejectExpiredInvitation() {
        TeamInvitation invitation = invitation(INVITATION_ID, "alice@example.com", "editor",
                "pending", LocalDateTime.now().minusMinutes(1));
        when(userMapper.selectById(USER_ID))
                .thenReturn(User.builder().id(USER_ID).email("alice@example.com").build());
        when(invitationMapper.selectOne(any())).thenReturn(invitation);

        BusinessException error = catchThrowableOfType(
                () -> invitationService.accept(USER_ID, invitation.getToken()), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8007);
        assertThat(invitation.getStatus()).isEqualTo("expired");
        verify(invitationMapper).updateById(invitation);
    }

    @Test
    @DisplayName("接受已使用/已撤销邀请返回 8009")
    void shouldRejectUsedInvitation() {
        TeamInvitation invitation = invitation(INVITATION_ID, "alice@example.com", "editor",
                "accepted", LocalDateTime.now().plusDays(3));
        when(userMapper.selectById(USER_ID))
                .thenReturn(User.builder().id(USER_ID).email("alice@example.com").build());
        when(invitationMapper.selectOne(any())).thenReturn(invitation);

        BusinessException error = catchThrowableOfType(
                () -> invitationService.accept(USER_ID, invitation.getToken()), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8009);
    }

    @Test
    @DisplayName("接受未知邀请返回 8006")
    void shouldRejectUnknownInvitation() {
        when(userMapper.selectById(USER_ID))
                .thenReturn(User.builder().id(USER_ID).email("alice@example.com").build());
        when(invitationMapper.selectOne(any())).thenReturn(null);

        BusinessException error = catchThrowableOfType(
                () -> invitationService.accept(USER_ID, "unknown-token"), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8006);
    }

    @Test
    @DisplayName("撤销 pending 邀请并把对应 invited 成员置为 removed")
    void shouldRevokeInvitationAndRemoveInvitedMember() {
        adminContext();
        TeamMember invited = member(TEAM_ID, REGISTERED_USER_ID, "viewer", "invited");
        when(teamMemberMapper.selectOne(any())).thenReturn(caller()).thenReturn(invited);
        TeamInvitation invitation = invitation(INVITATION_ID, "member@example.com", "viewer",
                "pending", LocalDateTime.now().plusDays(3));
        when(invitationMapper.selectById(INVITATION_ID)).thenReturn(invitation);
        when(userMapper.selectOne(any()))
                .thenReturn(User.builder().id(REGISTERED_USER_ID).email("member@example.com").build());

        invitationService.revoke(USER_ID, TEAM_ID, INVITATION_ID);

        assertThat(invitation.getStatus()).isEqualTo("revoked");
        assertThat(invited.getStatus()).isEqualTo("removed");
        assertThat(invited.getRemovedAt()).isNotNull();
        verify(invitationMapper).updateById(invitation);
        verify(teamMemberMapper).updateById(invited);
    }

    @Test
    @DisplayName("撤销不存在或不属于该团队的邀请返回 8006")
    void shouldRejectRevokingUnknownInvitation() {
        adminContext();
        mockAdminCaller();
        when(invitationMapper.selectById(INVITATION_ID)).thenReturn(null);

        BusinessException error = catchThrowableOfType(
                () -> invitationService.revoke(USER_ID, TEAM_ID, INVITATION_ID), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8006);
    }

    @Test
    @DisplayName("定时任务把过期 pending 邀请标记为 expired")
    void shouldExpirePendingInvitations() {
        TeamInvitation invitation = invitation(INVITATION_ID, "alice@example.com", "editor",
                "pending", LocalDateTime.now().minusDays(1));
        when(invitationMapper.selectList(any())).thenReturn(List.of(invitation));

        invitationService.expirePending();

        assertThat(invitation.getStatus()).isEqualTo("expired");
        verify(invitationMapper).updateById(invitation);
    }

    @Test
    @DisplayName("未配置 SMTP 时发送邀请邮件不抛错")
    void shouldNotThrowWhenMailSenderAbsent() {
        when(mailSenderProvider.getIfAvailable()).thenReturn(null);
        InvitationMailService mailService = new InvitationMailService(mailSenderProvider, teamProperties);

        assertThatCode(() -> mailService.sendInvitation("alice@example.com", "团队1", "小明",
                "editor", "http://localhost:5173/invitation/accept?token=abc"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SMTP host 为空时视为未配置, 不创建邮件")
    void shouldSkipMailWhenHostBlank() {
        JavaMailSenderImpl sender = spy(new JavaMailSenderImpl());
        sender.setHost("");
        when(mailSenderProvider.getIfAvailable()).thenReturn(sender);
        InvitationMailService mailService = new InvitationMailService(mailSenderProvider, teamProperties);

        assertThatCode(() -> mailService.sendInvitation("alice@example.com", "团队1", "小明",
                "editor", "http://localhost:5173/invitation/accept?token=abc"))
                .doesNotThrowAnyException();
        verify(sender, never()).createMimeMessage();
    }

    private void adminContext() {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.ADMIN));
    }

    private void mockAdminCaller() {
        when(teamMemberMapper.selectOne(any())).thenReturn(caller());
    }

    private void mockInvitationInsert(Long id) {
        when(invitationMapper.insert(any(TeamInvitation.class))).thenAnswer(invocation -> {
            TeamInvitation saved = invocation.getArgument(0);
            saved.setId(id);
            return 1;
        });
    }

    private InviteMembersRequest request(String email, String role) {
        InviteMembersRequest request = new InviteMembersRequest();
        request.setEmails(List.of(email));
        request.setRole(role);
        return request;
    }

    private User inviter() {
        return User.builder().id(USER_ID).nickname("小明").email("ming@example.com").build();
    }

    private Team team() {
        return Team.builder()
                .id(TEAM_ID)
                .name("团队1")
                .ownerUserId(USER_ID)
                .plan("free")
                .brandConfig("{}")
                .build();
    }

    private TeamMember caller() {
        return member(TEAM_ID, USER_ID, "admin", "active");
    }

    private TeamMember member(Long teamId, Long userId, String role, String status) {
        return TeamMember.builder()
                .teamId(teamId)
                .userId(userId)
                .role(role)
                .status(status)
                .build();
    }

    private TeamInvitation invitation(Long id, String email, String role, String status,
                                      LocalDateTime expiresAt) {
        return TeamInvitation.builder()
                .id(id)
                .teamId(TEAM_ID)
                .email(email)
                .role(role)
                .token("token-" + id)
                .invitedByUserId(USER_ID)
                .status(status)
                .expiresAt(expiresAt)
                .createdAt(LocalDateTime.now())
                .build();
    }
}
