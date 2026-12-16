# Xiaozhi — ESP32 AI Desktop Companion Robot

[English](README.md) | [简体中文](README.zh-CN.md) | [日本語 (Upstream)](README_ja.md)

**Xiaozhi** is an open-source AI companion robot built on [Stack-chan](https://github.com/stack-chan/stack-chan) v1.1.0 for the **M5StackChan CoreS3 (ESP32)**. It combines a companion MOD, a self-hosted real-time voice gateway, a device management console and a mobile web app for pairing devices and customizing personas and expressions.

[Try text chat in the Linux simulator](#2-launch-the-linux-terminal-robot-simulator) without a board or model API key. QR scanning and two-way audio on physical CoreS3 hardware still need separate verification.

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![Firmware](https://img.shields.io/badge/Firmware-ESP32%20%2F%20Moddable%20SDK-007ACC?logo=typescript&logoColor=white)](firmware/README.md)
[![Gateway](https://img.shields.io/badge/Realtime%20Gateway-Node.js%20%2B%20WSS-339933?logo=nodedotjs&logoColor=white)](firmware/mods/my_companion/server)
[![Platform](https://img.shields.io/badge/Admin%20Platform-Spring%20Boot%20%2B%20MySQL%20%2B%20Redis-6DB33F?logo=springboot&logoColor=white)](platform/README.md)
[![Docker](https://img.shields.io/badge/E2E%20%26%20Deploy-Docker%20Compose%20v2-2496ED?logo=docker&logoColor=white)](docs/admin-platform.md)
[![Upstream](https://img.shields.io/badge/Based%20on-Stack--chan%20v1.1.0-ff69b4)](https://github.com/stack-chan/stack-chan)

![Stack-chan / Xiaozhi Robot](./docs/images/stackchan.gif)

---

## Table of Contents

- [Core Capabilities](#core-capabilities)
- [System Architecture](#system-architecture)
- [Repository Layout](#repository-layout)
- [Quick Start (No Hardware Required)](#quick-start-no-hardware-required)
  - [1. Test Pairing and Configuration Sync with Simulated Devices](#1-test-pairing-and-configuration-sync-with-simulated-devices)
  - [2. Launch the Linux Terminal Robot Simulator](#2-launch-the-linux-terminal-robot-simulator)
  - [3. Run Admin Dashboard & Mobile H5 Locally](#3-run-admin-dashboard--mobile-h5-locally)
- [Hardware & Firmware Quick Start (Stack-chan)](#hardware--firmware-quick-start-stack-chan)
- [Browser Tools & Hardware Ecosystem (Upstream Stack-chan)](#browser-tools--hardware-ecosystem-upstream-stack-chan)
- [Documentation Index](#documentation-index)
- [Contributing, Upstream Attribution & License](#contributing-upstream-attribution--license)

---

## Core Capabilities

| Layer | Highlights |
| --- | --- |
| **AI Companion MOD & Realtime Gateway** | The companion MOD (`firmware/mods/my_companion`) connects to a cloud voice service through a self-hosted Node.js WebSocket gateway. The simulator uses a local mock by default. If you select [live voice mode](firmware/mods/my_companion/docs/APIYI_REALTIME.md) without an API key, it skips the live test. |
| **Hardware-Free Linux Simulator** | Run `npm run simulator` in `firmware/` to launch an interactive terminal robot + local Mock Server (`127.0.0.1:8787`) with zero ESP32 hardware, camera, microphone, or Xvfb required. Supports fault-injection scenarios (`timeout`, `429`, `500`, `invalid-json`, etc.). |
| **Admin Platform (`platform/admin-web` & `admin-api`)** | Spring Boot + MySQL (Flyway) + Redis backend with dedicated admin console for device registration, credential issuance/revocation, user & binding management, role templates, parametric expression moderation, audit logs, and pairing TTL control. |
| **Mobile H5 & QR Code Pairing (`platform/user-app`)** | Scan the QR code on Xiaozhi's screen via WeChat or phone camera (or enter the 6-digit pairing code) to bind a device (single-owner model). Users can customize volume, voice, role persona, parametric expressions, and view or delete private text chat logs. |
| **Stack-chan Open Hardware & Web Tools** | The repository includes upstream firmware for M5Stack, Core2, CoreS3 and M5StackChan CoreS3, 3D-printable cases, PCB schematics, a Web USB installer, BLE preferences, Blockly and Shape Face editors, and a WebAssembly simulator. |

---

## System Architecture

```mermaid
flowchart LR
    Admin["Admin Browser"] -->|HTTPS| Nginx["Host Nginx (TLS)"]
    Phone["Mobile H5 (WeChat / Browser)"] -->|HTTPS| Nginx
    Device["Xiaozhi / M5StackChan<br/>(or Linux Simulator)"] -->|WSS /api/realtime| Nginx

    Nginx --> AdminWeb["admin-web<br/>(/api/admin/)"]
    Nginx --> UserApp["user-app H5<br/>(/api/app/)"]
    Nginx --> Gateway["Node.js Realtime Gateway<br/>(firmware/mods/my_companion/server)"]

    AdminWeb --> API["Spring Boot admin-api<br/>(platform/admin-api)"]
    UserApp --> API
    Gateway -->|Private /internal/| API
    Gateway -.->|When live key set| CloudAI["Cloud Realtime Voice / LLM API"]

    API --> MySQL["MySQL + Flyway"]
    API --> Redis["Redis"]
    API --> Storage["Object Storage<br/>(Local Volume / S3 / COS)"]
```

- **Data Boundaries**: Parametric expression JSON and text chat logs are stored in MySQL; the platform does **not** store raw audio. API keys are configured via server environment variables or Git-ignored `local-config.js`, and never embedded in frontend bundles.

---

## Repository Layout

| Path | Description |
| --- | --- |
| [`firmware/`](firmware/README.md) | Stack-chan host firmware, hardware drivers (PWM / DYNAMIXEL / RS30X / SCServo), UI modules, and MODs. |
| [`firmware/mods/my_companion/`](firmware/mods/my_companion/docs/CODEBASE_DOC.md) | **Xiaozhi AI Companion MOD**, Linux terminal simulator, and self-hosted Node.js Realtime AI Gateway (`server/`). |
| [`platform/`](platform/README.md) | Full-stack management platform: `admin-api/` (Spring Boot), `admin-web/` (Admin Console), `user-app/` (Mobile H5), `deploy/` (Docker Compose & Nginx templates), and `e2e/` (automated WSS test suite). |
| [`web/`](web) | Upstream Stack-chan browser tools: Web firmware installer, BLE preferences, MOD Gallery, Blockly editor, Shape Face editor, WebAssembly simulator, and MediaPipe BLE tracking. |
| [`case/`](case/README.md) | 3D-printable robot enclosure models and assembly guides. |
| [`schematics/`](schematics/README.md) | Control board schematics and PCB layouts. |
| [`docs/`](docs) | Platform guides ([`admin-platform.md`](docs/admin-platform.md), [`docs/platform/`](docs/platform)), architecture specs, roadmap, and release notes. |

---

## Quick Start (No Hardware Required)

### 1. Test Pairing and Configuration Sync with Simulated Devices

Run this command from the repository root on Linux with **Docker Compose v2**, **Node 24**, **npm** and **OpenSSL**. No robot, cloud account, mail server or model API key is required.

```bash
platform/e2e/run.sh
```

The script starts five isolated containers and a local gateway. It sends HTTP requests to simulate browser actions, connects simulated devices over WSS and uses a mock voice service. It prints `PASS 2/2` when both the legacy and new device flows pass, then cleans up on exit.

**Hardware and browser checks.** These flows leave real browser interaction, WeChat login, scanning a QR code on the CoreS3 display, microphone capture and speaker playback untested. See the [test record](docs/admin-platform.md) and [manual checklist](docs/platform/RUNBOOK.md).

### 2. Launch the Linux Terminal Robot Simulator

From `firmware/`, run the interactive terminal companion simulator with built-in Mock Server (`127.0.0.1:8787`):

```bash
cd firmware
npm run simulator
```

Interactive keys: `t` (power button / server check), `c` (send chat message), `w` (toggle Wi-Fi), `s` (inspect device/persona state), `q` (graceful exit). Fault injection examples:

```bash
MOCK_SCENARIO=timeout npm run simulator
MOCK_SCENARIO=500 npm run simulator
npm run simulator:test
```

### 3. Run Admin Dashboard & Mobile H5 Locally

See [`docs/admin-platform.md`](docs/admin-platform.md) for full production deployment (Nginx TLS, WeChat OAuth, SMTP, S3/COS). For local startup:

```bash
cd platform/deploy
(umask 077 && cp -n .env.example .env)
chmod 600 .env
# Generate distinct 32-byte hex secrets for MySQL, Redis, JWT, pairing, and internal token:
openssl rand -hex 32
```

Fill required secrets and initial bootstrap admin credentials in `platform/deploy/.env` (for local dev email login codes, set `SPRING_PROFILES_ACTIVE=dev` and `MAIL_MODE=log`), then start the stack:

```bash
docker compose --profile web config -q
docker compose --profile web up -d --build --wait
curl -fsS http://127.0.0.1:8080/actuator/health
```

- **Admin Console**: `http://127.0.0.1:8081` (remove `ADMIN_BOOTSTRAP_*` after first login and re-run `up`)
- **Mobile H5 Client**: `http://127.0.0.1:8082`
- **API Swagger UI**: `http://127.0.0.1:8080/swagger-ui.html`

To connect the Node.js Realtime Gateway to the platform API (by default the standalone gateway uses `DEVICE_CREDENTIALS_JSON`):

```bash
cd firmware/mods/my_companion/server
npm ci --no-audit --no-fund
(umask 077 && cp -n .env.example .env)
chmod 600 .env
# Set DEVICE_REGISTRY_MODE=platform, API URL, and matching PLATFORM_INTERNAL_TOKEN
node --env-file=.env index.js
```

---

## Hardware & Firmware Quick Start (Stack-chan)

Supported hardware includes **M5Stack**, **M5Stack Core2**, **M5Stack CoreS3**, and **M5StackChan CoreS3** (standard validation target), plus source builds for **Stack-chan RT** and **Takao Core2 + SG90**.

1. **Get an M5StackChan**: The standard M5StackChan AI Desktop Robot (K151) kit is sufficient ([M5Stack Official Store](https://shop.m5stack.com/products/stackchan-kawaii-co-created-open-source-ai-desktop-robot) · [Switch Science JP](https://ssci.to/11129)).
2. **Flash via Browser (No SDK Required)**: Connect over USB and open the [Web Firmware Installer](https://stack-chan.github.io/stack-chan/web/flash/) in Chrome or Edge, then select `M5StackChan CoreS3`.
3. **Install the Xiaozhi MOD from source**. The web installer above provides upstream firmware. To install this repository’s companion app, follow the [firmware guide](firmware/README.md) for your board, flash the host firmware, then run `npm run mod -- mods/my_companion/manifest.json` from `firmware/`. See the [MOD guide](firmware/mods/my_companion/docs/CODEBASE_DOC.md).

> [!IMPORTANT]
> Flashing this repository's firmware replaces the factory firmware supplied by M5Stack. To restore factory firmware, follow the [M5Stack StackChan documentation](https://docs.m5stack.com/en/StackChan) using M5Burner.

---

## Browser Tools & Hardware Ecosystem (Upstream Stack-chan)

<details>
<summary><strong>Stack-chan Browser Tools, Web Installer, MOD Gallery & Community Links</strong></summary>

Use the [Stack-chan browser tools](https://stack-chan.github.io/stack-chan/web/) to flash firmware, configure Wi-Fi/BLE preferences, and author MODs directly in the browser:

| Tool | Purpose |
| --- | --- |
| [Firmware installer](https://stack-chan.github.io/stack-chan/web/flash/) | Flash firmware to a supported M5Stack over USB |
| [Preferences](https://stack-chan.github.io/stack-chan/web/preference/) | Change Wi-Fi and device preferences over BLE |
| [MOD Gallery](https://stack-chan.github.io/stack-chan/web/mod-gallery/) | Find, try, and install published MODs |
| [Block editor](https://stack-chan.github.io/stack-chan/web/editor/) | Create MODs with Blockly and run them in the simulator or on a device |
| [Shape face editor](https://stack-chan.github.io/stack-chan/web/face-editor/) | Arrange eyes and a mouth to create a custom Face |
| [Simulator](https://stack-chan.github.io/stack-chan/web/simulator/) | Run MODs with the WebAssembly firmware and a 3D model |
| [MediaPipe BLE tracking](https://stack-chan.github.io/stack-chan/web/mediapipe/) | Send tracked face and hand movement over BLE |

- Introduction Video (English subtitles): https://youtu.be/fZb_mF08xV0
- Upstream Discord: [Join Stack-chan Discord](https://discord.gg/eGhd9adnBm)
- Official Hashtag: [`#stackchan` | `#ｽﾀｯｸﾁｬﾝ` (JP)](https://twitter.com/search?q=%23stackchan%20OR%20%23%EF%BD%BD%EF%BE%80%EF%BD%AF%EF%BD%B8%EF%BE%81%EF%BD%AC%EF%BE%9D)
- Upstream Latest Release: [GitHub Releases](https://github.com/stack-chan/stack-chan/releases/latest)

[![Stack-chan browser tools home screen](./docs/images/web-tools/web-tools-en.png)](https://stack-chan.github.io/stack-chan/web/)

</details>

---

## Documentation Index

| Document | Topic |
| --- | --- |
| [`docs/admin-platform.md`](docs/admin-platform.md) | Admin Console, Mobile H5, QR pairing, local startup & cloud server deployment |
| [`platform/README.md`](platform/README.md) | Platform local Docker Compose setup, object storage (local / S3 / COS) & troubleshooting |
| [`docs/platform/API.md`](docs/platform/API.md) | Admin, H5, and internal gateway API specifications |
| [`docs/platform/SECURITY.md`](docs/platform/SECURITY.md) | Authentication, token boundaries, Nginx hardening, and log security |
| [`docs/platform/PAIRING.md`](docs/platform/PAIRING.md) | QR code & 6-digit device pairing protocol |
| [`docs/platform/RUNBOOK.md`](docs/platform/RUNBOOK.md) | Production launch checklist and operations runbook |
| [`firmware/mods/my_companion/docs/CODEBASE_DOC.md`](firmware/mods/my_companion/docs/CODEBASE_DOC.md) | AI Companion MOD architecture, Linux simulator commands & known limitations |
| [`firmware/mods/my_companion/docs/APIYI_REALTIME.md`](firmware/mods/my_companion/docs/APIYI_REALTIME.md) | Cloud Realtime voice API gateway configuration |
| [`firmware/README.md`](firmware/README.md) · [`firmware/mods/README.md`](firmware/mods/README.md) | Firmware & MOD development guides |
| [`docs/ROADMAP.md`](docs/ROADMAP.md) | Upstream Stack-chan development roadmap |

---

## Contributing, Upstream Attribution & License

- **Contributing**: Feature requests, bug reports, and pull requests are welcome. See [`CONTRIBUTING.md`](CONTRIBUTING.md) and [`AGENTS.md`](AGENTS.md).
- **License**: Distributed under the **Apache License 2.0**. See [`LICENSE`](LICENSE).
- **Upstream Attribution**: This project is built on [Stack-chan](https://github.com/stack-chan/stack-chan) v1.1.0 by Shinya Ishikawa and the Stack-chan community, preserving upstream commit history and license.

<details>
<summary><strong>BibTeX Citation (Upstream Stack-chan)</strong></summary>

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
