# Xiaozhi（小智）— ESP32 AI 桌面陪伴机器人

[English](README.md) | [简体中文](README.zh-CN.md) | [日本語（上游）](README_ja.md)

**小智** 是基于 [Stack-chan](https://github.com/stack-chan/stack-chan) v1.1.0 的开源 AI 桌面陪伴机器人，面向 **M5StackChan CoreS3（ESP32）**。项目提供陪伴应用、可自托管的实时语音网关、设备管理后台和手机网页，方便用户配对设备、设置角色和编辑表情。

[用 Linux 模拟器体验文字对话](#2-启动-linux-终端机器人模拟器)，无需开发板或模型密钥。CoreS3 真机扫码和双向语音仍需单独验证。

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![Firmware](https://img.shields.io/badge/Firmware-ESP32%20%2F%20Moddable%20SDK-007ACC?logo=typescript&logoColor=white)](firmware/README.md)
[![Gateway](https://img.shields.io/badge/Realtime%20Gateway-Node.js%20%2B%20WSS-339933?logo=nodedotjs&logoColor=white)](firmware/mods/my_companion/server)
[![Platform](https://img.shields.io/badge/Admin%20Platform-Spring%20Boot%20%2B%20MySQL%20%2B%20Redis-6DB33F?logo=springboot&logoColor=white)](platform/README.md)
[![Docker](https://img.shields.io/badge/E2E%20%26%20Deploy-Docker%20Compose%20v2-2496ED?logo=docker&logoColor=white)](docs/admin-platform.md)
[![Upstream](https://img.shields.io/badge/Based%20on-Stack--chan%20v1.1.0-ff69b4)](https://github.com/stack-chan/stack-chan)

![Stack-chan / Xiaozhi 桌面机器人](./docs/images/stackchan.gif)

---

## 目录

- [核心能力](#核心能力)
- [系统架构](#系统架构)
- [仓库目录](#仓库目录)
- [快速开始（无需真机）](#快速开始无需真机)
  - [1. 用模拟设备测试配对与配置同步](#1-用模拟设备测试配对与配置同步)
  - [2. 启动 Linux 终端机器人模拟器](#2-启动-linux-终端机器人模拟器)
  - [3. 本地启动管理后台与手机 H5](#3-本地启动管理后台与手机-h5)
- [硬件与固件快速上手（Stack-chan）](#硬件与固件快速上手stack-chan)
- [浏览器工具与硬件生态（上游 Stack-chan）](#浏览器工具与硬件生态上游-stack-chan)
- [深度文档索引](#深度文档索引)
- [贡献、上游致谢与开源协议](#贡献上游致谢与开源协议)

---

## 核心能力

| 模块 | 核心特性 |
| --- | --- |
| **AI Companion MOD 与实时网关** | 陪伴应用（`firmware/mods/my_companion`）通过自托管的 Node.js WebSocket 网关连接云端实时语音服务。默认模拟器使用本地模拟服务。显式选择[真实语音模式](firmware/mods/my_companion/docs/APIYI_REALTIME.md)时，若未配置密钥，模拟器会跳过该测试。 |
| **无真机 Linux 终端模拟器** | 在 `firmware/` 下执行 `npm run simulator` 即可同时启动终端机器人与本地 Mock Server（`127.0.0.1:8787`），无需实体 ESP32、摄像头、麦克风或 Xvfb，支持超时/500/429/非法 JSON 等故障注入场景。 |
| **管理后台（`platform/admin-web` & `admin-api`）** | Spring Boot + MySQL（Flyway）+ Redis 后端搭配独立管理台：支持设备注册、凭证签发与吊销、用户与绑定管理、角色模板维护、参数化表情审核、审计日志与配对时限控制。 |
| **手机 H5 与扫码绑定（`platform/user-app`）** | 使用微信或手机相机扫描小智屏幕二维码（或手动输入六位码）登录 H5 绑定设备（一台设备仅一位所有者），可随时调节音量、音色、角色人设、自定义表情，并查看或删除私有聊天文字记录。 |
| **Stack-chan 开源硬件与网页工具** | 仓库保留了上游的 M5Stack / Core2 / CoreS3 / M5StackChan CoreS3 固件、3D 打印外壳、PCB 原理图、Web USB 刷机工具、BLE 配网、Blockly 积木编辑器、表情编辑器和 WebAssembly 模拟器。 |

---

## 系统架构

```mermaid
flowchart LR
    Admin["管理浏览器"] -->|HTTPS| Nginx["宿主 Nginx (TLS)"]
    Phone["手机 H5（微信 / 浏览器）"] -->|HTTPS| Nginx
    Device["小智 / M5StackChan 设备<br/>（或 Linux 模拟器）"] -->|WSS /api/realtime| Nginx

    Nginx --> AdminWeb["admin-web 管理台<br/>(/api/admin/)"]
    Nginx --> UserApp["user-app 手机 H5<br/>(/api/app/)"]
    Nginx --> Gateway["Node.js 实时网关<br/>(firmware/mods/my_companion/server)"]

    AdminWeb --> API["Spring Boot admin-api<br/>(platform/admin-api)"]
    UserApp --> API
    Gateway -->|私有 /internal/| API
    Gateway -.->|配置真实密钥时| CloudAI["云端 Realtime 语音 / 大模型上游"]

    API --> MySQL["MySQL + Flyway"]
    API --> Redis["Redis"]
    API --> Storage["对象存储<br/>(本地卷 / S3 / 腾讯云 COS)"]
```

- **数据与密钥边界**：参数化表情 JSON 与聊天文字存于 MySQL，平台**不存储原始音频**；API Key 仅通过服务端环境变量或被 Git 忽略的 `local-config.js` 配置，前端不含运行时密钥。

---

## 仓库目录

| 路径 | 说明 |
| --- | --- |
| [`firmware/`](firmware/README.md) | Stack-chan 主机固件、舵机驱动（PWM / DYNAMIXEL / RS30X / SCServo）、Piu UI 模块与 MOD。 |
| [`firmware/mods/my_companion/`](firmware/mods/my_companion/docs/CODEBASE_DOC.md) | **小智 AI Companion MOD**、Linux 终端模拟器与自托管 Node.js 实时语音/AI 网关（`server/`）。 |
| [`platform/`](platform/README.md) | 全栈管理平台：`admin-api/`（Spring Boot）、`admin-web/`（管理台）、`user-app/`（手机 H5）、`deploy/`（Docker Compose 与 Nginx 模板）及 `e2e/`（自动化 WSS 端到端测试）。 |
| [`web/`](web) | 上游 Stack-chan 浏览器工具集：Web 刷机、BLE 配置、MOD 画廊、Blockly 编辑器、表情编辑器、WebAssembly 模拟器与 MediaPipe BLE 追踪。 |
| [`case/`](case/README.md) | 3D 打印外壳模型与组装指南。 |
| [`schematics/`](schematics/README.md) | 控制板电路原理图与 PCB 布局。 |
| [`docs/`](docs) | 管理平台指南（[`admin-platform.md`](docs/admin-platform.md)、[`docs/platform/`](docs/platform)）、架构规范、路线图与发布说明。 |

---

## 快速开始（无需真机）

### 1. 用模拟设备测试配对与配置同步

在装有 **Docker Compose v2**、**Node 24**、**npm** 和 **OpenSSL** 的 Linux 机器上，从仓库根目录运行以下命令。无需真机、云账号、邮件服务或模型密钥。

```bash
platform/e2e/run.sh
```

脚本启动五个隔离容器和本地网关，通过 HTTP 请求模拟浏览器操作，通过 WSS 模拟新旧设备连接，并使用模拟语音服务。两条流程都成功时，脚本输出 `PASS 2/2`，退出时自动清理测试环境。

**真机验收**。这两条流程没有测试真实浏览器操作、微信登录、CoreS3 屏幕扫码、麦克风采集或扬声器播放。详见[验证记录](docs/admin-platform.md)和[人工验收清单](docs/platform/RUNBOOK.md)。

### 2. 启动 Linux 终端机器人模拟器

在 `firmware/` 目录运行终端模拟器与内置 Mock Server（`127.0.0.1:8787`）：

```bash
cd firmware
npm run simulator
```

常用交互命令：`t`（模拟电源键/服务端检查）、`c`（发送文本对话）、`w`（切换 Wi-Fi 断连/重连）、`s`（查看设备与人设状态）、`q`（优雅退出）。支持故障注入与自动化测试：

```bash
MOCK_SCENARIO=timeout npm run simulator
MOCK_SCENARIO=500 npm run simulator
npm run simulator:test
```

### 3. 本地启动管理后台与手机 H5

完整服务器部署（Nginx TLS、微信 OAuth、SMTP、S3/COS）请见 [`docs/admin-platform.md`](docs/admin-platform.md)。本地启动步骤如下：

```bash
cd platform/deploy
(umask 077 && cp -n .env.example .env)
chmod 600 .env
# 为 MySQL、Redis、JWT、配对密钥与内部令牌分别生成 32 字节随机值：
openssl rand -hex 32
```

在 `platform/deploy/.env` 填写必填密钥与首次引导管理员账号（仅本机开发测试邮箱验证码时可设置 `SPRING_PROFILES_ACTIVE=dev` 与 `MAIL_MODE=log`），然后启动：

```bash
docker compose --profile web config -q
docker compose --profile web up -d --build --wait
curl -fsS http://127.0.0.1:8080/actuator/health
```

- **管理台**：`http://127.0.0.1:8081`（首次登录后请移除 `ADMIN_BOOTSTRAP_*` 并重新执行 `up`）
- **手机 H5**：`http://127.0.0.1:8082`
- **API Swagger 文档**：`http://127.0.0.1:8080/swagger-ui.html`

如需将 Node.js 实时网关接入管理平台（网关独立运行时默认使用 `DEVICE_CREDENTIALS_JSON` 环境变量鉴权）：

```bash
cd firmware/mods/my_companion/server
npm ci --no-audit --no-fund
(umask 077 && cp -n .env.example .env)
chmod 600 .env
# 配置 DEVICE_REGISTRY_MODE=platform、API 回环地址及一致的 PLATFORM_INTERNAL_TOKEN
node --env-file=.env index.js
```

---

## 硬件与固件快速上手（Stack-chan）

发行固件支持 **M5Stack**、**M5Stack Core2**、**M5Stack CoreS3** 与 **M5StackChan CoreS3**（标准验证目标），同时支持从源码构建 **Stack-chan RT** 与 **Takao Core2 + SG90**。

1. **获取硬件**：标准 M5StackChan AI 桌面机器人（K151）套件即可开始（[M5Stack 官方商店](https://shop.m5stack.com/products/stackchan-kawaii-co-created-open-source-ai-desktop-robot) · [Switch Science 日本](https://ssci.to/11129)）。
2. **浏览器一键刷机（无需安装 SDK）**：用数据线连接电脑后，在 Chrome 或 Edge 打开 [Web 固件安装器](https://stack-chan.github.io/stack-chan/web/flash/)，选择 `M5StackChan CoreS3` 即可刷入。
3. **从源码安装小智 MOD**：上面的安装器提供上游固件。要安装本仓库的陪伴应用，请在 [`firmware/`](firmware/README.md) 按目标板说明准备环境并刷入宿主固件，然后运行 `npm run mod -- mods/my_companion/manifest.json`。详见 [MOD 说明](firmware/mods/my_companion/docs/CODEBASE_DOC.md)。

> [!IMPORTANT]
> 刷入本仓库固件会替换 M5Stack 出厂固件。如需恢复出厂固件，请参考 [M5Stack StackChan 官方文档](https://docs.m5stack.com/en/StackChan) 使用 M5Burner 恢复。

---

## 浏览器工具与硬件生态（上游 Stack-chan）

<details>
<summary><strong>Stack-chan 浏览器工具、Web 刷机、MOD 画廊与社区链接</strong></summary>

使用 [Stack-chan 浏览器工具集](https://stack-chan.github.io/stack-chan/web/) 可直接在浏览器完成刷机、配网与 MOD 开发：

| 工具 | 用途 |
| --- | --- |
| [固件安装器](https://stack-chan.github.io/stack-chan/web/flash/) | 通过 USB 向支持的 M5Stack 刷入固件 |
| [偏好配置](https://stack-chan.github.io/stack-chan/web/preference/) | 通过 BLE 修改 Wi-Fi 与设备偏好 |
| [MOD 画廊](https://stack-chan.github.io/stack-chan/web/mod-gallery/) | 浏览、试运行并安装已发布的 MOD |
| [积木编辑器](https://stack-chan.github.io/stack-chan/web/editor/) | 使用 Blockly 编写 MOD 并在模拟器或真机运行 |
| [表情编辑器](https://stack-chan.github.io/stack-chan/web/face-editor/) | 自定义眼睛与嘴巴组合创建专属表情 |
| [3D 模拟器](https://stack-chan.github.io/stack-chan/web/simulator/) | 基于 WebAssembly 固件与 3D 模型在线运行 MOD |
| [MediaPipe BLE 追踪](https://stack-chan.github.io/stack-chan/web/mediapipe/) | 通过 BLE 发送人脸与手势追踪动作 |

- 介绍视频（英文字幕）：https://youtu.be/fZb_mF08xV0
- 上游 Discord 社区：[加入 Stack-chan Discord](https://discord.gg/eGhd9adnBm)
- 官方话题标签：[`#stackchan` | `#ｽﾀｯｸﾁｬﾝ` (JP)](https://twitter.com/search?q=%23stackchan%20OR%20%23%EF%BD%BD%EF%BE%80%EF%BD%AF%EF%BD%B8%EF%BE%81%EF%BD%AC%EF%BE%9D)
- 上游最新发行版：[GitHub Releases](https://github.com/stack-chan/stack-chan/releases/latest)

[![Stack-chan 浏览器工具首页](./docs/images/web-tools/web-tools-en.png)](https://stack-chan.github.io/stack-chan/web/)

</details>

---

## 深度文档索引

| 文档 | 内容 |
| --- | --- |
| [`docs/admin-platform.md`](docs/admin-platform.md) | 管理后台、手机 H5、扫码绑定、本地启动与云服务器部署指南 |
| [`platform/README.md`](platform/README.md) | 平台本地 Docker Compose 启动、对象存储（本地 / S3 / COS）与排障 |
| [`docs/platform/API.md`](docs/platform/API.md) | 管理端、H5 端与内部网关接口规范 |
| [`docs/platform/SECURITY.md`](docs/platform/SECURITY.md) | 鉴权边界、Nginx 加固与日志安全说明 |
| [`docs/platform/PAIRING.md`](docs/platform/PAIRING.md) | 二维码与六位码设备配对协议 |
| [`docs/platform/RUNBOOK.md`](docs/platform/RUNBOOK.md) | 生产上线核对清单与运维手册 |
| [`firmware/mods/my_companion/docs/CODEBASE_DOC.md`](firmware/mods/my_companion/docs/CODEBASE_DOC.md) | AI Companion MOD 架构、Linux 模拟器命令与已知限制 |
| [`firmware/mods/my_companion/docs/APIYI_REALTIME.md`](firmware/mods/my_companion/docs/APIYI_REALTIME.md) | 云端 Realtime 实时语音网关配置说明 |
| [`firmware/README.md`](firmware/README.md) · [`firmware/mods/README.md`](firmware/mods/README.md) | 固件与 MOD 开发指南 |
| [`docs/ROADMAP.md`](docs/ROADMAP.md) | 上游 Stack-chan 路线图 |

---

## 贡献、上游致谢与开源协议

- **参与贡献**：欢迎提交功能建议、问题反馈与 Pull Request，请参考 [`CONTRIBUTING.md`](CONTRIBUTING.md) 与 [`AGENTS.md`](AGENTS.md)。
- **开源协议**：本仓库遵循 **Apache License 2.0**，详见 [`LICENSE`](LICENSE)。
- **上游致谢**：本项目基于 Shinya Ishikawa 与 Stack-chan 社区创建的 [Stack-chan](https://github.com/stack-chan/stack-chan) v1.1.0 开发，完整保留上游提交历史与许可证。

<details>
<summary><strong>BibTeX 引用（上游 Stack-chan）</strong></summary>

```bibtex
@misc{stackchan,
  author       = {Shinya Ishikawa and the Stack-chan community},
  title        = {Stack-chan: A JavaScript-driven Super-kawaii Robot},
  year         = {2021},
  howpublished = {\url{https://github.com/stack-chan/stack-chan}},
  note         = {Open-source hardware and software.},
}
```

</details>
