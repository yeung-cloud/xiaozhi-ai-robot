# WSS v1 配对扩展（M5）

沿用 [实时协议](../../firmware/mods/my_companion/docs/REALTIME_PROTOCOL.md) 的认证头、
严格 nonce、sessionId、心跳和音频帧。默认 env 无配对后端。旧版
device.config.get 仍仅限 session.start 前一次，不会触发新消息。

## 协商

设备须先完成 WSS 鉴权。以下为无音频模式的请求示意。

```json
{"type":"session.start","version":1,"deviceId":"unit-1","requestId":"s1","features":["pairing.v1"],"mode":"pairing","maxControlBytes":2048}
```

- features 必须是含精确字符串 pairing.v1 的数组。只有平台模式且声明能力的连接才
  会在 session.ready.features 中收到 pairing.v1。未声明者不轮询、不下发配对消息。
  声明了能力但服务端没有确认时，客户端必须停止配对流程，按旧协议运行。
  旧网关可能把 start 当作普通语音握手，新设备此时关闭探测连接，不发送请求或音频。
- mode=pairing 与能力声明一起使用，网关不创建 Provider，保留 ready 的原音频描述
  以兼容 v1 格式，禁止在此通道发送音频。省略 mode 即普通语音会话，也能协商配对。
  session.start 可带 modVersion。每设备仍只允许一个连接。
- 协商的配对字节上限取设备声明值和 2048 的较小值，缺省 2048，声明小于 512 或
  非整数不启用。完整请求和响应按 UTF-8 编码后必须严格小于上限。底层 WS 仍限制 4096 字节。

## 请求和结果

ready 确认后发送，sessionId 使用服务端本连接实际值，requestId 为 1–64 位 ASCII
字母、数字、下划线或连字符。同一时刻最多一个请求。网关只使用连接认证的设备 ID。

```json
{"type":"device.pairing.request","sessionId":"session-1","requestId":"bind-1"}
```

网关向 [内部 API](PAIRING.md) 请求新会话，不自动重试。下例字段为占位符。

```json
{"type":"device.pairing.result","sessionId":"session-1","requestId":"bind-1","status":"PENDING","qrUrl":"https://app.example.org/bind?t=<token>","shortCode":"<six digits>","expiresAt":1800000000000}
{"type":"device.pairing.result","sessionId":"session-1","requestId":"bind-1","status":"BOUND"}
{"type":"device.pairing.result","sessionId":"session-1","status":"UNBOUND"}
```

- PENDING 仅下发 HTTPS 链接、六位数字字符串和 Unix 毫秒过期时刻。用新 requestId
  刷新会替换旧会话。到期隐藏凭据，不能靠本地显示判断归属。
- 网关在 ready 后立即查询绑定状态，此后每次读取完成两秒后再次查询。初始已绑定或
  禁用、后续状态变化才发通知。BOUND 可关联在途配对，独立状态通知可无 requestId。
  UNBOUND 表示所有者或管理员解绑。DISABLED 表示设备停用，凭证复核也会关闭连接。
  轮询反映最新状态，间隔内多次变化可能合并。读失败不推测状态，重连重新查询。
- ERROR 只允许固定 code，包括 INVALID_REQUEST、PAIRING_BUSY、PAIRING_UNAVAILABLE
  和 MESSAGE_TOO_LARGE。无有效 requestId 时错误可不带该字段。不透传上游错误、
  用户身份或其他响应字段。旧 sessionId 不可复用，关闭后停止轮询并忽略迟到结果。
- M5 未改设备端解析器。M6 需仅在协商成功后处理本会话消息并保持未知消息严格校验。
  绑定后的配置同步属于 M7，需要另行协商，pairing.v1 不授权配置推送。

## 验证边界

网关测试覆盖未声明时静默、设备 ID 冒用无效、无音频协商、绑定与解绑通知、
畸形载荷和多字节超限。固件目录 `npm test` 包含桌面回归，真机步骤和回滚见
[配对说明](PAIRING.md)。CoreS3 全部 NOT_TESTED。本机尝试 `npm run build`
缺 MODDABLE，`npm run mod:build -- mods/my_companion/manifest.json` 缺 mcrun。
`npm exec -- tsc --noEmit --project tsconfig.json` 仍有 1554 条诊断，包括网关 Node
类型与宿主既有类型问题。本次未改固件工具链和类型配置。

## M6 客户端

独立 openDeviceChannel 的 pairing 模式在 WSS 打开后发送上述 start，确认后自动请求。
握手和请求分别设超时，空闲连接用 ping/pong，断网清码，恢复重新协商。只接受本连接的
ready、pong、error 及已确认的配对结果，未知类型、超限、错误关联立即关闭。原 setup
模式仍只接收对应的 device.config。进入 Setup CHECK 或显式语音前暂停配对通道，结束后重建。
语音仅在注册回调时声明能力，只接收无请求的状态通知，保留原连续三次非法消息断开策略。
设备接入、安全限制和手工验收见 [M6 说明](PAIRING.md#m6-设备接入与风险)。

## M7 配置同步

session.start 的 features 可声明 `config.push.v1`，与 `pairing.v1` 分开确认。
仅 platform 模式且具备此能力、字节预算有效时，ready 的 features 才回显。
旧固件、未声明或只声明配对的设备收不到新配置消息。env 仍是默认鉴权模式，
不访问平台。新 MOD 连接旧网关时，语音会话继续 v1，独立探测未获确认即关闭。

```json
{"type":"device.config.push","sessionId":"session-1","version":3,"config":{"audio":{"volume":45},"face":{"preset":"HAPPY","colors":{"primary":"#ffffff","secondary":"#000000"}}}}
```

- 在原控制帧内发送，整帧 UTF-8 长度严格小于双方上限的较小值。设备上限缺省
  2048，非整数或低于 512 不协商。网关在协商及在线上报时同步到平台。
  设备严格校验类型、字段、范围、当前会话和协商结果，同一会话忽略重复及较低版本。
- 采用轮询以复用现有内部鉴权和绑定状态读取，避免依赖额外订阅及消息补发。
  ready 后立即读取，此后每次读取结束后等待 2–2.25 秒，单连接不重叠。
  首次、版本增加、绑定状态变化时发送，双能力会话先通知绑定结果再推配置。
  签发配对码期间丢弃交错的读取，下次轮询重新校准。禁用设备不推送。
  轮询异常保留当前设置，下次重试。断线清理定时器，重连重新获取全量。
  未实现设备应用 ACK，H5 保存成功表示平台已持久化。
- platform 模式下所有语音会话（含旧固件）在首次创建 Provider 前从内部 API
  获取最新配置。角色名、语言、提示词和问候构成 instructions，voiceId 控制音色。
  **下次语音会话生效**，当前会话及其创建重试不换参数。未绑定或读取失败使用网关
  原有参数，鉴权失败仍拒绝。设备上报的身份提示不能覆盖平台配置。设备只收音量、
  预设与两种颜色，提示词不进入下行帧或日志。语音音量按 0–100 映射到 AudioOut
  的 0–256，在下一片 PCM 入队前设置，未启动语音时仅保留数值，不启动硬件。
  表情调用 setColor 和 setEmotion，交互临时表情结束后恢复待机预设。

### 验证和回滚

- admin-api 的 `mvn -q -B verify` 使用 MySQL 8.4、Redis 7.4 Testcontainers，
  42 项通过。包括配置读写越权、解绑清除、并发版本冲突、嵌套白名单、512 字节等号、
  2048 字节默认上限及 OpenAPI。admin-web 和 user-app 的 `npm run build` 均通过。
- 在 firmware/mods/my_companion/server 单独执行 `npm test`，75 项通过。firmware 下
  `npm test` 通过 404 单测、161 模拟器和同一组 75 网关测试，共 640 项，失败和跳过均为 0。
  `npm exec -- tsc --noEmit --project tsconfig.json` 未通过，1579 条诊断，含既有问题、
  MOD 别名和新旧测试的 Node 类型问题。宿主与 MOD 构建仍分别缺 MODDABLE 和 mcrun。
- 本机用临时证书、开发邮箱验证码、实际平台凭证和 WSS 模拟设备，Chromium 375×812
  从扫码链接路径登录、确认、编辑昵称和配置。设备收到静音、HAPPY 和主色变更，
  用户解绑后收到 UNBOUND、音量 50 和 NEUTRAL。测试使用本地 API 转发，未调用付费模型。
- **NOT_TESTED** CoreS3 与 Piu 渲染、NVS、Wi-Fi、板上 WSS、内存、实际音频、
  真实 APIYi、微信、SMTP 及生产代理。先完成 [配对人工步骤](PAIRING.md)，
  分别在微信与普通浏览器修改颜色和八个预设，观察待机与交互后恢复。断网期间连改
  两次，重连核对最新版本，强制解绑后检查默认值。确认可信时间、音频双工和独占条件后，
  用低音量检查静音、播放中变更和新会话音色、提示词，持续观察堆与 PSRAM。
- 回滚先停写并备份数据库，撤下 H5 编辑入口，回退网关、MOD 到 M6。
  API 可保留 V6 并停用配置入口。若必须回退 API，保持 Flyway 记录与部署版本匹配，
  迁移前先另存版本数据，禁止通过回滚恢复已解绑设备的配置或已吊销凭证。
