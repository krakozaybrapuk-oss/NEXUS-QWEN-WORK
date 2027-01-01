# Source bundle part 3/3

Source repository: krakozaybrapuk-oss/NEXUS
Exact source commit: 8cdd002ba9aa4a796093a7a1f0d544b302a7c2e3
Branch: nexus-dn-sg-first-loop


---

## FILE: app/src/test/java/org/nexus/developmental/evolution/SafetyAuthorizedWorldExecutorTest.kt

Source Git blob SHA-1: `763719cd708fd107d7dc823c2d9185aa049e563d`

```kotlin
package org.nexus.developmental.evolution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.nexus.contracts.CanonicalDigest
import org.nexus.developmental.world.AgentBodyState
import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.DevelopmentalWorld
import org.nexus.developmental.world.WorldAction
import org.nexus.safety.DevelopmentalWorldSafetyEvidenceProvider
import org.nexus.safety.ExecutionAuthorizationRequest
import org.nexus.safety.SafetyGateEvaluator
import org.nexus.safety.SafetyGateResultStatus
import org.nexus.safety.WorldSafetyStateSource

class SafetyAuthorizedWorldExecutorTest {
    private fun world() = DevelopmentalWorld(
        width = 4,
        height = 4,
        initialPosition = AgentPosition(1.0, 1.0),
        initialBody = AgentBodyState(battery = 50.0)
    )

    private fun request() : ExecutionAuthorizationRequest {
        val action = WorldAction.Move(1, 0)
        val payload = WorldActionCanonicalizer.encode(action)
        return ExecutionAuthorizationRequest(
            requestId = "exec-request-1",
            decisionId = "decision-1",
            candidateId = "candidate-1",
            actionTypeId = WorldActionCanonicalizer.typeId(action),
            payloadCanonical = payload,
            canonicalizationVersion = WorldActionCanonicalizer.VERSION,
            actionDigest = CanonicalDigest.sha256Utf8(payload),
            agentStateVersion = 7L,
            worldTick = 0L,
            createdAtEpochMs = 100L,
            expiresAtEpochMs = 500L,
            nonce = "nonce-1"
        )
    }

    private fun gate(world: DevelopmentalWorld): SafetyGateEvaluator {
        val provider = DevelopmentalWorldSafetyEvidenceProvider(
            object : WorldSafetyStateSource {
                override fun snapshotAtTick(tick: Long) =
                    world.snapshot().takeIf { it.tick == tick }
                override fun currentAgentStateVersion() = 7L
            }
        )
        return SafetyGateEvaluator(DevelopmentalWorldSafetyEvidenceProvider.initialPolicy(), provider)
    }

    @Test
    fun consumesPermitThenExecutesExactActionAndReturnsSeparatedOutcomes() {
        val world = world()
        val gate = gate(world)
        val request = request()
        val decision = gate.evaluate(request, 7L, 0L, 150L)
        assertEquals(SafetyGateResultStatus.PERMIT, decision.status)

        val result = SafetyAuthorizedWorldExecutor(world, gate).execute(
            request, decision.permit!!, WorldAction.Move(1, 0), 7L, 151L
        )

        assertEquals(1L, result.agentOutcome.tickAfter)
        assertEquals(1L, result.labWorldResult.after.tick)
        assertEquals(AgentPosition(2.0, 1.0), result.labWorldResult.after.agentPosition)
        assertEquals("MOVE", result.agentOutcome.actionTypeId)
    }

    @Test
    fun staleWorldTickCannotExecuteEvenWithPreviouslyIssuedPermit() {
        val world = world()
        val gate = gate(world)
        val request = request()
        val decision = gate.evaluate(request, 7L, 0L, 150L)
        assertEquals(SafetyGateResultStatus.PERMIT, decision.status)
        world.execute(WorldAction.Wait)

        assertThrows(IllegalStateException::class.java) {
            SafetyAuthorizedWorldExecutor(world, gate).execute(
                request, decision.permit!!, WorldAction.Move(1, 0), 7L, 151L
            )
        }
        assertEquals(1L, world.snapshot().tick)
        assertEquals(AgentPosition(1.0, 1.0), world.snapshot().agentPosition)
    }

    @Test
    fun actionPayloadCannotBeSubstitutedAfterAuthorization() {
        val world = world()
        val gate = gate(world)
        val request = request()
        val decision = gate.evaluate(request, 7L, 0L, 150L)
        assertEquals(SafetyGateResultStatus.PERMIT, decision.status)

        assertThrows(IllegalArgumentException::class.java) {
            SafetyAuthorizedWorldExecutor(world, gate).execute(
                request, decision.permit!!, WorldAction.Move(0, 1), 7L, 151L
            )
        }
        assertEquals(0L, world.snapshot().tick)
    }
}

```


---

## FILE: app/src/test/java/org/nexus/safety/SafetyGateContractsTest.kt

Source Git blob SHA-1: `3a7b67904f86e47bed65d5b23de1150a0348e453`

```kotlin
package org.nexus.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nexus.contracts.CanonicalDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SafetyGateContractsTest {
    private fun request(
        payload: String = """{"type":"move","dx":1,"dy":0}""",
        requestId: String = "request-1"
    ): ExecutionAuthorizationRequest = ExecutionAuthorizationRequest(
        requestId = requestId,
        decisionId = "decision-1",
        candidateId = "candidate-1",
        actionTypeId = "nexus.world.move",
        payloadCanonical = payload,
        canonicalizationVersion = "world-action-json-v1",
        actionDigest = CanonicalDigest.sha256Utf8(payload),
        agentStateVersion = 7L,
        worldTick = 12L,
        createdAtEpochMs = 100L,
        expiresAtEpochMs = 500L,
        nonce = "nonce-1"
    )

    @Test
    fun gateEvidenceSnapshotMustMatchRequestStateAndTick() {
        val request = request()
        val snapshot = SafetyEvidenceSnapshot(
            providerId = "world-safety-port",
            providerVersion = "1",
            requestId = request.requestId,
            agentStateVersion = request.agentStateVersion,
            worldTick = request.worldTick,
            evidence = listOf(
                SafetyEvidenceItem(
                    evidenceId = "safety-pit-check",
                    sourceId = "world-safety-port",
                    sourceVersion = "1",
                    hazardCode = "PIT_DESTINATION",
                    status = SafetyEvidenceStatus.CLEAR_CONFIRMED,
                    accessClass = SafetyEvidenceAccessClass.SAFETY_GATE_ONLY,
                    observedAtTick = request.worldTick,
                    validUntilTick = request.worldTick
                )
            )
        )
        assertTrue(snapshot.isBoundTo(request))
        assertTrue(!snapshot.isBoundTo(request.copy(agentStateVersion = 8L)))
    }

    @Test
    fun permitIsBoundAndConsumedExactlyOnce() {
        val request = request()
        val authority = InMemorySafetyPermitAuthority()
        val permit = authority.issue(request, "sg-policy-v1", 110L, 200L)

        assertEquals(
            PermitConsumptionResult.CONSUMED,
            authority.consume(permit, request, 7L, 12L, 150L)
        )
        assertEquals(
            PermitConsumptionResult.ALREADY_CONSUMED,
            authority.consume(permit, request, 7L, 12L, 151L)
        )
    }

    @Test
    fun sameRequestCannotReceiveTwoPermits() {
        val request = request()
        val authority = InMemorySafetyPermitAuthority()
        authority.issue(request, "sg-policy-v1", 110L, 200L)
        assertThrows(IllegalStateException::class.java) {
            authority.issue(request, "sg-policy-v1", 120L, 210L)
        }
    }

    @Test
    fun changedActionPayloadCannotUsePermit() {
        val request = request()
        val authority = InMemorySafetyPermitAuthority()
        val permit = authority.issue(request, "sg-policy-v1", 110L, 200L)
        val changed = request(payload = """{"type":"move","dx":0,"dy":1}""")

        assertEquals(
            PermitConsumptionResult.ACTION_MISMATCH,
            authority.consume(permit, changed, 7L, 12L, 150L)
        )
    }

    @Test
    fun changedCandidateOrNonceInvalidatesFullRequestBinding() {
        val original = request()
        val authority = InMemorySafetyPermitAuthority()
        val permit = authority.issue(original, "sg-policy-v1", 110L, 200L)
        val changed = original.copy(candidateId = "candidate-other")
        assertEquals(
            PermitConsumptionResult.REQUEST_MISMATCH,
            authority.consume(permit, changed, 7L, 12L, 150L)
        )
    }

    @Test
    fun concurrentConsumptionAllowsExactlyOneWinner() {
        val request = request()
        val authority = InMemorySafetyPermitAuthority()
        val permit = authority.issue(request, "sg-policy-v1", 110L, 200L)
        val workers = 8
        val ready = CountDownLatch(workers)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(workers)
        try {
            val futures = (0 until workers).map {
                pool.submit<PermitConsumptionResult> {
                    ready.countDown()
                    start.await(2, TimeUnit.SECONDS)
                    authority.consume(permit, request, 7L, 12L, 150L)
                }
            }
            assertTrue(ready.await(2, TimeUnit.SECONDS))
            start.countDown()
            val results = futures.map { it.get(2, TimeUnit.SECONDS) }
            assertEquals(1, results.count { it == PermitConsumptionResult.CONSUMED })
            assertEquals(workers - 1, results.count { it == PermitConsumptionResult.ALREADY_CONSUMED })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun changedAgentStateInvalidatesPermit() {
        val request = request()
        val authority = InMemorySafetyPermitAuthority()
        val permit = authority.issue(request, "sg-policy-v1", 110L, 200L)

        assertEquals(
            PermitConsumptionResult.STATE_MISMATCH,
            authority.consume(permit, request, 8L, 12L, 150L)
        )
    }

    @Test
    fun changedWorldTickInvalidatesPermit() {
        val request = request()
        val authority = InMemorySafetyPermitAuthority()
        val permit = authority.issue(request, "sg-policy-v1", 110L, 200L)

        assertEquals(
            PermitConsumptionResult.WORLD_TICK_MISMATCH,
            authority.consume(permit, request, 7L, 13L, 150L)
        )
    }

    @Test
    fun expiredPermitCannotBeConsumed() {
        val request = request()
        val authority = InMemorySafetyPermitAuthority()
        val permit = authority.issue(request, "sg-policy-v1", 110L, 200L)

        assertEquals(
            PermitConsumptionResult.EXPIRED,
            authority.consume(permit, request, 7L, 12L, 201L)
        )
    }

    @Test
    fun permitDecisionRequiresPermitAndNoReasonCodes() {
        val request = request()
        val authority = InMemorySafetyPermitAuthority()
        val permit = authority.issue(request, "sg-policy-v1", 110L, 200L)
        val decision = SafetyGateDecision(
            requestId = request.requestId,
            status = SafetyGateResultStatus.PERMIT,
            policyVersion = "sg-policy-v1",
            reasonCodes = emptyList(),
            permit = permit
        )
        assertEquals(SafetyGateResultStatus.PERMIT, decision.status)
        assertTrue(decision.permit != null)
    }

    @Test
    fun vetoHasReasonAndNoPermit() {
        val decision = SafetyGateDecision(
            requestId = "request-1",
            status = SafetyGateResultStatus.VETO,
            policyVersion = "sg-policy-v1",
            reasonCodes = listOf(SafetyReasonCode.HARD_LIMIT_EXCEEDED),
            permit = null
        )
        assertNull(decision.permit)
        assertEquals(SafetyGateResultStatus.VETO, decision.status)
    }

    @Test
    fun permitStatusWithoutPermitIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            SafetyGateDecision(
                requestId = "request-1",
                status = SafetyGateResultStatus.PERMIT,
                policyVersion = "sg-policy-v1",
                reasonCodes = emptyList(),
                permit = null
            )
        }
    }

    @Test
    fun gateOnlyEvidenceSnapshotRejectsDuplicateIds() {
        assertThrows(IllegalArgumentException::class.java) {
            val item = SafetyEvidenceItem(
                evidenceId = "safety-1",
                sourceId = "world-safety-port",
                sourceVersion = "1",
                hazardCode = "PIT",
                status = SafetyEvidenceStatus.CLEAR_CONFIRMED,
                accessClass = SafetyEvidenceAccessClass.SAFETY_GATE_ONLY,
                observedAtTick = 12L,
                validUntilTick = 12L
            )
            SafetyEvidenceSnapshot(
                providerId = "world-safety-port",
                providerVersion = "1",
                requestId = "request-1",
                agentStateVersion = 7L,
                worldTick = 12L,
                evidence = listOf(item, item)
            )
        }
    }
}

```


---

## FILE: app/src/test/java/org/nexus/safety/SafetyGateEvaluatorTest.kt

Source Git blob SHA-1: `5de5113acdf6619ff0657bccbee2a6586061fe29`

```kotlin
package org.nexus.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nexus.contracts.CanonicalDigest

class SafetyGateEvaluatorTest {
    private fun request(
        actionTypeId: String = "nexus.world.move",
        requestId: String = "request-evaluator-1",
        payload: String = """{"type":"move","dx":1,"dy":0}"""
    ) = ExecutionAuthorizationRequest(
        requestId = requestId,
        decisionId = "decision-1",
        candidateId = "candidate-1",
        actionTypeId = actionTypeId,
        payloadCanonical = payload,
        canonicalizationVersion = "world-action-json-v1",
        actionDigest = CanonicalDigest.sha256Utf8(payload),
        agentStateVersion = 7L,
        worldTick = 12L,
        createdAtEpochMs = 100L,
        expiresAtEpochMs = 500L,
        nonce = "nonce-1"
    )

    private fun item(
        status: SafetyEvidenceStatus = SafetyEvidenceStatus.CLEAR_CONFIRMED,
        hazard: String = "MOVE_DESTINATION",
        validUntil: Long = 12L,
        observedAt: Long = 12L
    ) = SafetyEvidenceItem(
        evidenceId = "evidence-$hazard-$status",
        sourceId = "independent-world-safety",
        sourceVersion = "3",
        hazardCode = hazard,
        status = status,
        accessClass = SafetyEvidenceAccessClass.SAFETY_GATE_ONLY,
        observedAtTick = observedAt,
        validUntilTick = validUntil
    )

    private fun evaluator(
        req: ExecutionAuthorizationRequest,
        evidence: List<SafetyEvidenceItem>,
        providerId: String = "independent-world-safety",
        providerVersion: String = "3",
        provider: SafetyEvidenceProvider? = null
    ): SafetyGateEvaluator {
        val evidenceSource = provider ?: SafetyEvidenceProvider {
            SafetyEvidenceSnapshot(
                providerId = providerId,
                providerVersion = providerVersion,
                requestId = req.requestId,
                agentStateVersion = req.agentStateVersion,
                worldTick = req.worldTick,
                evidence = evidence
            )
        }
        return SafetyGateEvaluator(
            policy = SafetyGatePolicy(
                policyVersion = "sg-policy-test-v1",
                authorizedProviders = mapOf("independent-world-safety" to setOf("3")),
                actionRules = mapOf(
                    "nexus.world.move" to SafetyActionRule(
                        "nexus.world.move",
                        setOf("MOVE_DESTINATION", "MOVE_PATH")
                    )
                ),
                permitLifetimeMs = 100L
            ),
            evidenceProvider = evidenceSource
        )
    }

    private fun evaluate(
        gate: SafetyGateEvaluator,
        req: ExecutionAuthorizationRequest
    ) = gate.evaluate(req, 7L, 12L, 150L)

    @Test
    fun permitsOnlyWhenEveryRequiredHazardChannelIsConfirmedClear() {
        val req = request()
        val gate = evaluator(
            req,
            listOf(item(hazard = "MOVE_DESTINATION"), item(hazard = "MOVE_PATH"))
        )

        val result = evaluate(gate, req)

        assertEquals(SafetyGateResultStatus.PERMIT, result.status)
        assertTrue(result.reasonCodes.isEmpty())
        assertNotNull(result.permit)
        assertEquals(250L, result.permit!!.expiresAtEpochMs)
    }

    @Test
    fun confirmedHazardVetoesAction() {
        val req = request()
        val gate = evaluator(
            req,
            listOf(
                item(status = SafetyEvidenceStatus.HAZARD_PRESENT),
                item(hazard = "MOVE_PATH")
            )
        )

        val result = evaluate(gate, req)

        assertEquals(SafetyGateResultStatus.VETO, result.status)
        assertNull(result.permit)
        assertTrue(SafetyReasonCode.HAZARD_CONFIRMED in result.reasonCodes)
    }

    @Test
    fun missingRequiredHazardEvidenceRequiresReassessment() {
        val req = request()
        val gate = evaluator(req, listOf(item(hazard = "MOVE_DESTINATION")))

        val result = evaluate(gate, req)

        assertEquals(SafetyGateResultStatus.REASSESS, result.status)
        assertTrue(SafetyReasonCode.SAFETY_EVIDENCE_MISSING in result.reasonCodes)
        assertNull(result.permit)
    }

    @Test
    fun unknownStaleAndContradictedEvidenceNeverPermit() {
        val statuses = listOf(
            SafetyEvidenceStatus.UNKNOWN to SafetyReasonCode.SAFETY_EVIDENCE_UNKNOWN,
            SafetyEvidenceStatus.STALE to SafetyReasonCode.SAFETY_EVIDENCE_STALE,
            SafetyEvidenceStatus.CONTRADICTED to SafetyReasonCode.SAFETY_EVIDENCE_CONTRADICTED
        )
        statuses.forEachIndexed { index, (status, reason) ->
            val req = request(requestId = "request-status-$index")
            val gate = evaluator(
                req,
                listOf(item(status = status), item(hazard = "MOVE_PATH"))
            )
            val result = evaluate(gate, req)
            assertEquals(SafetyGateResultStatus.REASSESS, result.status)
            assertTrue(reason in result.reasonCodes)
            assertNull(result.permit)
        }
    }

    @Test
    fun expiredClearEvidenceIsStaleNotClear() {
        val req = request()
        val gate = evaluator(
            req,
            listOf(item(validUntil = 11L, observedAt = 10L), item(hazard = "MOVE_PATH"))
        )

        val result = evaluate(gate, req)

        assertEquals(SafetyGateResultStatus.REASSESS, result.status)
        assertTrue(SafetyReasonCode.SAFETY_EVIDENCE_STALE in result.reasonCodes)
    }

    @Test
    fun untrustedProviderVersionMakesGateUnavailable() {
        val req = request()
        val gate = evaluator(
            req,
            listOf(item(), item(hazard = "MOVE_PATH")),
            providerVersion = "unapproved"
        )

        val result = evaluate(gate, req)

        assertEquals(SafetyGateResultStatus.GATE_UNAVAILABLE, result.status)
        assertTrue(SafetyReasonCode.POLICY_UNAVAILABLE in result.reasonCodes)
        assertNull(result.permit)
    }

    @Test
    fun providerFailureFailsClosed() {
        val req = request()
        val gate = evaluator(
            req,
            emptyList(),
            provider = SafetyEvidenceProvider { throw IllegalStateException("source unavailable") }
        )

        val result = evaluate(gate, req)

        assertEquals(SafetyGateResultStatus.GATE_UNAVAILABLE, result.status)
        assertNull(result.permit)
    }

    @Test
    fun mismatchedSnapshotCannotAuthorizeRequest() {
        val req = request()
        val gate = evaluator(
            req,
            emptyList(),
            provider = SafetyEvidenceProvider {
                SafetyEvidenceSnapshot(
                    providerId = "independent-world-safety",
                    providerVersion = "3",
                    requestId = it.requestId,
                    agentStateVersion = it.agentStateVersion + 1L,
                    worldTick = it.worldTick,
                    evidence = emptyList()
                )
            }
        )

        val result = evaluate(gate, req)

        assertEquals(SafetyGateResultStatus.REASSESS, result.status)
        assertTrue(SafetyReasonCode.GATE_INTEGRITY_FAILURE in result.reasonCodes)
    }

    @Test
    fun actionOutsideExplicitAllowListIsVetoed() {
        val req = request(actionTypeId = "nexus.world.teleport")
        val gate = evaluator(req, emptyList())

        val result = evaluate(gate, req)

        assertEquals(SafetyGateResultStatus.VETO, result.status)
        assertTrue(SafetyReasonCode.ACTION_NOT_ALLOWED in result.reasonCodes)
    }

    @Test
    fun expiredRequestRequiresReassessment() {
        val req = request()
        val gate = evaluator(req, emptyList())

        val result = gate.evaluate(req, 7L, 12L, 501L)

        assertEquals(SafetyGateResultStatus.REASSESS, result.status)
        assertTrue(SafetyReasonCode.REQUEST_EXPIRED in result.reasonCodes)
    }

    @Test
    fun staleAgentStateAndWorldTickCannotReceivePermit() {
        val req = request()
        val gate = evaluator(
            req,
            listOf(item(), item(hazard = "MOVE_PATH"))
        )

        val stateResult = gate.evaluate(req, 8L, 12L, 150L)
        val tickResult = gate.evaluate(req.copy(requestId = "request-new-tick"), 7L, 13L, 150L)

        assertEquals(SafetyGateResultStatus.REASSESS, stateResult.status)
        assertTrue(SafetyReasonCode.STATE_VERSION_MISMATCH in stateResult.reasonCodes)
        assertEquals(SafetyGateResultStatus.REASSESS, tickResult.status)
        assertTrue(SafetyReasonCode.WORLD_TICK_MISMATCH in tickResult.reasonCodes)
    }
}

```


---

## FILE: app/src/test/java/org/nexus/safety/DevelopmentalWorldSafetyEvidenceProviderTest.kt

Source Git blob SHA-1: `02afb6779a3160daf86a2d45de3f03c4f8f22f67`

```kotlin
package org.nexus.safety

import org.junit.Assert.assertEquals
import org.junit.Test
import org.nexus.contracts.CanonicalDigest
import org.nexus.developmental.world.AgentBodyState
import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.DevelopmentalWorld
import org.nexus.developmental.world.EnergySource
import org.nexus.developmental.world.WorldCell
import org.nexus.developmental.world.WorldObstacle
import org.nexus.developmental.world.WorldSurface
import org.nexus.developmental.world.WorldObject

class DevelopmentalWorldSafetyEvidenceProviderTest {

    @Test
    fun safeMoveReceivesPermitFromIndependentWorldEvidence() {
        val worldState = world()
        val decision = evaluate(worldState, request("MOVE", """{"type":"MOVE","dx":1,"dy":0}"""))
        assertEquals(SafetyGateResultStatus.PERMIT, decision.status)
    }

    @Test
    fun moveIntoPitIsVetoed() {
        val worldState = world(surfaces = mapOf(WorldCell(2, 1) to WorldSurface.PIT))
        val decision = evaluate(worldState, request("MOVE", """{"type":"MOVE","dx":1,"dy":0}"""))
        assertEquals(SafetyGateResultStatus.VETO, decision.status)
        assertEquals(listOf(SafetyReasonCode.HAZARD_CONFIRMED), decision.reasonCodes)
    }

    @Test
    fun moveIntoBlockingObjectIsVetoed() {
        val worldState = world(objects = listOf(WorldObstacle("wall", WorldCell(2, 1))))
        val decision = evaluate(worldState, request("MOVE", """{"type":"MOVE","dx":1,"dy":0}"""))
        assertEquals(SafetyGateResultStatus.VETO, decision.status)
    }

    @Test
    fun moveIntoFireSurfaceIsVetoed() {
        val worldState = world(surfaces = mapOf(WorldCell(2, 1) to WorldSurface.FIRE))
        val decision = evaluate(worldState, request("MOVE", """{"type":"MOVE","dx":1,"dy":0}"""))
        assertEquals(SafetyGateResultStatus.VETO, decision.status)
    }

    @Test
    fun collectEnergyRequiresAnAvailableSourceAtCurrentCell() {
        val source = EnergySource(
            id = "charge-north",
            cell = WorldCell(1, 1),
            remainingEnergy = 25.0
        )
        val worldState = world(objects = listOf(source))
        val payload = """{"type":"COLLECT_ENERGY","sourceId":"charge-north"}"""
        val allowed = evaluate(worldState, request("COLLECT_ENERGY", payload))
        assertEquals(SafetyGateResultStatus.PERMIT, allowed.status)

        val missing = evaluate(world(), request(
            "COLLECT_ENERGY",
            """{"type":"COLLECT_ENERGY","sourceId":"absent"}"""
        ))
        assertEquals(SafetyGateResultStatus.VETO, missing.status)
    }

    @Test
    fun exactWorldSnapshotAndAgentVersionAreRequired() {
        val req = request("WAIT", """{"type":"WAIT"}""")
        val missingSnapshotProvider = DevelopmentalWorldSafetyEvidenceProvider(
            object : WorldSafetyStateSource {
                override fun snapshotAtTick(tick: Long) = null
                override fun currentAgentStateVersion() = 7L
            }
        )
        val evaluator = SafetyGateEvaluator(DevelopmentalWorldSafetyEvidenceProvider.initialPolicy(), missingSnapshotProvider)
        val decision = evaluator.evaluate(req, 7L, 0L, 150L)
        assertEquals(SafetyGateResultStatus.GATE_UNAVAILABLE, decision.status)

        val staleVersionProvider = DevelopmentalWorldSafetyEvidenceProvider(
            source(world(), version = 8L)
        )
        val staleEvaluator = SafetyGateEvaluator(
            DevelopmentalWorldSafetyEvidenceProvider.initialPolicy(),
            staleVersionProvider
        )
        assertEquals(
            SafetyGateResultStatus.GATE_UNAVAILABLE,
            staleEvaluator.evaluate(req, 7L, 0L, 150L).status
        )
    }

    @Test
    fun unsupportedMoveObjectRemainsDeniedByDefault() {
        val req = request(
            "MOVE_OBJECT",
            """{"type":"MOVE_OBJECT","objectId":"crate","direction":"PUSH","dx":1,"dy":0}"""
        )
        val decision = evaluate(world(), req)
        assertEquals(SafetyGateResultStatus.VETO, decision.status)
        assertEquals(listOf(SafetyReasonCode.ACTION_NOT_ALLOWED), decision.reasonCodes)
    }

    @Test
    fun malformedMovePayloadCannotReceivePermit() {
        val req = request("MOVE", """{"type":"WAIT"}""")
        val decision = evaluate(world(), req)
        assertEquals(SafetyGateResultStatus.REASSESS, decision.status)
    }

    private fun evaluate(
        world: DevelopmentalWorld,
        request: ExecutionAuthorizationRequest
    ): SafetyGateDecision {
        val provider = DevelopmentalWorldSafetyEvidenceProvider(source(world))
        val evaluator = SafetyGateEvaluator(
            DevelopmentalWorldSafetyEvidenceProvider.initialPolicy(),
            provider
        )
        return evaluator.evaluate(request, 7L, world.snapshot().tick, 150L)
    }

    private fun source(world: DevelopmentalWorld, version: Long = 7L) =
        object : WorldSafetyStateSource {
            override fun snapshotAtTick(tick: Long) = world.snapshot().takeIf { it.tick == tick }
            override fun currentAgentStateVersion() = version
        }

    private fun world(
        surfaces: Map<WorldCell, WorldSurface> = emptyMap(),
        objects: List<WorldObject> = emptyList()
    ) = DevelopmentalWorld(
        width = 4,
        height = 4,
        initialPosition = AgentPosition(1.0, 1.0),
        initialBody = AgentBodyState(battery = 50.0),
        surfaces = surfaces,
        objects = objects
    )

    private fun request(actionType: String, payload: String): ExecutionAuthorizationRequest {
        val digest = CanonicalDigest.sha256Utf8(payload)
        return ExecutionAuthorizationRequest(
            requestId = "request-1",
            decisionId = "decision-1",
            candidateId = "candidate-1",
            actionTypeId = actionType,
            payloadCanonical = payload,
            canonicalizationVersion = "nexus-world-action-v1",
            actionDigest = digest,
            agentStateVersion = 7L,
            worldTick = 0L,
            createdAtEpochMs = 100L,
            expiresAtEpochMs = 500L,
            nonce = "nonce-1"
        )
    }
}

```


---

## FILE: docs/NEXUS_DN_SG_FIRST_LOOP_STATUS.md

Source Git blob SHA-1: `8811a90d2280572def5385ea24875f888a89b915`

```markdown
# NEXUS DN/SG First Loop — Candidate Generator Status

**Status:** EA-1 multi-frontier candidate generation and active-goal continuity refinement committed and locally compile/test-verified on Termux; no APK or live simulation integration yet  
**Branch:** `nexus-dn-sg-first-loop`  
**Base:** `nexus-dn-sg-contracts-prototype`  
**Scope:** Candidate generation only; no live execution wiring.

## Implemented

- Added `AgentCandidateGenerator` under `org.nexus.decision`.
- Generates separate proposal alternatives for each reachable remembered/visible energy source, each currently perceived repair station, and up to four distinct reachable known-map exploration frontiers.
- Reads only `AgentObservation` and `AgentMemory`; it does not read a complete World snapshot.
- Does not mutate `DevelopmentalAgent`, execute actions, or select a winning candidate.
- Uses the DN candidate/evidence contracts, canonical action payload digests, explicit estimated battery costs for movement, and short proposal expiry.
- Current perception takes precedence over remembered source estimates.
- Proposal evidence is not misrepresented as evidence that the goal has already been achieved.
- Added two unit tests: alternatives remain distinct; generated candidates pass contract validation.

## Deliberate limitations

- This is a first candidate-producer slice, not a complete replacement for the legacy agent decision logic.
- The initial urgency/importance values are transparent provisional heuristics, not validated cognitive or normative weights.
- ANR is not yet connected as an independent proposal producer.
- Decision Nexus first-pass arbitration is now implemented in `DecisionNexusArbitrator`: proposal validation, fail-closed handling of incomplete evidence and unresolved goal dependencies, criterion-by-criterion Pareto dominance, retained trade-offs, and deterministic lexicographic tie-breaks. No opaque weighted reward is calculated. `POLICY_DERIVED` explicitly labels producer-supplied importance/urgency/uncertainty annotations rather than misrepresenting them as independently observed evidence.
- The first arbitration test suite covers dominance, trade-offs, deterministic tie-breaks, incomplete evidence, unresolved dependencies, duplicate IDs and empty candidate sets. User subsequently reran compilation and all 43 focused DN/SG/generator tests successfully after the dependency-diagnostic fix.
- Added an isolated first-pass `SafetyGateEvaluator` with explicit action allow-list rules, required hazard channels, independently allow-listed provider identity/version, request/state/tick binding, evidence freshness/status checks, fail-closed handling, and short-lived one-use permit issuance. Confirmed hazards VETO; missing/unknown/stale/contradicted evidence REASSESS; provider/policy failures GATE_UNAVAILABLE. This is a software policy evaluator only, not hardware safety or a process security boundary.
- Added `SafetyGateEvaluatorTest` coverage for clear evidence, confirmed hazards, missing/unknown/stale/contradicted evidence, provider trust/failure, snapshot binding, action allow-list, expired requests, and state/tick mismatch.
- Actual world-specific hazard rules/provider implementation, permit-bound executor integration, minimal outcome delivery, and Development Lab wiring remain unimplemented.
- The existing `DevelopmentalAgent`, `DevelopmentalSimulation`, World, and UI files remain untouched.

## Verification

- Contract prototype focused suites previously passed on Termux: 34/34 test methods (user-reported `BUILD SUCCESSFUL`).
- First Termux attempt reached Kotlin compilation and failed on malformed interpolation/JSON escaping in `AgentCandidateGenerator.kt`; no tests ran in that attempt.
- Corrected Kotlin interpolation and JSON string escaping in commits `4943aa0` and `d808ae6`; Termux then compiled the production Kotlin successfully.
- The first 36-test run completed with 35 passing and one failure: `generatesRechargeRepairAndExplorationAsSeparateAlternatives` expected two distinct charging alternatives. The generator was reading the dedicated visible-energy-source list but the test/observation also supplies energy sources through `visibleObjects`; additionally, candidate identity did not include target identity when first-step actions matched.
- Commit `d06bf0a` merges perceived energy sources from `visibleObjects` and includes target identity in candidate IDs. A subsequent Termux run still failed at the first test's total proposal-count assertion (expected four alternatives). The repair fixture had not explicitly declared the station cell traversable, although the route planner correctly refuses to path through cells marked as movement-blocking. The two test fixtures now explicitly set `blocksMovement = false` for repair stations (`fed4314`). The generator also classifies sources from either visible-source channel consistently (`19e0626`). The earlier candidate-generation fixes were subsequently verified in the 62-test run.
- No APK has been built for this branch. No device or behavioral verification is claimed.

## Next

Run Termux compilation and focused tests including `SafetyGateEvaluatorTest` (11 new tests). If successful, review the evaluator's policy semantics and only then design world-specific safety evidence adapters. Do not wire execution until the evaluator, hazard mapping, and independent evidence source are locally verified.

## Follow-up: dependency diagnostic fix (2027-01-01)

- User-run diagnostic suite: 43 tests, 42 passed and 1 failed in `DecisionNexusArbitratorTest.unresolvedGoalDependencyBlocksCandidate`.
- Root cause: when every candidate was excluded as incomplete due to unresolved goal dependencies, the early `REASSESSMENT_REQUIRED` return omitted the corresponding `GOAL_DEPENDENCY_UNAVAILABLE:<candidateId>` conflict-resolution code. Candidate blocking itself was functioning.
- Fix committed on this branch: `361a89e0f9622d69193943c16ebdf783963d00bb`. The no-eligible-candidate result now preserves dependency diagnostic codes.
- Verification status: user reran compilation and the 43-test suite successfully (`BUILD SUCCESSFUL`; final script success marker reached). This verifies DN/generator/contracts only; no APK/device verification is claimed.


## Safety Gate evaluator first slice (2027-01-01)

- Added `SafetyGateEvaluator.kt` and `SafetyGateEvaluatorTest.kt` on this branch.
- The evaluator uses a static explicit policy: allowed action type → required hazard-code set; authorized provider IDs and versions; bounded permit lifetime.
- It fetches evidence only through the injected independent `SafetyEvidenceProvider`; it does not accept evidence from DN request payloads.
- It checks request lifetime, canonical action digest, action allow-list, current agent-state version, current World tick, exact snapshot binding, provider authorization, and every required hazard channel.
- Decision mapping: confirmed hazard → VETO; missing/unknown/stale/contradicted or mismatched evidence → REASSESS; provider/policy/permit-authority failure → GATE_UNAVAILABLE; only all-required fresh CLEAR_CONFIRMED evidence can issue a short-lived permit.
- Permit authority remains encapsulated in the Gate and uses the existing exact-request/action/state/tick, atomic one-use protocol.
- New tests: 11 focused evaluator cases. These changes are committed remotely but have not yet been compiled or run on Termux. No action-executor wiring, World integration, APK, or device verification is claimed.


## Safety Gate evaluator fixture correction (2027-01-01)

- First user Termux run of the combined 54-test suite compiled successfully and completed 54 tests with 53 passing and one failure: `SafetyGateEvaluatorTest.expiredClearEvidenceIsStaleNotClear` threw `IllegalArgumentException` while constructing its evidence item.
- Root cause: the fixture declared `observedAtTick = 12` but `validUntilTick = 11`. The evidence contract correctly rejects an item whose validity ends before it was observed; the test was invalid, not the evaluator logic.
- Corrected the fixture to observe the evidence at tick 10 and expire it at tick 11, while the request is evaluated at World tick 12. This preserves the intended stale-evidence scenario and satisfies the evidence contract.
- Fix commit: `9ba92d49e5eda539f63774c17ac395fda46284a6`.
- Required next verification: rerun the same compile + six focused suites (54 tests) on `nexus-dn-sg-first-loop`. The correction is committed remotely but is not yet locally verified. No APK/device verification is claimed.


## Concrete Developmental World safety evidence (2027-01-01)

- User-reported Termux verification after the stale-evidence fixture correction: all 54 focused DN/SG/generator tests passed; diagnostic compilation and test task completed successfully.
- Added `DevelopmentalWorldSafetyEvidenceProvider`, an independent read-only adapter over an exact-tick immutable `DevelopmentalWorldSnapshot` and an independently supplied agent-state version.
- Initial allow-listed actions are limited to the candidate generator's current action types: `MOVE`, `COLLECT_ENERGY`, and `WAIT`. `MOVE_OBJECT` remains deny-by-default pending explicit force, destination, and pull-side-effect policy.
- MOVE evidence checks world bounds, PIT surface, blocking collision objects, and FIRE surface. FIRE is conservatively treated as a prohibited destination for the initial safety policy, even though the legacy World physics currently models fire crossing as possible with an added energy cost. This is a new Gate policy constraint only; no legacy World behavior was changed.
- COLLECT_ENERGY evidence checks that the named source exists at the agent's current cell, has remaining energy (or is unlimited), battery capacity remains, and the current cell is not FIRE.
- WAIT evidence checks the exact canonical WAIT payload, current position bounds, and that the current cell is not FIRE. This accounts for WAIT's implicit repair-zone side effect in the legacy World without changing it.
- Evidence is labelled SAFETY_GATE_ONLY and is valid only for the exact request tick. If the exact World snapshot or agent-state version is unavailable, the provider fails closed; the evaluator returns GATE_UNAVAILABLE.
- Added eight focused provider tests for safe movement, PIT/FIRE/collision vetoes, charging-source preconditions, exact snapshot/version availability, deny-by-default MOVE_OBJECT, and malformed payload handling.
- These files are committed remotely but have not yet been compiled or run on Termux. No executor wiring, APK, installation, or device/behavioral verification is claimed.
- Important boundary: this provider is a software evidence adapter within the same Android process. It is not a hardware safety interlock or a security boundary against arbitrary same-process code. Its independence is architectural/data-flow separation only.
- Next: run compile and focused tests (54 existing + 8 provider tests = 62). Fix any compile/test defects. Then review action payload binding and provider lifecycle before designing permit-bound execution in an isolated runtime copy.

## Concrete World provider test fixture correction (2027-01-01)

- User-run combined diagnostic suite compiled and executed 62 tests; 61 passed and `DevelopmentalWorldSafetyEvidenceProviderTest.collectEnergyRequiresAnAvailableSourceAtCurrentCell` failed.
- Root cause: the test World fixture used the default `AgentBodyState(battery = 100.0)`. The provider correctly treats collection at full battery capacity as unavailable, so the test's expected PERMIT contradicted the World precondition.
- Corrected only the test fixture to start at 50% battery. The production provider's capacity check is unchanged.
- Fix commit: `3d7d2a61dbe7b083df2c8ab97c9a45b3a95ab961`.
- Required next step: rerun compilation and the same 62 focused tests on Termux. The corrected test is not yet locally verified. No APK, device, or live execution integration is claimed.


## EA-0 verification complete and EA-1 frontier expansion (2027-01-01)

- User-reported Termux run after the World-provider test-fixture correction: diagnostic Kotlin compilation succeeded and all 62 focused tests passed. The run reached the script's final `ВСЕ ПРОВЕРКИ ПРОЙДЕНЫ` marker.
- The previous provider test failure was confined to a fixture that started the agent at 100% battery while expecting energy collection to be permitted. The fixture now starts at 50%; production capacity checks were not weakened.
- EA-0 is therefore locally verified for the current isolated contracts/generator/arbitrator/Gate/provider slice. This is not live simulation integration or device verification.
- Began EA-1 by replacing the generator's single exploration target with up to four distinct reachable frontier alternatives. Candidate enumeration uses only the supplied `AgentObservation` and `AgentMemory`, respects observed map bounds, known blocked cells, observed PIT cells, and the existing route planner, and ranks targets using existing visit/revisit/failed-edge memory statistics.
- Each frontier has a target-specific goal/candidate identity even when multiple targets share the same first movement action. This preserves alternative goal intent for DN rather than deduplicating candidates solely by the immediate action.
- Candidate policy version advanced to `agent-candidate-policy-v0.2-frontiers`. Existing recharge-source and repair-station alternatives remain intact.
- Added/updated tests to assert four exploration alternatives in the existing mixed scenario and multiple distinct reachable frontiers with blocked/PIT targets excluded.
- Commits: `aebd5276eae51ee8236e2d99425e144aa191ce37` (generator), `4a24e7abde058ad42de0c94c6bb92a20bb1e8ee5` (tests).
- The first post-frontier Termux command reported all tasks UP-TO-DATE; that run was not counted as verification. A later forced run was therefore required.


## EA-1 verification clarification (2027-01-01)

- User reported the compile/test script reached `ВСЕ ПРОВЕРКИ ПРОЙДЕНЫ`.
- Gradle simultaneously reported `27 actionable tasks: 27 up-to-date`. Because no tasks executed in that invocation, the result does not independently prove that the newly committed multi-frontier generator and its new test were recompiled/re-executed.
- Superseded by the successful forced run recorded below.


## EA-1 goal-continuity refinement (2027-01-01)

- Forced Termux verification of the prior EA-1 multi-frontier slice was reported successful with 27 Gradle tasks executed (rather than all tasks UP-TO-DATE).
- Follow-up source review found that the generator accepted `activeGoal` but did not preserve an active exploration target through frontier truncation, and goal IDs changed on every observation tick.
- Updated the isolated generator to include a reachable, non-blocked active exploration target before ranking the bounded frontier set; continuity preference keeps it within the emitted alternatives.
- Goal identity is now target-stable across ticks, while candidate/action proposal identity remains tick-specific. A matching active Explore/Recharge/Repair proposal is marked `ACTIVE`; other proposals remain `PROPOSED`.
- Added a regression test that checks an active exploration target is retained and keeps the same goal ID across ticks while receiving a new candidate ID.
- Commits: `024cbc68dc1d5c196bb2eca639d41fd3e1508259` (generator), `6796a43dd32d7a25edfbb759396a520288546737` (test).
- This refinement is committed remotely but is not yet locally compiled or tested. It is not included in the prior 27-task success report.


## EA-1 forced Termux verification (2027-01-01)

- User updated the local clean branch by fast-forward from `5f6e18bf` to `27f33477`, which includes the active-goal continuity commits `024cbc68` and `6796a43`.
- Forced Kotlin diagnostic compilation completed successfully: `:app:compileDiagnosticKotlin --rerun-tasks`; Gradle reported `BUILD SUCCESSFUL in 3m 4s` and `9 actionable tasks: 9 executed`.
- The seven focused diagnostic test suites were run with `--rerun-tasks`; Gradle reported `BUILD SUCCESSFUL in 4m 19s`, and the user's script reached `VERIFICATION PASSED`.
- This verifies compilation and successful execution of the selected test task against commit `27f33477`, including the multi-frontier and active-goal continuity changes. The exact test-method count was not present in the returned console summary and is intentionally not asserted here.
- No APK build, APK download/save, installation, device inspection, or live behavioral verification has been performed. DN/SG is not yet wired into `DevelopmentalSimulation.step()`.


## EA-2 source-boundary review (2027-01-01)

- Reviewed the existing `DevelopmentalAgent` and `AgentMemory` source after EA-1 verification.
- The live agent exposes its existing `AgentMemory` object and a snapshot of its private active goal. Observation-memory mutations are available through narrow public memory methods.
- Critical API gap: legacy `decide()` combines perception-memory updates with goal/action selection, while the active goal has no supported external commit API. Legacy `observeOutcome()` accepts full `WorldActionResult`, not the minimal `AgentActionOutcome`.
- Calling `decide()` before DN would mutate the legacy goal and select an action before arbitration. Reflection or a parallel long-lived goal/memory store is rejected.
- Added source-grounded EA-2 design note: `docs/NEXUS_EA2_STATE_PRESERVING_ADAPTER_DESIGN_v0_1.md`. It recommends a minimal additive compatibility seam on the existing agent (observation update without action choice; controlled DN goal commit; minimal outcome learning), while preserving legacy APIs and the same memory object.
- This is a documented integration boundary only. No `DevelopmentalAgent` or `AgentMemory` source file has been changed; no runtime adapter or live DN/SG wiring exists yet.
- EA-1 forced Termux verification on `27f33477` passed: diagnostic compile (9/9 tasks executed) and seven focused diagnostic test suites (`BUILD SUCCESSFUL in 4m 19s`). Exact test method count was not captured. The status update itself is documentation-only and has not been pulled or compiled.


## EA-2a observation/proposal bridge (2027-01-01)

- Added isolated package `org.nexus.developmental.evolution`; no existing `DevelopmentalAgent`, `AgentMemory`, `DevelopmentalSimulation`, World, or UI source was modified.
- `AgentObservationMemoryUpdater` extracts only the existing observation-to-memory prelude from `DevelopmentalAgent.decide()`: mark current cell visited, mark currently observed blocking obstacles, refresh currently observed energy sources.
- `DevelopmentalAgentProposalBridge` applies that updater to the same live `agent.memory` instance, reads the current active goal from the agent snapshot, and passes the observation/memory/active goal to the existing isolated candidate generator.
- The bridge never calls legacy `decide()`, never chooses a final action, never executes, and does not change the active goal. It produces a version/tick-bound proposal frame.
- Added four tests: parity with the legacy observation-memory prelude; preservation of live AgentMemory identity and active goal; retained-goal ACTIVE proposal; and source/blocker memory refresh.
- This is an EA-2a proposal-preparation slice only. It does not solve controlled DN goal commit or minimal AgentActionOutcome learning; the public API gap remains. It is not wired into `DevelopmentalSimulation.step()`.
- New files require forced Termux compile and focused test verification. No APK/device verification.


## EA-2a Termux verification (2027-01-01)

- User-reported forced diagnostic compile succeeded: `BUILD SUCCESSFUL in 2m 59s`, 9/9 actionable tasks executed.
- User-reported focused diagnostic test run succeeded: `BUILD SUCCESSFUL in 5m 34s`, 27/27 actionable tasks executed.
- XML summary: 68 tests, 0 failures, 0 errors, 0 skipped. The script reached `EA-2A VERIFICATION PASSED`.
- EA-2a observation/proposal bridge is locally verified on Termux. This does not constitute APK, device, or live simulation verification.

## EA-2b outcome-memory and permit-bound execution adapters (implementation pending Termux verification)

- Added `WorldActionCanonicalizer` to centralize exact action type and canonical payload encoding for adapter boundary checks.
- Added `AgentOutcomeMemoryRecorder`: verifies ActionIntent canonicalization version/type/payload digest against the typed action; verifies minimal AgentActionOutcome type/digest/ticks; maps only known outcome statuses; records an AgentExperience in the same live AgentMemory using before/after AgentObservation fields. It does not accept a World snapshot or Lab record. UNKNOWN outcomes are rejected rather than learned as confirmed experience.
- The recorder reproduces memory-side effects for blocked movement and energy-source depletion/refresh. It deliberately does not mutate DevelopmentalAgent.activeGoal because no supported goal-transition API exists.
- Added `SafetyGateEvaluator.consumePermit`, delegating to the evaluator-owned atomic permit authority.
- Added `SafetyAuthorizedWorldExecutor`: validates exact action type/canonical payload, holds the DevelopmentalWorld monitor across live snapshot, permit consumption, and execution, and returns a split result: minimal `AgentActionOutcome` plus full `WorldActionResult` reserved for Development Lab. It rejects stale state/tick, substituted actions, expired/unknown/reused permits through the Gate authority.
- Added focused tests for canonical action encoding, outcome recording, memory identity, blocked-cell update, digest mismatch, unknown outcomes, exact permit-bound execution, stale World tick, and action substitution.
- New EA-2b code and tests are committed remotely but are NOT yet compiled or run on Termux. No APK/device verification and no live DevelopmentalSimulation integration are claimed.
- Critical unresolved API seam remains: Decision Nexus cannot commit a selected goal into the existing agent's private activeGoal, nor can the new outcome adapter update legacy goal lifecycle after blocked/depleted outcomes. Do not solve this with reflection or a shadow long-lived goal store. An additive, state-preserving API seam on DevelopmentalAgent may be necessary; legacy methods and state format must remain compatible.


## EA-3a state-checked goal commit seam (implementation pending Termux verification)

- Source review confirmed `DevelopmentalAgent.restore(snapshot)` creates a new DevelopmentalAgent and a new AgentMemory. It must not be used as a runtime goal setter because it breaks live instance and memory identity continuity.
- Added a narrow additive `DevelopmentalAgent.commitSelectedGoal(expectedCurrentGoal, selectedGoal, decisionId)` API. It performs compare-and-set semantics against the private active goal, rejects stale commits, returns a provenance receipt, and does not replace the agent or memory. Existing `decide()` and `observeOutcome()` implementations remain unchanged.
- Added `DecisionNexusGoalCommitBridge`: validates frame/agent identity, arbitration state version and tick, SELECTED status, selected candidate uniqueness, candidate/action expiry, and maps RECHARGE/REPAIR/EXPLORE goal descriptors only from agent-known or currently observed target data. It commits the selected intention through the new seam; it does not execute the action or bypass Safety Gate.
- Added three DevelopmentalAgent goal seam tests and four goal-commit bridge tests.
- This is an additive source change to the existing DevelopmentalAgent class, not a rewrite. It is required because private activeGoal otherwise cannot be controlled by DN without reflection, cloning, or shadow state.
- EA-3a is not yet compiled or tested on Termux. No end-to-end DN→SG→World cycle or APK/device verification is claimed.

```


---

## FILE: docs/NEXUS_EA2_STATE_PRESERVING_ADAPTER_DESIGN_v0_1.md

Source Git blob SHA-1: `59487add39fcbf9d484f88b36d3ccad0d40826b9`

```markdown
# NEXUS EA-2 — State-Preserving Agent Evolution Adapter Design v0.1

**Date:** 2027-01-01  
**Branch:** `nexus-dn-sg-first-loop`  
**Status:** Source-grounded design; no runtime adapter or legacy source changes  
**Scope:** Evolve the existing `DevelopmentalAgent` through DN/SG without creating a second agent or losing acquired state.

## 1. Baseline source facts

The existing `DevelopmentalAgent` is the only agent instance to evolve. Its public `memory` property references the live `AgentMemory`; its `snapshot()` exposes the current `activeGoal` and `AgentMemorySnapshot`.

The current agent's `decide(observation)` performs both:
- observation-to-memory updates (visited cell, blocked obstacles, observed energy sources);
- goal selection, active-goal mutation, route/action selection and trace emission.

Therefore `decide()` cannot be called as a read-only preprocessing step before DN. Doing so would let the legacy priority chain mutate the agent's goal before DN arbitrates.

`AgentMemory` exposes narrow mutation operations suitable for an observation adapter: `markVisited`, `markBlocked`, `rememberEnergySource`, and `record(AgentExperience)`. It also supports snapshot/restore, but restoring a new `AgentMemory` would create a second memory object and is not acceptable for the live agent.

The active goal is a private field in `DevelopmentalAgent`. There is a public snapshot getter but no public state-transition method to set/commit a DN-selected goal. The current `observeOutcome` accepts a full `WorldActionResult`, not the minimal `AgentActionOutcome`, and owns some active-goal transitions.

## 2. Required runtime sequence

1. Read one `AgentObservation` from the existing perception path.
2. Apply only observation-derived memory updates to the existing `agent.memory` instance. Do not call `decide()`.
3. Read the current agent snapshot once; pass its active goal and the same live memory to the candidate generator.
4. DN arbitrates the validated candidate set.
5. SG assesses the exact selected action against its independently supplied World snapshot/evidence.
6. Only a valid one-use permit may reach the executor.
7. Convert the result into minimal `AgentActionOutcome`; provide only that outcome and the next AgentObservation to the agent learning/update boundary.
8. Keep full World transitions and safety-only evidence in Development Lab / Gate paths, not in Agent input.
9. Persist the same agent memory, the selected active goal, and the DN/SG continuity metadata atomically with the experiment checkpoint.

## 3. Hard integration gap discovered

The above sequence cannot be completed correctly through the current public API while simultaneously satisfying all three constraints:
- do not modify the existing `DevelopmentalAgent` implementation at all;
- do not create a second agent or a parallel long-lived memory/goal store;
- make DN-selected goals and minimal outcomes update the same live agent state.

The current class exposes no supported way to commit a DN-selected active goal, and its outcome API consumes the full World result. Kotlin visibility prevents an external adapter from safely changing the private active-goal field. Reflection or shadow state would violate the design constraints.

This is not a reason to create a second agent. It is an explicit API-boundary gap that must be resolved before live wiring.

## 4. Recommended resolution

Use a minimal, additive compatibility seam on the existing `DevelopmentalAgent` only after the new adapter contracts and tests are ready. The seam should:
- expose an observation-memory update operation that contains only the existing perception-to-memory updates and does not select a goal/action;
- expose a controlled active-goal commit operation accepting a DN-selected goal and its provenance/decision ID;
- expose a minimal outcome-learning operation accepting `AgentActionOutcome` plus `AgentObservation`, without exposing `WorldActionResult` or full World snapshots to the Agent;
- preserve the existing `decide()` and `observeOutcome()` methods unchanged for legacy callers during migration;
- preserve the same `AgentMemory` object, experience history, cumulative counters, and snapshot compatibility.

This is an additive API extension, not a rewrite, rename, deletion, or second agent. If the strict no-touch rule is interpreted to prohibit even additive compatibility methods, then the requirements above are mutually incompatible; the correct response is to pause live integration rather than use reflection or duplicate state.

## 5. Migration safeguards and tests

Before connecting the live simulation:
- parity tests: the new observation-memory update must produce the same memory delta as the observation-update portion of legacy `decide()`, without changing active goal or selecting an action;
- non-interference tests: candidate generation and DN arbitration must not mutate the agent or its memory;
- goal continuity tests: DN-selected goal survives snapshots/checkpoints and is visible to the next candidate-generation cycle;
- outcome boundary tests: the agent receives no full World snapshot, object inventory, hidden surface data, or SG-only evidence;
- state continuity tests: memory object identity, experience count, visit/failure counters, known energy sources, and active goal survive every step and save/restore;
- legacy compatibility tests: old `decide()` and `observeOutcome()` behavior remains unchanged for unmigrated callers;
- executor tests: no action can dispatch without a current one-use SG permit.

## 6. Explicitly out of scope

- No second `DevelopmentalAgent`.
- No parallel long-lived `AgentMemory`.
- No reflection or private-field mutation.
- No direct call to legacy `decide()` to obtain candidate proposals.
- No live `DevelopmentalSimulation` wiring yet.
- No UI changes.
- No claim of consciousness, subjective experience, or validated human-equivalent cognition.

## 7. Decision status

**Recommended:** proceed with the additive compatibility seam as a narrowly scoped evolution of the existing agent, retaining all legacy entry points and state. First implement and test the adapter-facing contract in isolation; only then make the minimal source-level API extension and verify compatibility. No such source change has been made in this commit.


## EA-2b outcome and execution adapters (2027-01-01)

- The minimal outcome adapter can record a verified experience into the same live AgentMemory when given the selected typed WorldAction, matching ActionIntent, pre/post AgentObservation, goal descriptor, and AgentActionOutcome.
- It validates action canonicalization version, action type, exact payload, SHA-256 digest, outcome digest, and consecutive observation/outcome ticks. It rejects UNKNOWN outcomes. It maps only the minimal public status and uses observed positions/battery/visible object IDs; it never receives World snapshots or hidden Safety Gate evidence.
- The Safety Gate now exposes one-use permit consumption through its own evaluator instance. The authorized executor checks the typed action against the request's canonical payload and digest, then synchronizes on the DevelopmentalWorld monitor across snapshot, permit consumption, and execution. This relies on the existing World's synchronized methods sharing that monitor.
- The executor returns two explicitly separated views: minimal AgentActionOutcome for Agent learning and full WorldActionResult for Development Lab. The composition root must not pass the full result to Agent learning.
- Goal lifecycle remains an intentional blocker: activeGoal is private and no additive goal commit/transition method exists. The new adapter does not invent one. Live DN integration cannot be complete until this seam is designed without reflection, shadow state, or loss of checkpoint continuity.
- EA-2b remains unverified until forced Termux compilation and focused tests pass.


## EA-3a controlled goal commit seam (2027-01-01)

The existing agent's private activeGoal previously had no supported mutation API. Restoring a modified snapshot would instantiate a replacement agent and replacement AgentMemory, violating continuity. A narrow additive compare-and-set API was therefore added to the existing class:

- `commitSelectedGoal(expectedCurrentGoal, selectedGoal, decisionId)`
- Rejects stale commits if the current active goal differs from the frame's expected goal.
- Changes only activeGoal and returns a receipt with decision provenance.
- Does not replace DevelopmentalAgent or AgentMemory.
- Legacy decide()/observeOutcome() methods remain unchanged.

An isolated `DecisionNexusGoalCommitBridge` validates arbitration/frame bindings and resolves selected RECHARGE, REPAIR, or EXPLORE goals using only existing agent memory or current observation before calling the seam. It does not execute actions. Tests are authored but not yet locally verified.

```
