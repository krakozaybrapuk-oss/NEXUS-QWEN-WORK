package org.nexus.developmental.needs.anr

import org.junit.Assert.*
import org.junit.Test

class AnrNeedModelsTest {
    private fun <T> ev(value:T?, ref:String, now:Long=100L, status:EpistemicStatus=
        if(value==null) EpistemicStatus.UNKNOWN else EpistemicStatus.MEASURED
    ) = AnrEvidence(status,value,
        if(status==EpistemicStatus.UNKNOWN) null else 0.9,
        if(status==EpistemicStatus.UNKNOWN) null else 0.9,
        now,100L,"test",ref)

    private fun assessment(need:NeedId, current:Double=0.5):NeedAssessment {
        val d=AnrNeedCatalog.descriptor(need)
        fun metric(v:Double,ref:String)=NeedMetricValue(need,d.metricId,d.unit,ev(v,ref))
        return NeedAssessment(
            need,metric(current,"current"),
            NormativeRequirement(metric(0.8,"norm"),NormativeRevisionReason.INITIAL_BASELINE,
                "baseline","m1",100L),
            AchievableEstimate(metric(maxOf(0.7,current),"ach"),AchievabilityStatus.ESTIMATED,1000L,
                rationale="fixture"),
            RegulatoryTarget(metric(0.65,"target"),false,null,null,"fixture"),
            NeedProgressStatus.STABLE,
            SufficiencyAssessment(SufficiencyStatus.UNKNOWN,SufficiencyStatus.UNKNOWN,"fixture"),
            0L,"m1"
        )
    }

    private fun energyInput(
        remaining: Double = 0.4,
        stateAt: Long = 100L,
        progress: NeedProgressStatus = NeedProgressStatus.IMPROVING
    ): EnergyNeedModelInput {
        val proposal = org.nexus.developmental.energy.aera.EnergyBoundaryProposal(
            org.nexus.developmental.energy.aera.AssessmentStatus.AVAILABLE,
            org.nexus.developmental.energy.aera.EnergyBoundarySet(1.0, 0.1, 0.2, 0.4, 0.8),
            "fixture AERA boundary"
        )
        return EnergyNeedModelInput(
            assessment(NeedId.ENERGY, current = remaining),
            proposal,
            ev(true, "e-boundary"),
            ev(org.nexus.developmental.energy.aera.EnergyStateEstimate(
                remaining, 1.0, null, "profile"
            ), "e-state", now=stateAt),
            ev(progress, "e-progress"),
            ev(true, "e-recovery")
        )
    }

    @Test fun energyDelegatesSufficiencyAndBoundaryToAera() {
        val i = energyInput(remaining = 0.4)
        val r=AnrNeedModels.evaluate(i,100L)
        assertEquals(SufficiencyStatus.NOT_MET,r.sufficiency)
        assertEquals(NeedProgressStatus.IMPROVING,r.progress)
        assertTrue(r.rationale.contains("AERA"))
    }

    @Test fun staleEnergyAdapterEvidenceRemainsUnknown() {
        val i = energyInput(remaining = 0.95, stateAt = 0L, progress = NeedProgressStatus.STABLE)
        assertEquals(SufficiencyStatus.UNKNOWN,AnrNeedModels.evaluate(i,500L).sufficiency)
    }

    @Test fun integrityDoesNotConfuseCessationWithRepair() {
        val i=IntegrityNeedModelInput(assessment(NeedId.INTEGRITY),
            ev(false,"ongoing"),ev(0.7,"function"),ev(0.8,"minimum"),
            ev(0.4,"damage"),ev(0.05,"max-damage"),ev(false,"restored"))
        val r=AnrNeedModels.evaluate(i,100L)
        assertEquals(SufficiencyStatus.NOT_MET,r.sufficiency)
        assertEquals(NeedProgressStatus.NO_MEANINGFUL_PROGRESS,r.progress)
        assertTrue(r.rationale.contains("not treated as restoration"))
    }

    @Test fun integrityRequiresNoOngoingDamageAndFunctionalCondition() {
        val i=IntegrityNeedModelInput(assessment(NeedId.INTEGRITY),
            ev(false,"ongoing"),ev(0.9,"function"),ev(0.8,"minimum"),
            ev(0.02,"damage"),ev(0.05,"max-damage"),ev(true,"restored"))
        assertEquals(SufficiencyStatus.MET,AnrNeedModels.evaluate(i,100L).sufficiency)
    }

    @Test fun ongoingIntegrityDamageOverridesOtherPositiveSignals() {
        val i=IntegrityNeedModelInput(assessment(NeedId.INTEGRITY),
            ev(true,"ongoing"),ev(1.0,"function"),ev(0.8,"minimum"),
            ev(0.0,"damage"),ev(0.05,"max-damage"),ev(true,"restored"))
        assertEquals(SufficiencyStatus.NOT_MET,AnrNeedModels.evaluate(i,100L).sufficiency)
    }

    @Test fun informationNeedIsDecisionRelativeAndHasNoFixedSaturation() {
        val i=InformationNeedModelInput(assessment(NeedId.INFORMATION),
            ev(0,"unknowns"),ev(true,"integrated"),ev(0.0,"gain"))
        assertEquals(SufficiencyStatus.MET,AnrNeedModels.evaluate(i,100L).sufficiency)
    }

    @Test fun unresolvedDecisionCriticalUnknownsKeepInformationNeedUnmet() {
        val i=InformationNeedModelInput(assessment(NeedId.INFORMATION),
            ev(2,"unknowns"),ev(true,"integrated"),ev(0.2,"gain"))
        assertEquals(SufficiencyStatus.NOT_MET,AnrNeedModels.evaluate(i,100L).sufficiency)
    }

    @Test fun unknownInformationEvidenceDoesNotBecomeZero() {
        val unknownCount=AnrEvidence<Int>(EpistemicStatus.UNKNOWN,null,null,null,100L,100L,"test","unknowns")
        val i=InformationNeedModelInput(assessment(NeedId.INFORMATION),
            unknownCount,ev(true,"integrated"),ev(0.2,"reduction"))
        assertEquals(SufficiencyStatus.UNKNOWN,AnrNeedModels.evaluate(i,100L).sufficiency)
    }

    @Test fun competenceRequiresIndependentSuccessAndTransfer() {
        val i=CompetenceNeedModelInput(assessment(NeedId.COMPETENCE),
            ev(5,"success"),ev(5,"required"),ev(3,"contexts"),ev(2,"required-contexts"),ev(true,"transfer"),ev(true,"gain"))
        assertEquals(SufficiencyStatus.MET,AnrNeedModels.evaluate(i,100L).sufficiency)
    }

    @Test fun competenceDoesNotInferTransferFromRepeatedSameContextSuccess() {
        val i=CompetenceNeedModelInput(assessment(NeedId.COMPETENCE),
            ev(10,"success"),ev(5,"required"),ev(1,"contexts"),ev(2,"required-contexts"),ev(false,"transfer"),ev(false,"gain"))
        assertEquals(SufficiencyStatus.NOT_MET,AnrNeedModels.evaluate(i,100L).sufficiency)
    }

    @Test fun explorationRemainsUnmetWhenHighValueOpportunityIsUnresolved() {
        val i=ExplorationNeedModelInput(assessment(NeedId.EXPLORATION),
            ev(true,"opportunity"),ev(false,"resolved"),ev(false,"useful"),ev(false,"integrated"),ev(0.8,"novelty"))
        assertEquals(SufficiencyStatus.NOT_MET,AnrNeedModels.evaluate(i,100L).sufficiency)
    }

    @Test fun explorationDoesNotRequireInfiniteNoveltyOrFixedQuota() {
        val i=ExplorationNeedModelInput(assessment(NeedId.EXPLORATION),
            ev(false,"opportunity"),ev(false,"resolved"),ev(false,"useful"),ev(false,"integrated"),ev(0.0,"novelty"))
        assertEquals(SufficiencyStatus.MET,AnrNeedModels.evaluate(i,100L).sufficiency)
    }

    @Test fun staleModelEvidenceProducesUnknownRatherThanAFalsePass() {
        val i=CompetenceNeedModelInput(assessment(NeedId.COMPETENCE),
            ev(8,"success",now=0L),ev(5,"required"),ev(3,"contexts"),ev(2,"required-contexts"),ev(true,"transfer"),ev(true,"gain"))
        assertEquals(SufficiencyStatus.UNKNOWN,AnrNeedModels.evaluate(i,500L).sufficiency)
    }

    @Test fun modelEvaluationIsDeterministicAndProvenanceSorted() {
        val i=InformationNeedModelInput(assessment(NeedId.INFORMATION),
            ev(0,"z-unknowns"),ev(true,"b-integrated"),ev(0.1,"a-reduction"))
        val a=AnrNeedModels.evaluate(i,100L)
        val b=AnrNeedModels.evaluate(i,100L)
        assertEquals(a,b)
        assertEquals(a.evidenceRefs.sorted(),a.evidenceRefs)
    }

    @Test fun allFiveModelsEvaluateInStableNeedOrder() {
        val inputs: List<AnrNeedModelInput> = listOf(
            ExplorationNeedModelInput(assessment(NeedId.EXPLORATION),
                ev(false,"x-opportunity"),ev(false,"x-resolved"),ev(false,"x-useful"),
                ev(false,"x-integrated"),ev(0.0,"x-novelty")),
            CompetenceNeedModelInput(assessment(NeedId.COMPETENCE),
                ev(1,"c-success"),ev(2,"c-required"),ev(1,"c-context"),
                ev(2,"c-required-context"),ev(false,"c-transfer"),ev(false,"c-gain")),
            InformationNeedModelInput(assessment(NeedId.INFORMATION),
                ev(0,"i-unknown"),ev(true,"i-integrated"),ev(0.0,"i-reduction")),
            IntegrityNeedModelInput(assessment(NeedId.INTEGRITY),
                ev(false,"d-ongoing"),ev(0.9,"d-function"),ev(0.8,"d-minimum"),
                ev(0.01,"d-residual"),ev(0.05,"d-max"),ev(true,"d-restored")),
            energyInput(remaining = 0.95, progress = NeedProgressStatus.STABLE)
        )
        val results=AnrNeedModels.evaluateAll(inputs,100L)
        assertEquals(NeedId.entries,results.map { it.needId })
    }

    @Test fun duplicateNeedModelInputsAreRejected() {
        val one=InformationNeedModelInput(assessment(NeedId.INFORMATION),
            ev(0,"i-unknown"),ev(true,"i-integrated"),ev(0.0,"i-reduction"))
        try {
            AnrNeedModels.evaluateAll(listOf(one,one),100L)
            fail("duplicate need input must be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: one authoritative model input per need per cycle.
        }
    }

}
