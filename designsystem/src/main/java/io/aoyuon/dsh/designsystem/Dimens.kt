package io.aoyuon.dsh.designsystem

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The only place in this app where a length is a number.
 *
 * `docs/14 §3.2` (v1.5) freezes three containers, and the classification is by **namespace, not by
 * value** — that is the point, because 12 and 24 legitimately belong to two of them:
 *
 * ```
 * Spacing {4, 8, 12, 16, 24, 32, 48}       only in padding / spacedBy / Arrangement / offset / inset
 * Radius  {12, 18, 24, 28}                 only in shape / CornerSize
 * Size    {16, 24, 28, 32, 40, 48, 56}     only in size / width / height / requiredSize / minHeight
 * ```
 *
 * Two checks enforce that: `tools/check-dimens-vs-criteria.py` compares each container with the table
 * in `docs/14 §3.2` — the table is the only source, no rule keeps a copy — and
 * `AoyuonDimensNamespace` (D-red-7) fails a token that reaches a call site belonging to another
 * container — `spacedBy(18.dp)` as a radius or `.height(Spacing.md)` as a spacing are both red.
 *
 * v1.5 withdrew the `Stroke {1, 2}` bucket and `Size.52`. Both had been opened for a 2 dp selection
 * bar and a 52 dp session row, and the six device frames showed neither exists: the session row is
 * 56 and the selected row is a tinted whole row. A 1 dp stroke therefore has no bucket of its own;
 * it is written as `Hairline`, or, where the stroke has to actually draw, as a fraction of a spacing
 * token (`SessionScreen` uses `Spacing.xxs / 4`). That is a known gap in v1.5, not a settled answer.
 */
object AoyuonDimens {

    /** `docs/05 §三` seven-step scale. Only `padding` / `spacedBy` / `offset` / inset sites. */
    object Spacing {
        /** 4 */
        val xxs = 4.dp

        /** 8 */
        val xs = 8.dp

        /** 12 */
        val sm = 12.dp

        /** 16 */
        val md = 16.dp

        /** 24 */
        val lg = 24.dp

        /** 32 */
        val xl = 32.dp

        /** 48 */
        val xxl = 48.dp

        // Named aliases from docs/05 §八 / docs/15 §八, for the sites that read better by role.
        // They are the same seven values; the set check sees no new step.

        /** 32 — the gap between setting/card groups. */
        val groupGap = xl

        /** 16 — the gap between conversation paragraphs. */
        val paraGap = md

        /** 48 — how far a divider is inset from the leading edge. */
        val dividerInset = xxl
    }

    /** `docs/05 §三` four-step radius scale. Only `shape` / `CornerSize` sites. */
    object Radius {
        /** 12 */
        val sm = 12.dp

        /** 18 */
        val md = 18.dp

        /** 24 — settings and list cards. */
        val lg = 24.dp

        /** 28 — the floating input capsule. */
        val xl = 28.dp

        /** 24 — named for the card sites in docs/05 §八. */
        val card = lg

        /** 28 — named for the input capsule in docs/05 §八. */
        val inputBar = xl
    }

    /**
     * Component sizes, `docs/14 §3.2` (v1.5) `{16, 24, 28, 32, 40, 48, 56}`.
     *
     * These stay out of the spacing scale on purpose: a row height is not a gap, and letting it into
     * the seven steps would dilute the guard against an eighth spacing step. Every value here has a
     * named site — that is the rule 督查 set, and `36` / `44` / `46` are absent because they have
     * none (36 and 46 only ever appeared as range midpoints, 44 is an iOS touch constant).
     *
     * A capsule — a chip, a search field, the input bar — does **not** get a radius token: its shape
     * is `RoundedCornerShape(percent = 50)`, because a hard-coded half height goes wrong the moment
     * the height changes.
     */
    object Size {
        /** 16 — an inline glyph, smaller than a leading icon: the magnifier inside a search field. */
        val inlineIcon = 16.dp

        /** 24 — the leading glyph slot. */
        val icon = 24.dp

        /** 28 — a chip's height. */
        val chip = 28.dp

        /** 32 — an account avatar. */
        val avatar = 32.dp

        /** 40 — the round icon button, a search field's height, a Bot avatar (`docs/05 §八`). */
        val iconButton = 40.dp

        /** 48 — a standard button, and the smallest Android touch target. */
        val button = 48.dp

        /** 56 — a settings row. */
        val rowHeight = 56.dp
    }
}

/**
 * The five type sizes, `{28, 20, 17, 14, 13}` per `docs/14 §3.2` v1.2. Line heights are separate
 * and are not judged: `docs/14` leaves the type scale out of the D group, and says so.
 */
object AoyuonType {
    /** 28 — page title. */
    val display = 28.sp

    /** 20 — section heading. */
    val title = 20.sp

    /** 17 — body copy. */
    val body = 17.sp

    /** 14 — secondary text. */
    val label = 14.sp

    /** 13 — metadata, and the group title above a card. */
    val caption = 13.sp
}

/** Line heights, `sp`, not part of the D group. `body` pairs with [AoyuonType.body] at ~1.65×. */
object AoyuonLineHeight {
    /** 28 — with the 17 sp body, which is the 1.65× the reference look needs. */
    val body = 28.sp

    /** 22 — dense rows. */
    val dense = 22.sp
}
