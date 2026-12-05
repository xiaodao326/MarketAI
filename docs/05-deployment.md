# 05 — 部署指南

> 状态: Phase 1 骨架 + Phase 2 数据源 + Phase 3 报告/导出/分享 + 团队协作 | 最后更新: 2026-12-04

## 架构

```
┌──────────┐    ┌──────────┐    ┌──────────┐    ┌──────────┐
│ Nginx:80 │ ←─ │ Backend  │ ←─ │  MySQL   │    │  Redis   │
│ (静态文件) │    │ :8080    │    │  :3306   │    │  :6379   │
└──────────┘    └──────────┘    └──────────┘    └──────────┘
     ↑                ↑               ↑               ↑
     └────────────────┴───────────────┴───────────────┘
                    Docker Network (marketai-net)
```

## 前置要求

- **Docker** 20.10+ + **Docker Compose** 2.0+
- 至少 2GB 可用内存
- 至少 10GB 可用磁盘空间

## 生产部署步骤

### 1. 准备服务器

```bash
# 安装 Docker (Ubuntu 示例)
curl -fsSL https://get.docker.com | bash
sudo usermod -aG docker $USER
newgrp docker
```

### 2. 配置环境变量

```bash
cd MarketAI

# 生成随机密钥
echo "JWT_SECRET=$(openssl rand -base64 48)" >> docker/.env
echo "MYSQL_ROOT_PASSWORD=$(openssl rand -base64 24)" >> docker/.env
echo "DATASOURCE_ENCRYPTION_KEY=$(openssl rand -base64 32)" >> docker/.env

# 编辑 docker/.env 填写 AI API Key
vim docker/.env
```

必须填写的变量:
- `MYSQL_ROOT_PASSWORD` — MySQL root 密码
- `JWT_SECRET` — JWT 签名密钥 (\(\ge\) 32 字符)
- `DEEPSEEK_API_KEY` — AI API Key
- `DATASOURCE_ENCRYPTION_KEY` — 数据源敏感配置（API Key 等）的 AES-256 加密密钥，必须是 Base64 编码的 32 字节。生产环境（`prod` profile）未配置时后端会拒绝启动。生成方法：

  ```bash
  openssl rand -base64 32
  ```

  **该密钥一旦用于生产就不能随意更换**：更换后旧密文无法解密，需要重新录入数据源配置。

报告导出与分享相关变量（未配置时使用 `ReportExportProperties` / `ShareLinkProperties` 中的默认值）：

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `MARKETAI_EXPORT_STORAGE_DIR` | `/tmp/marketai-exports` | 导出文件目录；生产 compose 固定为容器内 `/app/exports`，由命名卷 `export_data` 持久化 |
| `MARKETAI_EXPORT_RETENTION_DAYS` | `7` | 导出任务与文件保留天数，每天 03:00 清理过期任务 |
| `MARKETAI_EXPORT_FONT_PATH` | `classpath:fonts/NotoSansSC-Regular.ttf` | PDF/图表中文字体；默认使用 jar 内置字体 |
| `MARKETAI_EXPORT_FONT_FAMILY` | `Noto Sans SC` | PDF CSS 使用的字体族名 |
| `MARKETAI_SHARE_BASE_URL` | `http://localhost:5173` | 分享链接的前端地址，**生产必须改为实际域名**，例如 `https://your-domain.com` |
| `MARKETAI_SHARE_PASSWORD_MAX_ATTEMPTS` | `10` | 密码错误尝试上限（同一 token + IP，窗口内） |
| `MARKETAI_SHARE_PASSWORD_WINDOW_MINUTES` | `15` | 密码错误计数窗口（分钟） |

团队协作相关变量（可选，未配置时使用 `TeamProperties` 默认值；`application.yml` 未写这些节点）：

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `MARKETAI_TEAM_INVITE_BASE_URL` | `http://localhost:5173/invitation/accept` | 邀请链接前端基础地址，实际链接为 `{inviteBaseUrl}?token=...`；**生产必须改为实际前端域名** |
| `MARKETAI_TEAM_INVITATION_EXPIRY_DAYS` | `7` | 邀请有效期（天） |
| `MARKETAI_TEAM_FROM_ADDRESS` | `noreply@marketai.local` | 邀请邮件发件人地址 |
| `SPRING_MAIL_HOST` | 未设置 | SMTP 主机；未设置或为空时视为未配置 SMTP，邀请邮件只记录 INFO 日志，接口仍返回邀请链接 |
| `SPRING_MAIL_PORT` | `25`（Spring Boot 默认） | SMTP 端口 |
| `SPRING_MAIL_USERNAME` / `SPRING_MAIL_PASSWORD` | 未设置 | SMTP 账号与密码 |
| `SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH` | `false` | 需要认证时设为 `true`；已由 compose 透传 |
| `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE` | `true` | 不使用 STARTTLS 时设为 `false`；已由 compose 透传 |

SMTP 是**可选能力**：未配置时邀请创建与接受不受影响，前端始终展示并可复制邀请链接；邮件发送失败只记 WARN，不导致邀请接口失败。

> **注意：`.env` 只有被 `docker-compose.yml` 的 `environment:`（或 `env_file:`）显式引用时才会进入容器。**
> 仅写入 `docker/.env` 但 compose 未声明的变量不会生效。团队协作相关变量已在 `docker/docker-compose.yml` 的 `backend.environment` 中显式引用；新增配置时需要同时修改 compose 与 `.env.example`。

生产 compose 使用命名卷 `export_data` 挂载到容器 `/app/exports`（`MARKETAI_EXPORT_STORAGE_DIR=/app/exports`），容器重启或重建后导出文件仍然保留。镜像构建时已创建该目录并把属主改为非 root 的 `marketai` 用户；这是对最初宿主机 bind mount（`./data/exports:/app/exports`）方案的**刻意调整**，避免宿主机目录通常由 root/宿主 UID 拥有而导致容器内写入时报 `AccessDeniedException`。

查看或备份导出文件无需接触宿主机目录：

```bash
# 查看容器内导出文件
docker compose -f docker/docker-compose.yml exec backend ls -lh /app/exports

# 复制单个文件到宿主机当前目录
docker cp marketai-backend:/app/exports/<taskId>.pdf ./
```

文件默认 7 天后自动清理，请按需备份；命名卷会随 `docker compose down` 保留，只有显式 `docker compose down -v` 才会删除。

中文字体 `NotoSansSC-Regular.ttf`（SIL OFL 授权）随 jar 打包在 `backend/src/main/resources/fonts/`，运行镜像不需要安装系统字体。如果改用外部 TTF，请把文件挂载进容器并将 `MARKETAI_EXPORT_FONT_PATH` 指向容器内路径；字体缺失时导出任务会失败并返回明确错误，而不是生成乱码 PDF。

### 3. 启动服务

```bash
# 构建镜像并启动
docker compose -f docker/docker-compose.yml up -d --build

# 查看日志
docker compose -f docker/docker-compose.yml logs -f

# 查看状态
docker compose -f docker/docker-compose.yml ps
```

### 4. 验证部署

```bash
# 检查后端健康（默认 compose 不发布 8080，通过前端 Nginx 的 /actuator 代理访问）
curl http://localhost/actuator/health
# {"status":"UP","components":{"db":{"status":"UP"},"redis":{"status":"UP"},"aiProvider":{"status":"UP"}}}

# 检查前端
curl http://localhost:80/
# 返回 index.html

# 注册管理员账户（同样走前端 Nginx 的 /api 代理）
curl -X POST http://localhost/api/v1/auth/register \
  -H "Content-Type: application/json" \
  -d '{"email":"admin@your-domain.com","password":"your-password","nickname":"Admin"}'
```

> 默认生产 compose **不把后端 8080 发布到宿主机**，只在 `marketai-net` 容器网络内提供 `backend:8080`。需要直接调试后端时，可执行 `docker compose -f docker/docker-compose.yml exec backend curl http://localhost:8080/actuator/health`，或临时为 backend 增加端口映射；调试结束后必须移除映射。

### 5. 配置反向代理 (可选)

**推荐的安全拓扑是单层代理：前端容器内的 Nginx 直接作为入口。** 当前 `frontend/nginx.conf` 会无条件写入 `X-Real-IP $remote_addr`，只有它直接面向客户端时，分享访问日志和密码限流才能拿到真实客户端 IP。后端读取顺序为：`X-Real-IP` → `X-Forwarded-For` 最后一跳 → `remoteAddr`。

如果在前端容器之前再加宿主机 Nginx 或 CDN（双层代理），外层代理必须保留可信的客户端 IP，并且**必须同步修改 `frontend/nginx.conf`**，让它信任并透传该值，而不是继续用 `$remote_addr` 覆盖。例如：

```nginx
# frontend/nginx.conf
# 仅在外层代理可信时使用；否则客户端可伪造 X-Real-IP
map $http_x_real_ip $client_ip {
    default $http_x_real_ip;
    ""      $remote_addr;
}

location /api/ {
    proxy_pass http://backend:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $client_ip;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_read_timeout 300s;
}
```

只允许可信来源（CDN 回源网段 / 内网代理）访问前端容器，才能接受 `X-Real-IP`。如果只加外层 Nginx 而不改前端 Nginx，所有访客都会被记成同一个代理 IP，**10 次错误密码会锁住全部访客**，访问日志也无法区分用户。

宿主机 Nginx 示例（外层代理；仍需按上面的说明修改前端 Nginx）：

```nginx
server {
    listen 443 ssl;
    server_name your-domain.com;

    ssl_certificate /etc/nginx/ssl/your-domain.crt;
    ssl_certificate_key /etc/nginx/ssl/your-domain.key;

    location / {
        proxy_pass http://127.0.0.1:80;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto https;
    }
}
```

**不要将后端 8080 直接暴露到公网**——否则客户端可以伪造 `X-Real-IP` 绕过按 IP 的密码尝试限流并污染访问日志。默认 `docker/docker-compose.yml` **已不再发布后端 `8080`**，只通过 `marketai-net` 内的 `backend:8080`（前端 Nginx）访问；MySQL `13306`、Redis `6379` 仍发布到宿主机，生产环境应通过防火墙/安全组限制这些端口（或删除对应 `ports` 映射），只对外暴露前端 80/443。如果为本地调试临时发布 8080，调试结束后必须移除映射。

## 数据备份

### MySQL

```bash
# 备份
docker exec marketai-mysql mysqldump -u root -p marketai > backup_$(date +%Y%m%d).sql

# 恢复
docker exec -i marketai-mysql mysql -u root -p marketai < backup_20260514.sql
```

### Redis

```bash
# Redis AOF 已默认开启, 备份 /data 卷即可
docker run --rm -v marketai_redis_data:/data -v $(pwd):/backup alpine cp -r /data /backup/redis_backup_$(date +%Y%m%d)
```

## 升级步骤

### 从 Phase 1 升级到 Phase 2（多数据源）

生产环境 `application-prod.yml` 关闭了 `spring.sql.init`（`mode: never`），**新版后端启动前必须手动执行迁移脚本**，否则新接口会因缺少表而报错：

```bash
# 1. 备份数据库（强烈建议）
docker exec marketai-mysql mysqldump -u root -p marketai > backup_before_phase2.sql

# 2. 手动执行增量迁移（脚本幂等，可重复执行）
docker exec -i marketai-mysql mysql -u root -p marketai \
  < backend/src/main/resources/db/migrations/2026-12-01-multi-datasource.sql

# 3. 在 docker/.env 中配置 DATASOURCE_ENCRYPTION_KEY（见上文）
# 4. 再启动新版后端
docker compose -f docker/docker-compose.yml up -d --build
```

迁移脚本的内容：

- 新增 `data_sources`（全局数据源配置）、`data_source_user_config`（用户级配置）、`data_sync_logs`（同步日志）三张表。
- `trend_data` 新增 `source_id`、`raw_data`、`confidence` 列，以及 `source_id` 外键。
- 创建 `uk_trend_data` 唯一索引前会先删除重复行（保留每组 id 最小的一条），因此在有历史重复数据的旧库上也能成功建索引。
- 为 `data_sync_logs` 补 `idx_dsl_started` 索引。

兼容性说明：`config` / `custom_config` 中的旧明文值无需迁移，解密逻辑会原样返回不带 `enc:v1:` 前缀的值；只有通过管理接口新写入的敏感字段才会加密。

### 从 Phase 2 升级到 Phase 2.1（真实连接器 / 自定义上传）

`2026-12-02-real-connectors.sql` 为 `projects` 增加 `competitor_apps`（竞品 app 映射），并把 `weibo` 的 `config.base_url` 从旧的 GitHub 快照地址修正为 `https://weibo.com`。生产环境同样关闭了 `spring.sql.init`（`application-prod.yml` 中 `mode: never`），**必须在启动新版后端前手动执行迁移**：

```bash
# 1. 备份数据库（强烈建议）
docker exec marketai-mysql mysqldump -u root -p marketai > backup_before_phase2_1.sql

# 2. 手动执行增量迁移（脚本幂等，可重复执行）
docker exec -i marketai-mysql mysql -u root -p marketai \
  < backend/src/main/resources/db/migrations/2026-12-02-real-connectors.sql

# 3. 再启动新版后端
docker compose -f docker/docker-compose.yml up -d --build
```

- 未执行迁移时，项目的创建/更新/查询会因缺少 `projects.competitor_apps` 列报 `Unknown column 'competitor_apps'`。
- `base_url` 仅在仍等于旧种子值时更新，不会覆盖管理员自定义的 origin。
- 已经执行过 2026-12-01 迁移的库仍需执行本脚本；重复执行安全。

### 从 Phase 3 报告升级到导出/分享

`2026-12-04-report-export-share.sql` 新增 `report_export_tasks`（导出任务与下载 token）和 `report_share_access_logs`（分享访问日志）两张表。生产环境关闭了 `spring.sql.init`，**必须在启动新版后端前手动执行**：

```bash
# 1. 备份数据库（强烈建议）
docker exec marketai-mysql mysqldump -u root -p marketai > backup_before_export_share.sql

# 2. 手动执行增量迁移（脚本幂等，可重复执行）
docker exec -i marketai-mysql mysql -u root -p marketai \
  < backend/src/main/resources/db/migrations/2026-12-04-report-export-share.sql

# 3. 在 docker/.env 中设置 MARKETAI_SHARE_BASE_URL 为实际前端域名

# 4. 再启动新版后端（导出文件目录由命名卷 export_data 自动创建，无需宿主机 mkdir/chown）
docker compose -f docker/docker-compose.yml up -d --build
```

未执行迁移时，创建导出任务或访问分享接口会因缺表报错。如需调整文件保留期，用 `MARKETAI_EXPORT_RETENTION_DAYS` 覆盖（默认 7 天，每天 03:00 清理）；导出文件位于命名卷 `export_data` 的容器内路径 `/app/exports`。

### 从 Phase 3 升级到团队协作

`2026-12-04-team-collaboration.sql` 新增 `teams` / `team_members` / `team_invitations` 三张表，并给 `projects` / `reports` 增加 `team_id`。**新版代码要求 `team_id` 列存在且为 `NOT NULL`，必须在启动新版后端前执行迁移**；生产环境关闭了 `spring.sql.init`，不会自动建表。

```bash
# 1. 备份数据库（强烈建议；迁移会写入默认团队并回填 team_id）
docker exec marketai-mysql mysqldump -u root -p marketai > backup_before_team_collaboration.sql

# 2. 先停止旧后端（team_id 收紧为 NOT NULL 后旧代码写入会失败），
#    再在低峰期手动执行增量迁移（脚本幂等，可重复执行）
docker compose -f docker/docker-compose.yml stop backend
docker exec -i marketai-mysql mysql -u root -p marketai \
  < backend/src/main/resources/db/migrations/2026-12-04-team-collaboration.sql

# 3. 配置邀请链接与可选 SMTP（见「配置环境变量」）
#    MARKETAI_TEAM_INVITE_BASE_URL=https://your-domain.com/invitation/accept
#    SPRING_MAIL_HOST=...（不配置则只记录邀请邮件日志）

# 4. 再启动新版后端
docker compose -f docker/docker-compose.yml up -d --build

# 5. 部署后检查：确认容器内拿到生产域名，而不是 localhost 默认值
docker compose -f docker/docker-compose.yml exec backend sh -c 'echo $MARKETAI_TEAM_INVITE_BASE_URL'
# 再在团队设置里创建一条测试邀请，确认返回的 inviteUrl 以生产域名开头
```

迁移脚本执行顺序与语义：

1. `CREATE TABLE IF NOT EXISTS` 创建三张团队表。
2. 为 `projects` / `reports` 增加 **nullable** 的 `team_id`，便于先回填。
3. 为每个**没有任何 owner 团队**的用户创建默认团队：名称为 `{昵称或邮箱前 90 字符}的团队`，`plan=free`、`brand_config={}`，并插入 owner 的 `admin/active` 成员关系。
4. `projects.team_id` 回填为该创建者最早创建的 owner 团队；`reports.team_id` 回填为所属项目的团队，项目缺失时回退到报告创建者的 owner 团队。
5. 把 `team_id` 收紧为 `NOT NULL`，再补 `idx_projects_team` / `idx_reports_team` 与外键。
6. 脚本通过 `INFORMATION_SCHEMA` 判断列/索引/外键是否已存在，重复执行安全；默认团队仅当用户没有任何 owner 团队时创建，不会重复生成。

升级后校验（只读，应返回 0 行）：

```sql
SELECT p.id FROM projects p LEFT JOIN teams t ON t.id = p.team_id WHERE t.id IS NULL;
SELECT r.id FROM reports r LEFT JOIN teams t ON t.id = r.team_id WHERE t.id IS NULL;
```

兼容性与已知限制：

- 新用户注册会自动创建默认团队；历史用户首次登录或打开团队列表时也会兜底创建，不需要手工补数据。
- 旧项目的 `user_id` 保留为创建者审计字段，但访问控制改为 `team_id`；同一团队内成员按角色共享项目/报告。
- `owner_user_id` 对应成员始终是 admin，**不能退出、被降级、被移除，也不支持所有权转让或团队删除**（本阶段无接口）。
- 仓库当前没有 `alert_rules` 表，迁移脚本**不创建**；未来新增告警表时必须带 `team_id NOT NULL`。
- `teams.brand_config` 只存储与展示，暂不应用到报告封面/导出/分享水印；viewer 评论能力未实现。
- 数据源管理与 LLM 仍是全局/用户级能力，全局管理员与团队 admin 是两套权限，互不自动授予。

### 常规升级

```bash
git pull
docker compose -f docker/docker-compose.yml up -d --build
# 检查新版是否正常
docker compose -f docker/docker-compose.yml logs backend | grep "Started"
```

## 环境变量参考

见 `docker/.env.example` 完整模板。团队协作相关变量为 `MARKETAI_TEAM_INVITE_BASE_URL`、`MARKETAI_TEAM_INVITATION_EXPIRY_DAYS`、`MARKETAI_TEAM_FROM_ADDRESS` 与可选的 `SPRING_MAIL_*`（见上文表格）。这些变量已由 `docker/docker-compose.yml` 的 `backend.environment` 引用；只写进 `.env` 而未在 compose 中声明不会生效。

## 资源估算

| 环境 | CPU | 内存 | 磁盘 | 预期 QPS |
|------|-----|------|------|----------|
| 开发 | 2 核 | 4 GB | 20 GB | — |
| 生产 (小) | 2 核 | 4 GB | 40 GB | ~50 |
| 生产 (中) | 4 核 | 8 GB | 100 GB | ~200 |
| 生产 (大) | 8 核 | 16 GB | 500 GB | ~1000 |

## 日志管理

- 应用日志: `logback-spring.xml` 配置按天滚动, 保留 30 天
- Docker 日志: `docker compose logs` 查看, 建议配合 `docker logging driver` 限制大小
- 日志级别: 生产环境建议 `INFO`, 通过环境变量 `LOGGING_LEVEL_COM_MARKETAI=INFO` 覆盖