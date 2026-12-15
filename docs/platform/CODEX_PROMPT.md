# 任务：为小智（Stack-chan 二开陪伴机器人）实现「管理后台 + 用户端 + 设备扫码绑定与远程配置」

你在仓库 https://github.com/yangjiaqii2/xiaozhi （默认分支 main）上工作。请用中文写计划、说明与 PR 描述；代码标识符、文件名、API 路径用英文。

## 0. 工作方式（必须遵守）

1. **先读代码，再写计划，再写代码。** 第一个任务只交付：现状核对报告 + docs/platform/PLAN.md + 里程碑 M1。其余里程碑每个单独一个 PR 级别的提交。
2. **不得臆造。** 下文对现有代码的描述来自 2026-12-15 的调研，可能过时；凡与你读到的代码不一致，以代码为准，并在 PLAN.md 的「与提示词不符之处」小节列出。不确定的 API（尤其 Moddable / Piu / ESP32 能力）必须找到仓库内或 Moddable 源码中的出处，找不到就写 UNKNOWN，不要猜。
3. **硬件相关一律标 NOT_TESTED。** 你无法在 M5Stack CoreS3 真机上运行。凡依赖真机（屏幕渲染、内存、Flash 写入、Wi-Fi、音频）的结论，在 PR 描述和 docs 中标注 NOT_TESTED，并写出人工验证步骤。只有你实际运行并通过的测试才能写「已通过」，并贴出命令与结果摘要。
4. **不要破坏现有实时语音链路。** 现有设备 ⇄ Node 服务器的 WSS 实时协议（音频帧、session.start、device.config.get / device.config 等）必须向后兼容：旧固件连新服务器、新固件连旧服务器都不能被断开。
5. **任何密钥不得进 git**：API key、JWT secret、设备 token、数据库密码、对象存储密钥一律用环境变量或未提交的 .env，并提供 .env.example（只含占位符）。仓库是公开的。
6. 遵守根目录 AGENTS.md（npm 脚本在 firmware/ 下运行；构建不要自定义 -o 等）。改动 firmware 前读 firmware/mods/my_companion/docs/CODEBASE_DOC.md 和 REALTIME_PROTOCOL.md。
7. 每个 PR：说明改了什么、为什么、如何验证、哪些 NOT_TESTED、回滚方式。

## 1. 背景与现有架构（请逐一核对）

仓库根目录即 Stack-chan 工程（AGENTS.md、firmware/、web/、docs/、case/、schematics/、.github/）。自定义部分是 MOD firmware/mods/my_companion：

设备端（Moddable JS，运行在 ESP32-S3 / CoreS3，16MB Flash、8MB PSRAM）：
- firmware/mods/my_companion/mod.js：入口，onContextCreated；configureDevice(...) 为本地 provisioning 适配器，凭证不持久化。
- app/device-identity.js、app/device-bootstrap.js：设备身份（目前仅内存）。
- app/companion.js：抽屉按钮、balloon 提示、表情（context.face.setEmotion / setColor，见 firmware/docs/api.md）。
- ai/realtime-session.js、ai/realtime-protocol.js、ai/realtime-config.js（maxControlBytes 默认 2048）、ai/device-channel.js（只接受 requestId 匹配的 device.config，其它视为协议错误）。
- 注意：实时会话对连续无效控制消息会断开连接 → **服务器绝不能向未声明能力的设备发送新类型消息**。

服务端（Node，firmware/mods/my_companion/server/）：
- index.js、server.js（HTTP upgrade 处理；AIServer.updateDevices(records) 原子替换设备凭证）。
- auth.js：DeviceAuth，读取 DEVICE_CREDENTIALS_JSON（deviceId + credentials[{tokenHash(sha256), notBefore, expiresAt}]、requireNonce；请求头 X-Device-Id、Authorization: Bearer、X-Device-Nonce、X-Device-Issued-At）。
- config.js（serverEnvironment、createProviderFactory）、device-session.js（处理 device.config.get，返回白名单 DeviceConfig）、output-stream.js、providers/apiyi/*（APIYi realtime）。
- 测试：在 firmware/mods/my_companion/server/ 和 firmware/ 下 npm ci && npm test（以实际 package.json 为准）。

Stack-chan host 能力（核对出处后再使用）：
- 二维码：firmware/host/modules/ui/manifest.json 已包含 $(MODDABLE)/modules/piu/MC/qrcode/manifest.json；Piu 用法 import {} from "piu/QRCode"; new QRCode(null, {width, height, skin, string, maxVersion})。仓库内暂无调用示例；docs/release-notes/v1.1.0.md 提到用于认证码与 activation link。
- 表情：参数化表情格式见 web/editor/face-assets.mjs（format "tech.stackchan.face" v1，emotion NEUTRAL/HAPPY/ANGRY/SAD/SLEEPY/DOUBTFUL/COLD/HOT，colors，eyes，mouth）；图片头像见 firmware/docs/0002-image-face.md 与 host/modules/ui/components/face/parts/image/image-avatar-pack.ts（PNG 为构建期资源）。
- 存储：firmware/host/platforms/m5stackchan_cores3/manifest.json、sd-card.ts（SD 只读 list/read）；Preference 可存小量键值。GIF 解码（piu/MC/gif）未包含在 host UI manifest。
- 偏好写入：web/src/features/preferences/preference-model.ts、web/src/services/preferences/ble-preference-client.ts（Web Bluetooth，Nordic UART）。

参考项目（只借鉴功能与数据模型，不要复制其安全缺陷）：xinnan-tech/xiaozhi-esp32-server 的 manager-api（Spring Boot）/manager-web（Vue）/manager-mobile（uni-app）；78/xiaozhi-esp32 docs/ota.md 的 OTA/激活流程。已知缺陷：用 MAC 作身份与 challenge、6 位激活码缺少 TTL/尝试次数限制。

## 2. 目标

1. 管理后台（admin-web）：管理员管理设备、凭证、用户、角色模板、资产、审计。
2. 用户端（user-app，**纯 H5**，在微信内置浏览器和普通手机浏览器中使用）：用户扫设备屏幕二维码绑定「当前这台小智」，然后远程配置它（角色、音色、音量、表情等）。
3. 设备端：未绑定时显示二维码与 6 位备用码；绑定后拉取并应用配置；在线时接收配置变更。
4. Node 服务器继续作为设备实时网关，设备鉴权改为可从平台查询。

## 3. MVP 范围

- 平台后端 admin-api：账号（管理员 + C 端用户）、RBAC、设备注册与凭证签发/吊销/轮换、绑定会话（二维码令牌 + 6 位码）、绑定/解绑/强制解绑、角色(persona)配置、设备配置（版本化）、参数化表情资产（tech.stackchan.face JSON）、审计日志、内部 API 给网关。
- 管理后台 admin-web：登录、设备列表/详情/凭证操作、用户列表、绑定关系、角色模板、表情资产、审计日志、系统参数。
- 用户端 user-app（H5）：登录（**微信登录 + 邮箱验证码登录**，见 §5.1）、扫码/输入码绑定、我的设备、设备配置页（昵称、角色名、性格提示词、语言、音色 ID 选择、音量、表情预设与颜色、参数化表情编辑与预览）、**聊天记录查看与删除**、解绑。
- 聊天记录：网关在每轮对话结束后把文本转写（用户话语 + 助手回复，不存音频）经内部 API 写入平台；用户可按设备查看、删除单条、清空全部；默认开启存储，设备配置里提供 chatHistory.enabled 开关（关闭后不再写入）；管理员默认不可查看正文。
- 所有权：**一台设备只有一个 owner，不做家庭共享/成员**。
- 设备端：凭证持久化、绑定页（QR + 6 位码 + 倒计时 + 刷新）、能力协商、配置应用、配置推送接收、恢复出厂。
- Node 网关：DeviceRegistry 抽象（env 模式保持现状；platform 模式通过内部 API 查询并缓存）、绑定会话转发、配置拉取/推送、在线状态上报。

## 4. 非目标（MVP 不做）

固件/MOD OTA；图片或 GIF 表情包上传到设备（v2，先做技术预研文档）；家庭共享/多成员；声纹；知识库；多租户；支付；短信登录；微信小程序；设备 BLE/SoftAP 配网（MVP 假设设备已通过现有方式联网）；替换实时语音 provider；云服务器开通与实际部署（只需可部署）。

**自研，不 fork、不引入 xiaozhi-esp32-server 代码。**

## 5. 技术栈与目录

- admin-api：Java 21、Spring Boot 3.x、Spring Security + JWT、MyBatis-Plus、Flyway、MySQL 8、Redis、MinIO（S3 兼容，MVP 只存 JSON/缩略图也可先用数据库）、springdoc-openapi、JUnit 5 + Testcontainers（不可用时用 H2/嵌入式替代并注明）。
- admin-web：Vue 3 + Vite + TypeScript + Element Plus + Pinia + Vue Router。
- user-app：**Vue 3 + Vite + TypeScript 的移动端 H5**（推荐 Vant 4）。不使用 uni-app（只做 H5，uni-app 无收益）。扫码：用户用微信或系统相机扫设备二维码，直接打开 https://<APP_DOMAIN>/bind?t=...；页面内另提供 6 位码输入。
- 设备网关：现有 Node 服务器（firmware/mods/my_companion/server）。
- 部署：用户自有腾讯云服务器，**你只负责做到可部署**：platform/deploy/docker-compose.yml + Dockerfile（admin-api、admin-web、user-app 静态资源用 nginx）+ nginx 反代示例 + docs/admin-platform.md 部署章节；不要写任何云厂商账号/IP。
- 目录（新增在仓库根 platform/ 下，不要放进 firmware 构建路径）：
  platform/admin-api/、platform/admin-web/、platform/user-app/、platform/deploy/（docker-compose.yml：mysql、redis、minio、admin-api、可选网关；.env.example）、docs/platform/（PLAN.md、ARCHITECTURE.md、API.md、PAIRING.md、DEVICE_PROTOCOL_EXT.md、SECURITY.md、RUNBOOK.md）。
- CI：如新增 GitHub Actions，只在 platform/** 变更时运行，且不需要任何 secret。

## 5.1 登录（已确定：微信 + 邮箱）

- 微信：
  - 微信内置浏览器：公众号网页授权（scope snsapi_userinfo 或 snsapi_base），配置 WECHAT_MP_APPID / WECHAT_MP_SECRET。
  - 普通浏览器（PC/手机）：微信开放平台「网站应用」扫码登录（qrconnect），配置 WECHAT_OPEN_APPID / WECHAT_OPEN_SECRET。
  - 前端按 UA 判断走哪种；state 参数需服务端生成并校验（防 CSRF），一次性、5 分钟过期；回调后保留原 redirect（例如绑定页的 t 参数）。
  - appid/secret 只来自环境变量/配置，仓库内不得有真实值；未配置时对应按钮隐藏，接口返回明确错误。
  - 微信接口调用封装成 WeChatClient 接口，测试中 mock，**不要在测试里请求真实微信**。
- 邮箱验证码：6 位，10 分钟过期，同邮箱 60 秒发送间隔与每日上限，校验错误 5 次作废；SMTP 通过 SMTP_HOST/PORT/USERNAME/PASSWORD/FROM/SSL 配置；开发 profile 可用 log 模式把验证码打到日志（生产禁止）。
- 同一用户可后续在「我的」里绑定另一种登录方式（v2，可选）。

## 6. 数据模型（Flyway 迁移；可按需调整，但需在 PLAN.md 说明）

- admin_user(id, username, password_hash, status, created_at, ...)；role、permission、admin_user_role、role_permission。
- app_user(id, email 可空唯一, nickname, avatar_url, status, created_at)；app_user_identity(id, user_id, provider[EMAIL/WECHAT_MP/WECHAT_OPEN], subject(email 或 openid), union_id 可空, created_at)，同一 unionid 视为同一用户。
- email_code(id, email, code_hash, purpose, expires_at, attempts, consumed_at)（或放 Redis，二选一说明）。
- chat_message(id, device_id, user_id, session_id, role[USER/ASSISTANT], content, created_at, deleted_at)。
- device(id, device_id 唯一, serial_no, model, mod_version, firmware_version, status[UNBOUND/BOUND/DISABLED], owner_user_id 可空, nickname, last_seen_at, last_ip, created_at)。
- device_credential(id, device_id, token_hash(sha256), not_before, expires_at, revoked_at, created_by)。明文 token 仅在签发时返回一次。
- pairing_session(id, device_id, token_hash, short_code_hash, expires_at, consumed_at, consumed_by_user_id, attempts, created_ip)。
- device_binding_history(id, device_id, user_id, action[BIND/UNBIND/FORCE_UNBIND], operator, at)。
- persona(id, owner_user_id 或 null=系统模板, name, system_prompt, language, voice_provider, voice_id, greeting, ...)。
- device_config(id, device_id, version 递增, config_json, updated_by, updated_at)；device_config 有效内容须是白名单字段。
- asset(id, owner_user_id 或 null, type[FACE_JSON/IMAGE_PACK(预留)], name, content_json/object_key, sha256, size_bytes, status[PENDING/APPROVED/REJECTED], created_at)。
- device_asset(device_id, asset_id, slot/emotion, applied_version)。
- audit_log(id, actor_type, actor_id, action, target_type, target_id, detail_json, ip, at)。
- sys_param(key, value, description)。

## 7. API（REST，前缀与鉴权）

用户端 /api/app/**（用户 JWT）：
- POST /auth/email/send-code、POST /auth/email/login、GET /auth/wechat/authorize-url?scene=mp|open&redirect=...、GET /auth/wechat/callback?code&state、POST /auth/refresh、POST /auth/logout、GET /me
- GET /devices/{deviceId}/chats?cursor=…、DELETE /devices/{deviceId}/chats/{messageId}、DELETE /devices/{deviceId}/chats
- POST /pairing/resolve {token 或 shortCode} → 返回设备型号、尾号、当前状态（不返回敏感信息）
- POST /pairing/confirm {token 或 shortCode} → 绑定（单次使用，事务内校验未过期未消费、设备未被他人绑定）
- GET /devices、GET /devices/{deviceId}、PATCH /devices/{deviceId}（昵称）、DELETE /devices/{deviceId}/binding
- GET/PUT /devices/{deviceId}/config（带 version 乐观锁）
- GET/POST/PUT/DELETE /personas；GET /voices（可选音色列表，来自 sys_param 或配置）
- GET/POST/DELETE /assets/faces；POST /devices/{deviceId}/face（应用）

管理端 /api/admin/**（管理员 JWT + RBAC）：设备 CRUD/批量导入、POST /devices/{id}/credentials（签发）、DELETE .../credentials/{cid}（吊销）、POST /devices/{id}/force-unbind、用户管理、persona 模板、资产审核、审计查询、参数管理。

内部 /internal/**（仅网关调用；服务令牌 + 可选 IP 白名单；不对公网暴露）：
- POST /internal/devices/authenticate {deviceId, tokenHash 或 token, nonce, issuedAt} 或 GET /internal/devices/{deviceId}/credentials（二选一，说明取舍；推荐网关缓存凭证 hash，TTL 短）
- POST /internal/devices/{deviceId}/pairing-sessions → {qrUrl, shortCode, expiresAt}
- GET /internal/devices/{deviceId}/config → {version, config}
- POST /internal/devices/{deviceId}/presence {online, modVersion, ip}
- POST /internal/devices/{deviceId}/chat-messages {sessionId, messages[{role, content, at}]}（设备未绑定或 chatHistory.enabled=false 时平台丢弃）
- 平台→网关的配置变更通知：网关轮询或订阅 Redis pub/sub（选一种并说明）；网关再推给在线设备。

所有接口：统一错误码、输入校验、分页、OpenAPI 文档。

## 8. 绑定流程（必须按此安全要求实现）

1. 设备已持有平台签发的 deviceId + token（凭证存 Preference；读取失败则显示「未配置凭证」页，引导走现有 provisioning）。
2. 设备通过已认证 WSS 发送 device.pairing.request（仅当 session.start 声明了 features 含 pairing.v1；具体消息名、字段以你核对现有协议后在 DEVICE_PROTOCOL_EXT.md 中定稿）。
3. 网关调用平台生成配对会话：token = 至少 128 bit CSPRNG，base64url；shortCode = 6 位数字（CSPRNG）；都只存 hash；TTL 默认 5 分钟（sys_param 可配）；同一设备新会话使旧会话失效。
4. 设备收到 {qrUrl, shortCode, expiresAt}（消息 < maxControlBytes），用 Piu QRCode 显示 qrUrl（形如 https://<APP_DOMAIN>/bind?t=<token>），下方显示 shortCode 与倒计时；过期自动或按键刷新。
5. 用户扫码 → user-app 登录 → resolve 显示设备信息 → 用户点击确认 → confirm。
6. 安全：shortCode 校验按用户与 IP 限流（如 5 次/10 分钟）并累计 attempts，超过即作废会话；token/码单次使用；已被他人绑定的设备返回明确错误且不泄露 owner 信息；绑定与解绑写 audit_log；deviceId/MAC 不能作为任何证明。
7. 绑定成功后网关向设备推送 device.pairing.result 并随后推送新配置（仅限声明能力的设备）；设备显示成功并返回主界面。
8. 解绑：owner 在 app 解绑或管理员强制解绑 → 设备状态 UNBOUND，在线设备收到通知后回到绑定页；配置恢复默认。
9. 设备侧恢复出厂（长按/抽屉菜单二次确认）：清除本地绑定显示状态；服务端绑定只能由 owner/管理员解除，或设定「设备发起重置请求 + owner 确认」，在 PAIRING.md 写明选择。

## 9. 配置同步与设备端改动

- DeviceConfig 白名单字段（示例，需与 device-session.js 现有结构对齐）：version、persona{name, prompt(长度上限), language, greeting}、voice{provider, voiceId}、audio{volume}、face{preset 或 assetRef, colors{primary, secondary}}、features。序列化后必须小于设备 maxControlBytes（2048），超限则在平台保存时拒绝并提示；长提示词只在服务器侧使用，不下发设备。
- 服务器侧：会话的 provider 参数（提示词、音色）在 session 开始时从平台配置取；配置更新后下一轮对话/下次会话生效，PR 中写清生效时机。
- 设备侧：
  - 凭证持久化（Preference；写清楚风险：Flash 明文、设备丢失需吊销）。
  - 绑定页 UI（QR + 码 + 倒计时 + 状态），从抽屉按钮可进入；注意屏幕 320x240 和内存，二维码 maxVersion 取能容纳 URL 的最小值，不要长期常驻大对象。
  - 在 session.start 声明 features（如 pairing.v1、config.push.v1、face.json.v1）；扩展 ai/device-channel.js 接受这些新消息（不要放宽对未知消息的处理）。
  - 应用配置：音量、表情颜色、表情预设（setEmotion/setColor）；face JSON 资产若需要渲染引擎支持，先评估 host 是否能在运行时加载 tech.stackchan.face，否则 MVP 只做颜色+预设，并在文档说明。
  - 所有设备端改动加 Node 单元测试（现有测试框架）覆盖协议解析与配置校验；真机行为标 NOT_TESTED。
- v2 预研（只写文档 docs/platform/ASSET_PIPELINE_SPIKE.md，不实现）：图片/GIF 表情包的下载（HTTPS + sha256 + 大小上限）、存储位置（Flash 分区 / SD 写入能力，需核实）、解码（piu GIFImage 需加入 manifest）、PSRAM 预算、回退策略。

## 10. 安全要求（汇总）

- 密码用 BCrypt/Argon2；JWT 短期 access + refresh，可吊销；管理端与用户端 token 分离。
- 设备 token、配对 token、短码只存 hash；比较用常量时间。
- 内部 API 不暴露公网，使用独立服务令牌。
- 所有写操作鉴权到资源所有者（防 IDOR）；管理员操作审计。
- 速率限制：登录、邮件验证码发送、配对确认。
- 上传：类型白名单、大小上限、JSON schema 校验；图片（v2）服务端重新编码，去 EXIF。
- CORS 仅允许配置的域名；生产要求 HTTPS/WSS。
- 日志不打印 token、提示词全文、手机号全号。
- 不提交任何真实密钥；提供 .env.example。

## 11. 里程碑（每个一个 PR 级提交）

- M0：核对现状，输出 docs/platform/PLAN.md（含与本提示不符之处、风险、每个里程碑的文件清单）。
- M1：platform/ 骨架 + docker-compose（mysql/redis/minio）+ admin-api 启动、健康检查、Flyway 初始表、统一错误处理、OpenAPI；admin-web、user-app 空壳能构建。
- M2：认证与 RBAC（管理员账号密码、app 用户邮箱验证码 + 微信 OAuth（mock 测试）、JWT、限流）。
- M3：设备注册与凭证签发/吊销/轮换（管理端 API + 页面）。
- M4：Node 网关 DeviceRegistry 抽象（env 模式行为不变 + platform 模式），在线状态上报；现有服务器测试全部保持通过。
- M5：配对会话 + 用户端扫码/输码绑定 + 解绑/强制解绑 + 审计。
- M6：设备端：凭证持久化、能力协商、绑定页（QRCode）、配对结果处理。
- M7：设备配置（版本化、白名单、大小校验）+ 网关拉取/推送 + 设备应用。
- M8：参数化表情资产（编辑、预览、应用）+ 聊天记录（网关写入、用户查看/删除）。
- M9：管理后台完整页面；用户端 H5 完整页面（含登录、绑定、配置、聊天记录）。
- M10：安全加固、文档（RUNBOOK、SECURITY、真机验证清单）、端到端测试脚本（用模拟设备客户端走完整绑定与配置流程）。

## 12. 验收标准与测试

- admin-api：单元 + 集成测试覆盖鉴权、IDOR、配对（过期、重复使用、限流、已被绑定）、配置版本冲突与大小上限。
- 网关：npm test 全部通过；新增测试覆盖 env/platform 两种 registry、未声明能力不推送、新消息解析、超限消息拒绝。
- 模拟设备脚本（Node）：用签发的凭证连 WSS → 请求配对 → 通过 API 模拟用户确认 → 收到结果与配置。
- 前端：npm run build（admin-web、user-app H5）成功。
- 固件：能通过的构建/类型检查命令需实际运行；无法运行的标 NOT_TESTED 并写出真机验证步骤（扫码绑定、解绑回到绑定页、配置变更生效、断网恢复、内存占用观察）。
- 旧兼容：未升级的设备固件连接新网关，实时语音不受影响（用现有测试或模拟客户端证明）。

## 13. 已确定的决策（不要再问）

- 部署：用户自有腾讯云，做到 docker compose 可部署 + 部署文档即可。
- 用户端：纯 H5（Vue 3 + Vite），不做小程序。
- 登录：微信（公众号网页授权 + 开放平台网站应用扫码）+ 邮箱验证码（SMTP 可配置）。
- 所有权：一台设备一个 owner，无家庭共享。
- 自研，不 fork xiaozhi-esp32-server。
- 聊天记录：默认存储（仅文本），用户可查看、删除。
- 网关设备鉴权默认仍为 env 模式（DEVICE_CREDENTIALS_JSON），现有部署不改配置即可照常工作。

## 14. 第一次回复请先给我

1. 你核对到的现状（与上文不一致之处）；
2. 简短计划（每个里程碑的目标、主要文件、测试方式、风险）；
然后实现 M0 + M1。
