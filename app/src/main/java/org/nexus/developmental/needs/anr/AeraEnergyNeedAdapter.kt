package org.nexus.developmental.needs.anr

import org.nexus.developmental.energy.aera.AdaptiveBoundaryContext
import org.nexus.developmental.energy.aera.AdaptiveBoundaryPolicy
import org.nexus.developmental.energy.aera.EnergyStateEstimate
import org.nexus.developmental.energy.aera.ProvenanceKind
import org.nexus.developmental.energy.aera.SignalEnvelope
import org.nexus.developmental.energy.aera.SignalStatus

/**
 * Explicit adapter from the frozen AERA Stage 1a contracts into the ANR
 * ENERGY NeedModel. AERA remains the only owner of energy-boundary policy.
 *
 * The adapter is pure: it does not select goals/actions, invoke a Gate,
 * access World state, or mutate either subsystem.
 */
object AeraEnergyNeedAdapter {
    fun adapt(
        assessment: NeedAssessment,
        currentEnergy: SignalEnvelope<EnergyStateEstimate>,
        boundaryContext: AdaptiveBoundaryContext,
        progress: AnrEvidence<NeedProgressStatus>,
        meaningfulRecoveryVerified: AnrEvidence<Boolean>,
        boundaryProvenanceRef: String,
        nowEpochMs: Long,
        boundaryTtlMillis: Long = 1_000L
    ): EnergyNeedModelInput {
        require(assessment.needId == NeedId.ENERGY)
        require(assessment.current.unit == boundaryContext.energyUnit) {
            "ANR ENERGY metric unit must match the AERA boundary energy unit"
        }
        require(boundaryProvenanceRef.isNotBlank())
        require(nowEpochMs >= 0L && boundaryTtlMillis >= 0L)

        val proposal = AdaptiveBoundaryPolicy.propose(boundaryContext)
        val stateEvidence = toAnrEvidence(currentEnergy, nowEpochMs)
        val boundaryEvidence = AnrEvidence(
            status = EpistemicStatus.ESTIMATED,
            value = true,
            confidence = null,
            measurementQuality = null,
            timestampEpochMs = nowEpochMs,
            ttlMillis = boundaryTtlMillis,
            sourceRef = "aera-adaptive-boundary-policy",
            provenanceRef = boundaryProvenanceRef
        )
        return EnergyNeedModelInput(
            assessment = assessment,
            aeraBoundaryProposal = proposal,
            boundaryEvidence = boundaryEvidence,
            aeraEnergyState = stateEvidence,
            progress = progress,
            meaningfulRecoveryVerified = meaningfulRecoveryVerified
        )
    }

    private fun toAnrEvidence(
        signal: SignalEnvelope<EnergyStateEstimate>,
        nowEpochMs: Long
    ): AnrEvidence<EnergyStateEstimate> {
        val usable = signal.status !in setOf(
            SignalStatus.MISSING, SignalStatus.STALE, SignalStatus.INVALID
        ) && signal.timestampEpochMs <= nowEpochMs &&
            signal.isFreshAt(nowEpochMs) && signal.value != null

        if (!usable) {
            return AnrEvidence(
                status = EpistemicStatus.UNKNOWN,
                value = null,
                confidence = null,
                measurementQuality = null,
                timestampEpochMs = signal.timestampEpochMs,
                ttlMillis = signal.ttlMillis,
                sourceRef = signal.sourceId,
                provenanceRef = signal.provenance.sourceRef
            )
        }

        val epistemicStatus = if (
            signal.status == SignalStatus.UNCONFIRMED ||
            signal.provenance.kind != ProvenanceKind.DIRECT_OBSERVATION
        ) EpistemicStatus.ESTIMATED else EpistemicStatus.MEASURED

        return AnrEvidence(
            status = epistemicStatus,
            value = signal.value,
            confidence = signal.confidence,
            measurementQuality = signal.measurementQuality,
            timestampEpochMs = signal.timestampEpochMs,
            ttlMillis = signal.ttlMillis,
            sourceRef = signal.sourceId,
            provenanceRef = signal.provenance.sourceRef
        )
    }
}
