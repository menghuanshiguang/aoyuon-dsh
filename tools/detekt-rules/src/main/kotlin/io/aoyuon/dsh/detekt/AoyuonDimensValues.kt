package io.aoyuon.dsh.detekt

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty

/**
 * `docs/14 §3.2`: the value set itself, so nobody quietly adds an eighth spacing step.
 *
 * Banning literals alone cannot stop `val gap = 10.dp` living inside `AoyuonDimens`, because that
 * file is excluded from [AoyuonLiteralDp] — it is the one place numbers are supposed to exist. So
 * this rule reads the object and compares its containers to the frozen sets:
 *
 *  - `AoyuonDimens.Spacing` must be exactly `{4, 8, 12, 16, 24, 32, 48}`;
 *  - `AoyuonDimens.Radius` must be exactly `{12, 18, 24, 28}`;
 *  - a `Dp` property directly under `AoyuonDimens` is a bypass and is reported.
 *
 * The two containers are what make this checkable at all: the sets overlap on 12 and 24, so without
 * a place for each group no rule could tell a spacing token from a radius token. Member names stay
 * free, which is what `docs/14` left to the implementer.
 */
class AoyuonDimensValues(config: Config = Config.empty) : Rule(config) {

    override val issue = Issue(
        id = "AoyuonDimensValues",
        severity = Severity.Maintainability,
        description = "AoyuonDimens drifted from the seven-step spacing / four-step radius scale.",
        debt = Debt.FIVE_MINS,
    )

    private val spacingScale = setOf(4.0, 8.0, 12.0, 16.0, 24.0, 32.0, 48.0)
    private val radiusScale = setOf(12.0, 18.0, 24.0, 28.0)

    override fun visitObjectDeclaration(declaration: KtObjectDeclaration) {
        super.visitObjectDeclaration(declaration)
        if (declaration.name != "AoyuonDimens") return
        val body = declaration.body ?: return

        val nested = body.declarations.filterIsInstance<KtObjectDeclaration>()
        val spacing = nested.firstOrNull { it.name == "Spacing" }
        val radius = nested.firstOrNull { it.name == "Radius" }

        if (spacing == null || radius == null) {
            report(
                CodeSmell(
                    issue,
                    Entity.from(declaration),
                    "dimens drifted from the seven-step scale: AoyuonDimens must hold a Spacing and a Radius object",
                )
            )
            return
        }

        val foundSpacing = dpValuesOf(spacing)
        val foundRadius = dpValuesOf(radius)
        if (foundSpacing != spacingScale) {
            report(
                CodeSmell(
                    issue,
                    Entity.from(spacing),
                    "dimens drifted from the seven-step scale: spacing found=$foundSpacing expected=$spacingScale",
                )
            )
        }
        if (foundRadius != radiusScale) {
            report(
                CodeSmell(
                    issue,
                    Entity.from(radius),
                    "dimens drifted from the seven-step scale: radius found=$foundRadius expected=$radiusScale",
                )
            )
        }

        val stray = body.declarations
            .filterIsInstance<KtProperty>()
            .filter { it.dpLiteral() != null }
            .map { it.name ?: "<anonymous>" }
        if (stray.isNotEmpty()) {
            report(
                CodeSmell(
                    issue,
                    Entity.from(declaration),
                    "spacing bypasses the token object: $stray is a Dp outside Spacing/Radius",
                )
            )
        }
    }

    private fun dpValuesOf(container: KtObjectDeclaration): Set<Double> =
        container.body?.declarations
            ?.filterIsInstance<KtProperty>()
            ?.mapNotNull { it.dpLiteral() }
            ?.toSet()
            .orEmpty()

    private fun KtProperty.dpLiteral(): Double? {
        val qualified = initializer as? KtDotQualifiedExpression ?: return null
        if ((qualified.selectorExpression as? org.jetbrains.kotlin.psi.KtNameReferenceExpression)
                ?.getReferencedName() != "dp"
        ) {
            return null
        }
        return qualified.receiverExpression.text.replace("_", "").toDoubleOrNull()
    }
}
