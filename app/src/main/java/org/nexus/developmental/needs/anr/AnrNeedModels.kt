package org.nexus.developmental.needs.anr

import org.nexus.developmental.energy.aera.EnergyBoundaryProposal
import org.nexus.developmental.energy.aera.EnergyStateEstimate

private fun requireUnitInterval(evidence: AnrEvidence<Double>) {
    require(evidence.value == null || evidence.value.isFinite() && evidence.value in 0.0..1.0)
}

/**
 * ANR-2 domain-specific need evaluators.
 *
 * The common engine owns provenance, ordering and reports. Each model owns
 * its own sufficiency semantics. No model executes actions or chooses goals.
 */
sealed interface AnrNeedModelInput {
    val assessment: NeedAssessment
    val evidenceRefs: List<String>
}

data class EnergyNeedModelInput(
    override val assessment: NeedAssessment,
    /** Raw AERA result is retained so degraded/unavailable reasons are not discarded. */
    val aeraBoundaryProposal: EnergyBoundaryProposal,
    /** Freshness/provenance of the evidence used to produce the AERA boundary proposal. */
    val boundaryEvidence: AnrEvidence<Boolean>,
    val aeraEnergyState: AnrEvidence<EnergyStateEstimate>,
    /** Progress is an ANR trend signal; AERA does not define a progress metric. */
    val progress: AnrEvidence<NeedProgressStatus>,
    val meaningfulRecoveryVerified: AnrEvidence<Boolean>
) : AnrNeedModelInput {
    override val evidenceRefs = listOf(
        boundaryEvidence.provenanceRef, aeraEnergyState.provenanceRef,
        progress.provenanceRef, meaningfulRecoveryVerified.provenanceRef
    )
    init {
        require(assessment.needId == NeedId.ENERGY)
        require(evidenceRefs.distinct().size == evidenceRefs.size)
    }
}

data class IntegrityNeedModelInput(
    override val assessment: NeedAssessment,
    val ongoingDamage: AnrEvidence<Boolean>,
    /** Higher means more functional capacity. */
    val functionalCapacity: AnrEvidence<Double>,
    val minimumFunctionalCapacity: AnrEvidence<Double>,
    /** Higher means more residual damage. */
    val residualDamageIndex: AnrEvidence<Double>,
    val maximumResidualDamageIndex: AnrEvidence<Double>,
    val verifiedRestoration: AnrEvidence<Boolean>
) : AnrNeedModelInput {
    override val evidenceRefs = listOf(
        ongoingDamage.provenanceRef, functionalCapacity.provenanceRef,
        minimumFunctionalCapacity.provenanceRef, residualDamageIndex.provenanceRef,
        maximumResidualDamageIndex.provenanceRef, verifiedRestoration.provenanceRef
    )
    init {
        require(assessment.needId == NeedId.INTEGRITY)
        requireUnitInterval(functionalCapacity)
        requireUnitInterval(minimumFunctionalCapacity)
        requireUnitInterval(residualDamageIndex)
        requireUnitInterval(maximumResidualDamageIndex)
        require(evidenceRefs.distinct().size == evidenceRefs.size)
    }
}

data class InformationNeedModelInput(
    override val assessment: NeedAssessment,
    val decisionCriticalUnknownCount: AnrEvidence<Int>,
    val informationIntegrated: AnrEvidence<Boolean>,
    /** Positive values indicate a verified reduction in relevant uncertainty. */
    val uncertaintyReduction: AnrEvidence<Double>
) : AnrNeedModelInput {
    override val evidenceRefs = listOf(
        decisionCriticalUnknownCount.provenanceRef, informationIntegrated.provenanceRef,
        uncertaintyReduction.provenanceRef
    )
    init {
        require(assessment.needId == NeedId.INFORMATION)
        require(decisionCriticalUnknownCount.value == null ||
            decisionCriticalUnknownCount.value >= 0)
        require(uncertaintyReduction.value == null ||
            uncertaintyReduction.value.isFinite())
        require(evidenceRefs.distinct().size == evidenceRefs.size)
    }
}

data class CompetenceNeedModelInput(
    override val assessment: NeedAssessment,
    val independentSuccessfulTrials: AnrEvidence<Int>,
    val requiredSuccessfulTrials: AnrEvidence<Int>,
    val distinctTransferContexts: AnrEvidence<Int>,
    val requiredTransferContexts: AnrEvidence<Int>,
    val transferVerified: AnrEvidence<Boolean>,
    val meaningfulCompetenceGain: AnrEvidence<Boolean>
) : AnrNeedModelInput {
    override val evidenceRefs = listOf(
        independentSuccessfulTrials.provenanceRef, requiredSuccessfulTrials.provenanceRef,
        distinctTransferContexts.provenanceRef, requiredTransferContexts.provenanceRef,
        transferVerified.provenanceRef, meaningfulCompetenceGain.provenanceRef
    )
    init {
        require(assessment.needId == NeedId.COMPETENCE)
        require(evidenceRefs.distinct().size == evidenceRefs.size)
        listOf(independentSuccessfulTrials.value, requiredSuccessfulTrials.value,
            distinctTransferContexts.value, requiredTransferContexts.value).forEach {
            require(it == null || it >= 0)
        }
    }
}

data class ExplorationNeedModelInput(
    override val assessment: NeedAssessment,
    val highValueOpportunityAvailable: AnrEvidence<Boolean>,
    val opportunityResolved: AnrEvidence<Boolean>,
    val usefulDiscoveryVerified: AnrEvidence<Boolean>,
    val discoveryIntegrated: AnrEvidence<Boolean>,
    /** A model-specific value signal, not a universal saturation target. */
    val noveltyValue: AnrEvidence<Double>
) : AnrNeedModelInput {
    override val evidenceRefs = listOf(
        highValueOpportunityAvailable.provenanceRef, opportunityResolved.provenanceRef,
        usefulDiscoveryVerified.provenanceRef, discoveryIntegrated.provenanceRef,
        noveltyValue.provenanceRef
    )
    init {
        require(assessment.needId == NeedId.EXPLORATION)
        require(noveltyValue.value == null || noveltyValue.value.isFinite())
        require(evidenceRefs.distinct().size == evidenceRefs.size)
    }
}

data class AnrNeedModelEvaluation(
    val needId: NeedId,
    val sufficiency: SufficiencyStatus,
    val progress: NeedProgressStatus,
    val meaningfulProgress: Boolean?,
    val evidenceRefs: List<String>,
    val rationale: String
)

object AnrNeedModels {
    fun evaluateAll(inputs: List<AnrNeedModelInput>, nowEpochMs: Long): List<AnrNeedModelEvaluation> {
        require(inputs.map { it.assessment.needId }.distinct().size == inputs.size) {
            "At most one model input per need is allowed in a cycle"
        }
        return inputs.sortedBy { it.assessment.needId.ordinal }
            .map { evaluate(it, nowEpochMs) }
    }

    fun evaluate(input: AnrNeedModelInput, nowEpochMs: Long): AnrNeedModelEvaluation {
        require(nowEpochMs >= 0L)
        val result = when (input) {
            is EnergyNeedModelInput -> evaluateEnergy(input, nowEpochMs)
            is IntegrityNeedModelInput -> evaluateIntegrity(input, nowEpochMs)
            is InformationNeedModelInput -> evaluateInformation(input, nowEpochMs)
            is CompetenceNeedModelInput -> evaluateCompetence(input, nowEpochMs)
            is ExplorationNeedModelInput -> evaluateExploration(input, nowEpochMs)
        }
        return result.copy(evidenceRefs = result.evidenceRefs.distinct().sorted())
    }

    private fun evaluateEnergy(i: EnergyNeedModelInput, now: Long): AnrNeedModelEvaluation {
        val boundaryEvidence = usable(i.boundaryEvidence, now)
        val state = usable(i.aeraEnergyState, now)
        val boundaries = i.aeraBoundaryProposal.boundaries
        val proposalUsable = boundaryEvidence == true &&
            i.aeraBoundaryProposal.status in setOf(
                org.nexus.developmental.energy.aera.AssessmentStatus.AVAILABLE,
                org.nexus.developmental.energy.aera.AssessmentStatus.DEGRADED
            ) && boundaries != null
        val capacityMatches = state != null && boundaries != null &&
            kotlin.math.abs(state.capacity - boundaries.capacity) <=
                maxOf(1e-9, boundaries.capacity * 1e-6)
        val currentMetric = i.assessment.current.valueOrNull
        val currentStateMatches = state != null && boundaries != null &&
            currentMetric != null &&
            kotlin.math.abs(currentMetric - state.remainingEnergy) <=
                maxOf(1e-9, boundaries.capacity * 1e-6)
        val sufficient = when {
            !proposalUsable || state == null || !capacityMatches || !currentStateMatches ->
                SufficiencyStatus.UNKNOWN
            state.remainingEnergy >= boundaries!!.eTarget -> SufficiencyStatus.MET
            else -> SufficiencyStatus.NOT_MET
        }
        val recovery = usable(i.meaningfulRecoveryVerified, now)
        val trend = usable(i.progress, now)
        val meaningful = recovery
        val effectiveProgress = trend ?: when (meaningful) {
            true -> NeedProgressStatus.IMPROVING
            false -> NeedProgressStatus.NO_MEANINGFUL_PROGRESS
            null -> NeedProgressStatus.UNKNOWN
        }
        val rationale = buildString {
            append("AERA owns adaptive ENERGY boundaries; ANR compares fresh measured energy with the AERA target. ")
            append(i.aeraBoundaryProposal.rationale)
            if (i.aeraBoundaryProposal.limitations.isNotEmpty()) {
                append("; limitations=")
                append(i.aeraBoundaryProposal.limitations.joinToString("|"))
            }
            if (boundaries != null && state != null && !capacityMatches) {
                append("; energy capacity does not match the boundary capacity")
            }
            if (state != null && currentMetric != null && !currentStateMatches) {
                append("; ANR current-energy metric does not match the AERA battery observation")
            }
        }
        return evaluation(i.assessment.needId, sufficient, effectiveProgress,
            meaningful, i.evidenceRefs, rationale)
    }

    private fun evaluateIntegrity(i: IntegrityNeedModelInput, now: Long): AnrNeedModelEvaluation {
        val ongoing = usable(i.ongoingDamage, now)
        val capacity = usable(i.functionalCapacity, now)
        val required = usable(i.minimumFunctionalCapacity, now)
        val damage = usable(i.residualDamageIndex, now)
        val maximumDamage = usable(i.maximumResidualDamageIndex, now)
        val restored = usable(i.verifiedRestoration, now)
        val sufficient = when {
            ongoing == true -> SufficiencyStatus.NOT_MET
            ongoing == null || capacity == null || required == null || damage == null || maximumDamage == null -> SufficiencyStatus.UNKNOWN
            ongoing == false && capacity >= required && damage <= maximumDamage -> SufficiencyStatus.MET
            else -> SufficiencyStatus.NOT_MET
        }
        val meaningful = restored
        val progress = when {
            restored == true -> NeedProgressStatus.IMPROVING
            restored == false -> NeedProgressStatus.NO_MEANINGFUL_PROGRESS
            else -> NeedProgressStatus.UNKNOWN
        }
        val rationale = if (ongoing == false && restored != true && sufficient == SufficiencyStatus.NOT_MET)
            "Cessation of damage is not treated as restoration; residual damage/function criteria remain unmet"
        else "Integrity requires no ongoing damage and adequate verified functional condition"
        return evaluation(i.assessment.needId, sufficient, progress, meaningful, i.evidenceRefs, rationale)
    }

    private fun evaluateInformation(i: InformationNeedModelInput, now: Long): AnrNeedModelEvaluation {
        val unknowns = usable(i.decisionCriticalUnknownCount, now)
        val integrated = usable(i.informationIntegrated, now)
        val reduction = usable(i.uncertaintyReduction, now)
        val sufficient = when {
            unknowns == null || integrated == null -> SufficiencyStatus.UNKNOWN
            unknowns > 0 -> SufficiencyStatus.NOT_MET
            !integrated -> SufficiencyStatus.NOT_MET
            else -> SufficiencyStatus.MET
        }
        val meaningful = when {
            reduction == null -> null
            reduction > 0.0 && integrated == true -> true
            reduction <= 0.0 -> false
            else -> null
        }
        val progress = progressFrom(meaningful)
        return evaluation(i.assessment.needId, sufficient, progress, meaningful, i.evidenceRefs,
            "Information sufficiency is decision-relative: unresolved critical unknowns and integration matter; no universal saturation level is imposed")
    }

    private fun evaluateCompetence(i: CompetenceNeedModelInput, now: Long): AnrNeedModelEvaluation {
        val successes = usable(i.independentSuccessfulTrials, now)
        val requiredSuccesses = usable(i.requiredSuccessfulTrials, now)
        val contexts = usable(i.distinctTransferContexts, now)
        val requiredContexts = usable(i.requiredTransferContexts, now)
        val transfer = usable(i.transferVerified, now)
        val gain = usable(i.meaningfulCompetenceGain, now)
        val sufficient = when {
            successes == null || requiredSuccesses == null || contexts == null ||
                requiredContexts == null || transfer == null -> SufficiencyStatus.UNKNOWN
            successes >= requiredSuccesses && contexts >= requiredContexts && transfer -> SufficiencyStatus.MET
            else -> SufficiencyStatus.NOT_MET
        }
        val meaningful = gain
        return evaluation(i.assessment.needId, sufficient, progressFrom(meaningful),
            meaningful, i.evidenceRefs,
            "Competence requires repeatable independent success and verified transfer across the required contexts")
    }

    private fun evaluateExploration(i: ExplorationNeedModelInput, now: Long): AnrNeedModelEvaluation {
        val opportunity = usable(i.highValueOpportunityAvailable, now)
        val resolved = usable(i.opportunityResolved, now)
        val useful = usable(i.usefulDiscoveryVerified, now)
        val integrated = usable(i.discoveryIntegrated, now)
        val novelty = usable(i.noveltyValue, now)
        val sufficient = when {
            opportunity == null -> SufficiencyStatus.UNKNOWN
            !opportunity -> SufficiencyStatus.MET
            resolved == null || useful == null || integrated == null -> SufficiencyStatus.UNKNOWN
            resolved && useful && integrated -> SufficiencyStatus.MET
            else -> SufficiencyStatus.NOT_MET
        }
        val meaningful = when {
            novelty == null || useful == null || integrated == null -> null
            novelty > 0.0 && useful && integrated -> true
            else -> false
        }
        return evaluation(i.assessment.needId, sufficient, progressFrom(meaningful),
            meaningful, i.evidenceRefs,
            "Exploration is opportunity- and value-relative; absence of a high-value opportunity is sufficient, not a fixed quota or saturation threshold")
    }

    private fun progressFrom(meaningful: Boolean?): NeedProgressStatus = when (meaningful) {
        true -> NeedProgressStatus.IMPROVING
        false -> NeedProgressStatus.NO_MEANINGFUL_PROGRESS
        null -> NeedProgressStatus.UNKNOWN
    }

    private fun evaluation(
        need: NeedId,
        sufficient: SufficiencyStatus,
        progress: NeedProgressStatus,
        meaningful: Boolean?,
        refs: List<String>,
        rationale: String
    ) = AnrNeedModelEvaluation(need, sufficient, progress, meaningful, refs, rationale)

    private fun <T> usable(evidence: AnrEvidence<T>, now: Long): T? =
        if (evidence.status != EpistemicStatus.UNKNOWN && evidence.isFreshAt(now)) evidence.value else null

}
