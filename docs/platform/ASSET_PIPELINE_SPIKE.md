# 图片与 GIF 表情包 v2 预研

仅为设计建议。M8 只支持参数 JSON。下列设备行为均为 NOT_TESTED。

## 仓库依据和待核实项

- `firmware/docs/0002-image-face.md` 与 `firmware/host/modules/ui/components/face/parts/image/image-avatar-pack.ts` 使用构建期 PNG 资源名。运行时从任意文件解码并切换资源的接口为 UNKNOWN。
- `firmware/host/platforms/m5stackchan_cores3/manifest.json` 包含 flash 模块，注册 stackchan-sdcard。`sd-card.ts` 仅提供 list、带长度上限的 read 和 xsVersionRange。没有 SD 写入、重命名或同步接口。可用于数据的 Flash 分区名称、偏移、剩余容量和擦写寿命为 UNKNOWN。必须先核对目标构建的分区表，不能覆盖 xs、固件、NVS 或凭证。若无独立数据区，先评估新增宿主 SD 写入和断电保护。
- `firmware/host/modules/ui/manifest.json` 未包含 piu/MC/gif。候选方案需在 host 清单引入对应解码模块，核实目标 SDK 的 GIFImage 导出、流式读取、透明与帧处置支持。具体 manifest 路径和调用签名为 UNKNOWN。仅更新 MOD 无法保证原生解码可用。
- `firmware/mods/my_companion/docs/CODEBASE_DOC.md` 记录现有旧 HTTP 适配器的 HTTPS 限制。下载前须在目标 SDK 核实可用的 HTTPS 客户端、CA 与认证时间，缺失时停止。

## 建议流程与试验限额

1. 服务端按所有权鉴权，白名单检查魔数和实际格式，限制像素、帧数、总时长与解码时间。隔离解码后重新编码，删除 EXIF、注释等元数据。仅发布审核通过的不可变版本。清单记录 SHA-256、字节数、宽高、帧数和版本。
2. 仅向声明新能力的设备发小型版本引用。设备通过短期授权的同源 HTTPS 拉取清单和文件，验证证书、主机和有效期，拒绝重定向。试验上限每包 512 KiB、单帧 320×240、最多 30 帧，按 4 KiB 分块计数并增量计算 SHA-256。长度或摘要不符立即丢弃。禁止将图片塞入控制帧或日志。
3. 暂存与生效版本分槽，至少预留两包和元数据空间。校验完成并试解首帧后再切换活动索引。空间不足、写入中断、坏包、拔卡、解码超时或启动失败时保留上个完整版本，再失败回退到内置情绪与双色。按摘要去重，避免重复擦写。
4. 按 RGB565 估算，320×240×2 为 153600 字节，双缓冲 300 KiB，若帧恢复需第三张则为 450 KiB。30 帧全部展开约 4.39 MiB，优先逐帧解码。PSRAM 实际余量、最大连续块、解码器工作区和 TLS 峰值为 UNKNOWN。下载与实时语音错峰，依据实测内存决定降分辨率或禁用动画。

## 真机验证步骤（NOT_TESTED）

核对分区表并备份数据，记录启动、WSS、音频及解码并发时的内部堆和 PSRAM 最低余量。逐一试静态图、透明多帧、极限尺寸、坏摘要、重定向、超限、断网、拔卡与写入中断重启。观察 320×240 渲染、掉帧、心跳和语音连续性，验证回退后仍可配对、重连和恢复默认表情。
