# 05 — 部署指南

> 状态: Phase 1 骨架 | 最后更新: 2026-05-14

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
# 检查后端健康
curl http://localhost:8080/actuator/health
# {"status":"UP","components":{"db":{"status":"UP"},"redis":{"status":"UP"},"aiProvider":{"status":"UP"}}}

# 检查前端
curl http://localhost:80/
# 返回 index.html

# 注册管理员账户
curl -X POST http://localhost:8080/api/v1/auth/register \
  -H "Content-Type: application/json" \
  -d '{"email":"admin@your-domain.com","password":"your-password","nickname":"Admin"}'
```

### 5. 配置反向代理 (可选)

Nginx 配置示例 (宿主机 Nginx 反代到 Docker):

```nginx
server {
    listen 443 ssl;
    server_name your-domain.com;

    ssl_certificate /etc/nginx/ssl/your-domain.crt;
    ssl_certificate_key /etc/nginx/ssl/your-domain.key;

    location / {
        proxy_pass http://127.0.0.1:80;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto https;
    }
}
```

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

### 常规升级

```bash
git pull
docker compose -f docker/docker-compose.yml up -d --build
# 检查新版是否正常
docker compose -f docker/docker-compose.yml logs backend | grep "Started"
```

## 环境变量参考

见 `docker/.env.example` 完整模板。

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