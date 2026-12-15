# 小智平台实施计划与现状核对

核对基线为 `7cd84b9a`，工作分支为 `feature/admin-platform`。根目录已有
`firmware/`、`web/`、`docs/`、`case/`、`schematics/` 和 `.github/`，尚无
`platform/`。首次交付为 M0 和 M1。当前 M0–M10 的 MVP 软件里程碑已完成，真机和外部服务验收另列。平台独立构建，不进入固件清单。
下文的 MOD 路径相对 `firmware/mods/my_companion/`，网关指其 `server/`。

## 现状与依据

- `mod.js` 的 `onContextCreated` 组装设备、时间、语音和手动检查。受控本地
  `configureDevice` 校验确认标记和 WSS 地址。`app/device-identity.js` 仅持有内存凭证，
  要求可信时间及外部 nonce 源。`app/device-bootstrap.js` 顺序检查网络、时间、凭证、
  WSS 和配置，校验设备 ID，结束即关连接。证据还见 MOD 的
  `docs/CODEBASE_DOC.md` 第 4.8 阶段及 `docs/REALTIME_PROTOCOL.md` 末节。
- `ai/realtime-protocol.js` 保留 v1 的 16 字节大端帧头、单声道 s16le PCM
  （输入 16 kHz、输出 24 kHz）。`ai/realtime-config.js` 默认限制控制消息 2048 字节。
  `ai/realtime-session.js` 第三次无效解析会失败，`ai/device-channel.js` 对非对应
  requestId 的配置或其它消息立即报协议错误。两者均须保持严格校验。
- `server/index.js` 加载环境和 TLS。`server/config.js` 解析
  `DEVICE_CREDENTIALS_JSON`，`server/auth.js` 中 DeviceAuth 接收记录，用 SHA-256
  和常量时间比较验证 X-Device-Id 和 Bearer。严格记录还在升级时校验
  X-Device-Nonce 与 X-Device-Issued-At（毫秒，允许偏差 30 秒），保留旧凭证格式。
  `server/server.js` 的 updateDevices 原子替换记录、保留 nonce、断开已撤销会话。
  `server/device-session.js` 处理配置与语音，`server/output-stream.js` 负责输出，
  `createProviderFactory` 按认证身份把指令和音色交给 `server/providers/apiyi/`。
- `firmware/host/modules/ui/manifest.json` 引入 Piu QR 模块，未引入 MC GIF。
  `docs/release-notes/v1.1.0.md` 提到激活链接。安装依赖后
  `firmware/node_modules/@moddable/typings/piu/QRCode.d.ts` 声明全局 QRCode 构造器、
  string 和 maxVersion。仓库未找到实例化样例，目标 SDK 可用版本范围及实际容量 UNKNOWN。
- `web/editor/face-assets.mjs` 定义 tech.stackchan.face v1、八种情绪、颜色、
  shape.eyes 与 shape.mouth。参见 `firmware/docs/0002-image-face.md` 和
  `firmware/host/modules/ui/components/face/parts/image/image-avatar-pack.ts` 的构建期图集。
  Host 直接加载此 JSON 的运行时接口 UNKNOWN，先按颜色和预设规划。
- `firmware/host/platforms/m5stackchan_cores3/{manifest.json,sd-card.ts}` 暴露列表、
  限长读取和 XS 版本查询，未见 SD 写入接口。Preference 小键值见
  `firmware/host/app/setup-mode.ts` 和 `firmware/host/modules/connectivity/preference-server.ts`。
  `web/src/features/preferences/preference-model.ts` 和
  `web/src/services/preferences/ble-preference-client.ts` 已有 Web Bluetooth Nordic UART
  偏好通路。设备安全存储能力、Flash 与 PSRAM 实际可用量 UNKNOWN，硬件均 NOT_TESTED。

## 与提示词不符之处

M10 复核确认现有部署使用 local 或外部 S3 兼容存储，未内置 MinIO。Node 网关独立运行，同机通过回环访问 API。H5 与管理台由 Compose 的 web profile 提供。当前 dev 已支持仅日志取码，沿用该限制，无需增加测试接口。下面保留初始基线差异。

1. “已联网”不足以进入配对。生产入口未安装 `app/trusted-time.js` 所需的证据验证器，
   普通 SNTP 仍返回 TIME_UNVERIFIED，默认也没有 nonce 源。M6 前须核实可信时间和
   随机源，不能跳过 TLS 校验或解除 AUDIO_DUPLEX_UNVERIFIED。
2. 配置探测不发送 session.start，语音 start 会连接上游。网关每设备同时只允许一条
   连接，重复返回 DEVICE_BUSY，且只接受 start 前一次 device.config.get。
   现有 start 没有双向能力确认。M6 需为无音频探测单独协商，确认对端支持后才发新消息，
   旧端无确认就走原流程，禁止无条件推送或并开第二条连接。
3. 当前 device.config 是固定子集。`ai/protocol.js` 的 validateDeviceConfig 只保留
   deviceId、persona.name 和 voiceChat、vision、emotionAnalysis 三个布尔开关。
   `app/companion.js` 管理抽屉、气泡并委托 `hardware/face.js` 调用 setEmotion，
   setColor 见 `firmware/docs/api.md`，MOD 当前未调用。完整配置和聊天持久化均待开发。
4. 根 `.gitignore` 的 PCB 规则忽略所有 XML，M1 需精确放行 Maven POM。
   固件根 npm test 已串联单测、模拟器和网关，网关依赖仍要在其目录单独安装。

## 技术决策与风险控制

- M1 采用 Java 21、Spring Boot 3、MyBatis-Plus、MySQL 8、Flyway 和 Redis。
  首个迁移建需求第 6 节全部表，邮箱码用 email_code 保存摘要和消费状态，Redis 用于限流。
  外部设备 ID 区分大小写，关联表用设备内部数字主键。单一 owner 由 device 行表示，
  配置按设备和版本唯一。身份按 provider 和 subject 唯一，同 union_id 跨渠道归并时
  需事务防并发。JSON 可先入库。M1 后按部署要求改用本地卷，S3 兼容存储可选。禁止写入明文凭证或预置账号。
- M2 分离管理端和用户端 JWT，短期访问、刷新可撤销。M4 默认 env，显式 platform
  才走内网 GET /internal/devices/{deviceId}/credentials，以独立服务令牌取短 TTL 的
  hash 缓存，避免上传明文。过期刷新失败拒绝鉴权，限制撤销窗口并复核活动连接。
  M7 按在线设备轮询版本，重连全量拉取，避免错过变更，控制轮询频率和抖动。
  提示词和音色在下次语音会话创建时生效，完整提示词留在服务器。
- M5 每台设备仅一条有效配对会话。随机令牌至少 128 位，六位码用安全随机数，
  短码采用带密钥摘要，处理活跃码碰撞。默认五分钟过期，用户与 IP 双限流，限制尝试，
  事务锁定设备并消费，写审计。设备 ID、MAC 都不能作证明。恢复出厂只清本地状态，
  服务端仅 owner 或管理员能解绑，解绑恢复默认配置。Preference 按明文泄露风险处理。
- M7 按 UTF-8 计完整信封、校验白名单和版本，拒绝达到 2048 字节的下发消息。
  M8 默认仅写文本，未绑定或关闭历史时丢弃，以用户与设备共同隔离，避免换主泄露。
  不记录令牌、完整提示词、聊天正文或含扫码令牌的 URL。图片、GIF 仅做 v2 预研。

## 里程碑、主要文件和测试

表内 API、管理端、H5、部署分别对应 `platform/{admin-api,admin-web,user-app,deploy}/`，
文档默认在 `docs/platform/`。下表为原计划及当前交付状态。每次 API 变更在其目录运行
`mvn -q -B verify`，前端各自运行 `npm ci && npm run build`，网关变更在其目录运行
`npm ci && npm test`。固件命令在 `firmware/` 用仓库脚本运行。

|阶段|状态|目标和主要文件|验证重点与风险|
|---|---|---|---|
|M0|已完成|现状核对和 PLAN.md|基线命令见下，检查文件引用与 git diff|
|M1|已完成|API 的 pom.xml、Dockerfile、src/main、src/test、db/migration/V1__*.sql，管理端与 H5 的 package*.json、vite.config.ts、src，部署的 docker-compose.yml、.env.example 和启动说明|JUnit 5 与 Testcontainers MySQL 验证迁移、约束、健康、错误和 OpenAPI，双端构建，Compose 启动复查后 down|
|M2|已完成|API 的 auth、security、identity 模块和测试，配置模板、SECURITY.md|模拟微信两场景和 SMTP，测 state 一次性与跳转、验证码时限、频控、JWT 撤销和 RBAC|
|M3|已完成|API 的 device、credential、audit，管理端 src/views/devices，API.md|测导入冲突、仅一次展示、轮换窗口、吊销、越权与审计脱敏|
|M4|已完成|网关 config.js、server.js、auth.js、device-registry.js、tests，API 的 internal 和 presence，ARCHITECTURE.md|测 env 回归、platform 缓存失效、重放、在线上下线及旧客户端|
|M5|已完成|API 的 pairing、binding、audit，H5 的 src/views/Bind.vue，网关 device-session.js，PAIRING.md|测过期、重复、限流、竞态、强制解绑、IDOR 与默认配置恢复|
|M6|已完成|MOD 的 mod.js、manifest.json、app/device-*.js、ai/device-channel.js、ai/realtime-*.js、绑定视图、simulator/tests，网关会话，DEVICE_PROTOCOL_EXT.md|新旧两向模拟、无能力静默、错误消息拒绝，npm test 和 MOD 构建，二维码与持久化 NOT_TESTED|
|M7|已完成|API 的 config、persona，网关 config.js、device-session.js，MOD 的 ai/protocol.js、app/companion.js、hardware/face.js|测版本冲突、多字节边界、离线重拉、无能力不推送、下次会话参数|
|M8|已完成|API 的 asset、chat，H5 的 src/views/Face.vue、Chats.vue，网关转写处理，ASSET_PIPELINE_SPIKE.md|测 JSON schema、预览与回退、跨用户隔离、关闭存储、删除和清空|
|M9|已完成|两端 src/router、src/views、src/stores、Dockerfile，部署 nginx 配置，docs/admin-platform.md|双端构建，微信和普通浏览器回跳、移动端布局、管理权限与深链接刷新|
|M10|已完成|部署配置、platform 下模拟设备脚本、RUNBOOK.md、SECURITY.md、API.md、真机清单|WSS 模拟签发至扫码确认和配置，复测旧协议、日志脱敏、内网边界、备份恢复|

## M0 实测基线与回滚

- Node 24、npm 11，分别在固件根和网关执行 `npm ci --no-audit --no-fund`。
  固件 `npm test` 通过 404 单测、149 模拟器、65 网关，共 618，失败和跳过均为 0。
  网关单独 `npm test` 通过 65，未重复计入。
- 额外基线检查存在旧问题。`npm run check:architecture` 通过 78/79，样例目录规则
  不接受 `mods/my_companion/manifest.json`。`npm exec -- tsc --noEmit --project tsconfig.json`
  返回 1557 条 TS 诊断，包括测试缺少 Node 类型。M0 不调整固件或放宽检查。
- 固件构建 NOT_TESTED。尝试 `npm run build` 缺 MODDABLE，
  `npm run mod:build -- mods/my_companion/manifest.json` 缺 mcrun，
  `npm run check:manifest` 六项缺 mcconfig。须在已配置 Moddable 和 ESP-IDF 的环境复测。
- CoreS3 全部 NOT_TESTED。后续人工核对板型与内存，受控写入凭证并断电重启，
  校验无凭证提示、可信时间、Wi-Fi 和 WSS，检查 320×240 屏幕扫码、输码、过期刷新、
  确认绑定、变更音量和颜色、断网重连追赶版本、解绑返回绑定页。再验证本地重置不解除
  服务端所有权、丢失设备吊销和旧版语音回归，反复切页与通话观察堆、PSRAM 和音频。
- M0 可单独回退文档提交。M1 回退前停 Compose 并备份数据卷，再回退平台提交，
  不删除持久卷。两阶段无需切换网关、重刷设备或变更现有部署。

## M2 实施补充

沿用 V1 的 email_code 和 RBAC 表。V2 增加 auth_session，以原子更新刷新标识阻止重放，
退出删除会话。identity_lock 单行锁用于串行创建跨渠道登录身份，避免首次并发登录产生重复用户。
此方案适合当前单实例体量，后续可按 unionid 分片。H5 本阶段仅实现登录、回跳及退出。

## M3 实施补充

V3 为 device_credential 增加可空 rotated_at。交接期内旧凭证仍可认证，
以该列识别已经轮换的凭证，防止重复轮换。沿用 V1 的外键保留凭证历史。
网关 server/auth.js 限制每台设备最多 4 份凭证，M3 在设备行锁内执行同一限制。
M4 以前不切换鉴权来源。管理台登录及设备页面提前在 M3 交付。

## M4 实施补充

沿用 GET 凭证摘要方案。沿用 DeviceAuth 校验 HTTP 和升级请求，缓存到期时复核活动
连接，平台故障时拒绝过期缓存。V4 增加 device.online_until，以租约表示在线，避免网关
异常退出留下永久在线记录。测试覆盖服务令牌隔离、吊销、重放、缓存边界及上下线。

## M5 实施补充

V5 插入 sys_param 的 pairing.ttlSeconds。签发时以该参数行串行分配短码，防止并发
碰撞，在设备行锁内替换会话。确认前通过摘要查找候选，再按设备、会话顺序加锁复查，
与解绑、签发共用设备锁。短码未命中时没有目标会话可计数，所有请求仍按账号和 IP 限流。
配对状态走独立轮询，配置推送留在 M7。H5 沿用现有登录，增加绑定、已绑定设备列表与解绑入口。
验证包括 MySQL 并发、Redis 限流、协议门控、登录回跳和双端构建。

## M6、M7 实施补充与核对差异

- M6 保留旧配置探测，新增无音频配对模式，互斥复用同一设备身份。宿主已有
  ui.application、ActionButton 和 QRCode，设备身份及 WSS 端点写入一条 Preference。
  本地 adapter 必须在开机后重新提供可信时间证据和 nonce 来源，详见 [配对说明](PAIRING.md)。
- M7 的 Flyway V6 在 device 增加 config_version、max_control_bytes。解绑删除历史配置，
  保留递增版本，避免同一设备再次绑定时旧版本重新有效。记录最后一次协商的上限，
  未上报用 2048。沿用 device_config 唯一约束，保存全量快照。当前角色属于这台设备，
  暂不共享模板。昵称随配置事务同步到 device，音色选择源为 DEVICE_VOICES。
- 两种能力都具备时共用一次配置轮询读取绑定状态，避免先后读取两个接口导致状态不一致。
  仅配对能力沿用原轮询。平台模式在每个语音会话创建 Provider 前拉取一次配置。
  推送走独立的 device.config.push，旧 device.config.get 和音频帧不变。
- 核对差异补充：公开 audio 能力的 setVolume 仅属于 webRadio。实时语音实际使用
  hardware/audio-output.js 的 AudioOut.Volume，调整在下一片 PCM 生效。
  宿主 face-state.ts、runtime-ui.ts 支持 setColor、setEmotion，未找到直接加载
  tech.stackchan.face 的公开运行时接口，M7 仅声明预设与颜色支持，不声明 face.json.v1。

## M8 实施补充

- 复用现有 asset、chat_message。V7 增设审核权限、索引及两条系统预设。设备仅复制表情参数，故不建立 device_asset 引用，删除资产不会破坏已保存版本。共用 platform/shared 编辑器直接调用 web/editor/face-assets.mjs。设备无运行时几何加载入口，详见 [API](API.md) 与 [v2 预研](ASSET_PIPELINE_SPIKE.md)。
- 核对差异补充：上游转写可能晚于回复结束，原 provider 未在转写事件中透传 itemId。M8 补齐关联并限制等待。内部配置增加绑定历史序号，避免旧会话把文本写给新主人。网关默认 env，不改设备消息。管理员无聊天正文权限。
- 回滚先停聊天写入，回退网关与静态资源。回退到 M7 API 前备份数据库，从 device_config.config_json 移除 chatHistory（M7 严格拒绝未知字段），保留偏好备份，恢复 M8 时先恢复偏好再开启写入。Flyway 使用升级前备份或兼容 V7 迁移的回滚包。
- CoreS3 与真实上游 NOT_TESTED。手动扫码绑定后新建语音会话，核对文字、关闭保存、删除及换绑隔离。切换表情验证情绪和双色，检查音量、断网重连、解绑回到配对页、屏幕显示和长时间堆内存变化。
- M8 验证通过。admin-api 的 `mvn -q -B verify` 47 项，MySQL 8.4 和 Redis 7.4 使用 Testcontainers。网关目录 `npm test` 77 项，firmware 的 `npm test` 404 + 161 + 77 项（含网关）。两端 `npm run build` 成功。Chrome 360px 模拟 API 验证了表情创建与应用、聊天查看与删除。

## M9 实施补充

- 核对差异补充：M5 已有邮箱、按 UA 选择的微信登录、加密暂存扫码令牌和绑定流程，M7 已有配置编辑器。M9 延续现有 H5 路径处理与内存会话，新增设备详情、模板选择与个人模板、移动端布局和表情眼睑预览。管理台以 Vue Router 和 Pinia 权限组织设备、用户、绑定、角色、表情、审计和参数页。
- V8 增加管理权限和初始角色模板。系统参数只允许修改已有运行时消费者的 pairing.ttlSeconds。封禁撤销 APP 会话，解绑按现有流程清理设备配置。前端复用一个多阶段镜像定义，部署、人工验证与回滚见 [管理台与 H5 部署](../admin-platform.md)。
- admin-api 的 `mvn -q -B verify` 通过 52 项，两个前端的 `npm run build` 通过。两端均无既有前端测试框架。默认 Compose 配置校验和镜像构建成功，本机默认网桥下 API 无法连接 MySQL 和 Redis。使用 compose.local.yml 后 5 个容器健康，Chrome 以 1280px 管理台及 360px H5 联调真实本地 API。验证了注册、开发邮箱码、绑定链接、模板、配置、表情、聊天单删与清空、审核、参数、强制解绑、封禁与审计。配对请求和聊天写入由脚本直接调用内网接口。另以 320px 和 414px 模拟微信两种 UA 和授权回跳，未访问真实微信。
- NOT_TESTED 包括真实邮件和微信授权、公网部署、生产 TLS、真实上游和 CoreS3。硬件验证沿用 M8 步骤。

## M10 执行计划

1. 复查设备、凭证、模板、资产、聊天的归属条件和登录、配对限流。补充跨设备删除、CORS 与代理边界回归。限制日志字段，检查忽略规则及本地所有 Git 引用。
2. 用独立 Compose 项目、动态回环端口、临时 TLS 证书和仅 dev 的日志取码跑通两端 nginx、API、MySQL、Redis 与真实网关。只替换付费语音上游，验证 WSS 配对、推送、模拟 PCM 与转写、删除、解绑及无 features 的 v1 会话。
3. 整理中文入口、部署样例、安全和运维清单。重跑构建、测试和密钥扫描，记录实际结果与 NOT_TESTED，按 M10 单独提交。

## M10 验收结果

- `platform/admin-api` 的 `mvn -q -B verify` 通过 56 项，失败、错误、跳过均为 0。MySQL 8.4、Redis 7.4 使用 Testcontainers。新增跨设备删除隔离、CORS 和转发头限流回归。
- `platform/admin-web` 和 `platform/user-app` 各运行 `npm ci --no-audit --no-fund`、`npm run build` 成功。网关目录同样安装依赖后 `npm test` 通过 78 项。固件目录 `npm test` 通过 404 单测、161 模拟器、78 网关，共 643 项，失败与跳过均为 0。网关在两处重复运行，未重复计入总数。
- 根目录 `platform/e2e/run.sh` 实测 2/2。Compose 使用本地网络覆盖，临时证书校验通过。错误设备凭证返回 401。模拟设备经 WSS 配对、登录、绑定、收配置、重连、双向 PCM、网关写转写、查看、单删、清空和解绑，验证越权、默认值恢复及日志脱敏。旧设备省略 features，经过绑定、改配置和解绑，完成 3 轮模拟音频、2 次心跳，未接收扩展消息或断线。未调用真实语音上游。
- 使用 nginx:alpine、临时证书执行 `nginx -t`，另用本机回环临时端口验证 12 项 HTTPS 路由，包括三个域名各两项内网拒绝。临时栈使用 `mysqldump` 备份，导入同一 MySQL 实例的新空库，迁移、设备、凭证、审计、用户、聊天 6 项计数一致。密钥检查范围与命中说明见[安全复查](SECURITY.md#m10-安全复查)。
- 固件目录 `npm run build` 缺 MODDABLE，`npm run mod:build -- mods/my_companion/manifest.json` 缺 mcrun，未生成板端验收产物。`npm exec -- tsc --noEmit --project tsconfig.json` 未通过，1591 条诊断。对照 M9 同依赖副本，归一化路径与行列后诊断一致，包括 Node 类型和 MOD 模块解析。本轮未修改板端代码或工具链。
- **NOT_TESTED** CoreS3 的屏幕、扫码、持久化、Wi-Fi、音频、内存、实际 WSS，真实微信、SMTP、APIYi、外部对象存储、腾讯云与生产 TLS、整站灾备恢复。E2E 以 API 请求模拟网页操作，WSS 直连本地网关。人工步骤和回滚见[运维手册](RUNBOOK.md)。M10 无数据库迁移，不改变默认 env 模式与 v1 实时协议。
