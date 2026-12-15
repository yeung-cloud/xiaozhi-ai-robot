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

## M8 表情与聊天

以下路径分别挂在 /api/app 和 /api/admin，沿用各自 JWT。

- GET /assets/faces?page=1&size=20 返回 items 和 more，size 上限 100。用户可见个人和已发布系统预设。管理员需 face:manage，可查看预设与待审、已审核资产。POST /assets/faces 和 PUT /assets/faces/{id} 直接发送 application/json 的 v1 对象，原始请求体上限 4096 字节，结构见 [Schema](../../platform/admin-api/src/main/resources/face-v1.schema.json)。DELETE /assets/faces/{id} 删除资产。管理端增改删仅限系统预设。
- 管理端 POST /assets/faces/{id}/review 传 status（APPROVED 或 REJECTED）与列表项 sha256，内容改变返回 409。个人作品允许待审自用，拒绝后禁止再次应用，编辑后重审。审核通过也仅本人可见。
- 用户 POST /devices/{deviceId}/face 传 assetId、当前 version。返回新版配置快照。仅复制 emotion 到 face.preset 和两种颜色。已保存配置独立于原资产，编辑、删除、拒绝不追溯修改设备。沿用 M7 完整快照与推送均严格小于 maxControlBytes 的约束。
- 设备配置新增 chatHistory.enabled，默认 true，旧客户端省略则保留原选择。关闭后平台立即丢弃新写入，既有记录保留。重新开启后新建语音会话。用户 GET /devices/{deviceId}/chats?size=30&cursor=... 按 id 倒序，size 1–100，第一页省略 cursor，nextCursor 为空表示末页。DELETE 同路径清空或追加 /{messageId} 删除单条，物理删除，仅限当前所有者自己的记录。解绑后无法查询，建议解绑前按需清空。无管理端正文接口。
- 内网 POST /internal/devices/{deviceId}/chat-messages 使用独立服务令牌，传 sessionId、bindingId 和 messages（1–2 条，每条含 USER 或 ASSISTANT 的 role、content 和 ISO 8601 的 at）。bindingId 取语音连接初始内部配置的绑定历史序号，兼容省略。平台锁设备复查绑定序号、状态与开关，过期或未绑定静默丢弃。无音频字段落库。
- 网关只在 platform 模式、已绑定且允许存储的会话收集文本。每角色最多 16384 个 UTF-16 单元。完成轮次按上游 itemId 等待迟到转写最多 1.5 秒，缺失时仅写现有文本。最多缓存 4 个待补全轮次、4 个在途请求，超载丢弃，2 秒超时，不重试，日志仅记录固定错误码。取消的未完成轮次不归档。

## M9 管理台与 H5

管理接口使用 /api/admin 前缀、管理员 JWT 和实时权限校验。用户、绑定、审计、角色列表接受 page（从 1 开始）、size（1–100，默认 20）、q，返回 items 和 more。

| 接口 | 权限 | 行为 |
| --- | --- | --- |
| GET /users，PATCH /users/{id} | user:manage | ID、邮箱、昵称搜索。传 status 为 BANNED 或 ACTIVE。封禁撤销 APP 会话，保留绑定 |
| GET /bindings | device:write | 搜索设备 ID、用户 ID 或邮箱。返回设备主键 id、deviceId、userId 与绑定时间 |
| POST /devices/{id}/force-unbind?ownerId=… | device:write | 绑定页传当前用户 ID，事务内发现换主返回 409。兼容原无参数调用 |
| GET /audit-logs | audit:read | q 匹配操作、目标类型或 ID，可按 actorType 的 ADMIN 或 APP 过滤。无 detail_json、提示词或聊天内容 |
| GET /parameters，PUT /parameters/pairing.ttlSeconds | parameter:manage | 唯一公开参数为配对有效期，传整数 value，1–3600 秒，影响新配对会话 |
| GET /voices，GET、POST /personas，PUT、DELETE /personas/{id} | persona:manage | 系统模板增删改查，使用配置相同的 persona 与 voice 两个对象，音色需在 DEVICE_VOICES 中或留空 |

用户端 /api/app/personas 提供相同的模板操作。用户可读系统与个人模板，仅能更改自己的模板，管理端无法读取用户个人模板。选用模板将字段复制到配置草稿，保存配置后下次语音会话生效。模板后续更改不覆盖已保存配置。

GET /api/app/devices/{deviceId} 仅返回本人的设备摘要、版本和连接状态。PATCH 同路径传 version、nickname，复用配置乐观锁和字节预算。H5 配置页仍通过 PUT 配置一起保存昵称。
