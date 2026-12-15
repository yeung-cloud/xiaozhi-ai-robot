# 小智管理台与 H5 部署

## 启动

在仓库根目录保留 `platform/` 和 `web/editor/face-assets.*`。两个应用共用平台组件和原编辑器格式。Compose 的 web 构建上下文为仓库根目录，`platform/deploy/web.Dockerfile.dockerignore` 只放行前端源码、锁文件和构建配置。

1. 进入 `platform/deploy`，复制 `.env.example` 为 `.env`，仅授予服务维护者读写权限。按 [平台说明](../platform/README.md) 分别生成数据库、Redis、JWT、配对和内部令牌的随机值。配置首次管理员账号与密码，初始化成功后移除引导密码。升级前备份 MySQL、对象卷和配置。
2. `APP_DOMAIN` 填 H5 主机名。`CORS_ORIGINS` 填完整管理台和 H5 的 HTTPS 来源，以逗号分隔。生产使用 prod 和 SMTP，填好 SMTP_HOST、端口、账号、密码、发件人及 SSL 设置。仅开发环境同时设置 dev 和 log 才允许本地日志验证码。
3. 微信按需配置公众号或开放平台的 APPID 和 SECRET。两者的 `WECHAT_CALLBACK_URL` 都指向 H5 的 HTTPS /login，平台侧登记回调域名。登录页按 UA 只显示当前场景已配置的按钮。扫码绑定的令牌从地址栏清除，微信往返用当前标签页的临时密文恢复。浏览器禁用存储时可改用设备六位码。
4. 在 `platform/deploy` 执行以下命令。web 是可选 profile，省略它沿用原 API 部署。

```sh
docker compose --profile web config -q
docker compose --profile web up -d --build --wait
docker compose --profile web ps
```

默认回环端口分别为 API 8080、管理台 8081、H5 8082。前端镜像由 Node 24 构建，nginx 提供静态资源、SPA 深链接回退及同源 API 反代。管理台仅转发 /api/admin/，H5 仅转发 /api/app/。两者均拒绝 /internal/。网关默认仍用 env，接入平台见 [架构说明](platform/ARCHITECTURE.md)。JSON 表情存入 MySQL，不需要额外对象存储。

若开发机 Docker 网桥不允许容器互连，可用以下命令让各容器共享 MySQL 网络命名空间并通过回环通信。此覆盖仅供本地调试。

```sh
docker compose -f docker-compose.yml -f compose.local.yml --profile web up -d --build --wait
```

## HTTPS 入口

由已有 TLS 入口分别代理两个站点。下例在相应 HTTPS server 块中使用，管理台使用 8081，H5 改为 8082。若自定义端口则同步调整。配置有效证书并将 HTTP 跳转到 HTTPS。限制管理台来源，避免记录带查询串的请求，包括上层网关及错误日志。不要公开 API 端口、数据库、Redis 或内部接口。

```nginx
access_log off;
location / {
    proxy_set_header Host $http_host;
    proxy_pass http://127.0.0.1:8081;
}
```

前端容器的反代配置见 [web.conf.template](../platform/deploy/web.conf.template)。后端按请求来源地址限流，代理后可能聚合为代理地址。生产上线前应在可信边缘按客户端地址执行限流，并验证代理链的地址传递与限流行为。不要直接信任公网客户端传入的转发头。

## 验证与回滚

- 确认健康检查正常、公开站点访问 /internal/ 返回 404，刷新 /bind 和 /personas 能回到登录页。账号令牌仅保存在内存，刷新后需重新登录。
- 管理员注册设备、签发凭证，建立角色模板。H5 通过扫码链接或短码确认绑定，核对设备详情、保存配置、应用表情、查看与删除聊天。确认封禁使旧会话失效、强制解绑恢复默认配置、审计页仅显示操作元数据。
- 真机、真实微信、真实 SMTP 和公网 TLS 为 NOT_TESTED。接入前分场景核验邮件收发、微信两种授权和扫码回跳，检查设备断网重连、同步、音量与显示，详见 [验证步骤](platform/PLAN.md)。
- 回滚时暂停写入，停用 web profile 的两个前端服务，恢复上一版前端镜像。API 同步回退时保留兼容 V8 的迁移或恢复升级前数据库备份，注意备份时间后的新增数据需单独处理。保留数据卷，禁止用删除数据卷的方式降级。
