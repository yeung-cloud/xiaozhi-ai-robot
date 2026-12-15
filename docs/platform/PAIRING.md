# M5 设备绑定

每台小智只有一个所有者。设备凭证证明设备身份，短期配对凭据证明用户能接触当前设备。
知道 deviceId、MAC 或序列号不能绑定或解绑。M5 交付平台、H5 和网关。设备显示和凭证
持久化属于 M6，配置下发属于 M7。

## 启用

1. 按 [平台启动说明](../../platform/README.md) 准备 MySQL、Redis 和认证服务。
   按 [网关说明](ARCHITECTURE.md) 配置 platform 模式和独立的 PLATFORM_INTERNAL_TOKEN。
2. 给 admin-api 配置 APP_DOMAIN（H5 主机名，例如 app.example.org，不含协议、路径）
   和独立 PAIRING_SECRET（建议用 openssl rand -hex 32 另行生成，至少 32 字符）。
   留空时配对不可用，轮换密钥会使旧配对凭据失效。所有 API 实例须用相同的密钥。
3. H5 的 /bind 和微信回调路径须由同源 HTTPS 站点返回 index.html。只转发公开的
   /api/ 路由。代理访问日志不要记录查询串、认证头或请求响应体。H5 设置 no-referrer，
   读取 t 后从地址栏移除。若入口与 API 判断的来源不同，设置 CORS_ORIGINS 为实际可信来源，
   本机 Vite 调试例如 http://127.0.0.1:5179。禁止通配。
4. 在管理台注册设备并签发凭证。通过受控方式交给模拟设备，使用
   [配对协议](DEVICE_PROTOCOL_EXT.md) 请求二维码。不要在日志或工单中粘贴二维码链接。

## 流程与接口

|调用者|接口|说明|
|---|---|---|
|网关|POST /internal/devices/{deviceId}/pairing-sessions|外部 ID 来自已鉴权连接。仅未绑定、未禁用设备可签发。返回 qrUrl、shortCode 字符串和 expiresAt 毫秒|
|网关|GET /internal/devices/{deviceId}/binding|只含 status。用于通知和重连校准|
|用户|POST /api/app/pairing/resolve|只提交 token 或 shortCode 之一。返回 model、suffix（设备 ID 末四位）和 status|
|用户|POST /api/app/pairing/confirm|用户核对设备后用同一凭据确认，返回已绑定状态|
|用户|GET /api/app/devices?page=1&size=20|仅当前用户的设备，size 最多 100|
|用户|DELETE /api/app/devices/{deviceId}/binding|仅所有者可解除，越权与不存在都返回 404|
|管理员|POST /api/admin/devices/{id}/force-unbind|管理台详情使用内部数字主键，要求管理员 JWT 和 device:write 权限|

用户请求带 APP access JWT。扫码打开 `https://<APP_DOMAIN>/bind?t=<token>`，
未登录先登录。邮箱流程在内存保留 t。微信跳转只传 /bind，浏览器在当前标签页
sessionStorage 暂存 AES-GCM 密文，使用一次性 OAuth state 作为密钥。服务端验证
state、浏览器 cookie 并消费后，回调页面读取并清除密文。state 有效期五分钟。
这仅用于避免在存储中留下明文，不能防御同源恶意脚本。整页刷新、标签页变化、
Web Crypto 或存储不可用时可手输六位码，保留前导零。登录后只预览，用户明确点击才能绑定。

## 时限、失败与并发

- SecureRandom 生成 32 字节令牌（无填充 Base64URL）和均匀六位数字。
  服务端分别以 token: 和 code: 前缀计算 HMAC-SHA256，只持久化摘要。
  摘要索引定位候选后用 MessageDigest.isEqual 复核。签发时锁设备及 sys_param 参数行，
  串行检查短码碰撞，最多重新抽取 20 次。已替换、已消费码也保留到原定到期时间。
  该锁适合当前单网关规模，需监控高并发下签发延迟。
- Flyway V5 初始化 sys_param 的 pairing.ttlSeconds（JSON 整数，默认 300，允许 1–3600）。
  修改只影响新会话。新会话在同一事务中使同设备旧会话失效。过期或失效返回
  PAIRING_INVALID。已绑定返回 409 DEVICE_BOUND，不披露所有者。
- Redis 限制每台设备每分钟签发 10 次。resolve 和 confirm 合并计数，
  合法格式的六位码每用户及每 IP 各 5 次/10 分钟，长令牌各 30 次/10 分钟。
  直接取请求对端 IP，不信任客户端提交的转发头。共用反代时可能共用 IP 配额，
  上线前需正确配置只信任已知代理的来源地址还原。
- 猜错的短码无法定位会话，只扣账号和 IP 配额。命中有效短码的解析与确认均增加
  attempts。第 5 次可以完成确认，若仍只是解析，则提交作废记录，返回 429
  PAIRING_EXHAUSTED，此后二维码也失效。限流返回 429 RATE_LIMITED。
- 确认先按摘要定位候选，再依次锁设备、会话并复查有效性。带条件消费、设置唯一
  owner、写 device_binding_history 和 audit_log 在同一事务。后到请求不能抢占。
  解绑同步清除昵称、设备资产关联与配置，保留审计、绑定历史、设备凭证和禁用状态。
  配置为空代表默认值。设备恢复出厂仅清除本地状态，服务端所有权仍需原用户或管理员解除。
  设备丢失时另行吊销其凭证。

## 验证与回滚

- M5 在 admin-api 运行 `mvn -q -B verify`，MySQL 8.4 和 Redis 7.4 Testcontainers
  在内共 36 项通过。配对专项 6 项含过期、替换、双重限流、尝试耗尽、越权、
  只读管理员拒绝、解绑后重放及两个账号同时用不同证明抢绑（一笔成功、一笔 409）。
- 在 admin-web 和 user-app 各运行 `npm run build` 成功。网关 `npm test` 71 项通过。
  本机使用临时测试证书、WSS 模拟设备、dev 邮箱码、本地 API 与 Chromium 375px 视口，
  打开二维码链接对应路径，登录核对并绑定，用户解绑，输码重新绑定，调用管理端强制解绑，
  两轮均收到 BOUND 和 UNBOUND。另以模拟授权响应检查 mp 和 open 回跳。
- **NOT_TESTED** 真实微信、SMTP、生产代理、CoreS3 屏幕扫码、持久化、Wi-Fi、音频及内存。
  人工验证时在两类浏览器分别扫码登录、输错与刷新、双账号确认、解绑和强制解绑。
  待 M6 真机显示完成，检查倒计时、离线后重连、解绑返回配对页、断电重启和恢复出厂，
  反复开关页面及通话观察堆与 PSRAM。M7 再检查解绑恢复默认配置及配置推送。
- 回滚先暂停签发与写入、备份数据库，停用 H5 绑定入口和网关扩展，回退到 M4。
  保留绑定和审计数据，迁移版本必须与运行代码匹配。回滚前作废尚未消费的配对会话，
  不得通过还原旧快照复活已吊销设备凭证。
