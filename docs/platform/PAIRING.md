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

## M6 设备接入与风险

- 使用受控本地 adapter 在 onContextCreated 后调用 MOD 导出的
  `configureDevice({url,credentials:{deviceId,token,notBefore,expiresAt}},{confirmed:true})`。
  地址用完整 wss 路径，不带查询串，时间用 Unix 毫秒。只保存这些字段，成功写入
  Preference 的 companion/device 后读回核对。重启校验同一记录，缺失或损坏显示
  No credentials，引导本地配置。不要经 BLE 偏好服务传入，原服务会 trace 输入。
- 按 **Flash 明文** 处理，其他本地代码或物理接触者可能读出。JS 字符串和 Flash 删除
  均不保证安全擦除。设备丢失、转让、写入或删除异常时在平台吊销旧凭证。
  不持久化配对码、二维码、绑定判断或时间证明。抽屉 Factory reset 后再按 Erase
  才停止连接并删除本 MOD 凭证，保留宿主 Wi-Fi，不调用解绑 API。已发配对码仍受平台
  时限约束。必须由 owner 或管理员在平台解除绑定，重配同一设备也不能抢占。
- 每次开机由可信本地代码调用 `configureDeviceRuntime({verifyEvidence,proof,nonce})`，
  身份验证器须验证来源、签名及新鲜度。proof 包含 unixMs 和 validForMs（最多一小时），
  按期补充新证明。nonce 函数每次提供独立安全随机串。二者均不可由网络消息注册。
  本仓库没有板级证明签发器或已验证的安全随机源，实际可用性 UNKNOWN。缺证据拒绝
  WSS，普通 SNTP 不解除门控，禁止用恒真函数代替。语音双工和独占音频门控保持。
- 320×240 视图使用 runtime-context.ts 的 ui.application 和宿主 ui-controls、ui-theme，
  英文标签沿用已有字体。参考 [Piu QRCode](https://github.com/Moddable-OpenSource/moddable/blob/public/modules/piu/MC/qrcode/piuQRCode.c)
  和 [M 级编码器](https://github.com/Moddable-OpenSource/moddable/blob/public/modules/data/qrcode/qrcode.c)，
  ASCII 链接按字节容量选择最小 maxVersion。倒计时仅改文字，离页卸载二维码。
  Preference 调用示例见 host/modules/preferences/__tests__/wasm-preference-xs。

### M6 验证与回滚

在 firmware 执行 `npm test`，404 单测、156 模拟器、71 网关通过。
`npm exec -- tsc --noEmit --project tsconfig.json` 未通过，有 1575 条诊断，
包括既有类型问题及 MOD 清单别名、Node 测试类型解析问题。
以下全部 **NOT_TESTED**，需人工完成。

1. 安装 SDK、ESP-IDF，重跑 `npm run build` 和
   `npm run mod:build -- mods/my_companion/manifest.json`，本机分别缺 MODDABLE 和 mcrun。
   刷入 CoreS3，空记录启动、配置、断电重启，检查无明文日志及时间和 nonce 缺失时拒绝连接。
2. 接入真实可信时间、nonce 和受信证书网关，验证自动弹页、抽屉 Pair device 重开、
   首零短码、扫码可读、倒计时清码、Refresh 换码及旧码失效。绑定后应短暂显示 Paired
   并自动返回，断 Wi-Fi 后恢复，再分别执行用户解绑、管理员强制解绑，核对自动重现新码。
3. 取消及确认本地重置各一次，重启检查记录与平台 owner。反复开关、超时、重连，
   观察屏幕触摸、堆、PSRAM、Flash 和音频占用。回滚先删除本地记录并吊销凭证，再换回 M5 MOD。
