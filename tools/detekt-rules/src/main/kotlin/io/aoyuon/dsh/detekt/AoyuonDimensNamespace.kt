package io.aoyuon.dsh.detekt

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression

/**
 * `docs/14 §3.2` (v1.2), D-red-7: a value belongs to a container *and* to a kind of call site.
 *
 * The three sets overlap on real numbers (12 and 24 are in two of them), so a value check alone
 * cannot stop `spacedBy(18.dp)` — a radius number used as a gap — or `.height(Spacing.md)` — a gap
 * used as a size. This rule classifies by **where the reference lands**, exactly as the criteria
 * put it: the same number is legal in one bucket and red in another.
 *
 * Limits, stated rather than hidden:
 *  - only call sites it knows are judged. A token passed to a component's own parameter
 *    (`GlassSurface(elevation = AoyuonDimens.Spacing.md)`) is not classified, because no rule can
 *    know what a custom function does with a `Dp`. That gap is real and is reported to the group;
 *  - `border(width, colour, shape)` is not in either bucket, because its first argument is a size
 *    and its third is a radius, and a text-free rule cannot tell them apart.
 */
class AoyuonDimensNamespace(config: Config = Config.empty) : Rule(config) {

    override val issue = Issue(
        id = "AoyuonDimensNamespace",
        severity = Severity.Maintainability,
        description = "A token reached a call site that belongs to another container.",
        debt = Debt.FIVE_MINS,
    )

    /** The containers, and the call sites each is allowed to reach. */
    private val sites: Map<String, Set<String>> = mapOf(
        "Spacing" to setOf(
            "padding",
            "paddingValues",
            "spacedBy",
            "offset",
            "absoluteOffset",
            "inset",
        ),
        "Radius" to setOf(
            "RoundedCornerShape",
            "AbsoluteRoundedCornerShape",
            "CornerSize",
            "clip",
            "background",
        ),
        "Size" to setOf(
            "size",
            "requiredSize",
            "requiredWidth",
            "requiredHeight",
            "width",
            "height",
            "minHeight",
            "maxHeight",
            "widthIn",
            "heightIn",
            "sizeIn",
        ),
    )

    private val ownerOfSite: Map<String, String> =
        sites.entries.flatMap { (container, calls) -> calls.map { it to container } }.toMap()

    override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
        super.visitDotQualifiedExpression(expression)
        val container = containerOf(expression) ?: return
        val selector = expression.selectorExpression as? KtNameReferenceExpression ?: return
        if (selector.getReferencedName() == container) return

        val call = enclosingCall(expression) ?: return
        val site = call.calleeExpression?.text ?: return
        val owner = ownerOfSite[site] ?: return
        if (owner == container) return

        report(
            CodeSmell(
                issue,
                Entity.from(expression),
                "spacing bypasses the token object: ${expression.text.trim()} reaches $site(), " +
                    "which belongs to $owner — use a $owner token there",
            )
        )
    }

    /** For `AoyuonDimens.Spacing.md` the receiver is `AoyuonDimens.Spacing`; anything else is null. */
    private fun containerOf(expression: KtDotQualifiedExpression): String? {
        val receiver = expression.receiverExpression.text.trim()
        val prefix = "AoyuonDimens."
        if (!receiver.startsWith(prefix)) return null
        val container = receiver.removePrefix(prefix)
        return if (sites.containsKey(container)) container else null
    }

    private fun enclosingCall(expression: KtDotQualifiedExpression): KtCallExpression? {
        var parent = expression.parent
        while (parent != null && parent !is KtCallExpression) {
            parent = parent.parent
        }
        return parent as? KtCallExpression
    }
}
