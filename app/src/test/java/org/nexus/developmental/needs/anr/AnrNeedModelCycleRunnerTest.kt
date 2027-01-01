package org.nexus.developmental.needs.anr

import org.junit.Assert.*
import org.junit.Test
import org.nexus.developmental.energy.aera.AssessmentStatus
import org.nexus.developmental.energy.aera.EnergyBoundaryProposal
import org.nexus.developmental.energy.aera.EnergyBoundarySet
import org.nexus.developmental.energy.aera.EnergyStateEstimate

class AnrNeedModelCycleRunnerTest {
    private fun <T> ev(
        value: T?,
        ref: String,
        at: Long = 100L,
        ttl: Long? = 100L,
        status: EpistemicStatus = if (value == null) EpistemicStatus.UNKNOWN else EpistemicStatus.MEASURED
    ) = AnrEvidence(
        status, value,
        if (status == EpistemicStatus.UNKNOWN) null else 0.9,
        if (status == EpistemicStatus.UNKNOWN) null else 0.9,
        at, ttl, "runner-test", ref
    )

    private fun assessment(need: NeedId): NeedAssessment {
        val descriptor = AnrNeedCatalog.descriptor(need)
        fun metric(value: Double, suffix: String) = NeedMetricValue(
            need, descriptor.metricId, descriptor.unit,
            ev(value, "${need.name.lowercase()}-assessment-$suffix")
        )
        return NeedAssessment(
            need,
            metric(0.9, "current"),
            NormativeRequirement(
                metric(0.95, "normative"),
                NormativeRevisionReason.INITIAL_BASELINE,
                "baseline:${need.name}", "model-v1", 100L
            ),
            AchievableEstimate(
                metric(1.0, "achievable"), AchievabilityStatus.ESTIMATED, 1_000L,
                rationale = "test achievable range"
            ),
            RegulatoryTarget(metric(0.8, "target"), false, null, null, "test target"),
            NeedProgressStatus.STABLE,
            SufficiencyAssessment(
                SufficiencyStatus.MET, SufficiencyStatus.UNKNOWN, "shared check passed"
            ),
            0L,
            "model-v1"
        )
    }

    private fun inputs(): List<AnrNeedModelInput> {
        val energy = assessment(NeedId.ENERGY)
        val integrity = assessment(NeedId.INTEGRITY)
        val information = assessment(NeedId.INFORMATION)
        val competence = assessment(NeedId.COMPETENCE)
        val exploration = assessment(NeedId.EXPLORATION)
        val boundary = EnergyBoundaryProposal(
            AssessmentStatus.AVAILABLE,
            EnergyBoundarySet(1.0, 0.1, 0.2, 0.4, 0.8),
            "calm near-full target"
        )
        return listOf(
            ExplorationNeedModelInput(
                exploration, ev(false, "x-opportunity"), ev(false, "x-resolved"),
                ev(false, "x-useful"), ev(false, "x-integrated"), ev(0.0, "x-novelty")
            ),
            CompetenceNeedModelInput(
                competence, ev(5, "c-success"), ev(5, "c-required"),
                ev(2, "c-contexts"), ev(2, "c-required-contexts"),
                ev(true, "c-transfer"), ev(true, "c-gain")
            ),
            InformationNeedModelInput(
                information, ev(0, "i-unknowns"), ev(true, "i-integrated"),
                ev(0.1, "i-reduction")
            ),
            IntegrityNeedModelInput(
                integrity, ev(false, "d-ongoing"), ev(0.9, "d-capacity"),
                ev(0.8, "d-minimum"), ev(0.01, "d-residual"),
                ev(0.05, "d-maximum"), ev(true, "d-restored")
            ),
            EnergyNeedModelInput(
                energy, boundary, ev(true, "e-boundary"),
                ev(EnergyStateEstimate(0.9, 1.0, null, "test"), "e-state"),
                ev(NeedProgressStatus.STABLE, "e-progress"),
                ev(false, "e-recovery")
            )
        )
    }

    private fun assessmentEvidence(assessment: NeedAssessment): List<AnrEvidence<*>> =
        listOfNotNull(
            assessment.current.evidence,
            assessment.normative.metric.evidence,
            assessment.achievable.maximum?.evidence,
            assessment.target.metric?.evidence
        )

    private fun modelEvidence(input: AnrNeedModelInput): List<AnrEvidence<*>> = when (input) {
        is EnergyNeedModelInput -> listOf(
            input.boundaryEvidence, input.aeraEnergyState, input.progress,
            input.meaningfulRecoveryVerified
        )
        is IntegrityNeedModelInput -> listOf(
            input.ongoingDamage, input.functionalCapacity, input.minimumFunctionalCapacity,
            input.residualDamageIndex, input.maximumResidualDamageIndex, input.verifiedRestoration
        )
        is InformationNeedModelInput -> listOf(
            input.decisionCriticalUnknownCount, input.informationIntegrated, input.uncertaintyReduction
        )
        is CompetenceNeedModelInput -> listOf(
            input.independentSuccessfulTrials, input.requiredSuccessfulTrials,
            input.distinctTransferContexts, input.requiredTransferContexts,
            input.transferVerified, input.meaningfulCompetenceGain
        )
        is ExplorationNeedModelInput -> listOf(
            input.highValueOpportunityAvailable, input.opportunityResolved,
            input.usefulDiscoveryVerified, input.discoveryIntegrated, input.noveltyValue
        )
    }

    @Test fun allFiveModelResultsAreAppliedBeforeTheCoreRegulates() {
        val modelInputs = inputs()
        val assessments = modelInputs.map { it.assessment }
        val evidence = assessments.flatMap(::assessmentEvidence) +
            modelInputs.flatMap(::modelEvidence)
        val cycle = AnrCycleInput(
            "five-model-cycle", 100L, evidence, assessments, emptyList()
        )

        val result = AnrNeedModelCycleRunner.run(cycle, modelInputs)

        assertEquals(NeedId.entries, result.modelEvaluations.map { it.needId })
        assertTrue(result.modelEvaluations.all { it.sufficiency == SufficiencyStatus.MET })
        assertEquals(NeedId.entries, result.assessmentsSubmittedToCore.map { it.needId })
        assertTrue(result.assessmentsSubmittedToCore.all {
            it.sufficiency.needModelCheck == SufficiencyStatus.MET &&
                it.sufficiency.overall == SufficiencyStatus.MET
        })
        assertTrue(result.cycleOutput.assessmentDecisions.all {
            it.status == AnrAssessmentDecisionStatus.ACCEPTED
        })
        assertTrue(result.cycleOutput.events.any {
            it.phase == AnrCyclePhase.REGULATE && it.outcome == "N_A_T_AND_SUFFICIENCY_PRESERVED"
        })
    }

    @Test fun missingModelEvidenceDowngradesTheEvaluationInsteadOfBeingIgnored() {
        val modelInput = inputs().filterIsInstance<IntegrityNeedModelInput>().single()
        val assessment = modelInput.assessment
        val evidence = assessmentEvidence(assessment) +
            modelEvidence(modelInput).filterNot { it.provenanceRef == "d-restored" }
        val cycle = AnrCycleInput(
            "missing-model-evidence", 100L, evidence, listOf(assessment), emptyList()
        )

        val result = AnrNeedModelCycleRunner.run(cycle, listOf(modelInput))

        assertEquals(SufficiencyStatus.UNKNOWN, result.modelEvaluations.single().sufficiency)
        assertEquals(NeedProgressStatus.UNKNOWN, result.modelEvaluations.single().progress)
        assertTrue(result.modelEvaluations.single().rationale.contains("d-restored"))
        assertEquals(SufficiencyStatus.UNKNOWN,
            result.assessmentsSubmittedToCore.single().sufficiency.overall)
        assertEquals(AnrAssessmentDecisionStatus.ACCEPTED,
            result.cycleOutput.assessmentDecisions.single().status)
    }

    @Test fun staleModelEvidenceCannotPassTheBridgeEvenIfTheModelInputCarriesAValue() {
        val original = inputs().filterIsInstance<InformationNeedModelInput>().single()
        val staleUnknowns = original.decisionCriticalUnknownCount.copy(
            timestampEpochMs = 0L, ttlMillis = 1L
        )
        val input = original.copy(decisionCriticalUnknownCount = staleUnknowns)
        val assessment = input.assessment
        val evidence = assessmentEvidence(assessment) + modelEvidence(input)
        val cycle = AnrCycleInput(
            "stale-model-evidence", 100L, evidence, listOf(assessment), emptyList()
        )

        val result = AnrNeedModelCycleRunner.run(cycle, listOf(input))

        assertEquals(SufficiencyStatus.UNKNOWN, result.modelEvaluations.single().sufficiency)
        assertEquals(SufficiencyStatus.UNKNOWN,
            result.assessmentsSubmittedToCore.single().sufficiency.needModelCheck)
    }

    @Test fun everyAssessmentRequiresExactlyOneMatchingDomainInput() {
        val modelInput = inputs().filterIsInstance<IntegrityNeedModelInput>().single()
        val cycle = AnrCycleInput(
            "missing-model-input", 100L, assessmentEvidence(modelInput.assessment),
            listOf(modelInput.assessment, assessment(NeedId.ENERGY)), emptyList()
        )
        try {
            AnrNeedModelCycleRunner.run(cycle, listOf(modelInput))
            fail("an assessment without a domain model must not bypass model evaluation")
        } catch (_: IllegalArgumentException) {
            // Expected: every assessment is covered by exactly one domain model.
        }
    }
}
