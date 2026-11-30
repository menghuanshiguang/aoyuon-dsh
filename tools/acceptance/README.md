# 验收员独立闸门（M2）

判据：[`docs/12`](../../docs/12-M2判据-正文哈希与UI依赖闸门.md)（冻结）。本目录只放**验收侧**工具，不复用 `tools/verify-android-live-evidence.py`。

| 文件 | 作用 |
| --- | --- |
| `digest_core.py` | 从 `turn.ndjson` 重放 entries，按 docs/12 A.2 重建「DRAW 那一刻的正文」 |
| `recompute_draw_digest.py` | 校验 `assistantTextSha256`，按 A-red-1..6 分开计数，任一命中 exit 1 |
| `make_fixtures.py` | 用一份真 artifact 生成四份固定回归用例（ok / three / tamper / length） |
| `check_ui_deps.py` | 解析 Gradle 依赖图文本，`--rule any` 查编译图、`--rule direct` 查运行图 |

## 口径

- 正文 = `entries` 中所有 `AssistantText` 按顺序**无分隔符**拼接，UTF-8 SHA-256，小写 hex。
- 跨 attempt 包含更早 attempt 的已提交正文；`len(正文) == assistantCharacters` 互为校验。
- **截断点是 DRAW 自己的 `index`**（本 attempt 已渲染的 delta 条数），不是 `atNanos`：
  wire 上的帧比 UI 跑得快，`46373693673` 里按时间截断会把 :1 的第 4 张算成 28 字（实为 13），
  24 张被误判成 A-red-3 / A-red-4。按 `index` 截断后 30/30 哈希与长度全中。
  佐证：`liveDeltas - index` 恒等于更早 attempt 的 delta 总数（:2 idx111 → 119-111=8 = :1 的 8 条）。
- 同一 attempt 内同一个 wire `index` 重复投递只算一次。
- `characters` 不是 assistant 口径（`:2` 末张为 509，而 `assistantCharacters` 是 456），判据只认后者。
- A-red-5 的 floor：**per attempt**，`min(deltas, max(2, ceil(deltas_of_attempt * 0.15)))`，
  与该 attempt 的**计入**绘制数比较（`draw < turn/end` 才算计入）。
- 计入绘制数不是 log 里的 DRAW 行总数：`46362263733` 的 artifact 计 30 张、计入 29；按 attempt 分成 a1 5 / a2 24。
  对照：M1 绿 run `46366423272` 计 34 张、计入 33，按 attempt a1 5 / a2 28，floor 2 / 20，两段都过。
- M2 首份带字段的 artifact（`46373693673`）：129 条 delta、456 字、30 张、计入 30，按 attempt a1 8 / a2 121，floor 2 / 19，两段都过。

## 运行

```bash
python3 tools/acceptance/recompute_draw_digest.py <artifact 目录>
python3 tools/acceptance/make_fixtures.py <artifact 目录> <输出目录>
python3 tools/acceptance/check_ui_deps.py <gradle 依赖图输出> --rule any
```

固定回归在 `.github/workflows/acceptance.yml`：下载指定 run 的 artifact →
按 `expect` 断言整份 artifact 的判定（`red` 必须 exit 1，`green` 必须 exit 0 且 `A-red-1: 0`）→
四份用例分别断言 `ok=0 / three=1(A-red-5) / tamper=1(A-red-3) / length=1(A-red-4)`。

## 为什么还要推分支

GitHub 的作业日志对匿名读者是 `403 Must have admin rights to Repository`（run 页面写「Sign in to view logs」），
只有 `runs` / `jobs` 的元数据是公开的。因此两个 job 结束前把 transcript 推到
`evidence/line-a-digest` 与 `evidence/line-b-dependency-gate` 分支，
`raw.githubusercontent.com` 上无需任何凭据即可读，验收员与第三方都能自己核 exit 码。

