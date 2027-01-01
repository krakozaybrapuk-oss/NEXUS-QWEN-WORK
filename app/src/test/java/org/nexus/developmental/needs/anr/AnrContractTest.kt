package org.nexus.developmental.needs.anr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnrContractTest {
    private fun evidence(
        value: Double?,
        status: EpistemicStatus = if (value == null) EpistemicStatus.UNKNOWN else EpistemicStatus.MEASURED
    ) = AnrEvidence(
        status = status,
        value = value,
        confidence = if (status == EpistemicStatus.UNKNOWN) null else 0.9,
        measurementQuality = if (status == EpistemicStatus.UNKNOWN) null else 0.95,
        timestampEpochMs = 100L,
        ttlMillis = 10L,
        sourceRef = "test-source",
        provenanceRef = "test-provenance"
    )

    private fun metric(
        value: Double?,
        metricId: String = "energy-level",
        unit: String = "energy",
        needId: NeedId = NeedId.ENERGY
    ) = NeedMetricValue(needId, metricId, unit, evidence(value))

    private fun assessment(target: Double = 60.0) = NeedAssessment(
        needId = NeedId.ENERGY,
        current = metric(50.0),
        normative = NormativeRequirement(
            metric = metric(80.0),
            revisionReason = NormativeRevisionReason.FORECAST_LOAD,
            revisionRef = "forecast-1",
            modelVersion = "energy-model-1",
            effectiveAtEpochMs = 100L
        ),
        achievable = AchievableEstimate(
            maximum = metric(60.0),
            status = AchievabilityStatus.ESTIMATED,
            horizonMillis = 10_000L,
            rationale = "Current source and cost evidence"
        ),
        target = RegulatoryTarget(
            metric = metric(target),
            reducedDueToConstraints = target < 80.0,
            reductionReason = if (target < 80.0) "Current achievable cap" else null,
            reviewAtEpochMs = 200L,
            rationale = "Temporary target; normative requirement remains visible"
        ),
        progress = NeedProgressStatus.IMPROVING,
        sufficiency = SufficiencyAssessment(
            SufficiencyStatus.NOT_MET,
            SufficiencyStatus.NOT_MET,
            "The target is not yet met"
        ),
        meaningfulProgressAgeCycles = 2L,
        modelVersion = "energy-model-1"
    )

    @Test
    fun unknownEvidenceCannotCarryFabricatedValueOrConfidence() {
        val invalid = runCatching {
            AnrEvidence(
                status = EpistemicStatus.UNKNOWN,
                value = 0.0,
                confidence = 0.0,
                measurementQuality = null,
                timestampEpochMs = 100L,
                ttlMillis = null,
                sourceRef = "sensor",
                provenanceRef = "sensor:1"
            )
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun unknownEvidenceRemainsNullRatherThanBecomingZeroOrOne() {
        val unknown = evidence(null)
        assertNull(unknown.value)
        assertNull(unknown.confidence)
        assertFalse(unknown.isFreshAt(100L))
    }

    @Test
    fun evidenceFreshnessHonorsTimestampAndTtl() {
        val known = evidence(0.5)
        assertTrue(known.isFreshAt(110L))
        assertFalse(known.isFreshAt(111L))
        assertFalse(known.isFreshAt(99L))
    }

    @Test
    fun normativeRequirementCannotUseResourceScarcityOrFailureAsRevisionReason() {
        val allowed = NormativeRevisionReason.entries
        assertFalse(allowed.any { it.name.contains("RESOURCE") })
        assertFalse(allowed.any { it.name.contains("FAILURE") })
    }

    @Test
    fun uncoveredRequirementRemainsVisibleWhenAchievableIsBelowNormative() {
        val normative = metric(80.0)
        val achievable = metric(60.0)
        assertEquals(20.0, AnrContractRules.uncoveredRequirement(normative, achievable)!!, 0.0)
        // The helper reports a gap; it does not rewrite the normative value.
        assertEquals(80.0, normative.valueOrNull!!, 0.0)
    }

    @Test
    fun unknownAchievabilityDoesNotInventAnUncoveredNumericGap() {
        val gap = AnrContractRules.uncoveredRequirement(metric(80.0), metric(null))
        assertNull(gap)
    }

    @Test
    fun targetCannotExceedKnownAchievableMaximum() {
        val invalid = runCatching { assessment(target = 70.0) }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun targetReductionRequiresAnExplicitReason() {
        val invalid = runCatching {
            RegulatoryTarget(
                metric = metric(50.0),
                reducedDueToConstraints = true,
                reductionReason = null,
                reviewAtEpochMs = 200L,
                rationale = "Temporary"
            )
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun needAssessmentRejectsMixingDifferentNeedMetricUnits() {
        val invalid = runCatching {
            assessment().copy(
                target = RegulatoryTarget(
                    metric = metric(
                        55.0,
                        metricId = "other-metric",
                        unit = "other-unit",
                        needId = NeedId.INTEGRITY
                    ),
                    reducedDueToConstraints = true,
                    reductionReason = "temporary",
                    reviewAtEpochMs = 200L,
                    rationale = "invalid mixed metric"
                )
            )
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun sufficiencyRequiresBothCoreAndNeedModelChecks() {
        assertEquals(
            SufficiencyStatus.MET,
            SufficiencyAssessment(
                SufficiencyStatus.MET,
                SufficiencyStatus.MET,
                "both passed"
            ).overall
        )
        assertEquals(
            SufficiencyStatus.NOT_MET,
            SufficiencyAssessment(
                SufficiencyStatus.MET,
                SufficiencyStatus.NOT_MET,
                "specialized check failed"
            ).overall
        )
        assertEquals(
            SufficiencyStatus.UNKNOWN,
            SufficiencyAssessment(
                SufficiencyStatus.MET,
                SufficiencyStatus.UNKNOWN,
                "specialized evidence unavailable"
            ).overall
        )
    }

    @Test
    fun pressureDimensionsRemainSeparateAndUnknownHasNoNumericValue() {
        val unknown = PressureSignal(null, null, EpistemicStatus.UNKNOWN, "need-relative:threat", "missing:threat")
        assertNull(unknown.value)
        val invalid = runCatching {
            PressureSignal(1.0, null, EpistemicStatus.UNKNOWN, "need-relative:threat", "missing:threat")
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun confirmedFeasibilityRequiresReachabilityAndConservativeCostBound() {
        val invalid = runCatching {
            CandidateFeasibility(
                status = FeasibilityStatus.CONFIRMED_FEASIBLE,
                reachability = ReachabilityStatus.CONFIRMED,
                conditionalReachabilityProbability = 0.9,
                actionCost = CandidateCost(
                    expectedCost = 4.0,
                    conservativeUpperBound = null,
                    unit = "energy",
                    evidenceStatus = EpistemicStatus.MEASURED,
                    modelConfidence = 0.8,
                    measurementQuality = 0.9
                ),
                successProbability = 0.7,
                rationale = "No upper bound"
            )
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun successProbabilityAndModelConfidenceAreSeparateFields() {
        val cost = CandidateCost(
            expectedCost = 4.0,
            conservativeUpperBound = 5.0,
            unit = "energy",
            evidenceStatus = EpistemicStatus.ESTIMATED,
            modelConfidence = 0.6,
            measurementQuality = 0.9
        )
        val feasibility = CandidateFeasibility(
            status = FeasibilityStatus.CONFIRMED_FEASIBLE,
            reachability = ReachabilityStatus.CONFIRMED,
            conditionalReachabilityProbability = 0.8,
            actionCost = cost,
            successProbability = 0.4,
            rationale = "Reachable, but outcome success remains uncertain"
        )
        assertEquals(0.8, feasibility.conditionalReachabilityProbability!!, 0.0)
        assertEquals(0.4, feasibility.successProbability!!, 0.0)
        assertEquals(0.6, feasibility.actionCost.modelConfidence!!, 0.0)
    }

    @Test
    fun mvpNeedCatalogContainsExactlyFiveDistinctNeedModels() {
        assertEquals(5, AnrNeedCatalog.descriptors.size)
        assertEquals(5, AnrNeedCatalog.descriptors.map { it.needId }.distinct().size)
        NeedId.entries.forEach { assertTrue(AnrNeedCatalog.descriptors.any { d -> d.needId == it }) }
    }

    @Test
    fun mvpCouplingTableIsAcyclicAndRejectsAIntroducedCycle() {
        assertTrue(AnrContractRules.isAcyclic(AnrMvpCouplingTable.edges))
        val cyclic = listOf(
            NeedCouplingEdge(
                NeedId.ENERGY, NeedId.EXPLORATION,
                CouplingModifierKind.ACTION_FEASIBILITY, 0.2, "edge one"
            ),
            NeedCouplingEdge(
                NeedId.EXPLORATION, NeedId.ENERGY,
                CouplingModifierKind.ENERGY_COST_FORECAST, 0.2, "edge two"
            )
        )
        assertFalse(AnrContractRules.isAcyclic(cyclic))
    }

    @Test
    fun noFeasibleStateRequiresAnExplicitReport() {
        val report = NoFeasibleOptionReport(
            affectedNeeds = setOf(NeedId.ENERGY),
            reasonCodes = setOf(NoFeasibleReason.RESOURCE_INFEASIBLE),
            rejectedCandidateRefs = listOf("candidate-1"),
            uncoveredRequirementRefs = listOf("need-assessment-1"),
            informationGatheringMayHelp = true,
            rationale = "No admissible candidate has a conservative feasible bound",
            createdAtEpochMs = 300L
        )
        val set = AnrProposalSet(
            ProposalSetStatus.NO_FEASIBLE_PROPOSAL,
            emptyList(),
            report
        )
        assertEquals(ProposalSetStatus.NO_FEASIBLE_PROPOSAL, set.status)
        assertTrue(AnrContractRules.validateProposalSet(set).isEmpty())
    }

    @Test
    fun noFeasibleStateWithoutReportIsRejected() {
        val invalid = runCatching {
            AnrProposalSet(
                ProposalSetStatus.NO_FEASIBLE_PROPOSAL,
                emptyList(),
                null
            )
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun paretoAnnotationDoesNotRemoveProposalFromSet() {
        val pressure = NeedPressure(
            PressureSignal(0.5, 0.9, EpistemicStatus.MEASURED, "exploration:urgency:v1", "urgency"),
            PressureSignal(0.8, 0.9, EpistemicStatus.MEASURED, "exploration:importance:v1", "importance"),
            PressureSignal(0.1, 0.9, EpistemicStatus.MEASURED, "exploration:threat:v1", "threat"),
            PressureSignal(0.4, 0.9, EpistemicStatus.ESTIMATED, "exploration:delay:v1", "delay")
        )
        val feasibility = CandidateFeasibility(
            FeasibilityStatus.ESTIMATED_FEASIBLE,
            ReachabilityStatus.ESTIMATED,
            0.7,
            CandidateCost(3.0, 5.0, "energy", EpistemicStatus.ESTIMATED, 0.8, 0.9),
            0.6,
            "Estimated candidate"
        )
        val proposal = AnrProposal(
            "proposal-2", NeedId.EXPLORATION, "intent-2", "Keep dominated alternative visible",
            pressure, feasibility, ProposalOrigin.ADVISORY, null,
            listOf("evidence-1"), "exploration-model-1", 100L, 200L,
            paretoDominatedBy = listOf("proposal-1")
        )
        val set = AnrProposalSet(ProposalSetStatus.READY, listOf(proposal), null)
        assertEquals(1, set.proposals.size)
        assertEquals(listOf("proposal-1"), set.proposals.single().paretoDominatedBy)
    }

    @Test
    fun unverifiedOutcomeCannotBeConsolidatedEvenInControlledMode() {
        val candidate = LearningCandidate(
            "learn-1",
            NeedId.COMPETENCE,
            OutcomeVerification(
                OutcomeVerificationStatus.UNVERIFIED,
                emptyList(),
                null,
                "Feedback missing"
            ),
            "parameter:competence-transfer",
            "Candidate update only"
        )
        assertFalse(AnrContractRules.canConsolidate(LearningMode.LOG_ONLY, candidate))
        assertFalse(AnrContractRules.canConsolidate(LearningMode.CONTROLLED_UPDATE, candidate))
    }

    @Test
    fun verifiedOutcomeStillCannotUpdateDuringLogOnlyMvp() {
        val candidate = LearningCandidate(
            "learn-2",
            NeedId.COMPETENCE,
            OutcomeVerification(
                OutcomeVerificationStatus.VERIFIED_SUCCESS,
                listOf("verification-1"),
                500L,
                "Repeated result verified"
            ),
            "parameter:competence-repeatability",
            "Candidate update"
        )
        assertTrue(candidate.eligibleForConsolidation)
        assertFalse(AnrContractRules.canConsolidate(LearningMode.LOG_ONLY, candidate))
        assertTrue(AnrContractRules.canConsolidate(LearningMode.CONTROLLED_UPDATE, candidate))
    }

    @Test
    fun reducedTargetRequiresAReassessmentTime() {
        val invalid = runCatching {
            RegulatoryTarget(
                metric(50.0),
                reducedDueToConstraints = true,
                reductionReason = "resource constraint",
                reviewAtEpochMs = null,
                rationale = "Temporary reduction without review"
            )
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun estimatedFeasibilityCannotClaimAnUnreachableCandidate() {
        val invalid = runCatching {
            CandidateFeasibility(
                status = FeasibilityStatus.ESTIMATED_FEASIBLE,
                reachability = ReachabilityStatus.UNREACHABLE,
                conditionalReachabilityProbability = 0.0,
                actionCost = CandidateCost(
                    expectedCost = 2.0,
                    conservativeUpperBound = 3.0,
                    unit = "energy",
                    evidenceStatus = EpistemicStatus.ESTIMATED,
                    modelConfidence = 0.7,
                    measurementQuality = 0.8
                ),
                successProbability = 0.5,
                rationale = "Contradictory reachability"
            )
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun numericTargetRequiresAKnownAchievableBound() {
        val invalid = runCatching {
            assessment().copy(
                achievable = AchievableEstimate(
                    maximum = null,
                    status = AchievabilityStatus.UNAVAILABLE,
                    horizonMillis = 1_000L,
                    rationale = "No available source"
                ),
                target = RegulatoryTarget(
                    metric = metric(60.0),
                    reducedDueToConstraints = true,
                    reductionReason = "No source",
                    reviewAtEpochMs = 200L,
                    rationale = "Must not imply achievable target"
                )
            )
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun knownCostEvidenceCannotOmitEveryNumericCostValue() {
        val invalid = runCatching {
            CandidateCost(
                expectedCost = null,
                conservativeUpperBound = null,
                unit = "energy",
                evidenceStatus = EpistemicStatus.MEASURED,
                modelConfidence = 0.9,
                measurementQuality = 0.95
            )
        }
        assertTrue(invalid.isFailure)
    }

    @Test
    fun unverifiedOutcomeCannotCarryVerificationTimestamp() {
        val invalid = runCatching {
            OutcomeVerification(
                status = OutcomeVerificationStatus.UNVERIFIED,
                evidenceRefs = listOf("event-1"),
                verifiedAtEpochMs = 123L,
                rationale = "Not yet verified"
            )
        }
        assertTrue(invalid.isFailure)
    }

}
