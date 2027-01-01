package org.nexus.developmental.needs.anr

import org.junit.Assert.*
import org.junit.Test
import org.nexus.developmental.energy.aera.*

class AeraEnergyNeedAdapterTest {
    private fun <T> evidence(value: T, ref: String) = AnrEvidence(
        EpistemicStatus.MEASURED, value, 0.9, 0.9, 100L, 500L, "fixture", ref
    )

    private fun assessment(unit: String = "joule", current: Double = 0.97): NeedAssessment {
        fun metric(value: Double, ref: String) = NeedMetricValue(
            NeedId.ENERGY, "energy", unit,
            evidence(value, ref)
        )
        return NeedAssessment(
            NeedId.ENERGY,
            metric(current, "current"),
            NormativeRequirement(
                metric(0.8, "norm"), NormativeRevisionReason.INITIAL_BASELINE,
                "baseline", "energy-model-1", 100L
            ),
            AchievableEstimate(
                metric(1.0, "achievable"), AchievabilityStatus.ESTIMATED, 1_000L,
                rationale = "fixture"
            ),
            RegulatoryTarget(metric(0.9, "target"), false, null, null, "fixture"),
            NeedProgressStatus.STABLE,
            SufficiencyAssessment(
                SufficiencyStatus.UNKNOWN, SufficiencyStatus.UNKNOWN, "fixture"
            ),
            0L,
            "energy-model-1"
        )
    }

    private fun context(
        source: ChargingSourceEvidence = ChargingSourceEvidence.CONFIRMED,
        reachability: Double? = 1.0,
        unit: String = "joule"
    ) = AdaptiveBoundaryContext(
        energyUnit = unit,
        capacity = 1.0,
        taskEnergyUpperBound = 0.2,
        returnEnergyUpperBound = 0.1,
        epistemicUncertainty = 0.0,
        urgency = 0.0,
        threatSeverity = 0.0,
        costOfDelay = 0.0,
        taskImportance = 0.5,
        sourceEvidence = source,
        sourceReachabilityProbability = reachability
    )

    private fun signal(
        remaining: Double? = 0.97,
        status: SignalStatus = SignalStatus.AVAILABLE,
        timestamp: Long = 100L,
        capacity: Double = 1.0,
        ttl: Long? = 200L
    ) = SignalEnvelope(
        value = remaining?.let { EnergyStateEstimate(it, capacity, null, "profile-1") },
        status = status,
        confidence = if (remaining == null) null else 0.95,
        measurementQuality = if (remaining == null) null else 0.95,
        timestampEpochMs = timestamp,
        ttlMillis = ttl,
        sourceId = "battery-sensor",
        provenance = Provenance(ProvenanceKind.DIRECT_OBSERVATION, "battery-sample-100")
    )

    private fun adapt(
        current: SignalEnvelope<EnergyStateEstimate> = signal(),
        ctx: AdaptiveBoundaryContext = context(),
        currentMetric: Double = current.value?.remainingEnergy ?: 0.5
    ) = AeraEnergyNeedAdapter.adapt(
        assessment(current = currentMetric),
        current,
        ctx,
        evidence(NeedProgressStatus.STABLE, "energy-progress"),
        evidence(false, "energy-recovery"),
        boundaryProvenanceRef = "aera-boundary-cycle-100",
        nowEpochMs = 100L
    )

    @Test fun calmAeraBoundaryNearFullIsUsedForEnergySufficiency() {
        val input = adapt(signal(remaining = 0.97))
        assertEquals(AssessmentStatus.AVAILABLE, input.aeraBoundaryProposal.status)
        assertEquals(0.97, input.aeraBoundaryProposal.boundaries!!.eTarget, 1e-9)
        assertEquals(SufficiencyStatus.MET, AnrNeedModels.evaluate(input, 100L).sufficiency)
    }

    @Test fun energyBelowAeraTargetRemainsInsufficient() {
        val input = adapt(signal(remaining = 0.8))
        assertEquals(SufficiencyStatus.NOT_MET, AnrNeedModels.evaluate(input, 100L).sufficiency)
    }

    @Test fun unavailableChargingSourceDoesNotCreateFalseSufficiency() {
        val input = adapt(ctx = context(ChargingSourceEvidence.UNAVAILABLE, null))
        assertEquals(AssessmentStatus.UNAVAILABLE, input.aeraBoundaryProposal.status)
        assertEquals(SufficiencyStatus.UNKNOWN, AnrNeedModels.evaluate(input, 100L).sufficiency)
        assertTrue(AnrNeedModels.evaluate(input, 100L).rationale.contains("No charging source"))
    }

    @Test fun staleBatterySignalRemainsUnknown() {
        val input = adapt(current = signal(remaining = 1.0, status = SignalStatus.STALE))
        assertEquals(EpistemicStatus.UNKNOWN, input.aeraEnergyState.status)
        assertEquals(SufficiencyStatus.UNKNOWN, AnrNeedModels.evaluate(input, 100L).sufficiency)
    }

    @Test fun unconfirmedBatterySignalWithoutValueDoesNotBecomeZeroOrFull() {
        val input = adapt(current = signal(remaining = null, status = SignalStatus.UNCONFIRMED))
        assertEquals(EpistemicStatus.UNKNOWN, input.aeraEnergyState.status)
        assertNull(input.aeraEnergyState.value)
        assertEquals(SufficiencyStatus.UNKNOWN, AnrNeedModels.evaluate(input, 100L).sufficiency)
    }

    @Test fun degradedReachabilityIsPreservedAsDegradedAeraProposal() {
        val input = adapt(ctx = context(ChargingSourceEvidence.DEGRADED, 0.6))
        assertEquals(AssessmentStatus.DEGRADED, input.aeraBoundaryProposal.status)
        assertFalse(input.aeraBoundaryProposal.limitations.isEmpty())
        assertEquals(SufficiencyStatus.MET, AnrNeedModels.evaluate(input, 100L).sufficiency)
    }

    @Test fun adapterPreservesBatteryAndBoundaryProvenance() {
        val input = adapt()
        assertEquals("battery-sample-100", input.aeraEnergyState.provenanceRef)
        assertEquals("aera-boundary-cycle-100", input.boundaryEvidence.provenanceRef)
        assertEquals("battery-sensor", input.aeraEnergyState.sourceRef)
    }

    @Test fun energyMetricAndAeraBoundaryUnitsMustMatch() {
        try {
            AeraEnergyNeedAdapter.adapt(
                assessment(unit = "joule", current = 0.97),
                signal(),
                context(unit = "percent"),
                evidence(NeedProgressStatus.STABLE, "progress"),
                evidence(false, "recovery"),
                "boundary-ref",
                100L
            )
            fail("unit mismatch must be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: incompatible energy units must not be silently compared.
        }
    }



    @Test fun batteryCapacityMismatchWithAeraBoundaryRemainsUnknown() {
        val input = adapt(current = signal(remaining = 0.75, capacity = 0.8))
        assertEquals(SufficiencyStatus.UNKNOWN, AnrNeedModels.evaluate(input, 100L).sufficiency)
        assertTrue(AnrNeedModels.evaluate(input, 100L).rationale.contains("capacity"))
    }

    @Test fun inconsistentAnrAndAeraBatterySnapshotsRemainUnknown() {
        val input = adapt(current = signal(remaining = 0.97), currentMetric = 0.5)
        assertEquals(SufficiencyStatus.UNKNOWN, AnrNeedModels.evaluate(input, 100L).sufficiency)
        assertTrue(AnrNeedModels.evaluate(input, 100L).rationale.contains("does not match"))
    }

    @Test fun futureBatterySignalIsNotAcceptedAsFresh() {
        val input = adapt(current = signal(remaining = 1.0, timestamp = 101L, ttl = null))
        assertEquals(EpistemicStatus.UNKNOWN, input.aeraEnergyState.status)
        assertEquals(SufficiencyStatus.UNKNOWN, AnrNeedModels.evaluate(input, 100L).sufficiency)
    }
}
