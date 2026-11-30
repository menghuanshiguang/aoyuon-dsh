package io.aoyuon.dsh.detekt

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.RuleSet
import io.gitlab.arturbosch.detekt.api.RuleSetProvider

/**
 * The `aoyuon` rule set. It exists because `docs/05 §七` asked for a text scan of `padding(` and
 * `dp`, and a text scan cannot tell a token reference from a literal — `docs/14 §3` replaces it
 * with these two PSI rules.
 */
class AoyuonRuleSetProvider : RuleSetProvider {

    override val ruleSetId: String = "aoyuon"

    override fun instance(config: Config): RuleSet = RuleSet(
        ruleSetId,
        listOf(
            AoyuonLiteralDp(config),
            AoyuonDimensValues(config),
            AoyuonDimensNamespace(config),
        ),
    )
}
