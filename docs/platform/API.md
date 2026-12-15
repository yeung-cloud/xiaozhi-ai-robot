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
