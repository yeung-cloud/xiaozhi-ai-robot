# 小智平台本地启动

平台提供 API、独立管理台和 H5，Compose 启动三个后端服务。现有 Node 网关继续使用
`DEVICE_CREDENTIALS_JSON`，无需指向平台。没有预置账号。
本阶段只在本机使用，不对公网开放。

## 启动与停止

使用 Docker Compose v2。在 `platform/deploy/` 首次运行时创建本机配置。已有
`.env` 和数据卷时保留原配置，修改环境变量不会自动重置已有数据库用户的密码。
下例使用 OpenSSL 为必填密码分别生成随机值，不覆盖现有文件。

```sh
(
  umask 077
  set -Ce
  while IFS= read -r line; do
    case "$line" in
      MYSQL_ROOT_PASSWORD=|MYSQL_PASSWORD=|REDIS_PASSWORD=|JWT_SECRET=) printf '%s%s\n' "$line" "$(openssl rand -hex 32)" ;;
      *) printf '%s\n' "$line" ;;
    esac
  done < .env.example > .env
)
```

已有 M1 配置需追加 `JWT_SECRET`，用 `openssl rand -hex 32` 独立生成。
在本机私有配置中填写 `ADMIN_BOOTSTRAP_USERNAME` 和 `ADMIN_BOOTSTRAP_PASSWORD`，
首次创建后妥善保存密码并移除这两项。两项都空则跳过创建。初始化只在管理员表为空时执行，
修改环境变量不能重置密码。用户名允许 1–64 位英数、点、下划线和连字符，
密码至少 12 个字符，UTF-8 编码最多 72 字节。

邮箱登录配置 `SMTP_HOST/PORT/USERNAME/PASSWORD/FROM/SSL`（每项均带 SMTP_ 前缀）。
默认 465 隐式 TLS，SSL=false 时要求 STARTTLS。本机开发可同时设置
`SPRING_PROFILES_ACTIVE=dev` 和 `MAIL_MODE=log` 后在本地容器日志查看验证码，
切勿在生产环境启用。微信公众号和网站应用分别设置 `WECHAT_MP_APPID/WECHAT_MP_SECRET`
及 `WECHAT_OPEN_APPID/WECHAT_OPEN_SECRET`。设置 `WECHAT_CALLBACK_URL` 为微信后台允许的
HTTPS H5 登录页地址，例如 `https://app.example.org/login`，该路径应返回 H5 的 index.html。
H5 与 API 用同源反代。缺配置时隐藏对应入口。具体接口和回滚见
[API](../docs/platform/API.md) 和 [安全说明](../docs/platform/SECURITY.md)。

可按需调整 `ADMIN_API_PORT`，下例使用默认值。校验使用 `config -q`，避免打印密钥。
首次构建会下载 Maven 依赖，不需要 Go、MinIO 镜像或云账号。

```sh
docker compose config -q
docker compose up --build -d --wait --wait-timeout 120
docker compose ps
curl -fsS http://127.0.0.1:8080/actuator/health
curl -fsS http://127.0.0.1:8080/v3/api-docs
docker compose down
```

预期三个容器均为 healthy。MySQL 执行查询，Redis 验证 PING。API 只发布到宿主机回环地址。Flyway 首次启动创建业务表
和迁移历史表，后续启动校验版本。Actuator 健康检查包括数据库和 Redis，正常返回
`{"status":"UP"}`。浏览器可访问 [Swagger UI](http://127.0.0.1:8080/swagger-ui.html)。
访问不存在的路径应得到 HTTP 404 和 `{"code":"NOT_FOUND","message":"资源不存在"}`。

### 本机 Docker 网桥受限时

如果两个依赖都健康，API 却连接 MySQL 超时，且 Docker 网桥禁止容器间转发，
可在上述命令前执行以下命令，保持同一终端直到 `down` 后再 `unset COMPOSE_FILE`。

```sh
export COMPOSE_FILE=docker-compose.yml:compose.local.yml
```

这个可选配置在 Compose 2.26.1 实测。API 和 Redis 共享 MySQL 容器的网络命名空间，
通过回环地址互通，API 端口映射会显示在 MySQL 名下。仍然只发布 API 端口。
该配置仅用于本机排查和开发。切换模式前请先用原模式执行 `docker compose down`。

## 对象存储

- 默认 `STORAGE_TYPE=local`。Compose 将独立的 `object-data` 卷挂载到
  `/app/objects`，`STORAGE_LOCAL_DIR` 应设为该目录或其子目录。直接运行 jar 时默认用
  工作目录下的 `objects`。目录专供 API 读写，挂载宿主目录时授权 UID 10001，
  不允许其它进程修改目录树。备份时连同数据库一起备份。
- 切到 `STORAGE_TYPE=s3` 时先创建私有桶，填入 `STORAGE_S3_ENDPOINT`（含 HTTPS
  协议的服务端点，不含桶名）、`STORAGE_S3_REGION`、`STORAGE_S3_BUCKET`、
  `STORAGE_S3_ACCESS_KEY`、`STORAGE_S3_SECRET_KEY`。仅授予所需对象读写删除权限。
  腾讯云 COS 使用所属地域、含 APPID 的桶全名和 `STORAGE_S3_PATH_STYLE=false`。
  外部自建 MinIO 可改为 `true`。无需在此 Compose 中构建或运行 MinIO。
- 切换前停写并按原键迁移对象，配置不会搬运数据。保留旧卷，回滚时恢复对应数据和配置，
  再回退提交。真实 COS 和外部 MinIO 为 NOT_TESTED，接入时用测试桶验证写入、读取和删除。

## 开发验证

在 `platform/` 下运行，需 Java 21、Maven 3.9、Docker、Node 24 和 npm 11。
测试通过 Testcontainers 启动隔离的 MySQL 8.4 和 Redis，不使用部署数据卷或密钥。

```sh
(cd admin-api && mvn -q -B verify)
(cd admin-web && npm ci && npm run build)
(cd user-app && npm ci && npm run build)
```

可在两个前端各自目录运行 `npm run dev` 查看管理台和移动端 H5。
两端构建均先执行 TypeScript 检查，静态产物位于各自的 `dist/`。
两个开发服务器均将 /api 代理到回环地址的 8080 端口。自定义端口时同步调整 Vite 代理。

### 管理台操作

登录后在设备管理页注册单台设备，或批量导入无表头 UTF-8 文件，也可以直接粘贴。
每批最多 100 行，上传文件限制为 128 KB。每行按设备 ID、型号、可选序列号排列，
用英文逗号或制表符分隔，不支持字段内嵌分隔符和引号转义。例如

```text
robot-001,CoreS3,SN001
robot-002,CoreS3,SN002
```

打开设备详情签发、轮换或吊销凭证。明文只显示一次，请立即通过安全渠道交付。
M3 的凭证操作只更新平台。现有 env 网关不会自动读取平台记录，撤销平台凭证也不会中断
现有 env 会话。接入平台鉴权属于 M4。

回滚时先执行 `docker compose down`，备份并保留数据卷和本地配置，再回退平台提交。
不要用删除卷代替迁移回滚。真机屏幕、Flash、内存、Wi-Fi、WSS 和音频均为
NOT_TESTED，后续人工验证步骤见 [实施计划](../docs/platform/PLAN.md)。

## 可选的平台鉴权和扫码绑定

M4/M5 的 platform 网关模式、独立令牌、租约和故障策略见
[网关说明](../docs/platform/ARCHITECTURE.md)。启用配对还需 APP_DOMAIN 和独立的
PAIRING_SECRET，详见 [配对部署与验证](../docs/platform/PAIRING.md) 及
[实时协议扩展](../docs/platform/DEVICE_PROTOCOL_EXT.md)。未切换的网关继续使用 env。

## 管理台和 H5

使用 `docker compose --profile web up -d --build --wait` 一并运行两个前端。
配置、反代、微信回调、验证与回滚见 [部署说明](../docs/admin-platform.md)。
