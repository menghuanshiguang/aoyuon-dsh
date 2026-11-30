package io.aoyuon.dsh.designsystem

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The only place in this app where a length is a number.
 *
 * `docs/14 §3` freezes the value sets: spacing may only be `4 / 8 / 12 / 16 / 24 / 32 / 48` and
 * corner radii only `12 / 18 / 24 / 28`. The Detekt rule `AoyuonDimensValues` reads this object and
 * fails the build when a value drifts out of either set, and `AoyuonLiteralDp` fails any `16.dp`
 * written anywhere else in `:designsystem` or `:ui`. That is why this file is the one file
 * excluded from the literal rule — and why every component below reads from here instead.
 *
 * Member names are free (the criteria only constrain the *values*); the two nested objects are what
 * makes the criteria machine-checkable, because the sets overlap on 12 and 24 and nothing else
 * could tell a spacing token from a radius token.
 */
object AoyuonDimens {

    /** `docs/05 §三` seven-step spacing scale. Exactly these seven values, nothing between them. */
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
    }

    /** `docs/05 §三` four-step radius scale. */
    object Radius {
        /** 12 */
        val sm = 12.dp

        /** 18 */
        val md = 18.dp

        /** 24 */
        val lg = 24.dp

        /** 28 */
        val xl = 28.dp
    }
}

/**
 * The five type sizes. `docs/14 §3.1` deliberately keeps `sp` out of the Detekt rule — the type
 * scale is judged elsewhere in M3 — but it lives here so a screen still never invents its own size.
 */
object AoyuonType {
    /** 12 */
    val caption = 12.sp

    /** 14 */
    val label = 14.sp

    /** 16 */
    val body = 16.sp

    /** 20 */
    val title = 20.sp

    /** 28 */
    val display = 28.sp
}
