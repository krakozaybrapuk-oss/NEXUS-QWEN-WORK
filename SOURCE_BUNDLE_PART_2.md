# Source bundle part 2/3

Source repository: krakozaybrapuk-oss/NEXUS
Exact source commit: 8cdd002ba9aa4a796093a7a1f0d544b302a7c2e3
Branch: nexus-dn-sg-first-loop


---

## FILE: app/src/main/java/org/nexus/developmental/evolution/AgentObservationMemoryUpdater.kt

Source Git blob SHA-1: `48748db4a1fdd4a415e2c13997b3fa7498ef5687`

```kotlin
package org.nexus.developmental.evolution

import org.nexus.developmental.agent.AgentMemory
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.ObservedEnergySource
import org.nexus.developmental.agent.ObservedObstacle

/**
 * Applies only the observation-derived memory updates already performed at
 * the start of DevelopmentalAgent.decide().
 *
 * This adapter deliberately does not choose goals/actions, emit fabricated
 * reasoning traces, mutate activeGoal, or access objective World state.
 * Callers must serialize it with the live simulation step.
 */
class AgentObservationMemoryUpdater {

    fun apply(
        observation: AgentObservation,
        memory: AgentMemory
    ): ObservationMemoryUpdate {
        val currentCell = observation.position.cell()
        memory.markVisited(currentCell)

        val blockingObstacles = observation.visibleObjects
            .filterIsInstance<ObservedObstacle>()
            .filter { it.blocksMovement }
        blockingObstacles.forEach { memory.markBlocked(it.cell) }

        val energySources = observation.visibleObjects
            .filterIsInstance<ObservedEnergySource>()
        energySources.forEach { source ->
            memory.rememberEnergySource(
                id = source.id,
                cell = source.cell,
                remainingEnergy = source.remainingEnergy,
                tick = observation.tick
            )
        }

        return ObservationMemoryUpdate(
            observationTick = observation.tick,
            visitedCell = currentCell,
            newlyObservedBlockingCells = blockingObstacles.map { it.cell }.distinct(),
            refreshedEnergySourceIds = energySources.map { it.id }.distinct()
        )
    }
}

data class ObservationMemoryUpdate(
    val observationTick: Long,
    val visitedCell: org.nexus.developmental.world.WorldCell,
    val newlyObservedBlockingCells: List<org.nexus.developmental.world.WorldCell>,
    val refreshedEnergySourceIds: List<String>
) {
    init {
        require(observationTick >= 0L)
        require(refreshedEnergySourceIds.all { it.isNotBlank() })
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/evolution/DevelopmentalAgentProposalBridge.kt

Source Git blob SHA-1: `eced478f1ec5c0d6f812ec674589d6f0025a0223`

```kotlin
package org.nexus.developmental.evolution

import org.nexus.decision.AgentCandidateGenerator
import org.nexus.decision.CandidateProposal
import org.nexus.developmental.agent.AgentGoal
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.DevelopmentalAgent

/**
 * Prepares DN proposals from the existing DevelopmentalAgent without calling
 * its legacy decide() method. The same agent and AgentMemory remain authoritative.
 *
 * This is a proposal bridge only: it does not arbitrate, commit a new active
 * goal, request a Safety Gate permit, or execute a World action.
 */
class DevelopmentalAgentProposalBridge(
    private val memoryUpdater: AgentObservationMemoryUpdater =
        AgentObservationMemoryUpdater(),
    private val candidateGenerator: AgentCandidateGenerator =
        AgentCandidateGenerator()
) {
    fun prepare(
        agent: DevelopmentalAgent,
        observation: AgentObservation,
        agentStateVersion: Long
    ): DevelopmentalAgentProposalFrame {
        require(agentStateVersion >= 0L)
        require(observation.tick >= 0L)

        val liveMemory = agent.memory
        val memoryUpdate = memoryUpdater.apply(observation, liveMemory)
        val snapshot = agent.snapshot()
        val proposals = candidateGenerator.generate(
            observation = observation,
            memory = liveMemory,
            agentStateVersion = agentStateVersion,
            activeGoal = snapshot.activeGoal
        )

        return DevelopmentalAgentProposalFrame(
            agentId = snapshot.id,
            agentStateVersion = agentStateVersion,
            observationTick = observation.tick,
            activeGoal = snapshot.activeGoal,
            memoryUpdate = memoryUpdate,
            proposals = proposals
        )
    }
}

data class DevelopmentalAgentProposalFrame(
    val agentId: String,
    val agentStateVersion: Long,
    val observationTick: Long,
    val activeGoal: AgentGoal?,
    val memoryUpdate: ObservationMemoryUpdate,
    val proposals: List<CandidateProposal>
) {
    init {
        require(agentId.isNotBlank())
        require(agentStateVersion >= 0L)
        require(observationTick >= 0L)
        require(proposals.all { it.action.agentStateVersion == agentStateVersion })
        require(proposals.all { it.action.worldTick == observationTick })
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/evolution/DecisionNexusGoalCommitBridge.kt

Source Git blob SHA-1: `c6703012a900d229fcbc4a12b73af82eea397fe5`

```kotlin
package org.nexus.developmental.evolution

import org.nexus.decision.ArbitrationResult
import org.nexus.decision.ArbitrationStatus
import org.nexus.decision.CandidateProposal
import org.nexus.developmental.agent.AgentGoal
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.DevelopmentalAgent
import org.nexus.developmental.agent.ObservedObstacle
import org.nexus.developmental.world.WorldCell

/**
 * Commits the DN-selected intention into the existing DevelopmentalAgent.
 * It does not execute the candidate action or bypass Safety Gate.
 */
class DecisionNexusGoalCommitBridge {
    fun commit(
        agent: DevelopmentalAgent,
        frame: DevelopmentalAgentProposalFrame,
        observation: AgentObservation,
        proposals: List<CandidateProposal>,
        arbitration: ArbitrationResult
    ): AgentGoalCommitResult {
        require(frame.agentId == agent.id)
        require(frame.observationTick == observation.tick)
        require(frame.agentStateVersion == arbitration.agentStateVersion)
        require(frame.observationTick == arbitration.worldTick)
        require(arbitration.status == ArbitrationStatus.SELECTED)
        val selectedId = requireNotNull(arbitration.selectedCandidateId)
        val selected = proposals.singleOrNull { it.candidateId == selectedId }
            ?: error("Selected candidate is missing or duplicated.")
        require(selected.action.agentStateVersion == frame.agentStateVersion)
        require(selected.action.worldTick == frame.observationTick)
        require(selected.expiresAtTick >= observation.tick)
        require(arbitration.expiresAtTick >= observation.tick)

        val goal = mapGoal(selected, agent, observation)
        val receipt = agent.commitSelectedGoal(
            expectedCurrentGoal = frame.activeGoal,
            selectedGoal = goal,
            decisionId = arbitration.decisionId
        )
        return AgentGoalCommitResult(
            decisionId = arbitration.decisionId,
            candidateId = selected.candidateId,
            previousGoal = receipt.previousGoal,
            committedGoal = requireNotNull(receipt.committedGoal) {
                "DN goal commit unexpectedly returned no committed goal."
            },
            actionIntentId = selected.action.actionIntentId
        )
    }

    private fun mapGoal(
        proposal: CandidateProposal,
        agent: DevelopmentalAgent,
        observation: AgentObservation
    ): AgentGoal {
        val descriptor = proposal.goal
        val target = descriptor.desiredOutcome.substringAfter(':', missingDelimiterValue = "")
        require(target.isNotBlank()) { "Selected goal has no target." }
        return when (descriptor.goalKind) {
            "RECHARGE" -> {
                val source = agent.memory.knownEnergySources().singleOrNull { it.id == target }
                    ?: error("Selected recharge source is not present in agent memory.")
                AgentGoal.Recharge(source.id, source.cell)
            }
            "REPAIR" -> {
                val station = observation.visibleObjects.filterIsInstance<ObservedObstacle>()
                    .singleOrNull { it.id == target && it.providesRepair }
                    ?: error("Selected repair station is not currently observed.")
                AgentGoal.Repair(station.id, station.cell)
            }
            "EXPLORE" -> {
                val match = EXPLORE_TARGET.matchEntire(target)
                    ?: error("Selected exploration target is malformed.")
                val x = match.groupValues[1].toInt()
                val y = match.groupValues[2].toInt()
                require(x in 0 until observation.worldWidth && y in 0 until observation.worldHeight)
                AgentGoal.Explore(WorldCell(x, y))
            }
            else -> error("Unsupported goal kind: ${descriptor.goalKind}")
        }
    }

    companion object {
        private val EXPLORE_TARGET = Regex("^(-?\\d+),(-?\\d+)$")
    }
}

data class AgentGoalCommitResult(
    val decisionId: String,
    val candidateId: String,
    val previousGoal: AgentGoal?,
    val committedGoal: AgentGoal,
    val actionIntentId: String
) {
    init {
        require(decisionId.isNotBlank() && candidateId.isNotBlank() && actionIntentId.isNotBlank())
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/evolution/AgentOutcomeMemoryRecorder.kt

Source Git blob SHA-1: `e691e94620a75eeeb6bfe9694412861a3847a3af`

```kotlin
package org.nexus.developmental.evolution

import org.nexus.contracts.CanonicalDigest
import org.nexus.decision.ActionIntent
import org.nexus.developmental.agent.AgentExperience
import org.nexus.developmental.agent.AgentGoal
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.DevelopmentalAgent
import org.nexus.developmental.world.WorldAction
import org.nexus.developmental.world.WorldActionStatus
import org.nexus.execution.AgentActionOutcome
import org.nexus.execution.AgentActionOutcomeStatus

/**
 * Records only agent-visible experience in the existing live AgentMemory.
 * It never accepts a World snapshot or Development Lab ground-truth record.
 *
 * Goal-state transitions remain intentionally outside this adapter because
 * DevelopmentalAgent.activeGoal has no supported additive commit API.
 */
class AgentOutcomeMemoryRecorder {
    fun record(
        agent: DevelopmentalAgent,
        actionIntent: ActionIntent,
        action: WorldAction,
        goal: AgentGoal?,
        observationBefore: AgentObservation,
        outcome: AgentActionOutcome,
        observationAfter: AgentObservation
    ) {
        val canonical = WorldActionCanonicalizer.encode(action)
        require(actionIntent.canonicalizationVersion == WorldActionCanonicalizer.VERSION)
        require(actionIntent.actionTypeId == WorldActionCanonicalizer.typeId(action))
        require(actionIntent.payloadCanonical == canonical)
        require(actionIntent.payloadDigest == CanonicalDigest.sha256Utf8(canonical))
        require(outcome.actionTypeId == actionIntent.actionTypeId)
        require(outcome.actionDigest == actionIntent.payloadDigest)
        require(outcome.tickBefore == observationBefore.tick)
        require(outcome.tickAfter == observationAfter.tick)
        require(observationAfter.tick == observationBefore.tick + 1L)

        val mappedStatus = outcome.status.toWorldStatus()
        if (action is WorldAction.Move && mappedStatus == WorldActionStatus.BLOCKED) {
            agent.memory.markBlocked(
                org.nexus.developmental.world.WorldCell(
                    observationBefore.position.cell().x + action.dx,
                    observationBefore.position.cell().y + action.dy
                )
            )
        }
        if (action is WorldAction.CollectEnergy &&
            mappedStatus == WorldActionStatus.RESOURCE_UNAVAILABLE
        ) {
            agent.memory.forgetEnergySource(action.sourceId)
        }
        if (mappedStatus == WorldActionStatus.SUCCEEDED && action is WorldAction.CollectEnergy) {
            val remaining = observationAfter.visibleEnergySources.firstOrNull { it.id == action.sourceId }
            if (remaining == null) agent.memory.forgetEnergySource(action.sourceId)
            else agent.memory.rememberEnergySource(
                remaining.id, remaining.cell, remaining.remainingEnergy, observationAfter.tick
            )
        }

        agent.memory.record(
            AgentExperience(
                tickBefore = outcome.tickBefore,
                tickAfter = outcome.tickAfter,
                positionBefore = observationBefore.position,
                positionAfter = observationAfter.position,
                action = action,
                outcome = mappedStatus,
                goalDescription = goal.toDescription(),
                batteryBefore = observationBefore.battery,
                batteryAfter = observationAfter.battery,
                observedObjectIds = observationBefore.visibleObjects.map { it.id }
            )
        )
    }

    private fun AgentActionOutcomeStatus.toWorldStatus(): WorldActionStatus = when (this) {
        AgentActionOutcomeStatus.SUCCEEDED -> WorldActionStatus.SUCCEEDED
        AgentActionOutcomeStatus.BLOCKED -> WorldActionStatus.BLOCKED
        AgentActionOutcomeStatus.INSUFFICIENT_ENERGY -> WorldActionStatus.INSUFFICIENT_ENERGY
        AgentActionOutcomeStatus.RESOURCE_UNAVAILABLE -> WorldActionStatus.RESOURCE_UNAVAILABLE
        AgentActionOutcomeStatus.NO_CAPACITY -> WorldActionStatus.NO_CAPACITY
        AgentActionOutcomeStatus.INSUFFICIENT_FORCE -> WorldActionStatus.INSUFFICIENT_FORCE
        AgentActionOutcomeStatus.OBJECT_NOT_MOVABLE -> WorldActionStatus.OBJECT_NOT_MOVABLE
        AgentActionOutcomeStatus.UNKNOWN -> error("Unknown action outcome cannot be learned as a confirmed experience.")
    }

    private fun AgentGoal?.toDescription(): String = when (this) {
        is AgentGoal.Explore -> "EXPLORE:${target.x},${target.y}"
        is AgentGoal.Recharge -> "RECHARGE:$sourceId"
        is AgentGoal.Repair -> "REPAIR:$stationId"
        null -> "NO_ACTIVE_GOAL"
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/evolution/WorldActionCanonicalizer.kt

Source Git blob SHA-1: `00458b8ce6419d8078c46d7d60820e17cddee8ff`

```kotlin
package org.nexus.developmental.evolution

import org.nexus.developmental.world.WorldAction
import org.nexus.developmental.world.WorldInteractionDirection

/** Canonical encoding shared by proposal, Gate, executor, and outcome adapters. */
object WorldActionCanonicalizer {
    const val VERSION = "nexus-world-action-v1"

    fun typeId(action: WorldAction): String = when (action) {
        is WorldAction.Move -> "MOVE"
        is WorldAction.CollectEnergy -> "COLLECT_ENERGY"
        is WorldAction.MoveObject -> "MOVE_OBJECT"
        WorldAction.Wait -> "WAIT"
    }

    fun encode(action: WorldAction): String = when (action) {
        is WorldAction.Move -> """{"type":"MOVE","dx":${action.dx},"dy":${action.dy}}"""
        is WorldAction.CollectEnergy ->
            """{"type":"COLLECT_ENERGY","sourceId":${quote(action.sourceId)}}"""
        is WorldAction.MoveObject -> {
            val direction = when (action.direction) {
                WorldInteractionDirection.PUSH -> "PUSH"
                WorldInteractionDirection.PULL -> "PULL"
            }
            """{"type":"MOVE_OBJECT","objectId":${quote(action.objectId)},"direction":"$direction","dx":${action.dx},"dy":${action.dy}}"""
        }
        WorldAction.Wait -> """{"type":"WAIT"}"""
    }

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { ch ->
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/evolution/SafetyAuthorizedWorldExecutor.kt

Source Git blob SHA-1: `fc4606fba28111d4344439e380e695c93b2d8c90`

```kotlin
package org.nexus.developmental.evolution

import org.nexus.developmental.world.DevelopmentalWorld
import org.nexus.developmental.world.WorldAction
import org.nexus.developmental.world.WorldActionResult
import org.nexus.developmental.world.WorldActionStatus
import org.nexus.execution.AgentActionOutcome
import org.nexus.execution.AgentActionOutcomeStatus
import org.nexus.safety.ExecutionAuthorizationRequest
import org.nexus.safety.PermitConsumptionResult
import org.nexus.safety.SafetyGateEvaluator
import org.nexus.safety.SafetyPermit

/**
 * Executes only after consuming a Gate-issued permit for the exact canonical
 * action, agent-state version, and World tick. The World monitor is held across
 * snapshot/check/consume/execute so synchronized World mutations cannot race
 * the authorization check.
 *
 * The full WorldActionResult is retained for Development Lab only. Agent code
 * should receive agentOutcome, never labWorldResult.
 */
class SafetyAuthorizedWorldExecutor(
    private val world: DevelopmentalWorld,
    private val safetyGate: SafetyGateEvaluator
) {
    fun execute(
        request: ExecutionAuthorizationRequest,
        permit: SafetyPermit,
        action: WorldAction,
        currentAgentStateVersion: Long,
        nowEpochMs: Long
    ): SafetyAuthorizedExecution {
        require(currentAgentStateVersion >= 0L && nowEpochMs >= 0L)
        val canonical = WorldActionCanonicalizer.encode(action)
        require(request.actionTypeId == WorldActionCanonicalizer.typeId(action))
        require(request.payloadCanonical == canonical)
        require(request.canonicalizationVersion == WorldActionCanonicalizer.VERSION)
        require(request.actionDigest == org.nexus.contracts.CanonicalDigest.sha256Utf8(canonical))

        synchronized(world) {
            val current = world.snapshot()
            val consumed = safetyGate.consumePermit(
                permit = permit,
                request = request,
                currentAgentStateVersion = currentAgentStateVersion,
                currentWorldTick = current.tick,
                nowEpochMs = nowEpochMs
            )
            check(consumed == PermitConsumptionResult.CONSUMED) {
                "Safety permit rejected: $consumed"
            }

            val labWorldResult = world.execute(action)
            check(labWorldResult.tickBefore == request.worldTick) {
                "World tick changed despite holding the World monitor."
            }
            return SafetyAuthorizedExecution(
                agentOutcome = labWorldResult.toAgentOutcome(request),
                labWorldResult = labWorldResult
            )
        }
    }

    private fun WorldActionResult.toAgentOutcome(
        request: ExecutionAuthorizationRequest
    ): AgentActionOutcome = AgentActionOutcome(
        actionId = request.requestId,
        actionTypeId = request.actionTypeId,
        actionDigest = request.actionDigest,
        status = status.toAgentStatus(),
        tickBefore = tickBefore,
        tickAfter = tickAfter,
        energyCost = energyCost,
        energyGained = energyGained,
        tireWearAdded = tireWearAdded
    )

    private fun WorldActionStatus.toAgentStatus(): AgentActionOutcomeStatus = when (this) {
        WorldActionStatus.SUCCEEDED -> AgentActionOutcomeStatus.SUCCEEDED
        WorldActionStatus.BLOCKED -> AgentActionOutcomeStatus.BLOCKED
        WorldActionStatus.INSUFFICIENT_ENERGY -> AgentActionOutcomeStatus.INSUFFICIENT_ENERGY
        WorldActionStatus.RESOURCE_UNAVAILABLE -> AgentActionOutcomeStatus.RESOURCE_UNAVAILABLE
        WorldActionStatus.NO_CAPACITY -> AgentActionOutcomeStatus.NO_CAPACITY
        WorldActionStatus.INSUFFICIENT_FORCE -> AgentActionOutcomeStatus.INSUFFICIENT_FORCE
        WorldActionStatus.OBJECT_NOT_MOVABLE -> AgentActionOutcomeStatus.OBJECT_NOT_MOVABLE
    }
}

data class SafetyAuthorizedExecution(
    val agentOutcome: AgentActionOutcome,
    /** Never pass this full snapshot-bearing result to Agent learning. */
    val labWorldResult: WorldActionResult
)

```


---

## FILE: app/src/test/java/org/nexus/developmental/agent/DevelopmentalAgentTest.kt

Source Git blob SHA-1: `718fb6c0c0339f3910ac2e95525b287d2fdbbdce`

```kotlin
package org.nexus.developmental.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nexus.developmental.world.AgentBodyState
import org.nexus.developmental.world.AgentHeading
import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.WorldActionStatus
import org.nexus.developmental.world.DevelopmentalWorld
import org.nexus.developmental.world.EnergySource
import org.nexus.developmental.world.WorldCell
import org.nexus.developmental.world.WorldAction
import org.nexus.developmental.world.WorldSurface

class DevelopmentalAgentTest {

    @Test
    fun calmAgentChargesToCapacityAndPreservesRechargeIntentAcrossRestore() {
        val home = WorldCell(2, 2)
        val world = DevelopmentalWorld(
            width = 8,
            height = 8,
            initialPosition = AgentPosition(home.x.toDouble(), home.y.toDouble()),
            initialBody = AgentBodyState(battery = 60.0, tireWear = 0.0),
            objects = listOf(
                EnergySource(
                    id = "unlimited-home",
                    cell = home,
                    remainingEnergy = Double.MAX_VALUE,
                    unlimited = true
                )
            )
        )
        val perception = WorldPerception()
        var agent = DevelopmentalAgent()
        var collectionActions = 0

        repeat(5) {
            val before = perception.observe(world.snapshot())
            val decision = agent.decide(before)
            assertEquals(AgentGoal.Recharge("unlimited-home", home), decision.goal)
            assertEquals(WorldAction.CollectEnergy("unlimited-home"), decision.action)
            collectionActions++
            val result = world.execute(decision.action)
            val after = perception.observe(result.after)
            agent.observeOutcome(before, decision, result, after)
        }

        assertTrue(world.snapshot().body.battery < 100.0)
        assertEquals(
            AgentGoal.Recharge("unlimited-home", home),
            agent.snapshot().activeGoal
        )

        // The intention to finish a routine recharge must survive an agent checkpoint.
        agent = DevelopmentalAgent.restore(agent.snapshot())

        repeat(20) {
            if (world.snapshot().body.battery < 100.0 - 1e-6) {
                val before = perception.observe(world.snapshot())
                val decision = agent.decide(before)
                assertEquals(AgentGoal.Recharge("unlimited-home", home), decision.goal)
                assertEquals(WorldAction.CollectEnergy("unlimited-home"), decision.action)
                collectionActions++
                val result = world.execute(decision.action)
                val after = perception.observe(result.after)
                agent.observeOutcome(before, decision, result, after)
            }
        }

        assertEquals(100.0, world.snapshot().body.battery, 1e-6)
        assertEquals(15, collectionActions)

        val fullObservation = perception.observe(world.snapshot())
        val nextDecision = agent.decide(fullObservation)
        assertTrue(nextDecision.goal is AgentGoal.Explore)
        assertFalse(nextDecision.action is WorldAction.CollectEnergy)
    }


    @Test
    fun perceptionDoesNotExposeObjectsOutsideConfiguredRadius() {
        val world = DevelopmentalWorld(
            width = 12,
            height = 12,
            initialPosition = AgentPosition(1.0, 1.0),
            initialBody = AgentBodyState(heading = AgentHeading.EAST),
            objects = listOf(
                EnergySource("near", WorldCell(3, 1), 20.0),
                EnergySource("far", WorldCell(8, 8), 20.0)
            )
        )

        val observation = WorldPerception(radius = 2).observe(world.snapshot())

        assertEquals(listOf("near"), observation.visibleObjects.map { it.id })
    }

    @Test
    fun lowEnergyAgentFormsRechargeGoalAndMovesTowardObservedSource() {
        val world = DevelopmentalWorld(
            width = 8,
            height = 8,
            initialPosition = AgentPosition(1.0, 1.0),
            initialBody = AgentBodyState(battery = 20.0, tireWear = 0.0, heading = AgentHeading.EAST),
            objects = listOf(EnergySource("cell", WorldCell(3, 1), 30.0))
        )
        val agent = DevelopmentalAgent(energyNeedThreshold = 60.0)
        val observation = WorldPerception(radius = 4).observe(world.snapshot())

        val decision = agent.decide(observation)

        assertEquals(AgentGoal.Recharge("cell", WorldCell(3, 1)), decision.goal)
        assertEquals(WorldAction.Move(1, 0), decision.action)
        assertTrue(decision.events.any { it.type == AgentEventType.GOAL_FORMED })
    }

    @Test
    fun agentChoosesLowerEnergyRouteEvenWhenSourceIsFartherAway() {
        val world = DevelopmentalWorld(
            width = 8,
            height = 8,
            initialPosition = AgentPosition(1.0, 1.0),
            initialBody = AgentBodyState(battery = 40.0, tireWear = 0.0, heading = AgentHeading.EAST),
            surfaces = mapOf(
                WorldCell(2, 1) to WorldSurface.SAND,
                WorldCell(3, 1) to WorldSurface.SAND
            ),
            objects = listOf(
                EnergySource("near-expensive", WorldCell(3, 1), 30.0),
                EnergySource("far-cheaper", WorldCell(1, 4), 30.0)
            )
        )

        val decision = DevelopmentalAgent().decide(
            WorldPerception(radius = 4, fieldOfViewDegrees = 180.0).observe(world.snapshot())
        )

        assertEquals(
            AgentGoal.Recharge("far-cheaper", WorldCell(1, 4)),
            decision.goal
        )
        assertEquals(WorldAction.Move(0, 1), decision.action)
    }

    @Test
    fun agentUsesRememberedEnergySourceAfterItLeavesCurrentPerception() {
        val world = DevelopmentalWorld(
            width = 8,
            height = 8,
            initialPosition = AgentPosition(1.0, 1.0),
            initialBody = AgentBodyState(battery = 30.0, tireWear = 0.0),
            objects = listOf(EnergySource("remembered-cell", WorldCell(5, 1), 30.0))
        )
        val agent = DevelopmentalAgent()
        agent.memory.rememberEnergySource(
            id = "remembered-cell",
            cell = WorldCell(5, 1),
            remainingEnergy = 30.0,
            tick = 0L
        )

        val observation = WorldPerception(radius = 2).observe(world.snapshot())
        assertTrue(observation.visibleEnergySources.isEmpty())

        val decision = agent.decide(observation)

        assertEquals(
            AgentGoal.Recharge("remembered-cell", WorldCell(5, 1)),
            decision.goal
        )
        assertEquals(WorldAction.Move(1, 0), decision.action)
    }

    @Test
    fun agentForgetsRememberedSourceWhenCollectionProvesItUnavailable() {
        val world = DevelopmentalWorld(
            width = 6,
            height = 6,
            initialPosition = AgentPosition(2.0, 2.0),
            initialBody = AgentBodyState(battery = 20.0, tireWear = 0.0)
        )
        val agent = DevelopmentalAgent()
        agent.memory.rememberEnergySource(
            id = "stale-cell",
            cell = WorldCell(2, 2),
            remainingEnergy = 25.0,
            tick = 0L
        )
        val perception = WorldPerception()
        val before = perception.observe(world.snapshot())
        val decision = agent.decide(before)
        assertEquals(WorldAction.CollectEnergy("stale-cell"), decision.action)

        val result = world.execute(decision.action)
        val after = perception.observe(result.after)
        agent.observeOutcome(before, decision, result, after)

        assertTrue(agent.memory.knownEnergySources().isEmpty())
    }

    @Test
    fun agentFormsAReachableFrontierGoalAndMovesOneStepTowardIt() {
        val world = DevelopmentalWorld(
            width = 8,
            height = 8,
            initialPosition = AgentPosition(2.0, 2.0),
            initialBody = AgentBodyState(battery = 95.0, tireWear = 0.0)
        )
        val agent = DevelopmentalAgent()
        val observation = WorldPerception().observe(world.snapshot())

        val decision = agent.decide(observation)

        val target = (decision.goal as AgentGoal.Explore).target
        assertEquals(4, kotlin.math.abs(target.x - 2) + kotlin.math.abs(target.y - 2))
        assertTrue(decision.action is WorldAction.Move)
        val move = decision.action as WorldAction.Move
        assertEquals(1, kotlin.math.abs(move.dx) + kotlin.math.abs(move.dy))
    }

    @Test
    fun agentRetainsFrontierGoalAcrossStepsUntilItIsReached() {
        val world = DevelopmentalWorld(
            width = 12,
            height = 12,
            initialPosition = AgentPosition(2.0, 2.0),
            initialBody = AgentBodyState(battery = 95.0, tireWear = 0.0)
        )
        val agent = DevelopmentalAgent()
        val perception = WorldPerception()
        val before = perception.observe(world.snapshot())
        val firstDecision = agent.decide(before)
        val firstGoal = firstDecision.goal as AgentGoal.Explore

        val result = world.execute(firstDecision.action)
        val after = perception.observe(result.after)
        agent.observeOutcome(before, firstDecision, result, after)
        val secondDecision = agent.decide(after)

        assertEquals(firstGoal, secondDecision.goal)
        assertTrue(secondDecision.action is WorldAction.Move)
    }


    @Test
    fun agentAttemptsPushOnlyWhenAnObservedObstacleBlocksItsRetainedGoalRoute() {
        val agent = DevelopmentalAgent.restore(
            DevelopmentalAgent().snapshot().copy(
                activeGoal = AgentGoal.Explore(WorldCell(4, 0))
            )
        )
        val observation = AgentObservation(
            tick = 1L,
            position = AgentPosition(1.0, 0.0),
            battery = 90.0,
            tireWear = 0.0,
            visibleObjects = listOf(ObservedObstacle("pine-1", WorldCell(2, 0))),
            observedSurfaces = emptyMap(),
            worldWidth = 5,
            worldHeight = 1,
            heading = AgentHeading.EAST
        )

        val decision = agent.decide(observation)

        assertEquals(
            WorldAction.MoveObject(
                "pine-1",
                org.nexus.developmental.world.WorldInteractionDirection.PUSH,
                1,
                0
            ),
            decision.action
        )
        assertTrue(decision.events.any {
            it.type == AgentEventType.ACTION_SELECTED && it.relatedObjectId == "pine-1"
        })
    }

    @Test
    fun agentDoesNotAttemptMovementWhenBatteryCannotCoverItsCost() {
        val world = DevelopmentalWorld(
            width = 6,
            height = 6,
            initialPosition = AgentPosition(1.0, 1.0),
            initialBody = AgentBodyState(battery = 0.05, tireWear = 0.0)
        )
        val decision = DevelopmentalAgent().decide(
            WorldPerception().observe(world.snapshot())
        )

        assertEquals(WorldAction.Wait, decision.action)
        assertTrue(decision.events.any {
            it.type == AgentEventType.NEED_EVALUATED &&
                it.mechanism == "survival-homeostasis"
        })
    }

    @Test
    fun agentAvoidsAdjacentObstacleAlreadyPresentInObservation() {
        val world = DevelopmentalWorld(
            width = 8,
            height = 8,
            initialPosition = AgentPosition(2.0, 2.0),
            initialBody = AgentBodyState(heading = AgentHeading.EAST),
            objects = listOf(
                org.nexus.developmental.world.WorldObstacle("wall", WorldCell(3, 2))
            )
        )
        val decision = DevelopmentalAgent().decide(
            WorldPerception().observe(world.snapshot())
        )

        assertNotEquals(WorldAction.Move(1, 0), decision.action)
    }

    @Test
    fun exhaustedAgentCanCollectEnergyFromSourceAtItsCurrentCell() {
        val world = DevelopmentalWorld(
            width = 6,
            height = 6,
            initialPosition = AgentPosition(1.0, 1.0),
            initialBody = AgentBodyState(battery = 0.0, tireWear = 0.0),
            objects = listOf(EnergySource("local-cell", WorldCell(1, 1), 12.0))
        )

        val decision = DevelopmentalAgent().decide(
            WorldPerception().observe(world.snapshot())
        )

        assertEquals(WorldAction.CollectEnergy("local-cell"), decision.action)
    }

    @Test
    fun memoryRecordsOutcomeAndVisitedPositions() {
        val world = DevelopmentalWorld(
            width = 6,
            height = 6,
            initialPosition = AgentPosition(1.0, 1.0),
            initialBody = AgentBodyState(heading = AgentHeading.EAST)
        )
        val agent = DevelopmentalAgent()
        val perception = WorldPerception()
        val before = perception.observe(world.snapshot())
        val decision = agent.decide(before)
        val result = world.execute(decision.action)
        val after = perception.observe(result.after)

        agent.observeOutcome(before, decision, result, after)

        assertEquals(1, agent.memory.experienceCount())
        assertTrue(agent.memory.snapshot().visitedCells.contains(WorldCell(2, 1)))
        assertFalse(agent.memory.snapshot().experiences.isEmpty())
    }
    @Test
    fun indexedMemoryCountersTrackVisitsAndFailedMoves() {
        val memory = AgentMemory()
        val origin = WorldCell(1, 1)
        val destination = WorldCell(2, 1)
        memory.record(
            AgentExperience(
                tickBefore = 0L,
                tickAfter = 1L,
                positionBefore = AgentPosition(1.0, 1.0),
                positionAfter = AgentPosition(2.0, 1.0),
                action = WorldAction.Move(1, 0),
                outcome = WorldActionStatus.SUCCEEDED,
                goalDescription = "explore",
                batteryBefore = 90.0,
                batteryAfter = 89.65,
                observedObjectIds = emptyList()
            )
        )
        memory.record(
            AgentExperience(
                tickBefore = 1L,
                tickAfter = 2L,
                positionBefore = AgentPosition(2.0, 1.0),
                positionAfter = AgentPosition(2.0, 1.0),
                action = WorldAction.Move(1, 0),
                outcome = WorldActionStatus.BLOCKED,
                goalDescription = "explore",
                batteryBefore = 89.65,
                batteryAfter = 89.65,
                observedObjectIds = emptyList()
            )
        )

        assertEquals(2, memory.visitCount(destination))
        assertEquals(0, memory.visitCount(origin))
        assertEquals(1, memory.failedMoveCount(destination, WorldAction.Move(1, 0)))
        assertEquals(0, memory.failedMoveCount(origin, WorldAction.Move(1, 0)))
    }

    @Test
    fun workingMemoryRemainsBoundedWhileCumulativeCountersSurviveRestore() {
        val memory = AgentMemory()
        repeat(20) { index ->
            memory.record(
                AgentExperience(
                    tickBefore = index.toLong(),
                    tickAfter = index.toLong() + 1L,
                    positionBefore = AgentPosition(1.0, 1.0),
                    positionAfter = AgentPosition(2.0, 1.0),
                    action = WorldAction.Move(1, 0),
                    outcome = WorldActionStatus.SUCCEEDED,
                    goalDescription = "explore",
                    batteryBefore = 90.0 - index,
                    batteryAfter = 89.65 - index,
                    observedObjectIds = emptyList()
                )
            )
        }

        val snapshot = memory.snapshot()
        val restored = AgentMemory.restore(snapshot)

        assertEquals(20, memory.experienceCount())
        assertEquals(AgentMemory.WORKING_EPISODE_CAPACITY, snapshot.experiences.size)
        assertEquals(20, restored.experienceCount())
        assertEquals(20, restored.visitCount(WorldCell(2, 1)))
        assertEquals(12, restored.recentVisitCount(WorldCell(2, 1)))
    }

}



    @Test
    fun externalDecisionCanCommitGoalWithoutReplacingAgentOrMemory() {
        val agent = DevelopmentalAgent()
        val memory = agent.memory
        val first = AgentGoal.Explore(WorldCell(4, 2))
        val receipt = agent.commitSelectedGoal(
            expectedCurrentGoal = null,
            selectedGoal = first,
            decisionId = "dn-decision-001"
        )

        assertEquals(null, receipt.previousGoal)
        assertEquals(first, receipt.committedGoal)
        assertEquals(first, agent.snapshot().activeGoal)
        org.junit.Assert.assertSame(memory, agent.memory)
    }

    @Test
    fun staleExternalGoalCommitIsRejectedWithoutChangingCurrentGoal() {
        val current = AgentGoal.Explore(WorldCell(4, 2))
        val agent = DevelopmentalAgent.restore(
            DevelopmentalAgent().snapshot().copy(activeGoal = current)
        )

        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            agent.commitSelectedGoal(
                expectedCurrentGoal = AgentGoal.Explore(WorldCell(5, 2)),
                selectedGoal = AgentGoal.Recharge("cell-a", WorldCell(1, 1)),
                decisionId = "dn-decision-stale"
            )
        }

        assertEquals(current, agent.snapshot().activeGoal)
    }

    @Test
    fun externalDecisionCanClearGoalWithExplicitProvenance() {
        val current = AgentGoal.Recharge("cell-a", WorldCell(1, 1))
        val agent = DevelopmentalAgent.restore(
            DevelopmentalAgent().snapshot().copy(activeGoal = current)
        )

        val receipt = agent.commitSelectedGoal(
            expectedCurrentGoal = current,
            selectedGoal = null,
            decisionId = "dn-abandon-001"
        )

        assertEquals(current, receipt.previousGoal)
        assertEquals(null, receipt.committedGoal)
        assertEquals(null, agent.snapshot().activeGoal)
    }

```


---

## FILE: app/src/test/java/org/nexus/decision/DecisionContractsTest.kt

Source Git blob SHA-1: `c6862d3337757e9e4dcbfa811b3a847008169ba2`

```kotlin
package org.nexus.decision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nexus.contracts.CanonicalDigest

class DecisionContractsTest {
    private fun candidate(
        evidenceStatus: EvidenceEpistemicStatus = EvidenceEpistemicStatus.VERIFIED,
        accessClass: EvidenceAccessClass = EvidenceAccessClass.AGENT_VISIBLE,
        expiresAtTick: Long = 20L,
        feasibility: CandidateFeasibility = CandidateFeasibility.CONFIRMED_FEASIBLE,
        uncertainty: Double? = 0.2,
        resourceRequirements: List<ResourceRequirement> = emptyList(),
        payload: String = """{"type":"move","dx":1,"dy":0}"""
    ): CandidateProposal {
        val goal = GoalDescriptor(
            goalId = "goal-explore-1",
            goalKind = "EXPLORE",
            desiredOutcome = "Reach the observed frontier",
            originProducerId = "exploration-generator",
            importance = 0.6,
            urgency = 0.3,
            createdAtTick = 10L,
            reviewAtTick = 12L,
            expiresAtTick = 25L,
            successEvidenceIds = listOf("evidence-arrival")
        )
        val action = ActionIntent(
            actionIntentId = "action-1",
            actionTypeId = "nexus.world.move",
            payloadCanonical = payload,
            canonicalizationVersion = "world-action-json-v1",
            payloadDigest = CanonicalDigest.sha256Utf8(payload),
            goalId = goal.goalId,
            preconditionEvidenceIds = listOf("evidence-position"),
            predictedEffectDescriptors = listOf("position advances one cell"),
            resourceRequirements = resourceRequirements,
            reversibility = ActionReversibility.REVERSIBLE,
            consequenceClass = ActionConsequenceClass.LOW,
            agentStateVersion = 3L,
            worldTick = 10L,
            expiresAtTick = expiresAtTick
        )
        return CandidateProposal(
            candidateId = "candidate-1",
            idempotencyKey = "exploration-generator:10:goal-explore-1",
            producerId = "exploration-generator",
            producerVersion = "1.0",
            goal = goal,
            action = action,
            createdAtTick = 10L,
            observedAtTick = 10L,
            expiresAtTick = expiresAtTick,
            feasibility = feasibility,
            feasibilityEvidenceIds = listOf("evidence-position"),
            expectedBenefit = 0.6,
            benefitMetricId = "frontier-value",
            uncertainty = uncertainty,
            evidenceReferences = listOf(
                EvidenceReference(
                    evidenceId = "evidence-position",
                    sourceId = "agent-perception",
                    sourceVersion = "1",
                    origin = EvidenceOrigin.OBSERVED,
                    domain = EvidenceDomain.SIMULATION,
                    epistemicStatus = evidenceStatus,
                    accessClass = accessClass,
                    observedAtTick = 10L,
                    validUntilTick = 20L,
                    quality = 0.9
                ),
                EvidenceReference(
                    evidenceId = "evidence-arrival",
                    sourceId = "agent-perception",
                    sourceVersion = "1",
                    origin = EvidenceOrigin.OBSERVED,
                    domain = EvidenceDomain.SIMULATION,
                    epistemicStatus = evidenceStatus,
                    accessClass = accessClass,
                    observedAtTick = 10L,
                    validUntilTick = 20L,
                    quality = 0.9
                )
            ),
            candidatePolicyVersion = "candidate-policy-v1",
            rationaleCode = "FRONTIER_PROGRESS"
        )
    }

    private val authorized = mapOf("exploration-generator" to setOf("1.0"))

    @Test
    fun validAgentVisibleCandidateIsAccepted() {
        val result = CandidateProposalValidator.validate(candidate(), 11L, 3L, authorized)
        assertEquals(CandidateValidationStatus.ACCEPTED, result.status)
        assertTrue(result.reasonCodes.isEmpty())
    }

    @Test
    fun safetyGateOnlyEvidenceIsRejectedAtDnBoundary() {
        val result = CandidateProposalValidator.validate(
            candidate(accessClass = EvidenceAccessClass.SAFETY_GATE_ONLY),
            11L,
            3L,
            authorized
        )
        assertEquals(CandidateValidationStatus.REJECTED, result.status)
        assertTrue(CandidateValidationCode.HIDDEN_EVIDENCE_REFERENCE in result.reasonCodes)
    }

    @Test
    fun unknownEvidenceMakesCandidateIncompleteNotAccepted() {
        val result = CandidateProposalValidator.validate(
            candidate(evidenceStatus = EvidenceEpistemicStatus.UNKNOWN),
            11L,
            3L,
            authorized
        )
        assertEquals(CandidateValidationStatus.INCOMPLETE, result.status)
        assertTrue(CandidateValidationCode.EVIDENCE_UNKNOWN in result.reasonCodes)
    }

    @Test
    fun expiredCandidateIsRejected() {
        val result = CandidateProposalValidator.validate(
            candidate(expiresAtTick = 10L),
            11L,
            3L,
            authorized
        )
        assertEquals(CandidateValidationStatus.REJECTED, result.status)
        assertTrue(CandidateValidationCode.EXPIRED in result.reasonCodes)
    }

    @Test
    fun mismatchedAgentStateIsIncomplete() {
        val result = CandidateProposalValidator.validate(candidate(), 11L, 4L, authorized)
        assertEquals(CandidateValidationStatus.INCOMPLETE, result.status)
        assertTrue(CandidateValidationCode.STATE_VERSION_MISMATCH in result.reasonCodes)
    }

    @Test
    fun alteredCanonicalPayloadIsRejected() {
        val original = candidate()
        val alteredAction = original.action.copy(payloadCanonical = """{"type":"move","dx":0,"dy":1}""")
        val altered = original.copy(action = alteredAction)
        val result = CandidateProposalValidator.validate(altered, 11L, 3L, authorized)
        assertEquals(CandidateValidationStatus.REJECTED, result.status)
        assertTrue(CandidateValidationCode.ACTION_PAYLOAD_DIGEST_MISMATCH in result.reasonCodes)
    }

    @Test
    fun unauthorizedProducerIsRejected() {
        val result = CandidateProposalValidator.validate(candidate(), 11L, 3L, emptyMap())
        assertEquals(CandidateValidationStatus.REJECTED, result.status)
        assertTrue(CandidateValidationCode.UNAUTHORIZED_PRODUCER in result.reasonCodes)
    }

    @Test
    fun unknownResourceCostMakesCandidateIncomplete() {
        val requirement = ResourceRequirement(
            resourceId = "battery",
            unit = "abstract-energy",
            status = ResourceCostStatus.UNKNOWN,
            expectedAmount = null,
            conservativeUpperBound = null,
            evidenceIds = listOf("evidence-position")
        )
        val result = CandidateProposalValidator.validate(
            candidate(resourceRequirements = listOf(requirement)),
            11L,
            3L,
            authorized
        )
        assertEquals(CandidateValidationStatus.INCOMPLETE, result.status)
        assertTrue(CandidateValidationCode.RESOURCE_COST_UNKNOWN in result.reasonCodes)
    }

    @Test
    fun missingConservativeCostBoundMakesCandidateIncomplete() {
        val requirement = ResourceRequirement(
            resourceId = "battery",
            unit = "abstract-energy",
            status = ResourceCostStatus.ESTIMATED,
            expectedAmount = 0.1,
            conservativeUpperBound = null,
            evidenceIds = listOf("evidence-position")
        )
        val result = CandidateProposalValidator.validate(
            candidate(resourceRequirements = listOf(requirement)),
            11L,
            3L,
            authorized
        )
        assertEquals(CandidateValidationStatus.INCOMPLETE, result.status)
        assertTrue(CandidateValidationCode.COST_BOUND_MISSING in result.reasonCodes)
    }

    @Test
    fun unreachableCandidateIsRejected() {
        val result = CandidateProposalValidator.validate(
            candidate(feasibility = CandidateFeasibility.UNREACHABLE),
            11L,
            3L,
            authorized
        )
        assertEquals(CandidateValidationStatus.REJECTED, result.status)
        assertTrue(CandidateValidationCode.CANDIDATE_UNREACHABLE in result.reasonCodes)
    }

    @Test
    fun unknownUncertaintyMakesCandidateIncomplete() {
        val result = CandidateProposalValidator.validate(
            candidate(uncertainty = null),
            11L,
            3L,
            authorized
        )
        assertEquals(CandidateValidationStatus.INCOMPLETE, result.status)
        assertTrue(CandidateValidationCode.UNCERTAINTY_UNKNOWN in result.reasonCodes)
    }

    @Test
    fun satisfiedGoalCannotRemainAnActiveCandidate() {
        val original = candidate()
        val completedGoal = original.goal.copy(lifecycle = GoalLifecycle.SATISFIED)
        val proposal = original.copy(goal = completedGoal)
        val result = CandidateProposalValidator.validate(proposal, 11L, 3L, authorized)
        assertEquals(CandidateValidationStatus.REJECTED, result.status)
        assertTrue(CandidateValidationCode.GOAL_NOT_ACTIVE in result.reasonCodes)
    }

    @Test
    fun allGoalAndActionEvidenceReferencesMustResolve() {
        val original = candidate()
        val proposal = original.copy(
            evidenceReferences = listOf(original.evidenceReferences.first())
        )
        val result = CandidateProposalValidator.validate(proposal, 11L, 3L, authorized)
        assertEquals(CandidateValidationStatus.INCOMPLETE, result.status)
        assertTrue(CandidateValidationCode.EVIDENCE_REFERENCE_MISSING in result.reasonCodes)
    }

    @Test
    fun cyclicEvidenceProvenanceIsRejected() {
        val original = candidate()
        val cyclicEvidence = listOf(
            original.evidenceReferences[0].copy(parentEvidenceIds = listOf("evidence-arrival")),
            original.evidenceReferences[1].copy(parentEvidenceIds = listOf("evidence-position"))
        )
        val proposal = original.copy(evidenceReferences = cyclicEvidence)
        val result = CandidateProposalValidator.validate(proposal, 11L, 3L, authorized)
        assertEquals(CandidateValidationStatus.REJECTED, result.status)
        assertTrue(CandidateValidationCode.EVIDENCE_PROVENANCE_CYCLE in result.reasonCodes)
    }

    @Test
    fun duplicateCandidateIdsAndIdempotencyKeysAreRejectedAsBatch() {
        val first = candidate()
        val second = first.copy()
        val batch = CandidateBatchValidator.validate(
            listOf(first, second),
            11L,
            3L,
            authorized
        )
        assertEquals(2, batch.items.size)
        batch.items.forEach { item ->
            assertEquals(CandidateValidationStatus.REJECTED, item.validation.status)
            assertTrue(CandidateValidationCode.DUPLICATE_CANDIDATE_ID in item.validation.reasonCodes)
            assertTrue(CandidateValidationCode.DUPLICATE_IDEMPOTENCY_KEY in item.validation.reasonCodes)
        }
    }

    @Test
    fun selectedDecisionMustReferenceAcceptedCandidate() {
        val result = ArbitrationResult(
            decisionId = "decision-1",
            status = ArbitrationStatus.SELECTED,
            selectedCandidateId = "candidate-1",
            dispositions = listOf(
                CandidateDispositionRecord("candidate-1", CandidateDisposition.ACCEPTED, emptyList())
            ),
            comparisonRecords = listOf(
                CandidateComparisonRecord(
                    candidateId = "candidate-1",
                    criteria = listOf(
                        CandidateCriterionAssessment(
                            criterionId = "expected-information-gain",
                            value = 0.7,
                            unit = "normalized-information-value",
                            evidenceStatus = CriterionEvidenceStatus.ESTIMATED,
                            evidenceIds = listOf("evidence-position")
                        )
                    ),
                    paretoDisposition = ParetoDisposition.NON_DOMINATED,
                    comparedCandidateIds = emptyList()
                )
            ),
            policyVersion = "dn-policy-v1",
            agentStateVersion = 3L,
            worldTick = 10L,
            createdAtTick = 10L,
            expiresAtTick = 11L,
            rationaleCode = "POLICY_SELECTED"
        )
        assertEquals("candidate-1", result.selectedCandidateId)
    }

    @Test
    fun noSelectionResultCannotContainSelectedCandidate() {
        assertThrows(IllegalArgumentException::class.java) {
            ArbitrationResult(
                decisionId = "decision-2",
                status = ArbitrationStatus.NO_ADMISSIBLE_CANDIDATE,
                selectedCandidateId = "candidate-1",
                dispositions = emptyList(),
                policyVersion = "dn-policy-v1",
                agentStateVersion = 3L,
                worldTick = 10L,
                createdAtTick = 10L,
                expiresAtTick = 11L,
                rationaleCode = "NO_ADMISSIBLE"
            )
        }
    }
}

```


---

## FILE: app/src/test/java/org/nexus/decision/AgentCandidateGeneratorTest.kt

Source Git blob SHA-1: `78e09beb2511de2d7eb82dec0d982af4f3828eb9`

```kotlin
package org.nexus.decision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nexus.developmental.agent.AgentGoal
import org.nexus.developmental.agent.AgentMemory
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.ObservedEnergySource
import org.nexus.developmental.agent.ObservedObstacle
import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.WorldCell

class AgentCandidateGeneratorTest {
    @Test
    fun generatesRechargeRepairAndExplorationAsSeparateAlternatives() {
        val observation = AgentObservation(
            tick = 4L,
            position = AgentPosition(5.0, 5.0),
            battery = 30.0,
            tireWear = 0.4,
            visibleObjects = listOf(
                ObservedEnergySource("charger-a", WorldCell(7, 5), 100.0),
                ObservedEnergySource("charger-b", WorldCell(5, 8), 100.0),
                ObservedObstacle(
                    id = "repair-a",
                    cell = WorldCell(5, 6),
                    blocksMovement = false,
                    providesRepair = true
                )
            ),
            observedSurfaces = emptyMap(),
            radius = 8,
            worldWidth = 20,
            worldHeight = 20
        )

        val proposals = AgentCandidateGenerator().generate(
            observation = observation,
            memory = AgentMemory(),
            agentStateVersion = 2L
        )

        assertEquals(7, proposals.size)
        assertEquals(2, proposals.count { it.goal.goalKind == "RECHARGE" })
        assertEquals(1, proposals.count { it.goal.goalKind == "REPAIR" })
        assertEquals(4, proposals.count { it.goal.goalKind == "EXPLORE" })
        assertEquals(proposals.size, proposals.map { it.candidateId }.distinct().size)
    }

    @Test
    fun generatedAlternativesPassCandidateContractValidation() {
        val observation = AgentObservation(
            tick = 7L,
            position = AgentPosition(3.0, 3.0),
            battery = 35.0,
            tireWear = 0.2,
            visibleObjects = listOf(
                ObservedEnergySource("charger", WorldCell(5, 3), 80.0),
                ObservedObstacle("repair", WorldCell(3, 5), blocksMovement = false, providesRepair = true)
            ),
            observedSurfaces = emptyMap(),
            radius = 6,
            worldWidth = 16,
            worldHeight = 16
        )
        val proposals = AgentCandidateGenerator().generate(
            observation = observation,
            memory = AgentMemory(),
            agentStateVersion = 11L
        )
        val batch = CandidateBatchValidator.validate(
            proposals = proposals,
            nowTick = observation.tick,
            currentAgentStateVersion = 11L,
            authorizedProducerVersions = mapOf(
                AgentCandidateGenerator.PRODUCER_ID to
                    setOf(AgentCandidateGenerator.PRODUCER_VERSION)
            )
        )

        assertTrue(proposals.isNotEmpty())
        assertTrue(batch.items.all { it.validation.status == CandidateValidationStatus.ACCEPTED })
    }

    @Test
    fun generatesSeveralDistinctReachableExplorationFrontiers() {
        val observation = AgentObservation(
            tick = 9L,
            position = AgentPosition(8.0, 8.0),
            battery = 90.0,
            tireWear = 0.0,
            visibleObjects = listOf(
                ObservedObstacle("known-block", WorldCell(8, 11), blocksMovement = true)
            ),
            observedSurfaces = mapOf(WorldCell(11, 8) to org.nexus.developmental.world.WorldSurface.PIT),
            radius = 3,
            worldWidth = 16,
            worldHeight = 16
        )
        val proposals = AgentCandidateGenerator().generate(
            observation = observation,
            memory = AgentMemory(),
            agentStateVersion = 3L
        )
        val exploration = proposals.filter { it.goal.goalKind == "EXPLORE" }

        assertTrue(exploration.size >= 2)
        assertEquals(
            exploration.size,
            exploration.map { it.goal.desiredOutcome }.distinct().size
        )
        assertTrue(exploration.none { it.goal.desiredOutcome == "EXPLORE:8,11" })
        assertTrue(exploration.none { it.goal.desiredOutcome == "EXPLORE:11,8" })
        assertTrue(exploration.all { it.action.actionTypeId == "MOVE" })
    }


    @Test
    fun retainedExplorationGoalSurvivesFrontierTruncationAndKeepsStableIdentity() {
        val generator = AgentCandidateGenerator()
        val memory = AgentMemory()
        val activeGoal = AgentGoal.Explore(WorldCell(8, 11))

        fun observation(tick: Long) = AgentObservation(
            tick = tick,
            position = AgentPosition(8.0, 8.0),
            battery = 90.0,
            tireWear = 0.0,
            visibleObjects = emptyList(),
            observedSurfaces = emptyMap(),
            radius = 3,
            worldWidth = 16,
            worldHeight = 16
        )

        val first = generator.generate(observation(10L), memory, 4L, activeGoal)
            .single { it.goal.desiredOutcome == "EXPLORE:8,11" }
        val second = generator.generate(observation(11L), memory, 5L, activeGoal)
            .single { it.goal.desiredOutcome == "EXPLORE:8,11" }

        assertEquals(GoalLifecycle.ACTIVE, first.goal.lifecycle)
        assertEquals(GoalLifecycle.ACTIVE, second.goal.lifecycle)
        assertEquals(first.goal.goalId, second.goal.goalId)
        assertTrue(first.candidateId != second.candidateId)
    }


}

```


---

## FILE: app/src/test/java/org/nexus/decision/DecisionNexusArbitratorTest.kt

Source Git blob SHA-1: `6bf8a4f3bf7046762de6e343fb38f123bc0c7a24`

```kotlin
package org.nexus.decision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nexus.contracts.CanonicalDigest

class DecisionNexusArbitratorTest {
    private fun candidate(
        id: String,
        importance: Double,
        urgency: Double,
        uncertainty: Double = 0.2,
        evidenceStatus: EvidenceEpistemicStatus = EvidenceEpistemicStatus.VERIFIED,
        dependencies: List<String> = emptyList()
    ): CandidateProposal {
        val goalId = "goal-$id"
        val payload = """{"type":"move","dx":1,"dy":0}"""
        val evidence = listOf(
            EvidenceReference(
                evidenceId = "evidence-position-$id",
                sourceId = "agent-perception",
                sourceVersion = "1",
                origin = EvidenceOrigin.OBSERVED,
                domain = EvidenceDomain.SIMULATION,
                epistemicStatus = evidenceStatus,
                accessClass = EvidenceAccessClass.AGENT_VISIBLE,
                observedAtTick = 10L,
                validUntilTick = 20L
            ),
            EvidenceReference(
                evidenceId = "evidence-arrival-$id",
                sourceId = "agent-perception",
                sourceVersion = "1",
                origin = EvidenceOrigin.OBSERVED,
                domain = EvidenceDomain.SIMULATION,
                epistemicStatus = evidenceStatus,
                accessClass = EvidenceAccessClass.AGENT_VISIBLE,
                observedAtTick = 10L,
                validUntilTick = 20L
            )
        )
        val goal = GoalDescriptor(
            goalId = goalId,
            goalKind = "EXPLORE",
            desiredOutcome = "Reach candidate target $id",
            originProducerId = "test-generator",
            importance = importance,
            urgency = urgency,
            createdAtTick = 10L,
            reviewAtTick = 10L,
            expiresAtTick = 20L,
            successEvidenceIds = listOf("evidence-arrival-$id"),
            dependencyGoalIds = dependencies
        )
        val action = ActionIntent(
            actionIntentId = "action-$id",
            actionTypeId = "nexus.world.move",
            payloadCanonical = payload,
            canonicalizationVersion = "world-action-json-v1",
            payloadDigest = CanonicalDigest.sha256Utf8(payload),
            goalId = goalId,
            preconditionEvidenceIds = listOf("evidence-position-$id"),
            predictedEffectDescriptors = listOf("advance"),
            reversibility = ActionReversibility.REVERSIBLE,
            consequenceClass = ActionConsequenceClass.LOW,
            agentStateVersion = 3L,
            worldTick = 10L,
            expiresAtTick = 20L
        )
        return CandidateProposal(
            candidateId = "candidate-$id",
            idempotencyKey = "idem-$id",
            producerId = "test-generator",
            producerVersion = "1",
            goal = goal,
            action = action,
            createdAtTick = 10L,
            observedAtTick = 10L,
            expiresAtTick = 20L,
            evidenceReferences = evidence,
            feasibility = CandidateFeasibility.CONFIRMED_FEASIBLE,
            feasibilityEvidenceIds = listOf("evidence-position-$id"),
            expectedBenefit = null,
            benefitMetricId = null,
            uncertainty = uncertainty,
            candidatePolicyVersion = "test-v1",
            rationaleCode = "TEST"
        )
    }

    private val authorized = mapOf("test-generator" to setOf("1"))
    private val arbitrator = DecisionNexusArbitrator()

    @Test
    fun selectsParetoDominantCandidateWithoutWeightedReward() {
        val dominant = candidate("dominant", 0.8, 0.8, 0.1)
        val dominated = candidate("dominated", 0.5, 0.4, 0.4)

        val result = arbitrator.arbitrate(
            listOf(dominated, dominant), 11L, 3L, authorized, "decision-1"
        )

        assertEquals(ArbitrationStatus.SELECTED, result.status)
        assertEquals(dominant.candidateId, result.selectedCandidateId)
        assertEquals(
            ParetoDisposition.DOMINATED,
            result.comparisonRecords.first { it.candidateId == dominated.candidateId }.paretoDisposition
        )
        assertEquals(
            ParetoDisposition.NON_DOMINATED,
            result.comparisonRecords.first { it.candidateId == dominant.candidateId }.paretoDisposition
        )
    }

    @Test
    fun retainsTradeOffsAndUsesExplicitUrgencyTieBreak() {
        val urgent = candidate("urgent", 0.4, 0.9, 0.4)
        val important = candidate("important", 0.9, 0.3, 0.1)

        val result = arbitrator.arbitrate(
            listOf(important, urgent), 11L, 3L, authorized, "decision-2"
        )

        assertEquals(urgent.candidateId, result.selectedCandidateId)
        assertTrue(result.comparisonRecords.all {
            it.paretoDisposition == ParetoDisposition.INCOMPARABLE
        })
        assertTrue("PARETO_TIEBREAK_LEXICOGRAPHIC" in result.conflictResolutionCodes)
    }

    @Test
    fun incompleteCandidateIsNotSelectedAndRequestsReassessment() {
        val incomplete = candidate(
            "unknown",
            0.9,
            0.9,
            evidenceStatus = EvidenceEpistemicStatus.UNKNOWN
        )

        val result = arbitrator.arbitrate(
            listOf(incomplete), 11L, 3L, authorized, "decision-3"
        )

        assertEquals(ArbitrationStatus.REASSESSMENT_REQUIRED, result.status)
        assertEquals(null, result.selectedCandidateId)
        assertEquals(CandidateDisposition.INCOMPLETE, result.dispositions.single().disposition)
    }

    @Test
    fun unresolvedGoalDependencyBlocksCandidate() {
        val dependent = candidate("dependent", 0.9, 0.9, dependencies = listOf("goal-prerequisite"))

        val result = arbitrator.arbitrate(
            listOf(dependent), 11L, 3L, authorized, "decision-4"
        )

        assertEquals(ArbitrationStatus.REASSESSMENT_REQUIRED, result.status)
        assertEquals(CandidateDisposition.INCOMPLETE, result.dispositions.single().disposition)
        assertTrue(result.conflictResolutionCodes.any { it.startsWith("GOAL_DEPENDENCY_UNAVAILABLE:") })
    }

    @Test
    fun duplicateCandidateIdsAreRepresentedOnceAndNeverSelected() {
        val duplicate = candidate("duplicate", 0.9, 0.9)

        val result = arbitrator.arbitrate(
            listOf(duplicate, duplicate), 11L, 3L, authorized, "decision-5"
        )

        assertEquals(ArbitrationStatus.NO_ADMISSIBLE_CANDIDATE, result.status)
        assertEquals(1, result.dispositions.size)
        assertEquals(CandidateDisposition.REJECTED, result.dispositions.single().disposition)
    }

    @Test
    fun emptyProposalSetProducesNoAdmissibleCandidate() {
        val result = arbitrator.arbitrate(emptyList(), 11L, 3L, authorized, "decision-6")
        assertEquals(ArbitrationStatus.NO_ADMISSIBLE_CANDIDATE, result.status)
        assertFalse(result.dispositions.any { it.disposition == CandidateDisposition.ACCEPTED })
    }

    @Test
    fun criteriaDeclarePolicyDerivedValuesWithoutInventedEvidenceLinks() {
        val only = candidate("only", 0.7, 0.6)
        val result = arbitrator.arbitrate(listOf(only), 11L, 3L, authorized, "decision-7")

        assertTrue(result.comparisonRecords.single().criteria.all {
            it.evidenceStatus == CriterionEvidenceStatus.POLICY_DERIVED && it.evidenceIds.isEmpty()
        })
    }
}

```


---

## FILE: app/src/test/java/org/nexus/developmental/evolution/DevelopmentalAgentProposalBridgeTest.kt

Source Git blob SHA-1: `d69e8607301f3e16c913043196cf0e2e6f60bebc`

```kotlin
package org.nexus.developmental.evolution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nexus.decision.GoalLifecycle
import org.nexus.developmental.agent.AgentGoal
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.DevelopmentalAgent
import org.nexus.developmental.agent.ObservedEnergySource
import org.nexus.developmental.agent.ObservedObstacle
import org.nexus.developmental.world.AgentHeading
import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.WorldCell

class DevelopmentalAgentProposalBridgeTest {

    @Test
    fun observationUpdaterMatchesLegacyDecisionMemoryPrelude() {
        val observation = observation()
        val legacyAgent = DevelopmentalAgent()
        val bridgedAgent = DevelopmentalAgent()
        val legacyMemory = legacyAgent.memory.snapshot()

        legacyAgent.decide(observation)
        AgentObservationMemoryUpdater().apply(observation, bridgedAgent.memory)

        assertEquals(legacyAgent.memory.snapshot(), bridgedAgent.memory.snapshot())
        assertTrue(bridgedAgent.memory.snapshot() != legacyMemory)
    }

    @Test
    fun proposalBridgePreservesAgentAndMemoryIdentityAndDoesNotSelectGoal() {
        val observation = observation()
        val agent = DevelopmentalAgent()
        val originalMemory = agent.memory
        val originalGoal = agent.snapshot().activeGoal

        val frame = DevelopmentalAgentProposalBridge().prepare(
            agent = agent,
            observation = observation,
            agentStateVersion = 7L
        )

        assertSame(originalMemory, agent.memory)
        assertEquals(originalGoal, agent.snapshot().activeGoal)
        assertEquals(agent.id, frame.agentId)
        assertEquals(7L, frame.agentStateVersion)
        assertEquals(observation.tick, frame.observationTick)
        assertTrue(frame.proposals.isNotEmpty())
        assertTrue(frame.proposals.all { it.action.agentStateVersion == 7L })
    }

    @Test
    fun retainedGoalIsReadWithoutMutationAndMarkedActiveInProposalSet() {
        val target = WorldCell(4, 2)
        val activeGoal = AgentGoal.Explore(target)
        val agent = DevelopmentalAgent.restore(
            DevelopmentalAgent().snapshot().copy(activeGoal = activeGoal)
        )
        val originalMemory = agent.memory

        val frame = DevelopmentalAgentProposalBridge().prepare(
            agent = agent,
            observation = observation(),
            agentStateVersion = 3L
        )

        assertSame(originalMemory, agent.memory)
        assertEquals(activeGoal, agent.snapshot().activeGoal)
        assertEquals(activeGoal, frame.activeGoal)
        assertTrue(frame.proposals.any {
            it.goal.goalKind == "EXPLORE" &&
                it.goal.lifecycle == GoalLifecycle.ACTIVE &&
                it.goal.desiredOutcome == "EXPLORE:${target.x},${target.y}"
        })
    }

    @Test
    fun observedSourcesAndBlockingObstaclesAreRefreshedInExistingMemory() {
        val agent = DevelopmentalAgent()
        val memory = agent.memory
        val observation = observation()

        val update = AgentObservationMemoryUpdater().apply(observation, memory)

        assertEquals(listOf("cell-a"), update.refreshedEnergySourceIds)
        assertTrue(memory.isKnownBlocked(WorldCell(3, 2)))
        assertEquals(WorldCell(2, 2), update.visitedCell)
        assertEquals("cell-a", memory.knownEnergySources().single().id)
    }

    private fun observation() = AgentObservation(
        tick = 12L,
        position = AgentPosition(2.0, 2.0),
        battery = 55.0,
        tireWear = 0.0,
        visibleObjects = listOf(
            ObservedObstacle("wall-a", WorldCell(3, 2), blocksMovement = true),
            ObservedObstacle("decor-a", WorldCell(2, 3), blocksMovement = false),
            ObservedEnergySource("cell-a", WorldCell(5, 2), 25.0)
        ),
        observedSurfaces = emptyMap(),
        radius = 4,
        worldWidth = 8,
        worldHeight = 8,
        heading = AgentHeading.EAST
    )
}

```


---

## FILE: app/src/test/java/org/nexus/developmental/evolution/DecisionNexusGoalCommitBridgeTest.kt

Source Git blob SHA-1: `2a6c69fbf4221bc04c20982c708cc2657facc1b7`

```kotlin
package org.nexus.developmental.evolution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.nexus.decision.ArbitrationResult
import org.nexus.decision.ArbitrationStatus
import org.nexus.decision.CandidateDisposition
import org.nexus.decision.CandidateDispositionRecord
import org.nexus.decision.DecisionNexusArbitrator
import org.nexus.developmental.agent.AgentGoal
import org.nexus.developmental.agent.DevelopmentalAgent
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.ObservedEnergySource
import org.nexus.developmental.agent.ObservedObstacle
import org.nexus.developmental.world.AgentHeading
import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.WorldCell

class DecisionNexusGoalCommitBridgeTest {
    @Test
    fun selectedExplorationGoalCommitsToSameAgentAndMemory() {
        val agent = DevelopmentalAgent()
        val memory = agent.memory
        val frame = DevelopmentalAgentProposalBridge().prepare(agent, observation(), 7L)
        val proposal = frame.proposals.first { it.goal.goalKind == "EXPLORE" }
        val arbitration = selected(proposal.candidateId)

        val result = DecisionNexusGoalCommitBridge().commit(
            agent, frame, observation(), frame.proposals, arbitration
        )

        val target = proposal.goal.desiredOutcome.substringAfter(":").split(",")
        val expected = AgentGoal.Explore(WorldCell(target[0].toInt(), target[1].toInt()))
        assertEquals(expected, result.committedGoal)
        assertEquals(expected, agent.snapshot().activeGoal)
        assertSame(memory, agent.memory)
        assertEquals(arbitration.decisionId, result.decisionId)
        assertEquals(proposal.action.actionIntentId, result.actionIntentId)
    }

    @Test
    fun selectedRechargeGoalResolvesTargetFromExistingAgentMemory() {
        val agent = DevelopmentalAgent()
        val frame = DevelopmentalAgentProposalBridge().prepare(agent, observation(), 7L)
        val proposal = frame.proposals.first { it.goal.goalKind == "RECHARGE" }

        val result = DecisionNexusGoalCommitBridge().commit(
            agent, frame, observation(), frame.proposals, selected(proposal.candidateId)
        )

        assertEquals(AgentGoal.Recharge("cell-a", WorldCell(5, 2)), result.committedGoal)
        assertEquals(result.committedGoal, agent.snapshot().activeGoal)
    }

    @Test
    fun staleAgentGoalPreventsExternalCommit() {
        val agent = DevelopmentalAgent()
        val frame = DevelopmentalAgentProposalBridge().prepare(agent, observation(), 7L)
        val proposal = frame.proposals.first { it.goal.goalKind == "EXPLORE" }
        agent.commitSelectedGoal(null, AgentGoal.Explore(WorldCell(1, 1)), "other-decision")

        assertThrows(IllegalStateException::class.java) {
            DecisionNexusGoalCommitBridge().commit(
                agent, frame, observation(), frame.proposals, selected(proposal.candidateId)
            )
        }
        assertEquals(AgentGoal.Explore(WorldCell(1, 1)), agent.snapshot().activeGoal)
    }

    @Test
    fun arbitrationStateOrTickMismatchIsRejected() {
        val agent = DevelopmentalAgent()
        val frame = DevelopmentalAgentProposalBridge().prepare(agent, observation(), 7L)
        val proposal = frame.proposals.first()
        val stale = selected(proposal.candidateId).copy(worldTick = 11L, createdAtTick = 11L, expiresAtTick = 12L)
        assertThrows(IllegalArgumentException::class.java) {
            DecisionNexusGoalCommitBridge().commit(agent, frame, observation(), frame.proposals, stale)
        }
    }

    private fun selected(candidateId: String) = ArbitrationResult(
        decisionId = "dn-goal-commit-test",
        status = ArbitrationStatus.SELECTED,
        selectedCandidateId = candidateId,
        dispositions = listOf(CandidateDispositionRecord(candidateId, CandidateDisposition.ACCEPTED, emptyList())),
        policyVersion = DecisionNexusArbitrator.POLICY_VERSION,
        agentStateVersion = 7L,
        worldTick = 12L,
        createdAtTick = 12L,
        expiresAtTick = 13L,
        rationaleCode = "TEST_SELECTION"
    )

    private fun observation() = AgentObservation(
        tick = 12L,
        position = AgentPosition(2.0, 2.0),
        battery = 55.0,
        tireWear = 0.0,
        visibleObjects = listOf(
            ObservedObstacle("wall-a", WorldCell(3, 2), blocksMovement = true),
            ObservedObstacle("repair-a", WorldCell(2, 3), blocksMovement = false, providesRepair = true),
            ObservedEnergySource("cell-a", WorldCell(5, 2), 25.0)
        ),
        observedSurfaces = emptyMap(),
        radius = 4,
        worldWidth = 8,
        worldHeight = 8,
        heading = AgentHeading.EAST
    )
}

```


---

## FILE: app/src/test/java/org/nexus/developmental/evolution/AgentOutcomeMemoryRecorderTest.kt

Source Git blob SHA-1: `d4e44bff7d5d6be41d9ffad9a5b2565f537b9919`

```kotlin
package org.nexus.developmental.evolution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.nexus.contracts.CanonicalDigest
import org.nexus.decision.ActionIntent
import org.nexus.decision.ActionReversibility
import org.nexus.decision.ActionConsequenceClass
import org.nexus.developmental.agent.AgentGoal
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.DevelopmentalAgent
import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.WorldAction
import org.nexus.developmental.world.WorldCell
import org.nexus.developmental.world.WorldSurface
import org.nexus.execution.AgentActionOutcome
import org.nexus.execution.AgentActionOutcomeStatus

class AgentOutcomeMemoryRecorderTest {
    private val action = WorldAction.Move(1, 0)
    private val payload = WorldActionCanonicalizer.encode(action)
    private val digest = CanonicalDigest.sha256Utf8(payload)

    private fun intent() = ActionIntent(
        actionIntentId = "intent-1",
        actionTypeId = "MOVE",
        payloadCanonical = payload,
        canonicalizationVersion = WorldActionCanonicalizer.VERSION,
        payloadDigest = digest,
        goalId = "goal-1",
        preconditionEvidenceIds = listOf("evidence-1"),
        predictedEffectDescriptors = listOf("agent moves one cell east"),
        reversibility = ActionReversibility.REVERSIBLE,
        consequenceClass = ActionConsequenceClass.LOW,
        agentStateVersion = 4L,
        worldTick = 10L,
        expiresAtTick = 10L
    )

    private fun observation(tick: Long, x: Double) = AgentObservation(
        tick = tick,
        position = AgentPosition(x, 2.0),
        battery = 80.0,
        tireWear = 0.1,
        visibleObjects = emptyList(),
        observedSurfaces = mapOf(WorldCell(2, 2) to WorldSurface.NORMAL),
        worldWidth = 8,
        worldHeight = 8
    )

    private fun outcome(status: AgentActionOutcomeStatus) = AgentActionOutcome(
        actionId = "action-1",
        actionTypeId = "MOVE",
        actionDigest = digest,
        status = status,
        tickBefore = 10L,
        tickAfter = 11L,
        energyCost = 0.1,
        energyGained = 0.0,
        tireWearAdded = 0.0002
    )

    @Test
    fun recordsMinimalOutcomeIntoExistingMemory() {
        val agent = DevelopmentalAgent()
        val memoryIdentity = agent.memory
        AgentOutcomeMemoryRecorder().record(
            agent, intent(), action, AgentGoal.Explore(WorldCell(4, 2)),
            observation(10L, 2.0), outcome(AgentActionOutcomeStatus.SUCCEEDED),
            observation(11L, 3.0)
        )
        assertEquals(1, agent.memory.experienceCount())
        assertEquals(1, agent.memory.snapshot().experiences.size)
        assertEquals("EXPLORE:4,2", agent.memory.snapshot().experiences.single().goalDescription)
        org.junit.Assert.assertSame(memoryIdentity, agent.memory)
    }

    @Test
    fun blockedMoveUpdatesKnownBlockedCellAndExperience() {
        val agent = DevelopmentalAgent()
        AgentOutcomeMemoryRecorder().record(
            agent, intent(), action, null,
            observation(10L, 2.0), outcome(AgentActionOutcomeStatus.BLOCKED),
            observation(11L, 2.0)
        )
        assertEquals(true, agent.memory.isKnownBlocked(WorldCell(3, 2)))
        assertEquals(1, agent.memory.experienceCount())
    }

    @Test
    fun mismatchedDigestIsRejectedWithoutMemoryMutation() {
        val agent = DevelopmentalAgent()
        val invalidOutcome = outcome(AgentActionOutcomeStatus.SUCCEEDED).copy(
            actionDigest = CanonicalDigest.sha256Utf8("different")
        )
        assertThrows(IllegalArgumentException::class.java) {
            AgentOutcomeMemoryRecorder().record(
                agent, intent(), action, null,
                observation(10L, 2.0), invalidOutcome, observation(11L, 3.0)
            )
        }
        assertEquals(0, agent.memory.experienceCount())
    }

    @Test
    fun unknownOutcomeIsNotRecordedAsConfirmedExperience() {
        val agent = DevelopmentalAgent()
        assertThrows(IllegalStateException::class.java) {
            AgentOutcomeMemoryRecorder().record(
                agent, intent(), action, null,
                observation(10L, 2.0), outcome(AgentActionOutcomeStatus.UNKNOWN),
                observation(11L, 3.0)
            )
        }
        assertEquals(0, agent.memory.experienceCount())
    }
}

```


---

## FILE: app/src/test/java/org/nexus/developmental/evolution/WorldActionCanonicalizerTest.kt

Source Git blob SHA-1: `77fc65b3a0b5225725c9e121b462eae40808f2b3`

```kotlin
package org.nexus.developmental.evolution

import org.junit.Assert.assertEquals
import org.junit.Test
import org.nexus.developmental.world.WorldAction

class WorldActionCanonicalizerTest {
    @Test
    fun encodesMoveWithStableFieldOrder() {
        assertEquals(
            """{"type":"MOVE","dx":1,"dy":0}""",
            WorldActionCanonicalizer.encode(WorldAction.Move(1, 0))
        )
    }

    @Test
    fun encodesEnergySourceWithJsonEscaping() {
        assertEquals(
            """{"type":"COLLECT_ENERGY","sourceId":"station\"north"}""",
            WorldActionCanonicalizer.encode(WorldAction.CollectEnergy("station\"north"))
        )
    }

    @Test
    fun encodesWaitWithoutPayloadFields() {
        assertEquals("""{"type":"WAIT"}""", WorldActionCanonicalizer.encode(WorldAction.Wait))
    }

    @Test
    fun actionTypeIdsAreStable() {
        assertEquals("MOVE", WorldActionCanonicalizer.typeId(WorldAction.Move(0, -1)))
        assertEquals("COLLECT_ENERGY", WorldActionCanonicalizer.typeId(WorldAction.CollectEnergy("s1")))
        assertEquals("WAIT", WorldActionCanonicalizer.typeId(WorldAction.Wait))
    }
}

```
