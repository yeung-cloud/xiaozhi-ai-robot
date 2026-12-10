# 上游 Stack-chan develop（Host API 9）合并说明

本分支把上游 `stack-chan/stack-chan` 的 develop（`d775b4a5`，2026-12-09）合并进来，并只对 my_companion 做了让它能调用新宿主 API 的最小改动。所有改动都**没有在真机或构建环境中验证**（合并时没有运行构建、测试或 npm install）。

## 已做的适配

| 文件 | 原用法 | 上游现状 | 改动 |
| --- | --- | --- | --- |
| `manifest.json` | 只 include `manifest_mod.json` | 新宿主只启动带 `stackchan-host-api.txt` 资源的 MOD（`firmware/host/app/main.ts`、`mod-host-api.js`，Host API 9 / MOD 世代 5），缺失则忽略该 MOD | 增加 `../../typings/mod/manifest-host-api.json` |
| `app/companion.js` `bindButton`/`close` | 给 `input.button[x].onEvent` 赋值 | `Button` 只有 `subscribe(handler) => unsubscribe`（`host/app/runtime-input.ts`、`capabilities.ts`），赋值 `onEvent` 不再触发 | 有 `subscribe` 时订阅并在 close 取消；没有时保留原 `onEvent` 路径（现有测试/模拟器仍用它） |
| `hardware/motion.js` | `await motion.setTorque()/setPose()`，失败靠 reject | 返回 `Result`（`{ok:false,error}`），不再 reject（`capabilities.ts` `AsyncResult`） | `unwrap()` 把失败的 Result 转成异常，原有 catch/日志不变 |
| `hardware/time-runtime.js` | `import SNTP from 'sntp'` | 宿主不再包含 `sntp`（`docs/migrations/moddable-9.5.md`），改用 `device.network.ntp.client`，回调时间单位为毫秒 | 改用 ECMA-419 NTP 客户端，回调给 `Math.floor(ms/1000)`（TrustedTime 要求整数秒） |

## 未解决：实时语音的麦克风/扬声器（需要真机验证后再改）

`hardware/audio-runtime.js` 里 `new AudioInput(robot.audio.microphone, ...)` 依赖 v1.1.0 宿主把原始 `Microphone` 对象（`recording`、`onReadable`、`start()`、`stop()`）放在 `context.audio.microphone`。上游现在的 `context.audio.microphone` 是语音管线端点 `{ id, runtime }`（`host/modules/voice/contracts.ts`），没有这些成员，所以：

- `AudioInput.start()` 会失败，实时语音（`voice-start`）不可用；
- `diagnostics.js` 里读取 `robot.audio.microphone.recording` 会得到 `null`（不会崩溃）。

上游推荐路径是 `microphone.runtime.acquire(microphone, speaker, requirements, options)` 取得 `DuplexLease`，再用 `context.audio.pcm.createSink/createSource` 连接 PCM。这会改变音频所有权/双工行为，不能在没有设备的情况下确认与原行为一致，因此没有改动 `audio-input.js` / `audio-output.js`。`pins/audioout` 在上游仍然存在，`AudioOutput` 的 API 层面兼容，但它绕过宿主的音频仲裁。
