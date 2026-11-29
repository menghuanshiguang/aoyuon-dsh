# Aoyuon DSH

Android 上的 DeepSeek Harness 客户端。Kotlin + Jetpack Compose + Liquid Glass，引擎用设备内 Node，PC 侧插件把桌面工作区接进来。

> 状态：设计阶段。本仓库当前只有文档，没有代码。

## 与同类项目的关系

| 项目 | 我们的关系 |
| --- | --- |
| [fish-pocket](https://github.com/imsai-sh/fish-pocket) | **只借交互感觉与产品取舍**。SwiftUI 代码不继承，功能不照搬 |
| [dsh-Go](https://github.com/ccch1mneyyy/dsh-Go) | **只借「引擎怎么装在手机上」的思路**。Flutter/Dart 代码不继承 |
| [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) | 唯一直接依赖的第三方 UI 库（Apache-2.0） |

不继承代码是刻意选择：三家技术栈（SwiftUI / Flutter / Compose）互不相通，任何「移植」都会退化成重写，不如一开始就按重写设计。

## 已定的决策

| 编号 | 决策 | 理由 | 文档 |
| --- | --- | --- | --- |
| ADR-001 | 重写，不 fork、不移植 | 技术栈不通；AGPL 与 fish-pocket 附加条款都会传染 | [adr/001](adr/001-rewrite-not-port.md) |
| ADR-002 | 引擎方案 B：设备内 Node，不用 PRoot | 少一层用户态模拟，环境问题少，启动快 | [adr/002](adr/002-引擎方案B.md) |
| ADR-003 | 前后端分离，引擎位置可替换 | 本机引擎只是「后端的一种部署形态」 | [docs/01](docs/01-架构总览.md) |
| ADR-004 | UI 用 Compose + LiquidGlass | 平台唯一原生选择，玻璃效果直接可用 | [docs/05](docs/05-UI设计系统.md) |
| ADR-005 | 契约层代码生成，不手写 | 224 个 Remote 方法有机器可读描述符 | [docs/02](docs/02-契约层.md) |
| ADR-006 | PC 拓扑取 B：引擎在手机，PC 走 MCP 提供能力 | 保住离线可用；A 作「接管模式」后接 | [docs/04](docs/04-远程工作区-Relay.md) |
| ADR-007 | B 维持，重写 subprocess 与 image 两个原生件 | 实测 sharp/node-pty 无 Android 预编译；PRoot 的失败模式代码修不了 | [adr/007](adr/007-plan-b-native-plugins.md) |

## 文档地图

| 文档 | 内容 |
| --- | --- |
| [01-架构总览](docs/01-架构总览.md) | 分层、拓扑 A/B、模块划分、数据流 |
| [02-契约层](docs/02-契约层.md) | 描述符导出、Kotlin codegen、传输与错误模型 |
| [03-引擎层](docs/03-引擎层.md) | nodejs-mobile 宿主、生命周期、文件系统抽象 |
| [04-远程工作区](docs/04-远程工作区-Relay.md) | PC 插件、MCP、三种传输、配对与授权、GPU |
| [05-UI 设计系统](docs/05-UI设计系统.md) | 玻璃效果封装、组件清单、视觉规则、降级 |
| [06-功能清单](docs/06-功能清单.md) | 三档成本分类，MVP 切法 |
| [07-里程碑](docs/07-里程碑与验收.md) | M0–M4、每阶段闸门与验收命令 |

## 名词

- **引擎**：跑 DSH 的 Node 进程。可以在手机上，也可以在 PC 上。
- **契约层**：客户端调用引擎的类型化接口。由 DSH 的描述符生成。
- **Relay**：PC 侧插件，把桌面工作区与算力接给手机。
- **本机引擎 / 远程引擎**：引擎的两种部署形态，客户端代码不区分。

## 当前待决

1. 差异化功能的最终清单（决定 M4 的范围与排期）
2. 中继是否自建（影响成本与开箱可用性）——不影响 M0–M3，可后置

## 已定但未验证

- nodejs-mobile 能否在 Android 跑 Node ≥ 20。M1 第一件事实测，不通回退 PRoot（[docs/03](docs/03-引擎层.md) 第二节）。
- `/api/remote.mux` 的帧格式是否有文档之外的隐含约束。M0 以 `session/follow` 单流验证。
