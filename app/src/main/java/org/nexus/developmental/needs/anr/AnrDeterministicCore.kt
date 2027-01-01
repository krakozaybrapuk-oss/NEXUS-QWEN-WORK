package org.nexus.developmental.needs.anr

/**
 * ANR-1 deterministic, side-effect-free orchestration.
 *
 * This layer consumes agent-visible evidence and already-produced need-model
 * assessments/proposals. It never reads World state, executes actions, selects
 * goals, or authorizes execution. Domain estimation/forecasting remains behind
 * explicit ports for the later model stage.
 */
enum class AnrEvidenceDecisionStatus { ACCEPTED, UNKNOWN_PRESERVED, REJECTED_STALE, REJECTED_FUTURE }

enum class AnrAssessmentDecisionStatus { ACCEPTED, EVIDENCE_INCOMPLETE }

data class AnrAssessmentDecision(
    val needId: NeedId,
    val status: AnrAssessmentDecisionStatus,
    val evidenceRefs: List<String>,
    val unavailableEvidenceRefs: List<String>,
    val rationale: String
)

data class AnrEvidenceDecision(
    val evidenceRef: String,
    val status: AnrEvidenceDecisionStatus,
    val usableAsNumericInput: Boolean,
    val rationale: String
)

enum class AnrCyclePhase {
    INGEST, VALIDATE_EVIDENCE, ESTIMATE, FORECAST, COUPLE, REGULATE,
    FEASIBILITY, ADMISSIBILITY, PARETO_ANNOTATE, ARBITRATE_REPORT, PROPOSE,
    OUTCOME_RECEIVE, VERIFY_OUTCOME, LEARN_LOG
}

data class AnrCycleEvent(
    val cycleId: String,
    val phase: AnrCyclePhase,
    val sequence: Int,
    val subjectRef: String,
    val outcome: String
)

data class AnrCouplingObservation(
    val source: NeedId,
    val target: NeedId,
    val modifierKind: CouplingModifierKind,
    /** Signed, normalized modifier. Null explicitly means unknown. */
    val value: Double?,
    val confidence: Double?,
    val evidenceRef: String
) {
    init {
        require(source != target)
        require(value == null || value.isFinite() && value in -1.0..1.0)
        require(confidence == null || confidence.isFinite() && confidence in 0.0..1.0)
        require(evidenceRef.isNotBlank())
        require(value != null || confidence == null)
    }
}

enum class AnrCouplingStatus { ACCEPTED_FOR_DOWNSTREAM_MODEL_APPLICATION, UNAVAILABLE, REJECTED_UNDECLARED_EDGE, REJECTED_OVER_LIMIT }

data class AnrCouplingResult(
    val source: NeedId,
    val target: NeedId,
    val modifierKind: CouplingModifierKind,
    val value: Double?,
    val confidence: Double?,
    val evidenceRef: String,
    val status: AnrCouplingStatus,
    val rationale: String
)

data class AnrChronicShortfall(
    val needId: NeedId,
    val cyclesWithoutMeaningfulProgress: Long,
    val normativeValue: Double?,
    val achievableValue: Double?,
    val uncoveredRequirement: Double?,
    val assessmentRef: String,
    val rationale: String
)

data class AnrCycleInput(
    val cycleId: String,
    val nowEpochMs: Long,
    val evidence: List<AnrEvidence<*>>,
    val assessments: List<NeedAssessment>,
    val proposals: List<AnrProposal>,
    /** Explicit cycle scope when a cycle has no proposals or assessments yet. */
    val scopeNeedIds: Set<NeedId> = emptySet(),
    val couplingObservations: List<AnrCouplingObservation> = emptyList(),
    val chronicShortfallReviewAfterCycles: Long = 10L,
    val learningCandidates: List<LearningCandidate> = emptyList()
) {
    init {
        require(cycleId.isNotBlank())
        require(nowEpochMs >= 0L)
        require(chronicShortfallReviewAfterCycles >= 1L)
        require(assessments.map { it.needId }.distinct().size == assessments.size)
        require(proposals.map { it.proposalId }.distinct().size == proposals.size)
        require(proposals.isNotEmpty() || assessments.isNotEmpty() || scopeNeedIds.isNotEmpty()) {
            "An empty proposal cycle requires an explicit need scope or assessment"
        }
    }
}

data class AnrCycleOutput(
    val cycleId: String,
    val evidenceDecisions: List<AnrEvidenceDecision>,
    val assessmentDecisions: List<AnrAssessmentDecision>,
    val couplingResults: List<AnrCouplingResult>,
    val proposalSet: AnrProposalSet,
    val chronicShortfalls: List<AnrChronicShortfall>,
    val learningLog: List<LearningCandidate>,
    val events: List<AnrCycleEvent>
)

/** Pure core: identical input produces identical output and event ordering. */
object AnrDeterministicCore {
    fun run(input: AnrCycleInput): AnrCycleOutput {
        val events = mutableListOf<AnrCycleEvent>()
        fun record(phase: AnrCyclePhase, subject: String, outcome: String) {
            events += AnrCycleEvent(input.cycleId, phase, events.size, subject, outcome)
        }

        record(AnrCyclePhase.INGEST, input.cycleId, "EVIDENCE_ASSESSMENTS_AND_CANDIDATES_RECEIVED")

        val evidenceDecisions = input.evidence.mapIndexed { index, evidence ->
            val ref = evidence.provenanceRef
            val decision = when {
                evidence.status == EpistemicStatus.UNKNOWN ->
                    AnrEvidenceDecision(ref, AnrEvidenceDecisionStatus.UNKNOWN_PRESERVED, false,
                        "UNKNOWN remains explicit; no numeric default is introduced")
                evidence.timestampEpochMs > input.nowEpochMs ->
                    AnrEvidenceDecision(ref, AnrEvidenceDecisionStatus.REJECTED_FUTURE, false,
                        "Evidence timestamp is later than the cycle time")
                !evidence.isFreshAt(input.nowEpochMs) ->
                    AnrEvidenceDecision(ref, AnrEvidenceDecisionStatus.REJECTED_STALE, false,
                        "Evidence is outside its declared freshness window")
                else ->
                    AnrEvidenceDecision(ref, AnrEvidenceDecisionStatus.ACCEPTED, true,
                        "Evidence is timestamp-valid and fresh")
            }
            record(AnrCyclePhase.VALIDATE_EVIDENCE, "evidence:$index", decision.status.name)
            decision
        }


        val evidenceByRef = evidenceDecisions.groupBy { it.evidenceRef }

        fun assessmentEvidenceItems(assessment: NeedAssessment): List<AnrEvidence<*>> =
            listOfNotNull(
                assessment.current.evidence,
                assessment.normative.metric.evidence,
                assessment.achievable.maximum?.evidence,
                assessment.target.metric?.evidence
            )

        val assessmentDecisions = input.assessments.map { assessment ->
            val evidenceItems = assessmentEvidenceItems(assessment)
            val refs = evidenceItems.map { it.provenanceRef }
            val unavailable = evidenceItems.filter { item ->
                val matches = evidenceByRef[item.provenanceRef].orEmpty()
                item.status == EpistemicStatus.UNKNOWN ||
                    item.timestampEpochMs > input.nowEpochMs ||
                    !item.isFreshAt(input.nowEpochMs) ||
                    matches.size != 1 ||
                    matches.single().status != AnrEvidenceDecisionStatus.ACCEPTED
            }.map { it.provenanceRef }.distinct().sorted()
            val status = if (unavailable.isEmpty()) AnrAssessmentDecisionStatus.ACCEPTED
                else AnrAssessmentDecisionStatus.EVIDENCE_INCOMPLETE
            record(AnrCyclePhase.ESTIMATE, assessment.needId.name, status.name)
            record(AnrCyclePhase.FORECAST, assessment.needId.name,
                if (status == AnrAssessmentDecisionStatus.ACCEPTED)
                    "FORECAST_VALUES_CONSUMED_FROM_NEED_MODEL; FORECAST_PORT_NOT_YET_WIRED"
                else "ASSESSMENT_NUMERIC_EVIDENCE_NOT_CONSUMED")
            AnrAssessmentDecision(
                assessment.needId, status, refs.sorted(), unavailable,
                if (unavailable.isEmpty()) "All referenced assessment metrics have unique fresh accepted evidence"
                else "One or more assessment metric references are missing, ambiguous, stale, future-dated or UNKNOWN"
            )
        }

        val acceptedAssessmentNeeds = assessmentDecisions.filter {
            it.status == AnrAssessmentDecisionStatus.ACCEPTED
        }.map { it.needId }.toSet()

        // The fixed table is checked and traversed once. No recursive propagation.
        val tableValid = AnrContractRules.isAcyclic(AnrMvpCouplingTable.edges)
        require(tableValid) { "MVP coupling table must remain acyclic" }
        val couplingResults = input.couplingObservations.map { observation ->
            val edge = AnrMvpCouplingTable.edges.firstOrNull {
                it.source == observation.source && it.target == observation.target &&
                    it.modifierKind == observation.modifierKind
            }
            val result = when {
                edge == null -> AnrCouplingResult(
                    observation.source, observation.target, observation.modifierKind,
                    null, null, observation.evidenceRef, AnrCouplingStatus.REJECTED_UNDECLARED_EDGE,
                    "Observation is not present in the reviewed static coupling table"
                )
                evidenceByRef[observation.evidenceRef].orEmpty().size != 1 ||
                    evidenceByRef[observation.evidenceRef]?.singleOrNull()?.status != AnrEvidenceDecisionStatus.ACCEPTED -> AnrCouplingResult(
                    observation.source, observation.target, observation.modifierKind,
                    null, null, observation.evidenceRef, AnrCouplingStatus.UNAVAILABLE,
                    "Coupling evidence is missing, ambiguous, stale, future-dated or UNKNOWN"
                )
                observation.value == null -> AnrCouplingResult(
                    observation.source, observation.target, observation.modifierKind,
                    null, null, observation.evidenceRef, AnrCouplingStatus.UNAVAILABLE,
                    "Required coupling input is unknown; no numeric modifier is fabricated"
                )
                kotlin.math.abs(observation.value) > edge.maximumAbsoluteModifier ->
                    AnrCouplingResult(
                        observation.source, observation.target, observation.modifierKind,
                        null, null, observation.evidenceRef, AnrCouplingStatus.REJECTED_OVER_LIMIT,
                        "Modifier exceeds the edge's reviewed absolute bound"
                    )
                else -> AnrCouplingResult(
                    observation.source, observation.target, observation.modifierKind,
                    observation.value,
                    observation.confidence,
                    observation.evidenceRef,
                    AnrCouplingStatus.ACCEPTED_FOR_DOWNSTREAM_MODEL_APPLICATION,
                    "Bounded static edge accepted once; domain model must apply it to its declared forecast/cost/uncertainty input"
                )
            }
            record(AnrCyclePhase.COUPLE, observation.evidenceRef, result.status.name)
            result
        }


        input.assessments.forEach { assessment ->
            val accepted = assessmentDecisions.first {
                it.needId == assessment.needId
            }.status == AnrAssessmentDecisionStatus.ACCEPTED
            record(AnrCyclePhase.REGULATE, assessment.needId.name,
                if (accepted) "N_A_T_AND_SUFFICIENCY_PRESERVED"
                else "REGULATION_BLOCKED_BY_INCOMPLETE_EVIDENCE")
        }

        val accepted = mutableListOf<AnrProposal>()
        val rejected = mutableListOf<Pair<AnrProposal, NoFeasibleReason>>()

        input.proposals.forEach { proposal ->
            val feasibility = proposal.feasibility
            val missingOrUnusableEvidence = proposal.evidenceRefs.isEmpty() ||
                proposal.evidenceRefs.any { ref ->
                    val matches = evidenceByRef[ref].orEmpty()
                    matches.size != 1 || matches.single().status != AnrEvidenceDecisionStatus.ACCEPTED
                }
            val reason = when {
                proposal.createdAtEpochMs > input.nowEpochMs ||
                    proposal.expiresAtEpochMs <= input.nowEpochMs ->
                    NoFeasibleReason.INVALID_CANDIDATE
                missingOrUnusableEvidence -> NoFeasibleReason.REQUIRED_EVIDENCE_UNKNOWN
                feasibility.status == FeasibilityStatus.INFEASIBLE ->
                    NoFeasibleReason.RESOURCE_INFEASIBLE
                feasibility.status == FeasibilityStatus.UNCONFIRMED ->
                    NoFeasibleReason.REQUIRED_EVIDENCE_UNKNOWN
                feasibility.reachability == ReachabilityStatus.UNREACHABLE ->
                    NoFeasibleReason.UNREACHABLE
                feasibility.reachability == ReachabilityStatus.UNCONFIRMED ->
                    NoFeasibleReason.REQUIRED_EVIDENCE_UNKNOWN
                feasibility.actionCost.conservativeUpperBound == null ->
                    NoFeasibleReason.REQUIRED_EVIDENCE_UNKNOWN
                feasibility.conditionalReachabilityProbability == null ||
                    feasibility.conditionalReachabilityProbability <= 0.0 ->
                    NoFeasibleReason.REQUIRED_EVIDENCE_UNKNOWN
                else -> null
            }
            record(AnrCyclePhase.FEASIBILITY, proposal.proposalId, feasibility.status.name)
            if (reason == null) {
                accepted += proposal
                record(AnrCyclePhase.ADMISSIBILITY, proposal.proposalId, "ADMISSIBLE")
            } else {
                rejected += proposal to reason
                record(AnrCyclePhase.ADMISSIBILITY, proposal.proposalId, "REJECTED:${reason.name}")
            }
        }

        // Pareto is annotation only. Unknown dimensions make a pair incomparable.
        val annotated = accepted.map { candidate ->
            val dominators = accepted.filter { other ->
                other.proposalId != candidate.proposalId && dominates(other, candidate)
            }.map { it.proposalId }.sorted()
            candidate.copy(paretoDominatedBy = dominators)
        }.sortedWith(compareBy<AnrProposal>({ it.needId.ordinal }, { it.proposalId }))

        annotated.forEach { record(AnrCyclePhase.PARETO_ANNOTATE, it.proposalId,
            if (it.paretoDominatedBy.isEmpty()) "NON_DOMINATED_OR_INCOMPARABLE"
            else "DOMINATED_BY:${it.paretoDominatedBy.joinToString(",")}") }

        val proposalSet = if (annotated.isNotEmpty()) {
            AnrProposalSet(ProposalSetStatus.READY, annotated, null)
        } else {
            val reasons = rejected.map { it.second }.toSet().ifEmpty {
                setOf(NoFeasibleReason.INVALID_CANDIDATE)
            }
            val needs = rejected.map { it.first.needId }.toSet() +
                input.assessments.map { it.needId }.toSet() + input.scopeNeedIds
            val report = NoFeasibleOptionReport(
                affectedNeeds = needs,
                reasonCodes = reasons,
                rejectedCandidateRefs = rejected.map { it.first.proposalId }.sorted(),
                uncoveredRequirementRefs = input.assessments.filter { it.needId in acceptedAssessmentNeeds }.mapNotNull { assessment ->
                    val n = assessment.normative.metric.valueOrNull
                    val a = assessment.achievable.maximum?.valueOrNull
                    if (n != null && a != null && n > a) "assessment:${assessment.needId.name}:${assessment.modelVersion}" else null
                }.sorted(),
                informationGatheringMayHelp = reasons.any {
                    it == NoFeasibleReason.REQUIRED_EVIDENCE_UNKNOWN
                },
                rationale = "No candidate passed ANR admissibility; this is a report, not an action command",
                createdAtEpochMs = input.nowEpochMs
            )
            AnrProposalSet(ProposalSetStatus.NO_FEASIBLE_PROPOSAL, emptyList(), report)
        }
        record(AnrCyclePhase.ARBITRATE_REPORT, input.cycleId, proposalSet.status.name)
        record(AnrCyclePhase.PROPOSE, input.cycleId,
            "ADVISORY_OUTPUT_ONLY; DETERMINISTIC_ORDER=NEED_ID_THEN_PROPOSAL_ID")

        val chronic = input.assessments.filter { it.needId in acceptedAssessmentNeeds }.mapNotNull { assessment ->
            val age = assessment.meaningfulProgressAgeCycles ?: return@mapNotNull null
            if (age < input.chronicShortfallReviewAfterCycles ||
                assessment.sufficiency.overall == SufficiencyStatus.MET) return@mapNotNull null
            val normative = assessment.normative.metric.valueOrNull
            val achievable = assessment.achievable.maximum?.valueOrNull
            AnrChronicShortfall(
                needId = assessment.needId,
                cyclesWithoutMeaningfulProgress = age,
                normativeValue = normative,
                achievableValue = achievable,
                uncoveredRequirement = if (normative != null && achievable != null)
                    (normative - achievable).coerceAtLeast(0.0) else null,
                assessmentRef = "${assessment.needId.name}:${assessment.modelVersion}",
                rationale = "Persistent shortfall is visible to Decision Nexus; normative need is not reduced"
            )
        }

        val learningLog = input.learningCandidates.sortedBy { it.candidateId }
        learningLog.forEach { candidate ->
            record(AnrCyclePhase.OUTCOME_RECEIVE, candidate.candidateId, "OUTCOME_CANDIDATE_RECEIVED")
            record(AnrCyclePhase.VERIFY_OUTCOME, candidate.candidateId,
                "VERIFICATION_STATUS_CONSUMED_NOT_RECOMPUTED:${candidate.outcome.status.name}")
            record(AnrCyclePhase.LEARN_LOG, candidate.candidateId, "LOG_ONLY_NOT_CONSOLIDATED")
        }

        return AnrCycleOutput(
            cycleId = input.cycleId,
            evidenceDecisions = evidenceDecisions,
            assessmentDecisions = assessmentDecisions,
            couplingResults = couplingResults,
            proposalSet = proposalSet,
            chronicShortfalls = chronic,
            learningLog = learningLog,
            events = events
        )
    }

    private fun dominates(a: AnrProposal, b: AnrProposal): Boolean {
        // Costs are comparable only inside the same need model and unit.
        if (a.needId != b.needId || a.feasibility.actionCost.unit != b.feasibility.actionCost.unit) return false
        val ac = a.feasibility.actionCost.conservativeUpperBound ?: return false
        val bc = b.feasibility.actionCost.conservativeUpperBound ?: return false
        val ar = a.feasibility.conditionalReachabilityProbability ?: return false
        val br = b.feasibility.conditionalReachabilityProbability ?: return false
        val asuccess = a.feasibility.successProbability ?: return false
        val bsuccess = b.feasibility.successProbability ?: return false
        val noWorse = ac <= bc && ar >= br && asuccess >= bsuccess
        val strictlyBetter = ac < bc || ar > br || asuccess > bsuccess
        return noWorse && strictlyBetter
    }
}
