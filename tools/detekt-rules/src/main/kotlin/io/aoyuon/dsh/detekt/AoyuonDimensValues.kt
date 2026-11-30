package io.aoyuon.dsh.detekt

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty

/**
 * `docs/14 §3.2` (v1.5), D-red-4: the value sets themselves, so nobody quietly adds a step.
 *
 * Three containers, three sets:
 *  - `AoyuonDimens.Spacing` must be exactly `{4, 8, 12, 16, 24, 32, 48}`;
 *  - `AoyuonDimens.Radius` must be exactly `{12, 18, 24, 28}`;
 *  - `AoyuonDimens.Size` must be exactly `{16, 24, 28, 32, 40, 48, 56}`.
 *
 * These sets are the rule's own copy of the table in `docs/14 §3.2`; nothing reads the document. So
 * this rule catches a change on one side of the code, and it cannot catch "the document says seven
 * values and code plus rule both say six" — that comparison is the gap 验收员 reported, and closing
 * it means either reading the table here or generating all three from one source.
 *
 * Duplicated values are fine — `Spacing.xxl` and `Spacing.dividerInset` are both 48 — because the
 * check is on the distinct value set, not on the member count. A `Dp` property directly under
 * `AoyuonDimens`, outside the three containers, is reported: that is how a value could otherwise
 * sneak past [AoyuonDimensNamespace], which only knows how to classify references *into* a container.
 */
class AoyuonDimensValues(config: Config = Config.empty) : Rule(config) {

    override val issue = Issue(
        id = "AoyuonDimensValues",
        severity = Severity.Maintainability,
        description = "AoyuonDimens drifted from its frozen value sets.",
        debt = Debt.FIVE_MINS,
    )

    private val spacingScale = setOf(4.0, 8.0, 12.0, 16.0, 24.0, 32.0, 48.0)
    private val radiusScale = setOf(12.0, 18.0, 24.0, 28.0)
    private val sizeScale = setOf(16.0, 24.0, 28.0, 32.0, 40.0, 48.0, 56.0)

    override fun visitObjectDeclaration(declaration: KtObjectDeclaration) {
        super.visitObjectDeclaration(declaration)
        if (declaration.name != "AoyuonDimens") return
        val body = declaration.body ?: return
        val nested = body.declarations.filterIsInstance<KtObjectDeclaration>()

        check(declaration, nested, "Spacing", spacingScale)
        check(declaration, nested, "Radius", radiusScale)
        check(declaration, nested, "Size", sizeScale)

        val stray = body.declarations
            .filterIsInstance<KtProperty>()
            .filter { it.dpLiteral() != null }
            .map { it.name ?: "<anonymous>" }
        if (stray.isNotEmpty()) {
            report(
                CodeSmell(
                    issue,
                    Entity.from(declaration),
                    "spacing bypasses the token object: $stray is a Dp outside Spacing/Radius/Size",
                )
            )
        }
    }

    private fun check(
        declaration: KtObjectDeclaration,
        nested: List<KtObjectDeclaration>,
        name: String,
        expected: Set<Double>,
    ) {
        val container = nested.firstOrNull { it.name == name }
        if (container == null) {
            report(
                CodeSmell(
                    issue,
                    Entity.from(declaration),
                    "dimens drifted from the frozen scale: AoyuonDimens.$name is missing",
                )
            )
            return
        }
        val found = valuesOf(container)
        if (found != expected) {
            report(
                CodeSmell(
                    issue,
                    Entity.from(container),
                    "dimens drifted from the frozen scale: $name found=$found expected=$expected",
                )
            )
        }
    }

    private fun valuesOf(container: KtObjectDeclaration): Set<Double> =
        container.body?.declarations
            ?.filterIsInstance<KtProperty>()
            ?.mapNotNull { it.dpLiteral() }
            ?.toSet()
            .orEmpty()

    private fun KtProperty.dpLiteral(): Double? {
        val qualified = initializer as? KtDotQualifiedExpression ?: return null
        val selector = qualified.selectorExpression as? KtNameReferenceExpression ?: return null
        if (selector.getReferencedName() != "dp") return null
        return qualified.receiverExpression.text.replace("_", "").toDoubleOrNull()
    }
}
