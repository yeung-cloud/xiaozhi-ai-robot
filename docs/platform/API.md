# 平台 HTTP API

本地 OpenAPI 位于 `/v3/api-docs`。请求正文使用 JSON，受保护接口携带
`Authorization: Bearer <accessToken>`。错误返回 `{code,message}`。参数错误为 400，
会话无效为 401，权限不足为 403，频控为 429。登录与刷新均返回
`{accessToken,refreshToken,expiresIn}`，expiresIn 单位为秒。

|方法和路径|说明|
|---|---|
|POST /api/admin/auth/login|username、password|
|GET /api/admin/me|管理员 id、username、permissions|
|POST /api/app/auth/email/send-code|email，成功无正文|
|POST /api/app/auth/email/login|email、code（6 位字符串）|
|GET /api/app/auth/wechat/options|返回 mp、open 可用标志|
|GET /api/app/auth/wechat/authorize-url|scene 选 mp 或 open，redirect 为编码后的站内路径和查询串，返回 url 并设置浏览器 cookie|
|GET /api/app/auth/wechat/callback|H5 同源携带 cookie 和微信返回的 code、state，返回 tokens 和原 redirect。未配置渠道报 WECHAT_NOT_CONFIGURED，失效报 INVALID_STATE|
|GET /api/app/me|用户 id、email、nickname、avatarUrl|
|POST /api/{admin或app}/auth/refresh|仅提交 refreshToken，成功后替换两枚令牌|
|POST /api/{admin或app}/auth/logout|使用当前 access，撤销整个会话，成功无正文|

## M3 设备管理

以下路径相对 `/api/admin/devices`。路径中的 id 是设备数字主键，cid 是凭证数字主键。
外部 deviceId 区分大小写，允许 1–64 个英数、下划线或连字符。列表返回
`{items,total,page,size}`，page 从 1 开始，size 默认 20，最大 100。

|方法及相对路径|权限|请求及响应|
|---|---|---|
|GET 根路径|device:read|可按 q 搜索 ID、序列号或型号，status 可选 UNBOUND、BOUND、DISABLED，返回分页设备|
|POST 根路径|device:write|提交 deviceId、model（1–64 字符）和可选 serialNo（最多 128 字符），返回设备|
|POST /import|device:write|devices 数组，每项同注册。每批 1–100 台，成功返回设备数组，重复 ID 返回 409 并整批回滚|
|GET /{id}|device:read|返回设备详情及 activeCredentials 数量|
|PUT /{id}|device:write|更新 model 和 serialNo，不能修改设备 ID、绑定或在线状态|
|DELETE /{id}|device:write|仅允许删除未绑定且没有关联记录的设备|
|GET /{id}/credentials|device:read|按创建顺序倒序返回凭证元数据，支持 page 和 size|
|POST /{id}/credentials|credential:write|签发，validDays 可选，1–3650，默认 365|
|POST /{id}/credentials/{cid}/rotate|credential:write|轮换，支持 validDays，graceSeconds 可选 0–3600，默认 0|
|DELETE /{id}/credentials/{cid}|credential:write|吊销，重复操作幂等，不属于此设备时返回 404|

签发及轮换成功返回 `{credential,token}`，token 仅在该响应出现。元数据含 id、notBefore、
expiresAt、revokedAt、rotatedAt、createdBy、createdAt、status，时间用 UTC ISO 8601。
状态有 ACTIVE、PENDING、RETIRING、REVOKED、EXPIRED。禁用设备不能签发或轮换。
交接期不会延长原有效期，期间旧凭证只能吊销，不能再次轮换。凭证达到上限报
`CREDENTIAL_LIMIT`，可改用立即轮换。操作失败时旧凭证状态保持不变。

## M7 设备配置

用户登录后从“我的设备”打开“配置设备”。H5 深链接 `/devices/{deviceId}/config`
需要同源 SPA 回退。设备 ID 用外部 ID。以下用户接口要求 APP JWT。

|接口|行为|
|---|---|
|GET /api/app/voices|允许选择的音色 ID 数组。admin-api 环境变量 DEVICE_VOICES 用逗号分隔，默认 Tina。按网关模型配置，例如 GA 可用仓库默认值 marin。空 ID 跟随网关默认|
|GET /api/app/devices/{deviceId}/config|只有当前已绑定设备的 owner 能获取完整快照，其他用户和不存在的设备均返回 404|
|PUT /api/app/devices/{deviceId}/config|提交完整快照及读取时的 version，返回递增后的快照。按设备行锁串行校验 owner 和版本，冲突返回 409 CONFIG_CONFLICT。H5 保留草稿，可放弃并重新加载|
|GET /internal/devices/{deviceId}/config|仅网关服务令牌，快照另含 status。非 BOUND 返回默认内容。禁止公网反代，禁止记录请求响应体|
|POST /internal/devices/{deviceId}/presence|可附加 maxControlBytes，范围 512–2048，省略则保留上次值|

新设备默认快照如下。所有字段必填，不能传入额外字段或以字符串代替整数。

```json
{
  "version": 0,
  "config": {
    "nickname": "",
    "persona": {"name":"小智","prompt":"","language":"zh-CN","greeting":""},
    "voice": {"provider":"apiyi","voiceId":""},
    "audio": {"volume":50},
    "face": {"preset":"NEUTRAL","colors":{"primary":"#ffffff","secondary":"#000000"}}
  }
}
```

nickname 最多 64 字符，角色名非空且最多 32，提示词最多 1024，问候最多 128。
语言可选 zh-CN、en-US、ja-JP。音量为 0–100 整数，颜色为六位十六进制 RGB。
预设限 NEUTRAL、HAPPY、ANGRY、SAD、SLEEPY、DOUBTFUL、COLD、HOT。
非法配置返回 400 INVALID_CONFIG。分别按 UTF-8 校验新版本的完整快照和
包含最长 sessionId 的下发信封，任一达到上限即返回 400 CONFIG_TOO_LARGE，
不改动昵称、版本、配置或审计。成功写入 CONFIG_UPDATE 审计，不记录内容。
绑定解除时清除昵称和配置，版本继续递增。推送与生效时间见
[协议说明](DEVICE_PROTOCOL_EXT.md#m7-配置同步)。
