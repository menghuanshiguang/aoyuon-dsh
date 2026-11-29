# ADR-001：重写，不 fork、不移植

- 状态：已接受
- 日期：2026-11-29

## 背景

需求是做一个 Android 上的 DSH 客户端，交互感觉参考 fish-pocket，引擎装机思路参考 dsh-Go，UI 用 AndroidLiquidGlass。

三个候选做法：

| 做法 | 说明 |
| --- | --- |
| A. fork fish-pocket 改 Android | 不成立：SwiftUI，跨语言 |
| B. fork dsh-Go 改 UI | 不成立：Flutter UI 与 Compose 无法混用 |
| C. 重写，只借设计与思路 | 可行 |

## 关键事实

- fish-pocket：250 个 Swift 文件 3.83 MB，其中 SwiftUI Views 占 58%（111 文件 2.17 MB）。这些代码在 Compose 里价值为零。
- dsh-Go：`app/lib` 1392 文件 19.74 MB Dart，其中 `ui/` 748 文件 9.18 MB。同样无法在 Compose 复用。
- AndroidLiquidGlass 是 Compose 库，一旦采用，整个 App 就是 Kotlin/Compose —— 上面两份代码同时失效。

## 决策

重写。参考范围限定为：

1. **fish-pocket**：交互感觉、功能取舍、产品调性。不读它的实现来抄，只在设计层面对照。
2. **dsh-Go**：引擎怎么装进手机（宿主编排、生命周期、原生桥的思路）。不复制代码。

## 理由

- 技术栈不相通，任何「移植」退化为重写，不如一开始就按重写设计。
- 许可证：dsh-Go 是 AGPL-3.0，复用其代码会把本项目一并拖入 AGPL；fish-pocket 是 MIT 带三条附加限制（商用授权、公开发布改造版先提 issue、改名换图标）。不继承代码就不受这两者约束。
- 唯一直接依赖的第三方 UI 库 AndroidLiquidGlass 是 Apache-2.0，干净。

## 后果

- 全部 UI、状态层、原生桥都要自己写，工作量集中在这里。
- 自由度换来了：不必跟随任何上游的重构节奏，可以按产品需要定架构。
- 必须自建的一项：**协议层**。这一项被 codegen 化解（见 ADR-005）。

## 相关

- [docs/01-架构总览](../docs/01-架构总览.md)
- [docs/02-契约层](../docs/02-契约层.md)
