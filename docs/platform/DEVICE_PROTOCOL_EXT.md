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
