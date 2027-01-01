package org.nexus.developmental.needs.anr

import org.junit.Assert.*
import org.junit.Test

class AnrDeterministicCoreTest {
    private fun evidence(value: Double?, now: Long = 100L, status: EpistemicStatus =
        if (value == null) EpistemicStatus.UNKNOWN else EpistemicStatus.MEASURED
    ) = AnrEvidence(
        status, value,
        if (status == EpistemicStatus.UNKNOWN) null else 0.9,
        if (status == EpistemicStatus.UNKNOWN) null else 0.9,
        now, 100L, "sensor", "sensor:event"
    )

    private fun evidenceForRefs(refs: List<String>): List<AnrEvidence<Double>> =
        refs.distinct().map { ref ->
            AnrEvidence(
                EpistemicStatus.MEASURED, 0.5, 0.9, 0.9,
                100L, 100L, "test-source", ref
            )
        }

    private fun evidenceFor(proposals: List<AnrProposal>): List<AnrEvidence<Double>> =
        evidenceForRefs(proposals.flatMap { it.evidenceRefs })

    private fun metric(need: NeedId, value: Double?, metricId: String, unit: String) =
        NeedMetricValue(need, metricId, unit, evidence(value))

    private fun assessment(need: NeedId = NeedId.ENERGY, age: Long? = 0L): NeedAssessment {
        val d = AnrNeedCatalog.descriptor(need)
        val current = metric(need, 0.4, d.metricId, d.unit)
        val normative = metric(need, 0.8, d.metricId, d.unit)
        val achievable = metric(need, 0.6, d.metricId, d.unit)
        val target = metric(need, 0.6, d.metricId, d.unit)
        return NeedAssessment(
            need, current,
            NormativeRequirement(normative, NormativeRevisionReason.INITIAL_BASELINE,
                "baseline", "model-1", 100L),
            AchievableEstimate(achievable, AchievabilityStatus.ESTIMATED, 1000L,
                rationale = "fixture"),
            RegulatoryTarget(target, true, "temporary cap", 200L, "fixture"),
            NeedProgressStatus.STABLE,
            SufficiencyAssessment(SufficiencyStatus.NOT_MET, SufficiencyStatus.NOT_MET, "below need"),
            age, "model-1"
        )
    }

    private fun proposal(id: String, cost: Double, reach: Double, success: Double,
                         need: NeedId = NeedId.ENERGY): AnrProposal {
        val p = NeedPressure(
            PressureSignal(0.5, 0.9, EpistemicStatus.MEASURED, "urgency:v1", "u"),
            PressureSignal(0.5, 0.9, EpistemicStatus.MEASURED, "importance:v1", "i"),
            PressureSignal(0.1, 0.9, EpistemicStatus.MEASURED, "threat:v1", "t"),
            PressureSignal(0.2, 0.9, EpistemicStatus.MEASURED, "delay:v1", "d")
        )
        return AnrProposal(
            id, need, "intent:$id", "fixture", p,
            CandidateFeasibility(
                FeasibilityStatus.ESTIMATED_FEASIBLE, ReachabilityStatus.ESTIMATED,
                reach, CandidateCost(cost, cost * 1.2, "unit",
                    EpistemicStatus.ESTIMATED, 0.8, 0.9),
                success, "fixture"
            ),
            ProposalOrigin.ADVISORY, null, listOf("evidence:$id"),
            "model-1", 100L, 500L
        )
    }

    @Test fun unknownAndStaleEvidenceArePreservedOrRejectedWithoutNumericDefaults() {
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-1", 250L,
            listOf(evidence(null), evidence(0.4, now = 100L)),
            emptyList(), emptyList(), scopeNeedIds = setOf(NeedId.ENERGY)
        ))
        assertEquals(AnrEvidenceDecisionStatus.UNKNOWN_PRESERVED, out.evidenceDecisions[0].status)
        assertFalse(out.evidenceDecisions[0].usableAsNumericInput)
        assertEquals(AnrEvidenceDecisionStatus.REJECTED_STALE, out.evidenceDecisions[1].status)
    }

    @Test fun futureEvidenceIsRejected() {
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-2", 99L, listOf(evidence(0.4, now = 100L)), emptyList(), emptyList(), scopeNeedIds = setOf(NeedId.ENERGY)
        ))
        assertEquals(AnrEvidenceDecisionStatus.REJECTED_FUTURE, out.evidenceDecisions.single().status)
    }

    @Test fun paretoAnnotatesButDoesNotDeleteAlternatives() {
        val candidates = listOf(proposal("p-better", 2.0, 0.9, 0.9), proposal("p-worse", 4.0, 0.7, 0.6))
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-3", 100L, evidenceFor(candidates), emptyList(), candidates
        ))
        assertEquals(ProposalSetStatus.READY, out.proposalSet.status)
        assertEquals(2, out.proposalSet.proposals.size)
        assertEquals(listOf("p-better"), out.proposalSet.proposals
            .single { it.proposalId == "p-worse" }.paretoDominatedBy)
    }

    @Test fun incomparableParetoDimensionsRemainUndominated() {
        val candidates = listOf(proposal("p-cheap", 2.0, 0.5, 0.5), proposal("p-reliable", 4.0, 0.9, 0.9))
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-4", 100L, evidenceFor(candidates), emptyList(), candidates
        ))
        assertTrue(out.proposalSet.proposals.all { it.paretoDominatedBy.isEmpty() })
    }

    @Test fun unknownOrUnconfirmedFeasibilityCannotPassAdmissibility() {
        val base = proposal("p-unknown", 2.0, 0.8, 0.8)
        val invalid = base.copy(feasibility = base.feasibility.copy(
            status = FeasibilityStatus.UNCONFIRMED,
            reachability = ReachabilityStatus.UNCONFIRMED
        ))
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-5", 100L, evidenceFor(listOf(invalid)), emptyList(), listOf(invalid)
        ))
        assertEquals(ProposalSetStatus.NO_FEASIBLE_PROPOSAL, out.proposalSet.status)
        assertEquals(setOf(NoFeasibleReason.REQUIRED_EVIDENCE_UNKNOWN),
            out.proposalSet.noFeasibleReport!!.reasonCodes)
    }

    @Test fun noFeasibleCandidatesProduceReportNotAnAction() {
        val invalid = proposal("p-no", 2.0, 0.8, 0.8).copy(
            feasibility = proposal("p-no", 2.0, 0.8, 0.8).feasibility.copy(
                status = FeasibilityStatus.INFEASIBLE
            )
        )
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-6", 100L, evidenceFor(listOf(invalid)), listOf(assessment()), listOf(invalid)
        ))
        assertEquals(ProposalSetStatus.NO_FEASIBLE_PROPOSAL, out.proposalSet.status)
        assertNotNull(out.proposalSet.noFeasibleReport)
        assertTrue(out.proposalSet.noFeasibleReport!!.reasonCodes.contains(NoFeasibleReason.RESOURCE_INFEASIBLE))
    }

    @Test fun chronicShortfallIsReportedWithoutChangingNormativeNeed() {
        val a = assessment(NeedId.INTEGRITY, age = 12L)
        val refs = listOf(
            a.current.evidence.provenanceRef,
            a.normative.metric.evidence.provenanceRef,
            a.achievable.maximum!!.evidence.provenanceRef,
            a.target.metric!!.evidence.provenanceRef
        )
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-7", 100L, evidenceForRefs(refs), listOf(a), emptyList(),
            chronicShortfallReviewAfterCycles = 10L
        ))
        assertEquals(1, out.chronicShortfalls.size)
        assertEquals(0.8, a.normative.metric.valueOrNull!!, 0.0)
        assertEquals(0.2, out.chronicShortfalls.single().uncoveredRequirement!!, 0.000001)
    }

    @Test fun couplingIsSinglePassBoundedAndUnknownStaysUnavailable() {
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-8", 100L,
            evidenceForRefs(listOf("edge-ok")) + listOf(AnrEvidence<Double>(
                EpistemicStatus.UNKNOWN, null, null, null, 100L, 100L, "sensor", "edge-unknown"
            )),
            emptyList(), emptyList(),
            scopeNeedIds = setOf(NeedId.ENERGY),
            couplingObservations = listOf(
                AnrCouplingObservation(NeedId.INTEGRITY, NeedId.ENERGY,
                    CouplingModifierKind.ENERGY_COST_FORECAST, 0.2, 0.7, "edge-ok"),
                AnrCouplingObservation(NeedId.INFORMATION, NeedId.ENERGY,
                    CouplingModifierKind.UNCERTAINTY_INTERVAL, null, null, "edge-unknown"),
                AnrCouplingObservation(NeedId.ENERGY, NeedId.INTEGRITY,
                    CouplingModifierKind.ENERGY_COST_FORECAST, 0.1, 0.8, "edge-not-declared")
            )
        ))
        assertEquals(AnrCouplingStatus.ACCEPTED_FOR_DOWNSTREAM_MODEL_APPLICATION, out.couplingResults[0].status)
        assertEquals(AnrCouplingStatus.UNAVAILABLE, out.couplingResults[1].status)
        assertEquals(AnrCouplingStatus.REJECTED_UNDECLARED_EDGE, out.couplingResults[2].status)
    }

    @Test fun deterministicInputsProduceIdenticalOrderedEventTraces() {
        val candidates = listOf(proposal("p-z", 3.0, 0.8, 0.7), proposal("p-a", 2.0, 0.9, 0.9))
        val input = AnrCycleInput(
            "cycle-9", 100L, listOf(evidence(0.5)) + evidenceFor(candidates), listOf(assessment()),
            candidates
        )
        val first = AnrDeterministicCore.run(input)
        val second = AnrDeterministicCore.run(input)
        assertEquals(first, second)
        assertEquals(first.events.indices.toList(), first.events.map { it.sequence })
    }

    @Test fun learningCandidatesAreLoggedAndNeverMutatedByTheCore() {
        val candidate = LearningCandidate(
            "learn-1", NeedId.COMPETENCE,
            OutcomeVerification(OutcomeVerificationStatus.UNVERIFIED, emptyList(), null, "pending"),
            "parameter-ref", "candidate only"
        )
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-10", 100L, emptyList(), emptyList(), emptyList(),
            scopeNeedIds = setOf(NeedId.COMPETENCE),
            learningCandidates = listOf(candidate)
        ))
        assertEquals(listOf(candidate), out.learningLog)
        assertTrue(out.events.any { it.phase == AnrCyclePhase.VERIFY_OUTCOME && it.outcome.contains("UNVERIFIED") })
        assertEquals("LOG_ONLY_NOT_CONSOLIDATED", out.events.last().outcome)
    }

    @Test fun paretoDoesNotCompareDifferentNeedModelsOrCostUnits() {
        val candidates = listOf(
            proposal("energy-cheap", 1.0, 0.9, 0.9, NeedId.ENERGY),
            proposal("integrity-costly", 9.0, 0.5, 0.5, NeedId.INTEGRITY)
        )
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-11", 100L, evidenceFor(candidates), emptyList(), candidates
        ))
        assertTrue(out.proposalSet.proposals.all { it.paretoDominatedBy.isEmpty() })
    }

    @Test fun couplingRejectsModifiersAboveTheReviewedEdgeBound() {
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-12", 100L, evidenceForRefs(listOf("over-limit")), emptyList(), emptyList(),
            scopeNeedIds = setOf(NeedId.ENERGY),
            couplingObservations = listOf(
                AnrCouplingObservation(NeedId.INTEGRITY, NeedId.ENERGY,
                    CouplingModifierKind.ENERGY_COST_FORECAST, 0.3, 0.8, "over-limit")
            )
        ))
        assertEquals(AnrCouplingStatus.REJECTED_OVER_LIMIT, out.couplingResults.single().status)
    }

    @Test fun eventTraceRespectsTheDeclaredCorePhaseOrder() {
        val candidates = listOf(proposal("p-order", 2.0, 0.8, 0.8))
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-13", 100L, evidenceFor(candidates) + evidenceForRefs(listOf("ordered-edge")),
            listOf(assessment()), candidates,
            couplingObservations = listOf(
                AnrCouplingObservation(NeedId.INTEGRITY, NeedId.ENERGY,
                    CouplingModifierKind.ENERGY_COST_FORECAST, 0.1, 0.8, "ordered-edge")
            )
        ))
        val phases = out.events.map { it.phase }
        assertTrue(phases.indexOf(AnrCyclePhase.ESTIMATE) < phases.indexOf(AnrCyclePhase.FORECAST))
        assertTrue(phases.indexOf(AnrCyclePhase.FORECAST) < phases.indexOf(AnrCyclePhase.COUPLE))
        assertTrue(phases.indexOf(AnrCyclePhase.COUPLE) < phases.indexOf(AnrCyclePhase.REGULATE))
        assertTrue(phases.indexOf(AnrCyclePhase.REGULATE) < phases.indexOf(AnrCyclePhase.FEASIBILITY))
        assertTrue(phases.indexOf(AnrCyclePhase.FEASIBILITY) < phases.indexOf(AnrCyclePhase.ADMISSIBILITY))
        assertTrue(phases.indexOf(AnrCyclePhase.ADMISSIBILITY) < phases.indexOf(AnrCyclePhase.PARETO_ANNOTATE))
    }


    @Test fun proposalCannotPassWhenItsReferencedEvidenceIsUnknown() {
        val candidate = proposal("p-unknown-evidence", 2.0, 0.8, 0.8)
        val unknown = AnrEvidence<Double>(
            EpistemicStatus.UNKNOWN, null, null, null,
            100L, 100L, "sensor", candidate.evidenceRefs.single()
        )
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-14", 100L, listOf(unknown), emptyList(), listOf(candidate)
        ))
        assertEquals(ProposalSetStatus.NO_FEASIBLE_PROPOSAL, out.proposalSet.status)
        assertEquals(setOf(NoFeasibleReason.REQUIRED_EVIDENCE_UNKNOWN),
            out.proposalSet.noFeasibleReport!!.reasonCodes)
    }


    @Test fun expiredAndFutureDatedProposalsAreRejectedBeforePareto() {
        val expired = proposal("p-expired", 2.0, 0.8, 0.8).copy(
            createdAtEpochMs = 50L,
            expiresAtEpochMs = 100L
        )
        val future = proposal("p-future", 2.0, 0.8, 0.8).copy(
            createdAtEpochMs = 101L,
            expiresAtEpochMs = 500L
        )
        val expiredOut = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-expired", 100L, evidenceFor(listOf(expired)), emptyList(), listOf(expired)
        ))
        val futureOut = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-future", 100L, evidenceFor(listOf(future)), emptyList(), listOf(future)
        ))
        assertEquals(ProposalSetStatus.NO_FEASIBLE_PROPOSAL, expiredOut.proposalSet.status)
        assertEquals(ProposalSetStatus.NO_FEASIBLE_PROPOSAL, futureOut.proposalSet.status)
        assertEquals(setOf(NoFeasibleReason.INVALID_CANDIDATE),
            expiredOut.proposalSet.noFeasibleReport!!.reasonCodes)
        assertEquals(setOf(NoFeasibleReason.INVALID_CANDIDATE),
            futureOut.proposalSet.noFeasibleReport!!.reasonCodes)
        assertTrue(expiredOut.proposalSet.proposals.isEmpty())
        assertTrue(futureOut.proposalSet.proposals.isEmpty())
    }

    @Test fun staleOrUnknownAssessmentMetricsAreNotConsumedOrReportedAsChronicFacts() {
        val base = assessment(NeedId.INTEGRITY, age = 20L)
        val staleCurrent = base.current.copy(evidence = base.current.evidence.copy(
            timestampEpochMs = 1L, ttlMillis = 1L
        ))
        val staleAssessment = base.copy(current = staleCurrent)
        val evidence = evidenceForRefs(listOf(
            staleAssessment.current.evidence.provenanceRef,
            staleAssessment.normative.metric!!.evidence.provenanceRef,
            staleAssessment.achievable.maximum!!.evidence.provenanceRef,
            staleAssessment.target.metric!!.evidence.provenanceRef
        )).map { e ->
            if (e.provenanceRef == staleCurrent.evidence.provenanceRef)
                e.copy(timestampEpochMs = 1L, ttlMillis = 1L) else e
        }
        val staleOut = AnrDeterministicCore.run(AnrCycleInput(
            "assessment-stale", 100L, evidence, listOf(staleAssessment), emptyList()
        ))
        assertEquals(AnrAssessmentDecisionStatus.EVIDENCE_INCOMPLETE,
            staleOut.assessmentDecisions.single().status)
        assertEquals(listOf(staleCurrent.evidence.provenanceRef),
            staleOut.assessmentDecisions.single().unavailableEvidenceRefs)
        assertTrue(staleOut.chronicShortfalls.isEmpty())

        val unknownNormative = base.normative.metric!!.copy(evidence = AnrEvidence<Double>(
            EpistemicStatus.UNKNOWN, null, null, null, 100L, 100L,
            "unknown-source", "unknown:normative"
        ))
        val unknownAssessment = base.copy(normative = base.normative.copy(metric = unknownNormative))
        val unknownEvidence = evidenceForRefs(listOf(
            unknownAssessment.current.evidence.provenanceRef,
            unknownAssessment.achievable.maximum!!.evidence.provenanceRef,
            unknownAssessment.target.metric!!.evidence.provenanceRef,
            "unknown:normative"
        )).map { e ->
            if (e.provenanceRef == "unknown:normative") AnrEvidence<Double>(
                EpistemicStatus.UNKNOWN, null, null, null, 100L, 100L,
                "unknown-source", "unknown:normative"
            ) else e
        }
        val unknownOut = AnrDeterministicCore.run(AnrCycleInput(
            "assessment-unknown", 100L, unknownEvidence, listOf(unknownAssessment), emptyList()
        ))
        assertEquals(AnrAssessmentDecisionStatus.EVIDENCE_INCOMPLETE,
            unknownOut.assessmentDecisions.single().status)
        assertTrue(unknownOut.chronicShortfalls.isEmpty())
    }

    @Test fun verifiedOutcomeIsStillOnlyLoggedInTheInitialMvp() {
        val candidate = LearningCandidate(
            "learn-verified", NeedId.COMPETENCE,
            OutcomeVerification(OutcomeVerificationStatus.VERIFIED_SUCCESS,
                listOf("verification-evidence"), 100L, "repeated result"),
            "parameter-ref", "candidate update only"
        )
        val out = AnrDeterministicCore.run(AnrCycleInput(
            "cycle-15", 100L, emptyList(), emptyList(), emptyList(),
            scopeNeedIds = setOf(NeedId.COMPETENCE),
            learningCandidates = listOf(candidate)
        ))
        assertEquals(listOf(candidate), out.learningLog)
        assertEquals("LOG_ONLY_NOT_CONSOLIDATED", out.events.last().outcome)
        assertTrue(out.events.any { it.phase == AnrCyclePhase.VERIFY_OUTCOME &&
            it.outcome.contains("VERIFIED_SUCCESS") })
    }

}
