# ADR-007：引擎维持方案 B，重写受影响的插件

- 状态：已接受
- 日期：2026-11-29
- 修订：[ADR-002](002-引擎方案B.md) 的实施细节

## 背景

ADR-002 选了方案 B（设备内 Node，不用 PRoot）。当时「DSH 依赖里有没有原生模块」是未验证项。

2026-11-29 实测完成：

| 模块 | 被谁依赖 | Android 预编译 |
| --- | --- | --- |
| `node-pty` 1.2.0-beta.15 | `dsh-subprocess-local` | 无 |
| `sharp` 0.35.x | `dsh-attachment-local`、`dsh-cua`、`dsh-spill-policy`、`dsh-web-frontend` | 无 |
| `@mongodb-js/zstd` | `just-bash` | 无 |

`sharp` 的 npm 平台包实测只有 darwin / linux(gnu, musl) / win32 / freebsd / webcontainers，无任何 android 条目。Android 是 bionic libc，这些二进制装不上。

于是在 M1 之前出现一个岔路：重写受影响的插件走 B，或回退 PRoot 走 A。

## 决策

维持 B。重写三个件：

| 件 | 替代 | 性质 |
| --- | --- | --- |
| `aoyuon-subprocess` | `dsh-subprocess-local` / `node-pty` | 硬前提，缺它终端与工具执行不可用 |
| `aoyuon-image` | `sharp` | 影响附件、截图、前端资源处理 |
| shell 实现 | `just-bash` / `@mongodb-js/zstd` | 可用系统 `sh` 或最小 POSIX 实现替代 |

## 理由

两笔账的性质不同：

- **PRoot 的失败模式在用户侧且代码修不了**：SELinux、内核版本、厂商定制、随机机型起不来。这类故障无法在发布前穷举。
- **重写插件是一次性开发成本**，可控、可测、可回归。
- **参考实现已证明可行**：fish-pocket 在 iOS 上正是用 `engine/plugins/subprocess-ios` 与 `native/image` 替掉了这两个依赖。

换句话说：B 把「终端用户的环境问题」换成了「开发期的原生模块问题」。前者不可控，后者可控。

## 后果

- M1 的工作量比原估增加，增加的部分全在 Kotlin/原生侧，不在 DSH 侧。
- `aoyuon-subprocess` 必须先于任何依赖终端的验证。PTY 的三个坑（`SIGCHLD`、进程组、冻结期子进程存活）要逐条实测。
- `aoyuon-image` 的紧迫性取决于一个待验事实：`dsh-web-frontend` 是否在引擎启动阶段就 import `sharp`。若是，它就是启动阻塞项。
- 体积与启动速度保住，这是选 B 的初衷。

## 未采纳的方案

**改走 A（PRoot）**：原生模块问题自动消失（`@img/sharp-linux-arm64` 直接可用），但代价是 rootfs 体积、冷启动、以及不可控的设备兼容性。放弃。

**B 为主、A 兜底**：两者都要维护，成本最高。且 `EngineFs` 与进程抽象已经为将来留了口子，真要回退不需要提前把两条都实现。

## 相关

- [ADR-002 引擎方案 B](002-引擎方案B.md)
- [docs/03-引擎层](../docs/03-引擎层.md) 第二节
