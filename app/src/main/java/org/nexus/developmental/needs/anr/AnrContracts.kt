package org.nexus.developmental.needs.anr

/**
 * ANR-0 contract surface.
 *
 * These types are deliberately isolated from Living Agent runtime code.
 * They describe assessments and advisory proposals; they do not execute actions,
 * select goals, access World state, or authorize execution through a Safety Gate.
 */

enum class NeedId { ENERGY, INTEGRITY, INFORMATION, COMPETENCE, EXPLORATION }

enum class EpistemicStatus { MEASURED, ESTIMATED, FORECAST, UNKNOWN }

data class NumericInterval(
    val lower: Double,
    val upper: Double
) {
    init {
        require(lower.isFinite() && upper.isFinite())
        require(lower <= upper)
    }
}

/**
 * Generic evidence envelope. UNKNOWN is represented explicitly and cannot
 * carry a fabricated value, confidence, quality or numeric interval.
 */
data class AnrEvidence<T>(
    val status: EpistemicStatus,
    val value: T?,
    val confidence: Double?,
    val measurementQuality: Double?,
    val timestampEpochMs: Long,
    val ttlMillis: Long?,
    val sourceRef: String,
    val provenanceRef: String,
    val numericBounds: NumericInterval? = null
) {
    init {
        require(timestampEpochMs >= 0L)
        require(ttlMillis == null || ttlMillis >= 0L)
        require(sourceRef.isNotBlank() && provenanceRef.isNotBlank())
        require(confidence == null || confidence.isFinite() && confidence in 0.0..1.0)
        require(measurementQuality == null ||
            measurementQuality.isFinite() && measurementQuality in 0.0..1.0)
        require(status != EpistemicStatus.UNKNOWN ||
            value == null && confidence == null && measurementQuality == null && numericBounds == null)
        require(status == EpistemicStatus.UNKNOWN || value != null)
    }

    fun isFreshAt(nowEpochMs: Long): Boolean {
        require(nowEpochMs >= 0L)
        if (status == EpistemicStatus.UNKNOWN || timestampEpochMs > nowEpochMs) return false
        val ttl = ttlMillis ?: return true
        return nowEpochMs - timestampEpochMs <= ttl
    }
}

data class NeedMetricValue(
    val needId: NeedId,
    val metricId: String,
    val unit: String,
    val evidence: AnrEvidence<Double>
) {
    init {
        require(metricId.isNotBlank() && unit.isNotBlank())
        require(evidence.value == null || evidence.value.isFinite())
        evidence.value?.let { value ->
            evidence.numericBounds?.let { bounds ->
                require(value in bounds.lower..bounds.upper)
            }
        }
    }

    val valueOrNull: Double? get() = evidence.value
}

enum class NormativeRevisionReason {
    NOT_ESTABLISHED,
    INITIAL_BASELINE,
    FORECAST_LOAD,
    THREAT_TRAJECTORY,
    RECOVERY_DYNAMICS,
    VALIDATED_CAPACITY_CHANGE,
    DEVELOPMENTAL_CHANGE
}

/**
 * A normative requirement may change only for an explicit model reason.
 * Resource shortage and failed satisfaction are intentionally not valid reasons.
 */
data class NormativeRequirement(
    val metric: NeedMetricValue,
    val revisionReason: NormativeRevisionReason,
    val revisionRef: String,
    val modelVersion: String,
    val effectiveAtEpochMs: Long
) {
    init {
        require(revisionRef.isNotBlank() && modelVersion.isNotBlank())
        require(effectiveAtEpochMs >= 0L)
        require(revisionReason != NormativeRevisionReason.NOT_ESTABLISHED ||
            metric.valueOrNull == null)
    }
}

enum class AchievabilityStatus { CONFIRMED, ESTIMATED, PARTIAL, UNKNOWN, UNAVAILABLE }

data class AchievableEstimate(
    val maximum: NeedMetricValue?,
    val status: AchievabilityStatus,
    val horizonMillis: Long,
    val limitingFactors: List<String> = emptyList(),
    val rationale: String
) {
    init {
        require(horizonMillis >= 0L)
        require(limitingFactors.none { it.isBlank() })
        require(rationale.isNotBlank())
        require(status != AchievabilityStatus.CONFIRMED || maximum?.valueOrNull != null)
        require(status !in setOf(AchievabilityStatus.UNKNOWN, AchievabilityStatus.UNAVAILABLE) ||
            maximum == null || maximum.valueOrNull == null)
    }
}

data class RegulatoryTarget(
    val metric: NeedMetricValue?,
    val reducedDueToConstraints: Boolean,
    val reductionReason: String?,
    val reviewAtEpochMs: Long?,
    val rationale: String
) {
    init {
        require(!reducedDueToConstraints || !reductionReason.isNullOrBlank())
        require(reviewAtEpochMs == null || reviewAtEpochMs >= 0L)
        require(!reducedDueToConstraints || reviewAtEpochMs != null)
        require(rationale.isNotBlank())
    }
}

enum class NeedProgressStatus {
    IMPROVING, STABLE, DECLINING, NO_MEANINGFUL_PROGRESS, UNKNOWN
}

enum class SufficiencyStatus { MET, NOT_MET, UNKNOWN }

data class SufficiencyAssessment(
    val coreCheck: SufficiencyStatus,
    val needModelCheck: SufficiencyStatus,
    val rationale: String
) {
    init { require(rationale.isNotBlank()) }

    /** Both the shared check and the specialized model check must pass. */
    val overall: SufficiencyStatus
        get() = when {
            coreCheck == SufficiencyStatus.NOT_MET ||
                needModelCheck == SufficiencyStatus.NOT_MET -> SufficiencyStatus.NOT_MET
            coreCheck == SufficiencyStatus.MET &&
                needModelCheck == SufficiencyStatus.MET -> SufficiencyStatus.MET
            else -> SufficiencyStatus.UNKNOWN
        }
}

data class NeedAssessment(
    val needId: NeedId,
    val current: NeedMetricValue,
    val normative: NormativeRequirement,
    val achievable: AchievableEstimate,
    val target: RegulatoryTarget,
    val progress: NeedProgressStatus,
    val sufficiency: SufficiencyAssessment,
    val meaningfulProgressAgeCycles: Long?,
    val modelVersion: String
) {
    init {
        require(modelVersion.isNotBlank())
        require(meaningfulProgressAgeCycles == null || meaningfulProgressAgeCycles >= 0L)
        val reference = current
        require(reference.needId == needId)
        listOfNotNull(normative.metric, achievable.maximum, target.metric).forEach {
            require(it.needId == needId)
            require(it.metricId == reference.metricId)
            require(it.unit == reference.unit)
        }
        require(!AnrContractRules.targetExceedsAchievable(target.metric, achievable.maximum))
        require(target.metric?.valueOrNull == null || achievable.maximum?.valueOrNull != null)
    }
}

data class PressureSignal(
    val value: Double?,
    val confidence: Double?,
    val status: EpistemicStatus,
    val scaleRef: String,
    val evidenceRef: String
) {
    init {
        require(value == null || value.isFinite() && value in 0.0..1.0)
        require(confidence == null || confidence.isFinite() && confidence in 0.0..1.0)
        require(scaleRef.isNotBlank() && evidenceRef.isNotBlank())
        require(status != EpistemicStatus.UNKNOWN || value == null && confidence == null)
        require(status == EpistemicStatus.UNKNOWN || value != null)
    }
}

/** These dimensions are not merged into one scalar score. */
data class NeedPressure(
    val urgency: PressureSignal,
    val importance: PressureSignal,
    val threatSeverity: PressureSignal,
    val costOfDelay: PressureSignal
)

enum class FeasibilityStatus { CONFIRMED_FEASIBLE, ESTIMATED_FEASIBLE, UNCONFIRMED, INFEASIBLE }

enum class ReachabilityStatus { CONFIRMED, ESTIMATED, UNCONFIRMED, UNREACHABLE }

data class CandidateCost(
    val expectedCost: Double?,
    val conservativeUpperBound: Double?,
    val unit: String,
    val evidenceStatus: EpistemicStatus,
    val modelConfidence: Double?,
    val measurementQuality: Double?
) {
    init {
        require(expectedCost == null || expectedCost.isFinite() && expectedCost >= 0.0)
        require(conservativeUpperBound == null ||
            conservativeUpperBound.isFinite() && conservativeUpperBound >= 0.0)
        require(unit.isNotBlank())
        require(modelConfidence == null ||
            modelConfidence.isFinite() && modelConfidence in 0.0..1.0)
        require(measurementQuality == null ||
            measurementQuality.isFinite() && measurementQuality in 0.0..1.0)
        require(expectedCost == null || conservativeUpperBound == null ||
            expectedCost <= conservativeUpperBound)
        require(evidenceStatus != EpistemicStatus.UNKNOWN ||
            expectedCost == null && conservativeUpperBound == null &&
                modelConfidence == null && measurementQuality == null)
        require(evidenceStatus == EpistemicStatus.UNKNOWN ||
            expectedCost != null || conservativeUpperBound != null)
    }
}

data class CandidateFeasibility(
    val status: FeasibilityStatus,
    val reachability: ReachabilityStatus,
    val conditionalReachabilityProbability: Double?,
    val actionCost: CandidateCost,
    val successProbability: Double?,
    val rationale: String
) {
    init {
        require(conditionalReachabilityProbability == null ||
            conditionalReachabilityProbability.isFinite() &&
                conditionalReachabilityProbability in 0.0..1.0)
        require(successProbability == null ||
            successProbability.isFinite() && successProbability in 0.0..1.0)
        require(rationale.isNotBlank())
        require(status != FeasibilityStatus.CONFIRMED_FEASIBLE ||
            reachability == ReachabilityStatus.CONFIRMED &&
                conditionalReachabilityProbability != null &&
                conditionalReachabilityProbability > 0.0 &&
                actionCost.conservativeUpperBound != null)
        require(status !in setOf(
            FeasibilityStatus.CONFIRMED_FEASIBLE,
            FeasibilityStatus.ESTIMATED_FEASIBLE
        ) || reachability != ReachabilityStatus.UNREACHABLE)
        require(reachability != ReachabilityStatus.CONFIRMED ||
            conditionalReachabilityProbability != null &&
                conditionalReachabilityProbability > 0.0)
        require(reachability != ReachabilityStatus.UNREACHABLE ||
            conditionalReachabilityProbability == null ||
                conditionalReachabilityProbability == 0.0)
    }
}

enum class ProposalOrigin { ADVISORY, ENVELOPE_DERIVED }

data class ThreatTradeOff(
    val reserveDrawdown: Double,
    val estimatedRisk: Double?,
    val estimatedInactionCost: Double?,
    val rationale: String,
    val reassessWhen: String
) {
    init {
        require(reserveDrawdown.isFinite() && reserveDrawdown >= 0.0)
        require(estimatedRisk == null || estimatedRisk.isFinite() && estimatedRisk >= 0.0)
        require(estimatedInactionCost == null ||
            estimatedInactionCost.isFinite() && estimatedInactionCost >= 0.0)
        require(rationale.isNotBlank() && reassessWhen.isNotBlank())
    }
}

data class AnrProposal(
    val proposalId: String,
    val needId: NeedId,
    val intentRef: String,
    val rationale: String,
    val pressure: NeedPressure,
    val feasibility: CandidateFeasibility,
    val origin: ProposalOrigin,
    val threatTradeOff: ThreatTradeOff?,
    val evidenceRefs: List<String>,
    val modelVersion: String,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val paretoDominatedBy: List<String> = emptyList()
) {
    init {
        require(proposalId.isNotBlank() && intentRef.isNotBlank() && rationale.isNotBlank())
        require(evidenceRefs.none { it.isBlank() } && modelVersion.isNotBlank())
        require(createdAtEpochMs >= 0L && expiresAtEpochMs > createdAtEpochMs)
        require(paretoDominatedBy.none { it.isBlank() || it == proposalId })
    }
}

enum class NoFeasibleReason {
    ENVELOPE_CONSTRAINT,
    RESOURCE_INFEASIBLE,
    UNREACHABLE,
    REQUIRED_EVIDENCE_UNKNOWN,
    INVALID_CANDIDATE
}

data class NoFeasibleOptionReport(
    val affectedNeeds: Set<NeedId>,
    val reasonCodes: Set<NoFeasibleReason>,
    val rejectedCandidateRefs: List<String>,
    val uncoveredRequirementRefs: List<String>,
    val informationGatheringMayHelp: Boolean,
    val rationale: String,
    val createdAtEpochMs: Long
) {
    init {
        require(affectedNeeds.isNotEmpty())
        require(reasonCodes.isNotEmpty())
        require(rejectedCandidateRefs.none { it.isBlank() })
        require(uncoveredRequirementRefs.none { it.isBlank() })
        require(rationale.isNotBlank() && createdAtEpochMs >= 0L)
    }
}

enum class ProposalSetStatus { READY, NO_FEASIBLE_PROPOSAL }

data class AnrProposalSet(
    val status: ProposalSetStatus,
    val proposals: List<AnrProposal>,
    val noFeasibleReport: NoFeasibleOptionReport?
) {
    init {
        require(proposals.map { it.proposalId }.distinct().size == proposals.size)
        require(status != ProposalSetStatus.READY ||
            proposals.none { it.feasibility.status == FeasibilityStatus.INFEASIBLE })
        require(
            (status == ProposalSetStatus.READY && proposals.isNotEmpty() && noFeasibleReport == null) ||
                (status == ProposalSetStatus.NO_FEASIBLE_PROPOSAL &&
                    proposals.isEmpty() && noFeasibleReport != null)
        )
    }
}

enum class OutcomeVerificationStatus {
    UNVERIFIED, VERIFIED_SUCCESS, VERIFIED_PARTIAL, VERIFIED_FAILURE
}

data class OutcomeVerification(
    val status: OutcomeVerificationStatus,
    val evidenceRefs: List<String>,
    val verifiedAtEpochMs: Long?,
    val rationale: String
) {
    init {
        require(evidenceRefs.none { it.isBlank() })
        require(verifiedAtEpochMs == null || verifiedAtEpochMs >= 0L)
        require(rationale.isNotBlank())
        require(status == OutcomeVerificationStatus.UNVERIFIED ||
            verifiedAtEpochMs != null && evidenceRefs.isNotEmpty())
        require(status != OutcomeVerificationStatus.UNVERIFIED || verifiedAtEpochMs == null)
    }
}

enum class LearningMode { LOG_ONLY, CONTROLLED_UPDATE }

data class LearningCandidate(
    val candidateId: String,
    val needId: NeedId,
    val outcome: OutcomeVerification,
    val proposedParameterRef: String,
    val rationale: String
) {
    init {
        require(candidateId.isNotBlank() && proposedParameterRef.isNotBlank())
        require(rationale.isNotBlank())
    }

    /** Even later controlled learning cannot consolidate an unverified outcome. */
    val eligibleForConsolidation: Boolean
        get() = outcome.status != OutcomeVerificationStatus.UNVERIFIED &&
            outcome.evidenceRefs.isNotEmpty()
}
