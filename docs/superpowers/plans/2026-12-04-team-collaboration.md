# 团队协作与权限体系 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 MarketAI 从单用户升级为团队工作区：团队/成员/邀请、`X-Team-Id` 上下文、admin/editor/viewer 权限，并让项目、报告、Dashboard、AI 分析、导出/分享全部按团队隔离。

**Architecture:** `TeamSecurityFilter` 在 JWT 之后解析 `X-Team-Id`/Redis 激活团队并写入 `TeamContextHolder`；`TeamAccessService` 统一校验项目/报告/团队角色；`@RequireRole` AOP 声明 Controller 角色。`projects`/`reports` 加 `team_id`，AI 结果通过 `project_id` 间接归属团队。

**Tech Stack:** Spring Boot 3.2.3、Java 21、MyBatis-Plus 3.5.5、MySQL 8、Spring Security JWT、Redis、Spring Mail（可选）、Vue 3 + TypeScript + Pinia + Tailwind + Headless UI。

**Spec:** `docs/superpowers/specs/2026-12-04-team-collaboration-design.md`

## Global Constraints

- 角色：`admin`（全权）、`editor`（创建/编辑项目、报告、AI 任务）、`viewer`（只读 + 导出）；层级 ADMIN > EDITOR > VIEWER。
- 团队鉴权失败统一 HTTP 200 + `Result.fail(8xxx)`；只有 Spring Security 未认证使用 HTTP 401。
- 资源不存在仍 2001/7001；资源属于其他团队统一 8002（不泄露存在性）；角色不足 8004。
- `X-Team-Id` 解析：Header → Redis `active_team:{userId}` → 首个 active 团队；Header 非成员 8002，无任何团队 8010。
- owner 始终 admin，不可降级/移除/退出（8005/8012）；admin 不能管理其他 admin（owner 除外）。
- 邀请 token 32-byte URL-safe，7 天；邮箱必须匹配接受者；邮件可选，未配置 SMTP 只返回链接。
- 数据源/LLM 全局管理接口不要求团队；自定义上传、采集、按 projectId 同步走团队 editor/admin。
- 采集配置使用团队 owner 的用户配置；同步进度推给团队成员。
- 品牌配置本期只存储与展示，不覆盖报告渲染/导出。
- `alert_rules` 表不存在，本阶段不创建。
- 不修改 `application.yml`（用户未提交的真实 DeepSeek Key）；配置默认值放属性类，环境变量文档说明。
- 不得 stage `backend/src/main/resources/application.yml`、`1.md`、`.superpowers/`、`frontend/src/types/*.d.ts`；不 push。
- 提交信息结尾：`Co-Authored-By: Claude Code <noreply@anthropic.com>`。

## Review Focus

1. **跨团队隔离**：项目/报告/AI 任务/导出/分享不能通过旧 URL 或旧 Header 访问其他团队资源。测试在 Task 5–7。
2. **无团队/被移除恢复**：Filter 返回 8010/8002 而不是 403 登出；前端清团队缓存回工作台。测试在 Task 2 + Task 9。
3. **角色边界**：viewer 不能创建/编辑/删除；editor 不能管理成员；admin 不能动 owner。测试在 Task 3 + Task 5–7。
4. **邀请安全**：token 7 天、邮箱匹配、过期/撤销/已用、owner 保护、批量部分成功。测试在 Task 4。
5. **迁移兼容**：每个用户一个默认团队，现有 projects/reports 回填，新用户注册建团队；重复执行幂等。测试/脚本在 Task 1 + Task 11。

---

### Task 1: 表结构、实体、角色与错误码

**Files:**
- Modify: `backend/src/main/resources/db/init.sql`
- Create: `backend/src/main/resources/db/migrations/2026-12-04-team-collaboration.sql`
- Create: `backend/src/main/java/com/marketai/backend/entity/Team.java`
- Create: `backend/src/main/java/com/marketai/backend/entity/TeamMember.java`
- Create: `backend/src/main/java/com/marketai/backend/entity/TeamInvitation.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/TeamMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/TeamMemberMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/TeamInvitationMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/common/Role.java`
- Modify: `backend/src/main/java/com/marketai/backend/common/ResultCode.java`
- Modify: `backend/src/main/java/com/marketai/backend/common/Constants.java`
- Modify: `backend/src/main/java/com/marketai/backend/entity/Project.java`
- Modify: `backend/src/main/java/com/marketai/backend/entity/Report.java`
- Create: `backend/src/main/java/com/marketai/backend/config/TeamProperties.java`

**Interfaces:**
- Produces: `Role`（ADMIN/EDITOR/VIEWER + `atLeast`）；`TeamMapper`/`TeamMemberMapper`/`TeamInvitationMapper`；`Project.teamId`/`Report.teamId`；错误码 8001–8013；`Constants.ACTIVE_TEAM_PREFIX = "active_team:"`；`TeamProperties`。

- [ ] **Step 1: 追加三张表到 `init.sql`**

把 `teams`、`team_members`、`team_invitations` 定义放在 `users` 之后、`projects` 之前；然后在 `projects`/`reports` 的 `CREATE TABLE` 中增加 `team_id BIGINT NOT NULL`、`idx_projects_team`/`idx_reports_team` 和指向 `teams(id)` 的外键。这样全新环境建表顺序有效。

```sql
CREATE TABLE IF NOT EXISTS `teams` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT,
    `name`           VARCHAR(100) NOT NULL,
    `description`    TEXT,
    `owner_user_id`  BIGINT       NOT NULL,
    `plan`           VARCHAR(20)  NOT NULL DEFAULT 'free',
    `brand_config`   JSON,
    `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_teams_owner` (`owner_user_id`),
    CONSTRAINT `fk_teams_owner` FOREIGN KEY (`owner_user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='团队表';

CREATE TABLE IF NOT EXISTS `team_members` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT,
    `team_id`     BIGINT      NOT NULL,
    `user_id`     BIGINT      NOT NULL,
    `role`        VARCHAR(20) NOT NULL,
    `status`      VARCHAR(20) NOT NULL DEFAULT 'active' COMMENT 'active/invited/removed',
    `joined_at`   DATETIME    DEFAULT NULL,
    `invited_at`  DATETIME    DEFAULT NULL,
    `removed_at`  DATETIME    DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_team_members_team_user` (`team_id`, `user_id`),
    KEY `idx_team_members_user_status` (`user_id`, `status`),
    CONSTRAINT `fk_team_members_team` FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_team_members_user` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='团队成员';

CREATE TABLE IF NOT EXISTS `team_invitations` (
    `id`                  BIGINT       NOT NULL AUTO_INCREMENT,
    `team_id`             BIGINT       NOT NULL,
    `email`               VARCHAR(100) NOT NULL,
    `role`                VARCHAR(20)  NOT NULL,
    `token`               VARCHAR(64)  NOT NULL,
    `invited_by_user_id`  BIGINT       NOT NULL,
    `status`              VARCHAR(20)  NOT NULL DEFAULT 'pending' COMMENT 'pending/accepted/expired/revoked',
    `expires_at`          DATETIME     NOT NULL,
    `created_at`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `accepted_at`         DATETIME     DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_team_invitations_token` (`token`),
    KEY `idx_team_invitations_team_status` (`team_id`, `status`),
    KEY `idx_team_invitations_email` (`email`),
    CONSTRAINT `fk_team_invitations_team` FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_team_invitations_inviter` FOREIGN KEY (`invited_by_user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='团队邀请';
```

- [ ] **Step 2: 迁移脚本**

`db/migrations/2026-12-04-team-collaboration.sql`：

1. 中文头、`SET NAMES utf8mb4;`、三张 `CREATE TABLE IF NOT EXISTS`。
2. 用 `add_column_if_not_exists` 存储过程给 `projects`/`reports` 加 `team_id BIGINT NULL`、索引、FK。
3. 为每个没有 owner 团队的用户建默认团队（`LEFT(COALESCE(NULLIF(nickname,''), email),90) + '的团队'`），插入 `team_members` owner admin active。
4. 回填 `projects.team_id` = 用户最早 owner 团队；`reports.team_id` = 对应 project.team_id，project 缺失回退用户 owner 团队。
5. `MODIFY team_id BIGINT NOT NULL`，索引/FK；重复执行安全（先查 INFORMATION_SCHEMA）。
6. 不创建 `alert_rules`。

- [ ] **Step 3: 实体/Mapper**

`Team` 字段：`id,name,description,ownerUserId,plan,brandConfig(String),createdAt,updatedAt`。
`TeamMember`：`id,teamId,userId,role,status,joinedAt,invitedAt,removedAt`。
`TeamInvitation`：`id,teamId,email,role,token,invitedByUserId,status,expiresAt,createdAt,acceptedAt`。
三个 Mapper 均为 `@Mapper extends BaseMapper<T>`。

`Project`/`Report` 增加 `private Long teamId;`。

- [ ] **Step 4: Role / 错误码 / 常量 / 属性**

```java
public enum Role {
    VIEWER(1), EDITOR(2), ADMIN(3);
    public boolean atLeast(Role other) { return rank >= other.rank; }
}
```

`ResultCode` 追加 8001–8013（名称/消息按 spec §7）。`Constants` 追加 `ACTIVE_TEAM_PREFIX = "active_team:"`。

`TeamProperties`（`@Component @ConfigurationProperties(prefix="marketai.team")`）默认：
`inviteBaseUrl = "http://localhost:5173/invitation/accept"`、`invitationExpiryDays = 7`、`fromAddress = "noreply@marketai.local"`。

- [ ] **Step 5: 编译**

Run: `cd backend && mvn -q -DskipTests compile`
Expected: BUILD SUCCESS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/resources/db/init.sql \
        backend/src/main/resources/db/migrations/2026-12-04-team-collaboration.sql \
        backend/src/main/java/com/marketai/backend/entity/Team.java \
        backend/src/main/java/com/marketai/backend/entity/TeamMember.java \
        backend/src/main/java/com/marketai/backend/entity/TeamInvitation.java \
        backend/src/main/java/com/marketai/backend/mapper/TeamMapper.java \
        backend/src/main/java/com/marketai/backend/mapper/TeamMemberMapper.java \
        backend/src/main/java/com/marketai/backend/mapper/TeamInvitationMapper.java \
        backend/src/main/java/com/marketai/backend/common/Role.java \
        backend/src/main/java/com/marketai/backend/common/ResultCode.java \
        backend/src/main/java/com/marketai/backend/common/Constants.java \
        backend/src/main/java/com/marketai/backend/entity/Project.java \
        backend/src/main/java/com/marketai/backend/entity/Report.java \
        backend/src/main/java/com/marketai/backend/config/TeamProperties.java
git commit -m "feat(team): 增加团队数据模型与迁移" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 2: 团队上下文、Filter、Role AOP 与 TeamAccessService

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/security/TeamContextHolder.java`
- Create: `backend/src/main/java/com/marketai/backend/security/TeamSecurityFilter.java`
- Create: `backend/src/main/java/com/marketai/backend/security/RequireRole.java`
- Create: `backend/src/main/java/com/marketai/backend/security/RequireRoleAspect.java`
- Create: `backend/src/main/java/com/marketai/backend/security/TeamAccessService.java`
- Modify: `backend/src/main/java/com/marketai/backend/config/SecurityConfig.java`
- Test: `backend/src/test/java/com/marketai/backend/security/TeamAccessServiceTest.java`
- Test: `backend/src/test/java/com/marketai/backend/security/RequireRoleAspectTest.java`
- Test: `backend/src/test/java/com/marketai/backend/security/TeamSecurityFilterTest.java`

**Interfaces:**
- Consumes: Task 1 `Role`、`TeamMemberMapper`、`TeamMapper`、`ProjectMapper`、`ReportMapper`、`Constants`、`TeamProperties`。
- Produces: `TeamContextHolder.set/get/currentTeamId/currentRole/clear`；`TeamAccessService.requireProject(Long,Role)`、`requireReport(Long,Role)`、`requireTeamRole(Long,Role)`、`requireMember(Long,Long)`；`@RequireRole(Role)`。

- [ ] **Step 1: 写测试**

`TeamAccessServiceTest`（Mockito）：

- `shouldRejectProjectFromOtherTeam`：project.teamId=2，context team=1 → 8002。
- `shouldRejectReportFromOtherTeam` → 8002。
- `shouldRejectViewerForEditorRole` → 8004。
- `shouldAllowAdminForEditorRole`。
- `shouldReturnProjectWhenSameTeam`。

`RequireRoleAspectTest`：

- admin 通过 `@RequireRole(ADMIN)`；editor 对 ADMIN 抛 8004；无上下文 8010。
- 用 `TeamContextHolder.set` + 反射调用 aspect 方法，测试后 `clear`。

`TeamSecurityFilterTest`（MockHttpServletRequest/Response + Mockito，不启动 Spring）：

- Header 有效成员 → 上下文设置，chain 执行，结束后 ThreadLocal 清空。
- Header 不存在 → Redis active team 回退。
- Redis 也没有 → 首个 active 团队回退。
- Header 非成员 → HTTP 200 JSON code 8002，chain 不执行。
- 无任何团队 → code 8010。
- 公开路径 `/api/v2/share/x`、`/api/v2/invitations/x`、`/api/v1/auth/login` 跳过。
- 团队路径 `/api/v2/teams/1` 无 Header 也能按路径设置上下文。

- [ ] **Step 2: 实现 ContextHolder**

```java
public final class TeamContextHolder {
    public record TeamContext(Long userId, Long teamId, Role role) {}
    private static final ThreadLocal<TeamContext> HOLDER = new ThreadLocal<>();
    public static void set(TeamContext ctx);
    public static TeamContext get();
    public static Long currentTeamId();
    public static Role currentRole();
    public static void clear();
}
```

`currentTeamId/currentRole` 无上下文抛 `BusinessException(ResultCode.TEAM_REQUIRED)`。

- [ ] **Step 3: 实现 Filter**

`TeamSecurityFilter extends OncePerRequestFilter`：

- 构造注入 `TeamMemberMapper`、`RedisTemplate`、`ObjectMapper`、`TeamProperties`。
- 无 `SecurityContext` 认证 → 直接 chain（认证由 Security 处理）。
- 跳过路径（前缀匹配）：`/api/v1/auth/`、`/api/v2/invitations/`、`/api/v2/share/`、`/api/v2/reports/exports/`、`/api/v2/datasources/`（`custom` 除外）、`/api/v1/datasource/status`、`/api/v1/llm/`、`/swagger`、`/v3/api-docs`、`/actuator`、`/ws/`。
- 团队路径正则 `^/api/v2/teams/(\\d+)(/.*)?$`：取 teamId，校验 active 成员，set 上下文；无 header 要求。
- 资源路径（`/api/v1/projects`、`/api/v1/dashboard`、`/api/v1/insights`、`/api/v1/personas`、`/api/v1/competitors`、`/api/v1/reports`、`/api/v2/reports`、`/api/v1/datasource/collect`、`/api/v2/datasources/custom`）：
  - teamId = `X-Team-Id` → Redis `active_team:{userId}` → 首个 active 成员；
  - 校验 active；失败写 HTTP 200 `Result.fail(8002/8010)` JSON；
  - 成功 set 上下文。
- `finally` 清理。
- 失败响应使用 `ObjectMapper` 序列化 `Result`，`response.setStatus(200)`、`Content-Type: application/json`。

- [ ] **Step 4: 实现 Role AOP**

`@RequireRole` 可标注 METHOD/TYPE；`@Aspect @Component` 读取注解，`TeamContextHolder.currentRole().atLeast(required)`，否则 `BusinessException(8004)`。用 `@Around("@annotation(requireRole)")`。

- [ ] **Step 5: 注册 Filter**

`SecurityConfig` 注入 `TeamSecurityFilter`，`.addFilterAfter(teamSecurityFilter, JwtAuthenticationFilter.class)`；`requestMatchers(HttpMethod.GET, "/api/v2/invitations/*").permitAll()`（预览），`/api/v2/invitations/accept` 仍需认证。

- [ ] **Step 6: 测试通过**

Run: `cd backend && mvn test -Dtest=TeamAccessServiceTest,RequireRoleAspectTest,TeamSecurityFilterTest`
Expected: PASS。

- [ ] **Step 7: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/security/TeamContextHolder.java \
        backend/src/main/java/com/marketai/backend/security/TeamSecurityFilter.java \
        backend/src/main/java/com/marketai/backend/security/RequireRole.java \
        backend/src/main/java/com/marketai/backend/security/RequireRoleAspect.java \
        backend/src/main/java/com/marketai/backend/security/TeamAccessService.java \
        backend/src/main/java/com/marketai/backend/config/SecurityConfig.java \
        backend/src/test/java/com/marketai/backend/security
git commit -m "feat(team): 增加团队上下文与角色校验" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 3: TeamService、默认团队与团队接口

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/dto/team/CreateTeamRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/team/UpdateTeamRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/team/UpdateMemberRoleRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/team/TeamVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/team/TeamDetailVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/team/TeamMemberVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/team/TeamBrandConfig.java`
- Create: `backend/src/main/java/com/marketai/backend/service/TeamService.java`
- Create: `backend/src/main/java/com/marketai/backend/service/impl/TeamServiceImpl.java`
- Create: `backend/src/main/java/com/marketai/backend/controller/TeamController.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/AuthServiceImpl.java`
- Test: `backend/src/test/java/com/marketai/backend/service/TeamServiceTest.java`

**Interfaces:**
- Produces: `listMyTeams(userId)`、`create(userId,req)`、`getDetail(userId,teamId)`、`update(userId,teamId,req)`、`switchTeam(userId,teamId)`、`updateRole(...)`、`removeMember(...)`、`leave(...)`、`ensureDefaultTeam(User)`。

- [ ] **Step 1: 写 TeamServiceTest**

覆盖：

- `shouldCreateTeamAndAdminMember`：team + member admin active；Redis active_team 写入。
- `shouldCreateDefaultTeamOnce`：无团队时创建；已有 active 成员不重复。
- `shouldListOnlyActiveTeams`：removed/invited 不返回。
- `shouldSwitchTeamOnlyForMember`：非成员 8002。
- `shouldRejectViewerRoleChange`（由 Controller/AOP 或 service）。
- `shouldPreventOwnerDemotion`：8004/8012。
- `shouldPreventOwnerRemoval`：8012。
- `shouldPreventOwnerLeave`：8005。
- `shouldRemoveMemberAndClearActiveTeam`。
- `shouldAllowAdminToManageEditor`；admin 不能管另一个 admin（owner 除外）。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=TeamServiceTest`
Expected: 编译失败。

- [ ] **Step 3: 实现 DTO/VO/Service**

`TeamBrandConfig`：`logo` ≤500、`primaryColor` `^#[0-9A-Fa-f]{6}$`、`watermark` ≤200。
`TeamVO`：id/name/description/ownerUserId/plan/brandConfig/role/memberCount/active/createdAt/updatedAt。
`TeamDetailVO`：TeamVO + `List<TeamMemberVO> members`。
`TeamMemberVO`：userId/nickname/email/avatarUrl/role/status/joinedAt/invitedAt。

`TeamServiceImpl` 行为按 spec §5/§7：

- `create`：插入 team（owner=user, plan free, brand `{}`）、member admin active、Redis active。
- `ensureDefaultTeam`：查询 active 成员数；0 则创建 `{nickname}的团队` 并写 Redis。
- `listMyTeams`：active 成员关系；映射 active 标记。
- `getDetail`：requireMember；成员列表（active/invited）。
- `update`：requireTeamRole(ADMIN)；name/description/plan/brand。
- `switchTeam`：requireMember；Redis active；返回 TeamVO。
- `updateRole`：requireTeamRole(ADMIN)；owner 不可改（8012）；目标 active/invited；admin 不能改其他 admin（owner 除外）。
- `removeMember`：requireTeamRole(ADMIN)；owner 不可移除；admin 不能移除其他 admin（owner 除外）；status removed；清理目标 active_team。
- `leave`：requireMember；owner 8005；status removed；清 Redis。
- `AuthServiceImpl.register` 成功后 `teamService.ensureDefaultTeam(user)`。

- [ ] **Step 4: Controller**

`TeamController`（`/api/v2/teams`）：

- GET `/`、POST `/`、GET `/{id}`、PUT `/{id}`、POST `/{id}/switch`、PUT `/{id}/members/{userId}/role`、DELETE `/{id}/members/{userId}`、POST `/{id}/leave`。
- 写操作加 `@RequireRole(Role.ADMIN)`（角色修改/移除/更新）；switch/leave 不要求 admin。
- 所有方法 `@AuthenticationPrincipal User`，null → 401。

- [ ] **Step 5: 测试通过**

Run: `cd backend && mvn test -Dtest=TeamServiceTest`
Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/dto/team \
        backend/src/main/java/com/marketai/backend/vo/team \
        backend/src/main/java/com/marketai/backend/service/TeamService.java \
        backend/src/main/java/com/marketai/backend/service/impl/TeamServiceImpl.java \
        backend/src/main/java/com/marketai/backend/controller/TeamController.java \
        backend/src/main/java/com/marketai/backend/service/impl/AuthServiceImpl.java \
        backend/src/test/java/com/marketai/backend/service/TeamServiceTest.java
git commit -m "feat(team): 增加团队 CRUD、切换与默认团队" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 4: 邀请、接受、邮件与过期清理

**Files:**
- Modify: `backend/pom.xml`（`spring-boot-starter-mail`）
- Create: `backend/src/main/java/com/marketai/backend/dto/team/InviteMembersRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/team/AcceptInvitationRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/team/InvitationVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/team/InviteResultVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/team/InvitationPreviewVO.java`
- Create: `backend/src/main/java/com/marketai/backend/service/InvitationService.java`
- Create: `backend/src/main/java/com/marketai/backend/service/impl/InvitationServiceImpl.java`
- Create: `backend/src/main/java/com/marketai/backend/service/impl/InvitationMailService.java`
- Create: `backend/src/main/java/com/marketai/backend/controller/InvitationController.java`
- Create: `backend/src/main/resources/templates/email/team-invitation.html`
- Modify: `backend/src/main/java/com/marketai/backend/controller/TeamController.java`
- Test: `backend/src/test/java/com/marketai/backend/service/InvitationServiceTest.java`

**Interfaces:**
- Produces: `invite(userId,teamId,req)` → `List<InviteResultVO>`；`list(userId,teamId)`；`revoke(userId,teamId,invitationId)`；`preview(token)`；`accept(userId,token)` → `TeamVO`；`@Scheduled` expire。

- [ ] **Step 1: 写 InvitationServiceTest**

覆盖：

- 创建邀请：token 43 字符、7 天、pending、返回 inviteUrl；对应已注册用户创建 invited 成员行。
- 未注册邮箱：只写 invitation，不写 member。
- 批量部分成功：active 成员该条失败 8011，其余成功。
- 重复 pending：旧邀请 revoked，新邀请生成。
- preview：返回团队名/角色/emailMasked/status/expiresAt。
- accept：邮箱匹配、invited/removed 激活、新成员插入、设置 active team；邮箱不匹配 8008；过期 8007；已用 8009；未知 8006。
- 撤销：pending→revoked；invited 成员行→removed。
- 邮件：无 JavaMailSender 不抛错，仍返回链接。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=InvitationServiceTest`
Expected: 编译失败。

- [ ] **Step 3: 实现 InvitationService**

- token：`SecureRandom` 32 字节 Base64 URL 无填充；唯一索引冲突重试 3 次。
- `invite`：requireTeamRole(ADMIN)；每邮箱 trim/lower；邮箱格式 Bean Validation；`role` 校验；逐条插入 invitation；已注册用户 upsert invited member；调用 mailer；返回 InviteResultVO。事务按整体；单条失败不回滚其他（catch per email）。
- `list`：requireTeamRole(ADMIN)；按 created desc；inviteUrl。
- `revoke`：requireTeamRole(ADMIN)；pending→revoked；对应 invited member→removed。
- `preview`：token 查；不存在 8006；返回脱敏 email（如 `a***@x.com`）。
- `accept`：需登录；token 查；status/expiry；email 匹配；member upsert active；invitation accepted；Redis active；返回 TeamVO。
- `@Scheduled(cron="0 30 3 * * *")` pending 且过期 → expired。
- `InvitationMailService`：`ObjectProvider<JavaMailSender>`；无则 log；有则 `MimeMessageHelper` 发送 HTML 模板；失败只 WARN，不影响响应。

- [ ] **Step 4: Controller**

`TeamController` 增加：

- `POST /{id}/invitations`（admin）→ `Result<List<InviteResultVO>>`
- `GET /{id}/invitations`（admin）
- `DELETE /{id}/invitations/{invitationId}`（admin）

`InvitationController`（`/api/v2/invitations`）：

- `GET /{token}` 公开预览
- `POST /accept` 认证；body token

`SecurityConfig` 只 permit `GET /api/v2/invitations/*`；accept 保持认证。

- [ ] **Step 5: 测试通过**

Run: `cd backend && mvn test -Dtest=InvitationServiceTest`
Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/pom.xml \
        backend/src/main/java/com/marketai/backend/dto/team \
        backend/src/main/java/com/marketai/backend/vo/team \
        backend/src/main/java/com/marketai/backend/service/InvitationService.java \
        backend/src/main/java/com/marketai/backend/service/impl/InvitationServiceImpl.java \
        backend/src/main/java/com/marketai/backend/service/impl/InvitationMailService.java \
        backend/src/main/java/com/marketai/backend/controller/InvitationController.java \
        backend/src/main/java/com/marketai/backend/controller/TeamController.java \
        backend/src/main/resources/templates/email/team-invitation.html \
        backend/src/test/java/com/marketai/backend/service/InvitationServiceTest.java
git commit -m "feat(team): 增加邀请、接受与邮件" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 5: 项目与 Dashboard 团队化

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/vo/project/ProjectVO.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/ProjectServiceImpl.java`
- Modify: `backend/src/main/java/com/marketai/backend/controller/ProjectController.java`
- Modify: `backend/src/main/java/com/marketai/backend/controller/DashboardController.java`
- Modify: `backend/src/test/java/com/marketai/backend/service/ProjectServiceTest.java`

**Interfaces:**
- Consumes: `TeamAccessService`、`TeamContextHolder`。
- Produces: `ProjectVO.teamId`；项目按当前团队隔离；Dashboard 项目访问校验。

- [ ] **Step 1: 更新 ProjectServiceTest**

`@BeforeEach` 设置 `TeamContextHolder.set(new TeamContext(USER_ID, TEAM_ID, Role.ADMIN))`，`@AfterEach clear`。Mock `TeamAccessService`；`create` 断言 Project.teamId=TEAM_ID；list wrapper 按 team_id；详情/更新/删除/关键词走 teamAccess；跨团队项目抛 8002。新增 viewer 不能 create/update、editor 不能 delete 用例。

- [ ] **Step 2: 实现**

- `ProjectVO` 加 `teamId`。
- `ProjectServiceImpl` 注入 `TeamAccessService`；`create` 设置 `teamId=TeamContextHolder.currentTeamId()`；`listProjects` 用 `eq(Project::getTeamId, currentTeamId)`；所有 `getAndCheckOwnership` 替换为 `teamAccess.requireProject(projectId, minRole)`。
- `ProjectController`：create/update/keywords `@RequireRole(EDITOR)`；delete `@RequireRole(ADMIN)`；list/detail 无注解（Filter 已认证成员）。
- `DashboardController` 注入 `TeamAccessService`，`checkAccess` 改 `requireProject(projectId, VIEWER)`。

- [ ] **Step 3: 测试通过**

Run: `cd backend && mvn test -Dtest=ProjectServiceTest`
Expected: PASS（含新跨团队/角色用例）。

- [ ] **Step 4: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/vo/project/ProjectVO.java \
        backend/src/main/java/com/marketai/backend/service/impl/ProjectServiceImpl.java \
        backend/src/main/java/com/marketai/backend/controller/ProjectController.java \
        backend/src/main/java/com/marketai/backend/controller/DashboardController.java \
        backend/src/test/java/com/marketai/backend/service/ProjectServiceTest.java
git commit -m "feat(team): 项目与仪表盘按团队隔离" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 6: 报告、导出与分享团队化

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/vo/report/ReportVO.java`
- Modify: `backend/src/main/java/com/marketai/backend/vo/report/ReportSummaryVO.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/ReportServiceImpl.java`
- Modify: `backend/src/main/java/com/marketai/backend/controller/ReportController.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/export/ReportExportService.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/export/ShareLinkService.java`
- Modify: `backend/src/main/java/com/marketai/backend/controller/ReportExportV2Controller.java`
- Modify: `backend/src/main/java/com/marketai/backend/controller/ReportShareV2Controller.java`
- Modify: `backend/src/test/java/com/marketai/backend/service/impl/ReportServiceImplTest.java`
- Modify: `backend/src/test/java/com/marketai/backend/service/export/ReportExportServiceTest.java`
- Modify: `backend/src/test/java/com/marketai/backend/service/export/ShareLinkServiceTest.java`

**Interfaces:**
- Consumes: `TeamAccessService`、`TeamContextHolder`。
- Produces: `ReportVO/ReportSummaryVO.teamId`；报告查询/更新按团队；导出 viewer+，分享 editor+。

- [ ] **Step 1: 更新测试**

所有报告测试设置 TeamContext；Mock TeamAccessService；断言：

- 创建报告 teamId=当前团队；项目必须同团队；
- list 按 team_id；
- 跨团队报告 8002；
- viewer 不能 update/archive/share，但可以 export；
- export task 归属 user，报告 team 校验；
- share create/update/delete/logs 用 team editor+。

- [ ] **Step 2: 实现**

- `ReportVO`/`ReportSummaryVO` 加 teamId。
- `ReportServiceImpl` 注入 `TeamAccessService`；create 设置 teamId、项目 `requireProject(EDITOR)`；list `eq(teamId)`；get/update/archive `requireReport`（update/archive EDITOR）；`getAndCheckOwnership` 移除。
- `ReportController`：create/update/delete `@RequireRole(EDITOR)`；list/detail 无注解。
- `ReportExportService.start` 用 `requireReport(VIEWER)`；`getTask` 保持 task.userId；download 不变。
- `ShareLinkService` 所有 owner 检查改 `requireReport(EDITOR)`（logs VIEWER 或 EDITOR，按 spec：团队可看日志，管理分享 editor+；实现 logs `requireReport(VIEWER)`）。
- `ReportExportV2Controller`/`ReportShareV2Controller` 加 `@RequireRole(EDITOR)`（export 可 viewer：export 不加或 `@RequireRole(VIEWER)`；share 加 EDITOR）。

- [ ] **Step 3: 测试通过**

Run: `cd backend && mvn test -Dtest=ReportServiceImplTest,ReportExportServiceTest,ShareLinkServiceTest`
Expected: PASS。

- [ ] **Step 4: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/vo/report \
        backend/src/main/java/com/marketai/backend/service/impl/ReportServiceImpl.java \
        backend/src/main/java/com/marketai/backend/controller/ReportController.java \
        backend/src/main/java/com/marketai/backend/service/export/ReportExportService.java \
        backend/src/main/java/com/marketai/backend/service/export/ShareLinkService.java \
        backend/src/main/java/com/marketai/backend/controller/ReportExportV2Controller.java \
        backend/src/main/java/com/marketai/backend/controller/ReportShareV2Controller.java \
        backend/src/test/java/com/marketai/backend/service/impl/ReportServiceImplTest.java \
        backend/src/test/java/com/marketai/backend/service/export/ReportExportServiceTest.java \
        backend/src/test/java/com/marketai/backend/service/export/ShareLinkServiceTest.java
git commit -m "feat(team): 报告、导出与分享按团队隔离" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 7: 洞察、画像、竞品与分析任务团队化

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/InsightServiceImpl.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/PersonaServiceImpl.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/CompetitorServiceImpl.java`
- Modify: `backend/src/main/java/com/marketai/backend/controller/InsightController.java`
- Modify: `backend/src/main/java/com/marketai/backend/controller/PersonaController.java`
- Modify: `backend/src/main/java/com/marketai/backend/controller/CompetitorController.java`
- Modify: tests under `backend/src/test/java/com/marketai/backend/service/impl`

**Interfaces:**
- Consumes: `TeamAccessService`、`TeamContextHolder`。
- Produces: AI 任务/结果按项目 team 访问；创建/写操作 editor+；读 viewer+。

- [ ] **Step 1: 更新测试**

设置 TeamContext；Mock `TeamAccessService`；断言：

- 创建任务/生成/手动写：`requireProject(EDITOR)`；
- 读取/任务状态/列表：`requireProject(VIEWER)`；
- 任务 `userId` 不再作为归属校验；跨团队 project → 8002；
- viewer 不能 create/update/delete。

- [ ] **Step 2: 实现**

- 三个 Service 注入 `TeamAccessService`；所有 `project.getUserId().equals(user.getId())` / `task.getUserId().equals` 替换为项目 team 校验（task → projectId → requireProject）。
- 创建/生成/更新/删除用 `requireProject(EDITOR)`；读取用 `VIEWER`。
- Controller 写方法加 `@RequireRole(EDITOR)`；读方法无注解。
- 每用户并发任务上限保留。

- [ ] **Step 3: 测试通过**

Run: `cd backend && mvn test -Dtest=Insight*Test,Persona*Test,Competitor*Test`
Expected: PASS（若无既有测试，新增关键用例）。

- [ ] **Step 4: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/service/impl/InsightServiceImpl.java \
        backend/src/main/java/com/marketai/backend/service/impl/PersonaServiceImpl.java \
        backend/src/main/java/com/marketai/backend/service/impl/CompetitorServiceImpl.java \
        backend/src/main/java/com/marketai/backend/controller/InsightController.java \
        backend/src/main/java/com/marketai/backend/controller/PersonaController.java \
        backend/src/main/java/com/marketai/backend/controller/CompetitorController.java \
        backend/src/test/java/com/marketai/backend/service/impl
git commit -m "feat(team): AI 分析按项目团队鉴权" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 8: 数据源采集/自定义上传与团队

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/controller/DataSourceController.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/CustomDataSourceServiceImpl.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/CollectorService.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/CollectorScheduler.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/ws/SyncProgressWebSocketHandler.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/DataSourceManagementService.java`
- Modify: `backend/src/main/java/com/marketai/backend/security/TeamSecurityFilter.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/CollectorServiceTest.java`

**Interfaces:**
- Consumes: `TeamAccessService`、`TeamMemberMapper`、`TeamMapper`。
- Produces: 自定义上传/collect 按团队；采集配置用 team owner；进度推团队成员。

- [ ] **Step 1: 实现团队边界**

- `CustomDataSourceServiceImpl.upload`：`teamAccess.requireProject(projectId, EDITOR)`；移除 `project.userId` 检查。
- `DataSourceController.collect(projectId)`：`requireProject(EDITOR)`；`/status` 保持全局。
- `DataSourceManagementService` 带 projectId 的 sync/logs：`requireProject(EDITOR/VIEWER)`；无 projectId 保持原逻辑。
- `TeamSecurityFilter` 确保 `/api/v2/datasources/custom/**` 不被跳过。

- [ ] **Step 2: 采集归属团队**

- `CollectorService` 解析用户配置时用 `Teaminfo.ownerUserId`（通过 Project.teamId → TeamMapper）；`CollectorScheduler` 同理。
- 同步进度事件带 `teamId`；`SyncProgressWebSocketHandler` 增加 `broadcastToTeam(teamId, message)`：查询 active 团队成员（`TeamMemberMapper`），按 userId 推送。
- 创建者移除后仍采集；团队成员收到进度。

- [ ] **Step 3: 测试**

`CollectorServiceTest`：

- project team owner 配置被使用（mock TeamMapper/DataSourceUserConfigMapper）。
- 创建者被移除仍解析 owner 配置。
- progress 事件 teamId。
- `collect` 无团队/角色不足被拒（controller/service test）。

Run: `cd backend && mvn test -Dtest=CollectorServiceTest`
Expected: PASS。

- [ ] **Step 4: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/controller/DataSourceController.java \
        backend/src/main/java/com/marketai/backend/service/impl/CustomDataSourceServiceImpl.java \
        backend/src/main/java/com/marketai/backend/ai/datasource/CollectorService.java \
        backend/src/main/java/com/marketai/backend/ai/datasource/CollectorScheduler.java \
        backend/src/main/java/com/marketai/backend/ai/datasource/ws/SyncProgressWebSocketHandler.java \
        backend/src/main/java/com/marketai/backend/ai/datasource/DataSourceManagementService.java \
        backend/src/main/java/com/marketai/backend/security/TeamSecurityFilter.java \
        backend/src/test/java/com/marketai/backend/ai/datasource/CollectorServiceTest.java
git commit -m "feat(team): 采集与自定义上传按团队" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 9: 前端团队状态、请求头与切换器

**Files:**
- Create: `frontend/src/types/team.ts`
- Create: `frontend/src/api/team.ts`
- Create: `frontend/src/stores/team.ts`
- Create: `frontend/src/composables/usePermission.ts`
- Create: `frontend/src/components/team/TeamSwitcher.vue`
- Modify: `frontend/src/api/request.ts`
- Modify: `frontend/src/stores/user.ts`
- Modify: `frontend/src/layouts/MainLayout.vue`
- Test: `cd frontend && npm run build`

**Interfaces:**
- Produces: `Team`/`TeamMember`/`TeamRole` types；`teamApi`；`useTeamStore`；`usePermission`；Header `X-Team-Id`。

- [ ] **Step 1: 类型与 API**

```ts
export type TeamRole = 'admin' | 'editor' | 'viewer'
export interface Team { id; name; description; ownerUserId; plan; brandConfig; role; memberCount; active; createdAt; updatedAt }
export interface TeamMember { userId; nickname; email; avatarUrl; role; status; joinedAt; invitedAt }
export interface Invitation { id; email; role; status; expiresAt; inviteUrl; createdAt }
export interface InviteResult { email; success; invitationId?; inviteUrl?; errorCode?; errorMessage? }
```

`teamApi`：list/create/detail/update/switch/invite/listInvitations/revoke/accept/preview/updateRole/removeMember/leave。

- [ ] **Step 2: team store**

```ts
teams, currentTeam, members, loading
fetchTeams() // GET /teams; pick active/current from localStorage
switchTeam(id) // POST switch; localStorage; confirm; reload/navigate
fetchMembers(id)
createTeam(payload)
```

- `localStorage` keys `marketai_team`、`marketai_team_id`.
- `switchTeam`：confirm “切换团队会离开当前页面，未保存修改将丢失”；资源路由跳 `/dashboard`，其他 `window.location.reload()`。
- 登录/退出清团队 keys；`user.logout` 清理。
- 新增 `ensureReady(): Promise<void>`：teams 为空时 `fetchTeams()`；currentTeam 为空时选 active/第一个；供路由守卫在进入受保护页面前调用，避免子组件先发资源请求导致 8010。

- [ ] **Step 3: request header**

`request.ts` 请求拦截器：

```ts
const teamId = localStorage.getItem('marketai_team_id')
if (teamId && config.headers) config.headers['X-Team-Id'] = teamId
```

- 业务错误 `code !== 0` 的 reject `Error` 上附加 `code`（如 publicGet）；否则无法识别 8002/8010。
- 响应业务 code 8002/8010：清 team keys，`toast.warning`，`window.location.href='/dashboard'`（避免循环：仅当不在 dashboard 时跳）。
- 不改 401/403 既有逻辑。

- [ ] **Step 4: TeamSwitcher + layout**

- MainLayout Header 用户菜单左侧加 `TeamSwitcher`。
- TeamSwitcher：当前团队名/首字母头像；Headless UI Menu 列出 teams（role 徽标）、团队设置、创建新团队；创建弹窗 name/description；成功后 `createTeam` 并 reload。
- MainLayout `onMounted` 调 `teamStore.fetchTeams()`；用户菜单加“团队设置”。

- [ ] **Step 5: usePermission**

```ts
hasRole(role) // rank
hasAnyRole([...])
canEditContent // editor+
canManageTeam // admin
```

- [ ] **Step 6: 构建**

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 7: 提交**

```bash
git add frontend/src/types/team.ts frontend/src/api/team.ts frontend/src/stores/team.ts \
        frontend/src/composables/usePermission.ts \
        frontend/src/components/team/TeamSwitcher.vue \
        frontend/src/api/request.ts frontend/src/stores/user.ts \
        frontend/src/layouts/MainLayout.vue
git commit -m "feat(team): 增加前端团队状态与切换器" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 10: 团队设置、成员、邀请与接受页 + 权限 UI

**Files:**
- Create: `frontend/src/views/team/TeamSettingsView.vue`
- Create: `frontend/src/views/team/MemberManagementView.vue`
- Create: `frontend/src/components/team/InviteMemberModal.vue`
- Create: `frontend/src/views/InvitationAcceptView.vue`
- Modify: `frontend/src/router/index.ts`
- Modify: `frontend/src/App.vue`（如 public layout 未支持）
- Modify: `frontend/src/views/ProjectsView.vue`
- Modify: `frontend/src/views/ProjectDetailView.vue`
- Modify: `frontend/src/views/reports/ReportListView.vue`
- Modify: `frontend/src/views/reports/ReportEditView.vue`
- Modify: `frontend/src/views/insights/InsightView.vue`
- Modify: `frontend/src/views/personas/PersonaView.vue`
- Modify: `frontend/src/views/competitors/CompetitorView.vue`
- Test: `cd frontend && npm run build`

**Interfaces:**
- Consumes: Task 9 store/api/permission。
- Produces: 团队设置/成员/邀请/接受页与角色可见性。

- [ ] **Step 1: TeamSettingsView**

Tabs：团队信息 / 成员管理 / 邀请 / 品牌定制 / 计费（占位）。`TeamSettingsView` 加载 `teamStore.currentTeam` 详情/成员/邀请；admin 可编辑；viewer/editor 只读；品牌表单 logo/primaryColor/watermark；计费显示 plan + “即将支持”。

- [ ] **Step 2: MemberManagementView**

表格：头像/姓名/邮箱/角色下拉/状态/移除；admin 才能修改；owner 行禁用；editor/viewer 只读。顶部“邀请成员”打开弹窗。

- [ ] **Step 3: InviteMemberModal**

多邮箱（逗号/换行，1–20）、角色；提交 `teamApi.invite`；逐条展示 `InviteResult` 链接 + 复制；部分失败显示错误。

- [ ] **Step 4: InvitationAcceptView**

路由 `/invitation/accept`（public layout，无 requiresAuth）；preview；未登录显示登录/注册按钮，redirect 保留 token；登录后 accept；成功 fetchTeams/switchTeam/跳 dashboard；错误 8006/8007/8008/8009 中文提示。

- [ ] **Step 5: 路由/布局**

- `/team/settings`（requiresAuth）。
- `/invitation/accept`（layout public）。
- App.vue public 分支已支持则复用。
- 路由守卫：`requiresAuth` 且非 `/invitation/accept` 时 `await teamStore.ensureReady()`；失败 toast 并回登录/工作台，避免页面先发资源请求得到 8010。

- [ ] **Step 6: 角色 UI 门控**

- ProjectsView/ProjectDetail：新建/编辑/删除/关键词按 `canEditContent`/`canManageTeam`。
- ReportListView：新建编辑器权限；ReportEditView：viewer 只读（隐藏保存/AI/模板/分享，导出保留）。
- Insight/Persona/Competitor：生成/新建/编辑/删除按钮按 `canEditContent`。
- 团队设置：管理操作按 `canManageTeam`。

- [ ] **Step 7: 构建**

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 8: 提交**

```bash
git add frontend/src/views/team frontend/src/components/team/InviteMemberModal.vue \
        frontend/src/views/InvitationAcceptView.vue \
        frontend/src/router/index.ts frontend/src/App.vue \
        frontend/src/views/ProjectsView.vue frontend/src/views/ProjectDetailView.vue \
        frontend/src/views/reports frontend/src/views/insights \
        frontend/src/views/personas frontend/src/views/competitors
git commit -m "feat(team): 增加团队设置、成员邀请与接受页" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 11: 文档、兼容性说明与全量验证

**Files:**
- Modify: `docs/02-database-schema.md`
- Modify: `docs/03-api-design.md`
- Modify: `docs/05-deployment.md`
- Modify: `CLAUDE.md`
- Add: `docs/superpowers/specs/2026-12-04-team-collaboration-design.md`
- Add: `docs/superpowers/plans/2026-12-04-team-collaboration.md`

**Interfaces:**
- Consumes: Task 1–10。
- Produces: 迁移/环境变量/兼容性说明与验证。

- [ ] **Step 1: 文档**

- `docs/02`：三张团队表、projects/reports team_id、ER 图；`alert_rules` 不存在说明。
- `docs/03`：13 个团队/邀请接口、角色、X-Team-Id、8001–8013、公开预览。
- `docs/05`：`MARKETAI_TEAM_INVITE_BASE_URL`、`SPRING_MAIL_*`、迁移顺序、备份、默认团队说明。
- `CLAUDE.md`：团队模块、Filter/TeamAccessService、角色矩阵、数据源边界、采集配置团队 owner、切换 reload。
- 提交 spec/plan。

- [ ] **Step 2: 全量验证**

Run: `cd backend && mvn test`
Expected: 现有 + 新增测试全部通过。

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 3: 工作区检查**

Run: `git status --porcelain`
Expected: 不出现 application.yml、1.md、.superpowers、frontend d.ts 被 stage。

- [ ] **Step 4: 提交**

```bash
git add docs/02-database-schema.md docs/03-api-design.md docs/05-deployment.md CLAUDE.md \
        docs/superpowers/specs/2026-12-04-team-collaboration-design.md \
        docs/superpowers/plans/2026-12-04-team-collaboration.md
git commit -m "docs(team): 补充团队协作与迁移说明" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

## 手工验收

1. 新用户注册 → 自动获得默认团队；旧用户登录 → 团队列表出现默认团队。
2. 创建第二个团队 → Header 切换 → URL 不变/资源页跳工作台，项目/报告列表变化。
3. admin 邀请 editor/viewer → 复制链接 → 新账号接受 → 切换团队 → 看到团队项目。
4. viewer 只能看/导出；editor 能建项目/报告/任务但不能管理成员；admin 能管理成员/删除项目。
5. 移除成员 → 对方下一次请求 8002 → 前端清团队缓存回工作台。
6. owner 不能退出/被降级；admin 不能动 owner。
7. 跨团队 URL（旧 project/report id）→ 8002，不泄露数据。
8. 邀请过期/撤销/邮箱不匹配/已使用分别报 8006–8009。
9. 团队成员收到同步进度；owner 配置生效；创建者移除后采集继续。
10. `mvn test` + `npm run build` 通过。

## 自检记录

- **Spec 覆盖**：Task 1 模型/迁移；Task 2 上下文；Task 3 团队；Task 4 邀请；Task 5 项目；Task 6 报告；Task 7 AI；Task 8 数据源/采集；Task 9 前端状态；Task 10 团队 UI；Task 11 文档/验证。
- **类型一致性**：Role/TeamContext 在 Task 2 定义，Task 3–8 消费；TeamVO/TeamMemberVO 在 Task 3 定义，Task 9/10 消费；TeamAccessService 签名固定。
- **Review Focus 覆盖**：跨团队（Task 5–7）、无团队恢复（Task 2+9）、角色边界（Task 3+5–7）、邀请安全（Task 4）、迁移（Task 1+11）。
- **已知排除**：alert_rules 不存在；品牌配置只存不用；owner 转让/团队删除不做；viewer 评论不做。
