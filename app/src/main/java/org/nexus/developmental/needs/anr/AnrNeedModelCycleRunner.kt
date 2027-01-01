package org.nexus.developmental.needs.anr

/**
 * Runs the five domain-specific need evaluators and feeds their results into
 * the deterministic ANR core in the same cycle.
 *
 * The bridge is deliberately explicit: every assessment must have exactly
 * one matching domain input, and every model evidence reference must resolve
 * to exactly one fresh, non-UNKNOWN item in the cycle evidence registry.
 * Incomplete model evidence downgrades that model result to UNKNOWN; it is
 * never silently omitted or replaced with a numeric default.
 */
data class AnrNeedModelCycleResult(
    val modelEvaluations: List<AnrNeedModelEvaluation>,
    /** Exact assessments passed to the deterministic core after model application. */
    val assessmentsSubmittedToCore: List<NeedAssessment>,
    val cycleOutput: AnrCycleOutput
)

object AnrNeedModelCycleRunner {
    fun run(
        cycle: AnrCycleInput,
        modelInputs: List<AnrNeedModelInput>
    ): AnrNeedModelCycleResult {
        require(modelInputs.map { it.assessment.needId }.distinct().size == modelInputs.size) {
            "At most one domain model input per need is allowed"
        }
        val cycleAssessments = cycle.assessments.associateBy { it.needId }
        val modelAssessments = modelInputs.associateBy { it.assessment.needId }
        require(cycleAssessments.keys == modelAssessments.keys) {
            "Every cycle assessment must have exactly one matching domain model input"
        }
        modelInputs.forEach { modelInput ->
            require(cycleAssessments[modelInput.assessment.needId] == modelInput.assessment) {
                "Domain model input must reference the exact assessment supplied to the cycle"
            }
        }

        val evidenceByRef = cycle.evidence.groupBy { it.provenanceRef }
        val rawEvaluations = AnrNeedModels.evaluateAll(modelInputs, cycle.nowEpochMs)
        val evaluations = rawEvaluations.map { evaluation ->
            val unavailable = evaluation.evidenceRefs.filter { ref ->
                val matches = evidenceByRef[ref].orEmpty()
                matches.size != 1 || matches.single().status == EpistemicStatus.UNKNOWN ||
                    !matches.single().isFreshAt(cycle.nowEpochMs)
            }.distinct().sorted()
            if (unavailable.isEmpty()) evaluation
            else evaluation.copy(
                sufficiency = SufficiencyStatus.UNKNOWN,
                progress = NeedProgressStatus.UNKNOWN,
                meaningfulProgress = null,
                rationale = evaluation.rationale +
                    "; model evidence admission failed for: " + unavailable.joinToString(",")
            )
        }

        val evaluationByNeed = evaluations.associateBy { it.needId }
        val assessmentsForCore = cycle.assessments.sortedBy { it.needId.ordinal }.map { assessment ->
            val evaluation = requireNotNull(evaluationByNeed[assessment.needId])
            assessment.copy(
                progress = evaluation.progress,
                sufficiency = assessment.sufficiency.copy(
                    needModelCheck = evaluation.sufficiency,
                    rationale = assessment.sufficiency.rationale +
                        "; specialized model: " + evaluation.rationale
                )
            )
        }

        val coreOutput = AnrDeterministicCore.run(
            cycle.copy(assessments = assessmentsForCore)
        )
        return AnrNeedModelCycleResult(
            modelEvaluations = evaluations,
            assessmentsSubmittedToCore = assessmentsForCore,
            cycleOutput = coreOutput
        )
    }
}
