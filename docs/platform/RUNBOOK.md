# 管理平台运维手册

首次安装、全部变量和接入步骤见[使用指南](../admin-platform.md)。除单独注明外，命令在 `platform/deploy` 执行。生产使用默认网络和单网关。不要在生产执行开发取码、导出完整 Compose 配置或把容器日志贴到工单。

## 上线与日常检查

1. 固定本次提交和镜像版本，记录上一个可用版本。首次登录后从环境移除引导账号和密码，再执行 `docker compose --profile web up -d --wait`。确认 prod、SMTP、域名、CORS、证书和主机时间。
2. 运行下列检查。期望五个容器运行、健康接口为 UP、两个站点返回 HTML。检查 API、站点和 Node 仅监听回环，数据库和 Redis 没有发布端口。nginx 保留原始 Authorization、X-Device-* 升级头。用实际域名从外部复测三个站点对 `/internal` 和子路径均返回 404。

```sh
docker compose --profile web config -q
docker compose --profile web ps
curl -fsS http://127.0.0.1:8080/actuator/health
curl -fsS -o /dev/null http://127.0.0.1:8081/
curl -fsS -o /dev/null http://127.0.0.1:8082/bind
curl -fsS http://127.0.0.1:8787/api/health
```

3. 监控健康状态、聚合的 401/429/5xx、凭证到期、磁盘、证书续期和备份可恢复性。示例关闭了带请求行的访问与错误日志。需要诊断时用不含 URL、请求头或正文的计数器。nginx 入口按连接来源限流，后端按直连代理计数，详见[安全边界](SECURITY.md)。
4. 发布前在独立开发机从仓库根目录运行 `platform/e2e/run.sh`。无需手动启动栈。退出时只清理新建的随机项目。若机器中断，先用 `docker compose ls -a` 识别本次 xiaozhi-e2e 项目，核对资源归属再清理。禁止把测试的删卷操作用于部署项目。

## 定位故障

|现象|检查与处理|
|---|---|
|API 不健康|用 ps 检查 MySQL、Redis。先核实卷内原账号密码与当前配置，检查迁移和存储目录权限。已有卷不会因为重写环境变量而改密|
|站点 502|确认站点容器可达 API。在默认网络重新创建 API 容器导致地址变化时重启两个站点 nginx。开发机网桥受限使用 compose.local.yml|
|验证码收不到|检查 SMTP 发件人、TLS 与账号。邮箱 60 秒只能发送一次，5 次输错需重新申请。只在 dev 的本地容器日志查看开发码|
|微信回跳失败|核对渠道、回调为 H5 的 HTTPS /login、同一标签页、cookie 和 5 分钟 state。二维码过期重新获取|
|WSS 401、409、429|核对 ID 大小写、令牌时限、设备与服务端时差、nonce 和 Upgrade 头。每设备一个连接，等待旧连接释放或速率窗口结束|
|配对、配置不同步|核对网关 platform 模式、内部令牌和回环端口，检查 config_load_failed、config_sync_failed。配置冲突重新加载。停用会在复核时断开|
|无聊天记录|核对开关、语音会话开始时的绑定、上游是否产生转写和 chat_write_failed。新绑定或重新开启存储后重开语音会话。失败写入不会重试|

## 备份、恢复与回滚

1. 暂停入口写入，停止网关，执行 `docker compose --profile web stop admin-web user-app admin-api`。记录时间、镜像版本和 Flyway 基线。将配置和密钥单独加密备份。以下示例在仓库外创建私有临时备份，完成后加密转移至受限备份库，按保留策略处理临时文件。

```sh
umask 077
backup=$(mktemp -d)
docker compose exec -T mysql sh -ec 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump --no-tablespaces --single-transaction --hex-blob --set-gtid-purged=OFF -u "$MYSQL_USER" "$MYSQL_DATABASE"' > "$backup/db.sql"
test -s "$backup/db.sql"
```

2. 在停写期间同步备份 object-data 卷或私有桶。Redis 保存限流和微信短期状态，需保留时停 Redis 后对 redis-data 做一致性快照。不要用过期快照恢复未消费的授权。恢复时先在隔离网络验证空库和对应对象副本，检查备份命令退出码和校验和。
3. 在**隔离的空白恢复项目**启动 MySQL，将备份导入新库，再启动匹配版本的 API，核对 Flyway、设备归属、凭证、聊天删除和审计。示例命令在该恢复项目执行。

```sh
docker compose up -d --wait mysql
docker compose exec -T mysql sh -ec 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u "$MYSQL_USER" "$MYSQL_DATABASE"' < "$backup/db.sql"
```

4. 回滚 M10 到 M9 无新迁移。保留当前 V8 数据和卷，恢复上版镜像、网关和配置，保留内网隔离与日志保护。启动 Compose、网关，重载 nginx，复核健康、登录和绑定后开放流量。跨迁移降级使用匹配的备份，先对账快照后的变更，禁止恢复已撤销凭证、旧绑定、已删聊天或旧登录会话。不要用 `down -v` 降级。
5. 若需退回 env 模式，先核对独立的有效设备清单、时限和吊销状态，再切换网关并重启。env 不同步平台的吊销、绑定、配置与聊天。

## 人工验收清单（NOT_TESTED）

- 在微信和普通手机浏览器分别扫码，完成公众号和开放平台两种回跳。检查首次授权、拒绝、过期、重放和六位码备用流程。真实 SMTP 检查投递、错误次数及发送间隔。
- CoreS3 安装匹配的 SDK 与 ESP-IDF，按[设备接入与风险](PAIRING.md#m6-设备接入与风险)刷入并提供可信时间、nonce 和受信证书。空凭证开机、写入、断电重启，验证缺少证据时拒绝 WSS，串口无敏感字段。
- 检查 320×240 屏上二维码可读性、首零六位码、倒计时、刷新、过期清码。用双账号确认不能抢占。绑定后检查自动返回、表情双色和待机预设。断 Wi-Fi 后修改两次，重连确认最新版本。
- 验证音频双工及独占后，从低音量测试静音、播放中音量变化、下次会话角色和音色、转写删除与关闭保存。反复扫码、重连和通话观察堆、PSRAM、Flash 与音频资源，记录异常及峰值。
- 用户解绑、管理台强制解绑后观察默认设置和重新配对页。确认换主看不到旧记录。本地恢复出厂后重启，检查本地凭证已清、平台归属保留，再吊销凭证。
- 生产域名从公网检查 HTTPS、WSS 和内网访问隔离。外部 S3/COS 或 MinIO 用临时私有对象测写入、读取与删除。另做整站灾备恢复演练。
