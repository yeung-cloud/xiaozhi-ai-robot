# 网关与平台的信任边界（M4）

默认 `DEVICE_REGISTRY_MODE=env`。继续用进程环境 `DEVICE_CREDENTIALS_JSON`，
支持旧记录、严格 nonce 记录及进程内 updateDevices。此模式不请求平台、不上报在线状态。
Node 不自动加载 .env，可按 server/.env.example 配置进程环境。

切换到 `platform` 时先迁移 admin-api，在两个服务中注入相同的独立
`PLATFORM_INTERNAL_TOKEN`（例如用 openssl rand -hex 32 单独生成，勿复用 JWT_SECRET）。
API 留空则拒绝所有内部访问。网关还需设置 `PLATFORM_BASE_URL` 为 HTTPS origin
（不带路径或末尾斜线），同机允许 http://127.0.0.1:8080。外部设备使用 WSS。
Compose 仅发布回环端口，反向代理只转发所需 /api/ 路由，禁止代理 /internal/ 或公开接口文档。

## 鉴权和可用性

- 内部请求用 Authorization Bearer 服务令牌，独立 Spring Security 过滤链比较固定长度
  SHA-256 摘要。GET /internal/devices/{deviceId}/credentials 仅返回 deviceId、
  requireNonce=true 和当前有效的 credentials（tokenHash 小写十六进制，notBefore、
  expiresAt 为 Unix 毫秒）。禁用、无有效凭证、未知设备均返回 404。避免传输设备明文，
  代价是需信任网关保护摘要和服务令牌。禁止在代理记录请求头或响应体。
- HTTP 和 WS 均在网关验证。WS 复用 v1 严格 nonce、时间窗、单连接和速率限制。
  单进程最多缓存 1000 台，按设备合并并发读取，10 秒有效，刷新保留 nonce。
  缓存届满后必须重新读取，平台超时（2 秒）、响应异常或鉴权失败均拒绝接入，
  不回退到 env。活动会话在到期前按缓存期限复核，撤销或复核失败就断开。
  吊销存在缓存和网络延迟，已知凭证到期有独立定时器。设备与网关均需准确时钟。
- WS 接入、每次复核和关闭时按设备顺序 POST /internal/devices/{deviceId}/presence，
  包括 online、套接字 ip 和可选的 session.start.modVersion。失败只记固定事件，
  下次上报纠正状态。管理端 online 由 45 秒租约计算，lastSeenAt 包括最后下线时刻。
  本阶段按单网关部署，跨进程 nonce 去重、连接互斥和租约协调尚未实现。

## 验证与回滚

在 admin-api 运行 `mvn -q -B verify`，网关运行 `npm test`，两端各运行
`npm run build`。M4 实测 30 项 Java、68 项网关测试通过，两端构建成功。
CoreS3、实际 WSS 和上游语音 NOT_TESTED。按 PLAN.md 的人工步骤比较旧配置探测与通话，
再用平台凭证连接、断网恢复、吊销，观察在线状态与断连。回滚先恢复原 env 凭证配置
并重启网关，再回退服务代码。保留 V4 可空列和 Flyway 记录，回退 API 前备份数据库，
如旧版不能校验新迁移则使用迁移前备份。
