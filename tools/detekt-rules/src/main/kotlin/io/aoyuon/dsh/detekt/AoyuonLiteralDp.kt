package io.aoyuon.dsh.detekt

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtPrefixExpression

/**
 * `docs/14 §3.1`, rule 1 and 2: a length written as a number instead of read from [AoyuonDimens].
 *
 * Hits, by syntax tree and not by regular expression:
 *  - `16.dp` where the receiver is a numeric literal, or a constant expression built only from
 *    literals and arithmetic (`4 + 4`), or `(8)` around one;
 *  - `Dp(16f)`;
 *  - `LocalDensity.current` used to turn a number into a `Dp` — `docs/14 §3.1` D-red-5 names that
 *    as the way around the tokens.
 *
 * Allowed: `0.dp` (zero is not a spacing decision) and any reference into `AoyuonDimens`, which is
 * a `KtDotQualifiedExpression` whose selector is a member name, so it never reaches this check.
 * `sp` is deliberately not matched: the type scale is judged elsewhere.
 */
class AoyuonLiteralDp(config: Config = Config.empty) : Rule(config) {

    override val issue = Issue(
        id = "AoyuonLiteralDp",
        severity = Severity.Maintainability,
        description = "Literal dp: a length must come from AoyuonDimens, not from a number.",
        debt = Debt.FIVE_MINS,
    )

    override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
        super.visitDotQualifiedExpression(expression)
        val selector = expression.selectorExpression as? KtNameReferenceExpression ?: return
        when (selector.getReferencedName()) {
            "dp" -> {
                val receiver = expression.receiverExpression
                if (isConstantNumber(receiver) && !isZero(receiver)) {
                    report(
                        CodeSmell(
                            issue,
                            Entity.from(expression),
                            "literal dp found: ${expression.text.trim()} — read it from AoyuonDimens",
                        )
                    )
                }
            }
            "current" -> {
                val receiver = expression.receiverExpression as? KtNameReferenceExpression
                if (receiver?.getReferencedName() == "LocalDensity") {
                    report(
                        CodeSmell(
                            issue,
                            Entity.from(expression),
                            "LocalDensity used to build a Dp — that bypasses AoyuonDimens",
                        )
                    )
                }
            }
        }
    }

    override fun visitCallExpression(call: KtCallExpression) {
        super.visitCallExpression(call)
        if (call.calleeExpression?.text != "Dp") return
        val argument = call.valueArguments.firstOrNull()?.getArgumentExpression() ?: return
        if (isConstantNumber(argument) && !isZero(argument)) {
            report(
                CodeSmell(
                    issue,
                    Entity.from(call),
                    "literal dp found: ${call.text.trim()} — read it from AoyuonDimens",
                )
            )
        }
    }

    /** True for `16`, `0.5f`, `(8)`, `4 + 4`, `-2` — a number the compiler can fold, not a token. */
    private fun isConstantNumber(expression: KtExpression): Boolean = when (expression) {
        is KtConstantExpression -> expression.text.firstOrNull()?.isDigit() == true
        is KtParenthesizedExpression -> expression.expression?.let(::isConstantNumber) == true
        is KtPrefixExpression -> expression.baseExpression?.let(::isConstantNumber) == true
        is KtBinaryExpression -> {
            val left = expression.left
            val right = expression.right
            left != null && right != null && isConstantNumber(left) && isConstantNumber(right)
        }
        else -> false
    }

    private fun isZero(expression: KtExpression): Boolean =
        expression.text.replace("_", "").trim() in setOf("0", "0f", "0F", "0.0", "0.0f", "0.0F")
}
