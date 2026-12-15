# 小智管理平台使用指南

管理台供管理员注册设备、签发和吊销凭证、管理用户与绑定、维护角色模板、审核表情、查看审计和调整配对时限。用户在手机 H5 绑定自己的设备，编辑配置、表情和角色，查看或删除聊天文字。一台设备只有一位所有者。

```text
管理浏览器 ─ HTTPS ─┐           ┌ admin-web nginx ─ /api/admin/ ┐
                    ├ 宿主 nginx ┤                              ├ admin-api ─ MySQL、Redis
手机 H5 ─── HTTPS ─┘           └ user-app nginx ── /api/app/ ──┘     │
设备 ────── WSS ─── 宿主 nginx ─ Node 实时网关 ── 私有 /internal/ ────┘
                                     └─ 语音上游（实际语音时）
```

Compose 管理两个站点、API、MySQL 和 Redis。Node 网关运行在同一宿主机。表情 JSON 和聊天文字存 MySQL，平台不存音频。对象存储默认用本地卷，可选外部 S3 兼容桶。

## 本地快速开始

**只跑验收**。Linux、Docker Compose v2（本次为 2.26.1）、Node 24、npm 11、Bash 和 OpenSSL 就绪后，在仓库根目录运行一条命令。

```sh
platform/e2e/run.sh
```

脚本构建独立的五容器栈，使用随机回环端口、临时证书和一次性账号。它经两端 nginx 调用 API，用真实网关和模拟语音上游完成 WSS 测试，输出 `PASS 2/2` 后清理本次项目。无需云账号、邮箱、模型密钥或现有 `.env`。不会留下可供登录的站点。

**打开两个站点**。在仓库根目录执行以下命令。已有部署先备份并补齐缺少的变量，保留原有数据库密码。

```sh
cd platform/deploy
(umask 077 && cp -n .env.example .env)
chmod 600 .env
openssl rand -hex 32    # 每个密钥分别生成一次，写入本机 .env
```

1. 填好下表的数据库密码、Redis 密码、JWT、配对密钥、内部令牌及首次管理员账号密码。仅本机开发设置 `SPRING_PROFILES_ACTIVE=dev` 和 `MAIL_MODE=log`。本地可用 `APP_DOMAIN=app.example.org` 作占位，在 H5 手输六位码。要直接扫码，需手机可访问的 HTTPS 域名。
2. 执行下列命令。若本机 Docker 网桥限制容器互连，先在同一终端执行 `export COMPOSE_FILE=docker-compose.yml:compose.local.yml`，停栈后再 `unset COMPOSE_FILE`。该覆盖只用于本地。

```sh
docker compose --profile web config -q
docker compose --profile web up -d --build --wait
docker compose --profile web ps
curl -fsS http://127.0.0.1:8080/actuator/health
```

3. 登录[管理台](http://127.0.0.1:8081)，保存管理员密码后从配置移除两项引导变量，再次执行上面的 up 命令。打开 [H5](http://127.0.0.1:8082)，发送邮箱码，开发机运行 `docker compose logs --tail 50 admin-api` 找最近的 `DEV login code`。不要分享日志。停止用 `docker compose --profile web down`。
4. 连接实际网关时，在仓库根目录另开终端执行以下命令。首次复制后编辑网关自己的 `.env`，设置 `DEVICE_REGISTRY_MODE=platform`、API 回环地址和与 API 一致的内部令牌。正式语音另填上游密钥。

```sh
cd firmware/mods/my_companion/server
npm ci --no-audit --no-fund
(umask 077 && cp -n .env.example .env)
chmod 600 .env
# 完成上述配置后启动
node --env-file=.env index.js
```

## 部署到自有腾讯云服务器

1. 在 Linux 主机安装 Docker Compose v2、Node 24、npm 和 nginx。保留仓库目录结构，前端构建依赖 `web/editor/face-assets.*`。为管理台、H5 和设备设置独立域名及受信任证书。安全组和主机防火墙只对业务放行 TCP 443，限制运维及管理台来源。禁止对外开放 8080–8082、8787、MySQL、Redis 和存储管理端口。
2. 按上节启动 Compose，使用默认网络、`prod`、SMTP、真实 H5 域名和两个站点的完整 HTTPS 来源。微信平台分别登记回调域名，回调地址指向 H5 的 `/login`。移除引导密码后确认现有管理员仍能登录。
3. 按上节启动**单个** platform 网关，用服务管理器以非特权账号托管，工作目录为网关目录。示例由宿主 nginx 终止 TLS，网关仅监听回环，无需给 Node 额外配置证书。平台令牌只在 API 和网关间共享。
4. 将 [nginx 示例](../platform/deploy/nginx.conf.example) 放入宿主 nginx 的 http 配置，替换域名、证书和端口。运行 `sudo nginx -t && sudo systemctl reload nginx`。只代理两个站点和设备的 `/api/realtime` 升级请求，三个域名均拒绝 `/internal`。不要将 8080 整站反代。搭配[站点容器配置](../platform/deploy/web.conf.template)使用。
5. 从外网验证三个域名的 `/internal` 和 `/internal/devices/test/config` 均为 404，H5 的 `/bind` 可直接刷新。设备地址为 `wss://device.example.org/api/realtime`。检查证书续期、备份、限流与[上线清单](platform/RUNBOOK.md)。网关内存中的 nonce、连接和缓存不跨进程共享。

## 环境变量

平台配置见 [deploy/.env.example](../platform/deploy/.env.example)，网关配置见 [server/.env.example](../firmware/mods/my_companion/server/.env.example)。两个文件独立，前端无运行时密钥。示例域名须替换。生产密钥分别生成，文件权限 600。

|平台变量|用途与默认值|
|---|---|
|MYSQL_USER、MYSQL_PASSWORD、MYSQL_ROOT_PASSWORD|应用账号默认 xiaozhi，两份独立密码必填。Compose 固定 MYSQL_DATABASE=xiaozhi，root 密码只给 MySQL|
|DB_URL、REDIS_HOST、REDIS_PASSWORD|前两项由 Compose 注入，直跑 jar 时填 MySQL JDBC URL 和 Redis 主机。Redis 密码必填，容器将其映射为 REDISCLI_AUTH|
|ADMIN_API_PORT、ADMIN_WEB_PORT、USER_APP_PORT|宿主回环端口，默认 8080、8081、8082|
|JWT_SECRET|必填，至少 32 字节，轮换使登录令牌和待验证邮箱码失效|
|ADMIN_BOOTSTRAP_USERNAME、ADMIN_BOOTSTRAP_PASSWORD|仅管理员表为空时初始化。用户名 1–64 位英数或 `._-`，密码至少 12 字符且最多 72 个 UTF-8 字节|
|PLATFORM_INTERNAL_TOKEN|API 和网关相同的独立服务令牌，32–256 位英数、下划线或连字符。API 留空关闭内部访问|
|APP_DOMAIN、PAIRING_SECRET|H5 主机名，不含协议、端口和路径。配对摘要密钥至少 32 字符，缺任一项无法配对|
|DEVICE_VOICES|逗号分隔的音色 ID，默认 Tina，按上游模型匹配|
|CORS_ORIGINS|逗号分隔完整来源，例如 `https://admin.example.org,https://app.example.org`，不含路径和尾斜线。留空只允许同源。HTTPS 反代到 HTTP 时显式填写|
|SPRING_PROFILES_ACTIVE、MAIL_MODE|Compose 默认 prod、smtp。只允许单独 dev 配合 log 记录验证码|
|SMTP_HOST、SMTP_PORT、SMTP_USERNAME、SMTP_PASSWORD、SMTP_FROM、SMTP_SSL|服务器、端口（465）、账号、密码、发件人、隐式 TLS（true）。false 要求 STARTTLS|
|WECHAT_MP_APPID、WECHAT_MP_SECRET|公众号网页授权，微信内置浏览器使用|
|WECHAT_OPEN_APPID、WECHAT_OPEN_SECRET|开放平台网站应用，普通浏览器扫码登录|
|WECHAT_CALLBACK_URL|两种微信登录共用，例如 `https://app.example.org/login`。渠道缺配置时隐藏按钮|
|STORAGE_TYPE、STORAGE_LOCAL_DIR|默认 local，Compose 挂载 /app/objects，直接运行默认 objects。自定义目录需持久化并允许 UID 10001 读写|
|STORAGE_S3_ENDPOINT、STORAGE_S3_REGION、STORAGE_S3_BUCKET|选 s3 时填 HTTPS 服务端点、地域和已有私有桶全名。COS 桶名含 APPID，端点不含桶名|
|STORAGE_S3_ACCESS_KEY、STORAGE_S3_SECRET_KEY、STORAGE_S3_PATH_STYLE|最小权限的访问密钥对。COS 默认 false，按需为外部 MinIO 设 true。切换存储需另迁数据|
|API_HOST、WEB_PORT|站点容器内部默认 admin-api、80，由本地网络覆盖文件调整。API_REALM 由镜像分别设置为 admin、app|

|网关变量|用途与默认值|
|---|---|
|DEVICE_REGISTRY_MODE、DEVICE_CREDENTIALS_JSON|默认 env，沿用[环境凭证记录](../firmware/mods/my_companion/docs/REALTIME_PROTOCOL.md)。env 需有效的非空设备数组，示例空数组不能启动。platform 忽略该数组|
|PLATFORM_BASE_URL、PLATFORM_INTERNAL_TOKEN|platform 必填。单机用 `http://127.0.0.1:8080`，跨机只用私网 HTTPS 来源，无末尾斜线。令牌见上表|
|AI_SERVER_HOST、AI_SERVER_PORT|默认 127.0.0.1、8787|
|AI_SERVER_TLS_CERT、AI_SERVER_TLS_KEY|Node 直接终止 TLS 时成对提供证书链及私钥文件路径，非回环监听要求 TLS|
|AI_REALTIME_PROVIDER、APIYI_API_KEY|当前支持 apiyi，真实语音需要密钥，配对无需调用模型|
|AI_REALTIME_MODEL、APIYI_REALTIME_MODEL、REALTIME_MODEL|按从左到右优先，默认 qwen3.5-omni-flash-realtime，见[模型配置](../firmware/mods/my_companion/docs/APIYI_REALTIME.md)|
|AI_REALTIME_VOICE、AI_REALTIME_INSTRUCTIONS|默认按模型选 Tina 或 marin，默认指令为空。绑定后的角色与所选音色在新语音会话读取|
|AI_REALTIME_VAD、AI_REALTIME_VAD_SILENCE_MS|默认 semantic_vad，可选 server_vad 或 manual。仅 server_vad 可指定 100–2000 毫秒静音阈值，其他模式不要设置该变量|

## 设备启用与扫码

1. 管理员注册设备并签发凭证，明文只显示一次。用受控本地适配器在 MOD 初始化后调用 `configureDevice({url, credentials: {deviceId, token, notBefore, expiresAt}}, {confirmed: true})`，时间转为 Unix 毫秒。Preference 按明文 Flash 处理，不经 BLE 偏好服务传入。
2. 每次开机本地调用 `configureDeviceRuntime({verifyEvidence, proof, nonce})`，提供可核验的时间证据和每次独立的安全随机 nonce。仓库未提供板级签发器和已验证随机源，单靠 SNTP 无法启动配对。语音还需验证音频双工与独占条件。详见[设备接入](platform/PAIRING.md#m6-设备接入与风险)。
3. 未绑定时打开抽屉 **Pair device**。用微信或相机扫码，或在 H5 绑定页输入六位码。登录后核对型号与尾号，点击确认。配对码默认 5 分钟有效，刷新使旧码失效。已归属他人时需原主人解绑或管理员强制解绑。
4. 在“我的设备”编辑配置。在线设备约 2 秒轮询一次，收到音量、情绪预设和双色。完整几何只在网页预览。角色和音色下次语音会话生效。默认保存转写，可关闭、单删或清空。需要清空请在解绑前完成。
5. 解绑恢复默认配置，设备重新进入配对。恢复出厂只清除本地凭证，不能解除平台归属。遗失或转让要另行吊销旧凭证。

## 验证、回滚与常见问题

- **M10 已测试**。API 56 项，双前端构建，固件目录 643 项（含网关 78 项），本地 Compose + 模拟设备 WSS 两条流程，宿主 nginx 示例语法。命令和限制见[计划记录](platform/PLAN.md#m10-验收结果)。
- **NOT_TESTED**。CoreS3、Piu 扫码、Flash、Wi-Fi、内存与物理音频，真实微信、SMTP、APIYi、COS、外部 MinIO 和腾讯云公网部署。本轮 E2E 通过 HTTP 接口模拟浏览器操作。见[人工清单](platform/RUNBOOK.md)。
- **回滚**。先停写、备份，按[运维手册](platform/RUNBOOK.md)恢复上版镜像、网关和配置。M10 未新增数据库迁移。保留数据卷和吊销记录。
- **登录失败或 403**。核对 HTTPS 来源、站点域名和 CORS，刷新页面后需重新登录。修改引导变量不会重设已有管理员密码。
- **429 或配对无响应**。先等限流窗口结束。检查网关模式、服务令牌、APP_DOMAIN、时钟、凭证有效期和设备协商能力。反代后多个用户可能共享后端 IP 配额。
- **保存后未变化**。检查在线状态与版本冲突，离线时重连拉取。旧固件不接收扩展消息。env 模式不读平台，切换前先完成设备凭证迁移。
