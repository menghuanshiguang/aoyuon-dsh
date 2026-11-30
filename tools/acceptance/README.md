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
- A-red-5 的 floor：**per attempt**，`max(2, ceil(deltas_of_attempt * 0.15))`，与该 attempt 的计入绘制数比较。
  真绿 run 的 a1 是 5 张 / 13 条（0.385），a2 是 24 张 / 104 条（0.231），两段都过；3 帧反例 a1 0 张、a2 2 张，两段都红。

## 运行

```bash
python3 tools/acceptance/recompute_draw_digest.py <artifact 目录>
python3 tools/acceptance/make_fixtures.py <artifact 目录> <输出目录>
python3 tools/acceptance/check_ui_deps.py <gradle 依赖图输出> --rule any
```

固定回归在 `.github/workflows/acceptance.yml`：下载指定 run 的 artifact →
旧 artifact 必须红 → 四份用例分别断言 `ok=0 / three=1(A-red-5) / tamper=1(A-red-3) / length=1(A-red-4)`。
