# Source bundle part 1/3

Source repository: krakozaybrapuk-oss/NEXUS
Exact source commit: 8cdd002ba9aa4a796093a7a1f0d544b302a7c2e3
Branch: nexus-dn-sg-first-loop


---

## FILE: app/src/main/java/org/nexus/developmental/agent/DevelopmentalAgent.kt

Source Git blob SHA-1: `16913a52af5f1f4eda401327d98deec1c2c4d4dd`

```kotlin
package org.nexus.developmental.agent

import org.nexus.developmental.world.WorldAction
import org.nexus.developmental.world.WorldActionResult
import org.nexus.developmental.world.WorldActionStatus
import org.nexus.developmental.world.WorldCell
import org.nexus.developmental.world.WorldSurface

sealed interface AgentGoal {
    data class Explore(val target: WorldCell) : AgentGoal
    data class Recharge(val sourceId: String, val target: WorldCell) : AgentGoal
    data class Repair(val stationId: String, val target: WorldCell) : AgentGoal
}

enum class AgentEventType {
    OBSERVATION_PROCESSED,
    NEED_EVALUATED,
    GOAL_FORMED,
    GOAL_RETAINED,
    ALTERNATIVE_SELECTED,
    ACTION_SELECTED,
    OUTCOME_EVALUATED,
    EXPERIENCE_STORED
}

/**
 * Structured computational trace. These are events emitted by actual
 * mechanisms, not generated natural-language descriptions of hidden thoughts.
 */
data class AgentTraceEvent(
    val tick: Long,
    val mechanism: String,
    val type: AgentEventType,
    val goal: AgentGoal? = null,
    val relatedObjectId: String? = null,
    val numericValue: Double? = null
)

data class AgentDecision(
    val observationTick: Long,
    val goal: AgentGoal?,
    val action: WorldAction,
    val events: List<AgentTraceEvent>
)

data class DevelopmentalAgentSnapshot(
    val id: String,
    val energyNeedThreshold: Double,
    val activeGoal: AgentGoal?,
    val memory: AgentMemorySnapshot
)

/**
 * Receipt for a goal transition explicitly committed by an external decision
 * mechanism. The decision ID is provenance for the transition, not a claim
 * that the decision itself was correct.
 */
data class AgentGoalCommitReceipt(
    val decisionId: String,
    val previousGoal: AgentGoal?,
    val committedGoal: AgentGoal?
)

class DevelopmentalAgent(
    val id: String = "living-agent-1",
    val energyNeedThreshold: Double = 60.0,
    val memory: AgentMemory = AgentMemory()
) {
    private var activeGoal: AgentGoal? = null
    private val survivalHomeostasis = SurvivalHomeostasis(
        lowBatteryThreshold = energyNeedThreshold
    )
    private val actionPlanner = AdaptiveActionPlanner()

    fun snapshot(): DevelopmentalAgentSnapshot = DevelopmentalAgentSnapshot(
        id = id,
        energyNeedThreshold = energyNeedThreshold,
        activeGoal = activeGoal,
        memory = memory.snapshot()
    )


    /**
     * Narrow additive seam for an external arbitrator. The caller must present
     * the goal it observed when preparing the decision; stale commits fail
     * rather than silently overwriting a newer agent intention.
     *
     * Existing decide()/observeOutcome() behavior is unchanged.
     */
    fun commitSelectedGoal(
        expectedCurrentGoal: AgentGoal?,
        selectedGoal: AgentGoal?,
        decisionId: String
    ): AgentGoalCommitReceipt {
        require(decisionId.isNotBlank())
        check(activeGoal == expectedCurrentGoal) {
            "Active goal changed after the decision frame was prepared."
        }
        val previous = activeGoal
        activeGoal = selectedGoal
        return AgentGoalCommitReceipt(
            decisionId = decisionId,
            previousGoal = previous,
            committedGoal = selectedGoal
        )
    }

    init {
        require(id.isNotBlank())
        require(energyNeedThreshold in 0.0..100.0)
    }

    fun decide(observation: AgentObservation): AgentDecision {
        val events = mutableListOf<AgentTraceEvent>()
        val currentCell = observation.position.cell()
        memory.markVisited(currentCell)
        observation.visibleObjects.filterIsInstance<ObservedObstacle>()
            .filter { it.blocksMovement }
            .forEach { memory.markBlocked(it.cell) }

        events += AgentTraceEvent(
            tick = observation.tick,
            mechanism = "perception",
            type = AgentEventType.OBSERVATION_PROCESSED,
            numericValue = observation.visibleObjects.size.toDouble()
        )

        observation.visibleEnergySources.forEach { source ->
            memory.rememberEnergySource(
                id = source.id,
                cell = source.cell,
                remainingEnergy = source.remainingEnergy,
                tick = observation.tick
            )
        }
        // A source remains a candidate after it leaves the current field of
        // perception. Its last observed quantity is provisional until revisited.
        val knownSources = memory.knownEnergySources()
            .filter { it.remainingEnergy > 0.0 }
            .map { remembered ->
                org.nexus.developmental.agent.ObservedEnergySource(
                    remembered.id,
                    remembered.cell,
                    remembered.remainingEnergy,
                    remembered.remainingEnergy == Double.MAX_VALUE
                )
            }
        val sourceRoutes = knownSources.mapNotNull { source ->
            actionPlanner.planRoute(
                currentCell,
                source.cell,
                observation,
                memory
            )?.let { EnergySourceRoute(source, it) }
        }
        val assessment = survivalHomeostasis.assessWithRoutes(
            observation,
            sourceRoutes
        )
        val selectedSourceRoute = sourceRoutes.firstOrNull {
            it.source.id == assessment.selectedEnergySourceId
        }

        events += AgentTraceEvent(
            tick = observation.tick,
            mechanism = "survival-homeostasis",
            type = AgentEventType.NEED_EVALUATED,
            numericValue = 100.0 - observation.battery
        )

        // In the current agent, no urgency/threat model exists yet. Therefore a
        // started recharge episode is completed to capacity before exploration resumes.
        // Future urgency inputs will be allowed to select a lower target explicitly.
        val continuingRoutineRecharge =
            activeGoal is AgentGoal.Recharge &&
                observation.battery < BATTERY_CAPACITY - BATTERY_FULL_EPSILON
        val needsRecharge = assessment.mode != SurvivalMode.NORMAL || continuingRoutineRecharge
        val retainedRepair = (activeGoal as? AgentGoal.Repair)
            ?.takeIf { repair ->
                repair.target != currentCell ||
                    observation.visibleObjects.filterIsInstance<ObservedObstacle>()
                        .any { it.id == repair.stationId && it.providesRepair && it.cell == currentCell }
            }
            ?.takeIf { repair ->
                repair.target == currentCell || actionPlanner.planRoute(
                    currentCell, repair.target, observation, memory
                ) != null
            }
        val visibleRepairRoutes = if (observation.tireWear > 0.0 && !needsRecharge) {
            observation.visibleObjects.filterIsInstance<ObservedObstacle>()
                .filter { it.providesRepair }
                .mapNotNull { station ->
                    actionPlanner.planRoute(currentCell, station.cell, observation, memory)
                        ?.let { station to it }
                }
                .sortedWith(compareBy<Pair<ObservedObstacle, PlannedRoute>> { it.second.estimatedEnergyCost }
                    .thenBy { it.second.steps }
                    .thenBy { it.first.id })
        } else emptyList()
        val selectedRepair = retainedRepair ?: visibleRepairRoutes.firstOrNull()?.let {
            AgentGoal.Repair(it.first.id, it.first.cell)
        }
        val retainedExploration = (activeGoal as? AgentGoal.Explore)
            ?.takeIf { it.target != currentCell && !memory.isKnownBlocked(it.target) }
        val goal = if (needsRecharge && selectedSourceRoute != null) {
            val source = selectedSourceRoute.source
            AgentGoal.Recharge(source.id, source.cell).also {
                events += AgentTraceEvent(
                    tick = observation.tick,
                    mechanism = "motivation",
                    type = if (activeGoal == it) AgentEventType.GOAL_RETAINED else AgentEventType.GOAL_FORMED,
                    goal = it,
                    relatedObjectId = source.id,
                    numericValue = selectedSourceRoute.route.estimatedEnergyCost
                )
            }
        } else if (selectedRepair != null && observation.tireWear > 0.0) {
            selectedRepair.also {
                events += AgentTraceEvent(
                    tick = observation.tick,
                    mechanism = "motivation",
                    type = if (activeGoal == it) AgentEventType.GOAL_RETAINED else AgentEventType.GOAL_FORMED,
                    goal = it,
                    relatedObjectId = it.stationId,
                    numericValue = observation.tireWear
                )
            }
        } else {
            val explorationTarget = retainedExploration?.target
                ?: actionPlanner.chooseExplorationTarget(currentCell, observation, memory)
            if (explorationTarget == null) {
                activeGoal = null
                null
            } else {
                AgentGoal.Explore(explorationTarget).also {
                    events += AgentTraceEvent(
                        tick = observation.tick,
                        mechanism = "motivation",
                        type = if (activeGoal == it) AgentEventType.GOAL_RETAINED else AgentEventType.GOAL_FORMED,
                        goal = it
                    )
                }
            }
        }

        activeGoal = goal
        val proposedAction = when (goal) {
            is AgentGoal.Recharge -> {
                if (currentCell == goal.target) {
                    WorldAction.CollectEnergy(goal.sourceId)
                } else {
                    selectedSourceRoute?.route?.firstAction ?: WorldAction.Wait
                }
            }
            is AgentGoal.Repair -> {
                if (currentCell == goal.target) {
                    WorldAction.Wait
                } else {
                    actionPlanner.planRoute(currentCell, goal.target, observation, memory)?.firstAction
                        ?: WorldAction.Wait
                }
            }
            is AgentGoal.Explore -> actionPlanner.planRoute(
                currentCell,
                goal.target,
                observation,
                memory
            )?.firstAction ?: actionPlanner.planAdjacentObstacleInteraction(
                currentCell,
                goal.target,
                observation,
                memory
            ) ?: WorldAction.Wait
            null -> WorldAction.Wait
        }

        val action = if (proposedAction is WorldAction.Move) {
            val destination = WorldCell(
                currentCell.x + proposedAction.dx,
                currentCell.y + proposedAction.dy
            )
            val destinationSurface = observation.observedSurfaces[destination]
                ?: WorldSurface.NORMAL
            val requiredEnergy = SurvivalHomeostasis.estimateMoveEnergy(
                observation.tireWear,
                destinationSurface
            )
            if (observation.battery + 1e-9 < requiredEnergy) {
                WorldAction.Wait
            } else {
                proposedAction
            }
        } else {
            proposedAction
        }

        events += AgentTraceEvent(
            tick = observation.tick,
            mechanism = "decision",
            type = AgentEventType.ALTERNATIVE_SELECTED,
            goal = goal
        )
        events += AgentTraceEvent(
            tick = observation.tick,
            mechanism = "action-selection",
            type = AgentEventType.ACTION_SELECTED,
            goal = goal,
            relatedObjectId = when (val selected = action) {
                is WorldAction.MoveObject -> selected.objectId
                is WorldAction.CollectEnergy -> selected.sourceId
                else -> when (goal) {
                    is AgentGoal.Recharge -> goal.sourceId
                    is AgentGoal.Repair -> goal.stationId
                    else -> null
                }
            }
        )

        return AgentDecision(
            observationTick = observation.tick,
            goal = goal,
            action = action,
            events = events
        )
    }

    fun observeOutcome(
        observationBefore: AgentObservation,
        decision: AgentDecision,
        result: WorldActionResult,
        observationAfter: AgentObservation
    ): List<AgentTraceEvent> {
        val events = mutableListOf<AgentTraceEvent>()
        val action = decision.action

        if (action is WorldAction.Move && result.status == WorldActionStatus.BLOCKED) {
            memory.markBlocked(
                WorldCell(
                    observationBefore.position.cell().x + action.dx,
                    observationBefore.position.cell().y + action.dy
                )
            )
            if (decision.goal is AgentGoal.Explore) activeGoal = null
        }

        if (action is WorldAction.CollectEnergy &&
            result.status == WorldActionStatus.RESOURCE_UNAVAILABLE
        ) {
            memory.forgetEnergySource(action.sourceId)
            activeGoal = null
        }
        if (result.succeeded && action is WorldAction.CollectEnergy) {
            // Refresh a partially depleted source from the post-action
            // observation; remove it from memory if it was fully consumed.
            val remainingSource = observationAfter.visibleEnergySources
                .firstOrNull { it.id == action.sourceId }
            if (remainingSource == null) {
                memory.forgetEnergySource(action.sourceId)
            } else {
                memory.rememberEnergySource(
                    remainingSource.id,
                    remainingSource.cell,
                    remainingSource.remainingEnergy,
                    observationAfter.tick
                )
            }
            // Keep the recharge intention across collection ticks. This prevents
            // the LOW threshold from acting as both charge-start and charge-stop
            // threshold, which previously caused repeated 1–3 unit top-ups.
            activeGoal = if (
                remainingSource != null &&
                observationAfter.battery < BATTERY_CAPACITY - BATTERY_FULL_EPSILON
            ) {
                decision.goal
            } else {
                null
            }
        }
        if (decision.goal is AgentGoal.Repair &&
            observationAfter.position.cell() == decision.goal.target &&
            observationAfter.visibleObjects.filterIsInstance<ObservedObstacle>()
                .none { it.id == decision.goal.stationId && it.providesRepair }
        ) {
            // The remembered service location no longer contains the observed station.
            activeGoal = null
        }

        events += AgentTraceEvent(
            tick = result.tickAfter,
            mechanism = "outcome-evaluation",
            type = AgentEventType.OUTCOME_EVALUATED,
            goal = decision.goal,
            relatedObjectId = when (action) {
                is WorldAction.MoveObject -> action.objectId
                is WorldAction.CollectEnergy -> action.sourceId
                else -> when (val goal = decision.goal) {
                    is AgentGoal.Recharge -> goal.sourceId
                    is AgentGoal.Repair -> goal.stationId
                    else -> null
                }
            },
            numericValue = result.energyGained - result.energyCost
        )

        val goalDescription = when (val goal = decision.goal) {
            is AgentGoal.Explore -> "EXPLORE:" + goal.target.x + "," + goal.target.y
            is AgentGoal.Recharge -> "RECHARGE:" + goal.sourceId
            is AgentGoal.Repair -> "REPAIR:" + goal.stationId
            null -> "NO_ACTIVE_GOAL"
        }
        memory.record(
            AgentExperience(
                tickBefore = result.tickBefore,
                tickAfter = result.tickAfter,
                positionBefore = observationBefore.position,
                positionAfter = observationAfter.position,
                action = action,
                outcome = result.status,
                goalDescription = goalDescription,
                batteryBefore = observationBefore.battery,
                batteryAfter = observationAfter.battery,
                observedObjectIds = observationBefore.visibleObjects.map { it.id }
            )
        )
        events += AgentTraceEvent(
            tick = result.tickAfter,
            mechanism = "memory",
            type = AgentEventType.EXPERIENCE_STORED,
            goal = decision.goal
        )
        return events
    }

    companion object {
        private const val BATTERY_CAPACITY = 100.0
        private const val BATTERY_FULL_EPSILON = 1e-6

        fun restore(snapshot: DevelopmentalAgentSnapshot): DevelopmentalAgent =
            DevelopmentalAgent(
                id = snapshot.id,
                energyNeedThreshold = snapshot.energyNeedThreshold,
                memory = AgentMemory.restore(snapshot.memory)
            ).also { it.activeGoal = snapshot.activeGoal }
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/agent/AgentMemory.kt

Source Git blob SHA-1: `038aba06bc5609ac59c51fc66b100e7320030700`

```kotlin
package org.nexus.developmental.agent

import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.WorldAction
import org.nexus.developmental.world.WorldActionStatus
import org.nexus.developmental.world.WorldCell

data class AgentExperience(
    val tickBefore: Long,
    val tickAfter: Long,
    val positionBefore: AgentPosition,
    val positionAfter: AgentPosition,
    val action: WorldAction,
    val outcome: WorldActionStatus,
    val goalDescription: String,
    val batteryBefore: Double,
    val batteryAfter: Double,
    val observedObjectIds: List<String>
)

data class KnownEnergySource(
    val id: String,
    val cell: WorldCell,
    val remainingEnergy: Double,
    val lastSeenTick: Long
) {
    init {
        require(id.isNotBlank())
        require(remainingEnergy.isFinite() && remainingEnergy >= 0.0)
        require(lastSeenTick >= 0L)
    }
}

data class FailedMoveCount(
    val origin: WorldCell,
    val action: WorldAction,
    val count: Int
)

data class AgentMemorySnapshot(
    /** Bounded working episode buffer; complete experiment events live in Development Lab. */
    val experiences: List<AgentExperience>,
    val visitedCells: Set<WorldCell>,
    val knownBlockedCells: Set<WorldCell>,
    val knownEnergySources: List<KnownEnergySource> = emptyList(),
    val cumulativeVisitCounts: Map<WorldCell, Int> = emptyMap(),
    val cumulativeFailedMoveCounts: List<FailedMoveCount> = emptyList(),
    val totalExperienceCount: Int = experiences.size
)

/**
 * Agent-owned working memory. Recent episodes are retained locally while
 * cumulative statistics remain indexed. Full chronological experiment data
 * is durably recorded by Development Lab.
 */
class AgentMemory {
    private val experiences = mutableListOf<AgentExperience>()
    private var totalExperienceCount = 0
    private val visitedCells = linkedSetOf<WorldCell>()
    private val knownBlockedCells = linkedSetOf<WorldCell>()
    private val knownEnergySources = linkedMapOf<String, KnownEnergySource>()
    private val visitCounts = mutableMapOf<WorldCell, Int>()
    private val failedMoveCounts = mutableMapOf<Pair<WorldCell, WorldAction>, Int>()

    fun snapshot(): AgentMemorySnapshot = AgentMemorySnapshot(
        experiences = experiences.toList(),
        visitedCells = visitedCells.toSet(),
        knownBlockedCells = knownBlockedCells.toSet(),
        knownEnergySources = knownEnergySources.values.toList(),
        cumulativeVisitCounts = visitCounts.toMap(),
        cumulativeFailedMoveCounts = failedMoveCounts.map { (key, count) ->
            FailedMoveCount(key.first, key.second, count)
        },
        totalExperienceCount = totalExperienceCount
    )

    fun markVisited(cell: WorldCell) {
        visitedCells += cell
    }

    fun markBlocked(cell: WorldCell) {
        knownBlockedCells += cell
    }

    fun hasVisited(cell: WorldCell): Boolean = cell in visitedCells

    fun isKnownBlocked(cell: WorldCell): Boolean = cell in knownBlockedCells

    /** O(1) cumulative visit count, maintained as experiences are appended. */
    fun visitCount(cell: WorldCell): Int = visitCounts[cell] ?: 0

    /** O(1) cumulative failed-action count for a directed move or object interaction. */
    fun failedMoveCount(origin: WorldCell, action: WorldAction): Int =
        failedMoveCounts[origin to action] ?: 0

    /** Number of recent outcomes that returned the agent to this cell. */
    fun recentVisitCount(cell: WorldCell, lookback: Int = 12): Int {
        require(lookback > 0)
        return experiences.takeLast(lookback).count {
            it.positionAfter.cell() == cell &&
                it.positionBefore.cell() != cell
        }
    }

    /** Number of recent attempts to traverse the same directed edge. */
    fun recentMoveCount(
        origin: WorldCell,
        action: WorldAction,
        lookback: Int = 12
    ): Int {
        require(lookback > 0)
        return experiences.takeLast(lookback).count {
            it.positionBefore.cell() == origin && it.action == action
        }
    }

    fun rememberEnergySource(
        id: String,
        cell: WorldCell,
        remainingEnergy: Double,
        tick: Long
    ) {
        require(id.isNotBlank())
        require(remainingEnergy.isFinite() && remainingEnergy >= 0.0)
        require(tick >= 0L)
        knownEnergySources[id] = KnownEnergySource(id, cell, remainingEnergy, tick)
    }

    fun knownEnergySources(): List<KnownEnergySource> =
        knownEnergySources.values.toList()

    fun forgetEnergySource(id: String) {
        knownEnergySources.remove(id)
    }

    fun record(experience: AgentExperience) {
        val previous = experiences.lastOrNull()
        require(previous == null || experience.tickBefore >= previous.tickAfter) {
            "Agent experiences must be recorded in chronological order."
        }
        experiences += experience
        totalExperienceCount += 1
        if (experiences.size > WORKING_EPISODE_CAPACITY) {
            experiences.removeAt(0)
        }
        val origin = experience.positionBefore.cell()
        val destination = experience.positionAfter.cell()
        visitedCells += origin
        visitedCells += destination
        visitCounts[destination] = (visitCounts[destination] ?: 0) + 1
        if ((experience.action is WorldAction.Move ||
                experience.action is WorldAction.MoveObject) &&
            experience.outcome != WorldActionStatus.SUCCEEDED
        ) {
            val key = origin to experience.action
            failedMoveCounts[key] = (failedMoveCounts[key] ?: 0) + 1
        }
    }

    fun experienceCount(): Int = totalExperienceCount

    fun visitedCellCount(): Int = visitedCells.size

    fun knownBlockedCellCount(): Int = knownBlockedCells.size

    companion object {
        const val WORKING_EPISODE_CAPACITY = 12

        fun restore(snapshot: AgentMemorySnapshot): AgentMemory {
            val memory = AgentMemory()
            snapshot.experiences.forEach(memory::record)
            memory.totalExperienceCount = maxOf(
                memory.totalExperienceCount,
                snapshot.totalExperienceCount
            )
            snapshot.cumulativeVisitCounts.forEach { (cell, count) ->
                require(count >= 0)
                memory.visitCounts[cell] = count
            }
            snapshot.cumulativeFailedMoveCounts.forEach { item ->
                require(item.count >= 0)
                memory.failedMoveCounts[item.origin to item.action] = item.count
            }
            snapshot.visitedCells.forEach(memory::markVisited)
            snapshot.knownBlockedCells.forEach(memory::markBlocked)
            snapshot.knownEnergySources.forEach {
                memory.rememberEnergySource(it.id, it.cell, it.remainingEnergy, it.lastSeenTick)
            }
            return memory
        }
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/agent/AdaptiveActionPlanner.kt

Source Git blob SHA-1: `1705ffdd3d4e538eaee338323afa31869af82ff6`

```kotlin
package org.nexus.developmental.agent

import org.nexus.developmental.world.WorldAction
import org.nexus.developmental.world.WorldCell
import org.nexus.developmental.world.WorldSurface
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.max

data class PlannedRoute(
    val firstAction: WorldAction.Move?,
    val estimatedEnergyCost: Double,
    val steps: Int
)

/**
 * Plans through the agent's known map only. Unknown cells remain traversable
 * but carry no claim that they are objectively clear.
 */
class AdaptiveActionPlanner {
    private data class RouteNode(
        val cell: WorldCell,
        val firstStep: WorldCell?,
        val cost: Double,
        val energyCost: Double,
        val steps: Int
    )

    fun planRoute(
        origin: WorldCell,
        target: WorldCell,
        observation: AgentObservation,
        memory: AgentMemory
    ): PlannedRoute? {
        if (origin == target) return PlannedRoute(null, 0.0, 0)

        val knownBlocked = memory.snapshot().knownBlockedCells +
            observation.visibleObjects
                .filterIsInstance<ObservedObstacle>()
                .filter { it.blocksMovement }
                .map { it.cell }

        val margin = max(8, (distance(origin, target) / 2) + 2)
        val minX = minOf(origin.x, target.x) - margin
        val maxX = maxOf(origin.x, target.x) + margin
        val minY = minOf(origin.y, target.y) - margin
        val maxY = maxOf(origin.y, target.y) + margin

        val queue = PriorityQueue<RouteNode>(
            compareBy<RouteNode> { it.cost }
                .thenBy { it.cell.x }
                .thenBy { it.cell.y }
        )
        val bestCost = mutableMapOf(origin to 0.0)
        queue += RouteNode(origin, null, 0.0, 0.0, 0)

        val directions = listOf(
            WorldCell(1, 0),
            WorldCell(0, 1),
            WorldCell(-1, 0),
            WorldCell(0, -1)
        )

        while (queue.isNotEmpty()) {
            val current = queue.remove()
            if (current.cost > (bestCost[current.cell] ?: Double.POSITIVE_INFINITY)) {
                continue
            }
            if (current.cell == target) {
                val first = current.firstStep
                val firstAction = first?.let {
                    WorldAction.Move(it.x - origin.x, it.y - origin.y)
                }
                return PlannedRoute(
                    firstAction = firstAction,
                    estimatedEnergyCost = current.energyCost,
                    steps = current.steps
                )
            }

            for (direction in directions) {
                val next = WorldCell(
                    current.cell.x + direction.x,
                    current.cell.y + direction.y
                )
                if (next.x !in minX..maxX || next.y !in minY..maxY) continue
                if (next.x !in 0 until observation.worldWidth ||
                    next.y !in 0 until observation.worldHeight
                ) continue
                if (next in knownBlocked) continue
                if (observation.observedSurfaces[next] == WorldSurface.PIT) continue

                val action = WorldAction.Move(direction.x, direction.y)
                val surface = observation.observedSurfaces[next] ?: WorldSurface.NORMAL
                val energyCost = SurvivalHomeostasis.estimateMoveEnergy(
                    observation.tireWear,
                    surface
                )
                val revisitPenalty = memory.visitCount(next) * 0.35 +
                    memory.recentVisitCount(next) * 1.25
                val repeatedEdgePenalty = memory.recentMoveCount(
                    current.cell,
                    action
                ) * 3.0
                val repeatedFailurePenalty = memory.failedMoveCount(
                    current.cell,
                    action
                ) * 100.0
                val candidateCost = current.cost + energyCost +
                    revisitPenalty + repeatedEdgePenalty + repeatedFailurePenalty

                if (candidateCost + 1e-9 < (bestCost[next] ?: Double.POSITIVE_INFINITY)) {
                    bestCost[next] = candidateCost
                    queue += RouteNode(
                        cell = next,
                        firstStep = current.firstStep ?: next,
                        cost = candidateCost,
                        energyCost = current.energyCost + energyCost,
                        steps = current.steps + 1
                    )
                }
            }
        }
        return null
    }

    /**
     * Makes a single, evidence-bounded attempt to clear an adjacent obstacle
     * only when it lies between the agent and its current goal and no route
     * through the known map exists. Object mobility remains unknown until the
     * world returns an outcome; the planner does not inspect hidden physics.
     */
    fun planAdjacentObstacleInteraction(
        origin: WorldCell,
        target: WorldCell,
        observation: AgentObservation,
        memory: AgentMemory
    ): WorldAction? {
        val targetDx = target.x - origin.x
        val targetDy = target.y - origin.y
        val candidates = observation.visibleObjects
            .filterIsInstance<ObservedObstacle>()
            .filter { it.blocksMovement }
            .mapNotNull { obstacle ->
                val dx = obstacle.cell.x - origin.x
                val dy = obstacle.cell.y - origin.y
                if (kotlin.math.abs(dx) + kotlin.math.abs(dy) != 1) return@mapNotNull null
                val liesOnDirectGoalAxis =
                    (dx != 0 && targetDy == 0 && targetDx * dx > 0) ||
                    (dy != 0 && targetDx == 0 && targetDy * dy > 0)
                if (!liesOnDirectGoalAxis) return@mapNotNull null

                val beyond = WorldCell(obstacle.cell.x + dx, obstacle.cell.y + dy)
                if (beyond.x !in 0 until observation.worldWidth ||
                    beyond.y !in 0 until observation.worldHeight
                ) return@mapNotNull null
                val pushDestinationKnownBlocked = memory.isKnownBlocked(beyond) ||
                    observation.visibleObjects.any { it.cell == beyond && it !is ObservedEnergySource }
                val lastAttempt = memory.snapshot().experiences.lastOrNull {
                    (it.action as? WorldAction.MoveObject)?.objectId == obstacle.id
                }
                val push = WorldAction.MoveObject(
                    obstacle.id,
                    org.nexus.developmental.world.WorldInteractionDirection.PUSH,
                    dx,
                    dy
                )
                val previousPushFailed = memory.recentMoveCount(origin, push) > 0 ||
                    memory.failedMoveCount(origin, push) > 0
                // A successful pull changes both positions. It is new evidence
                // and permits a fresh push attempt from the new geometry.
                if (!pushDestinationKnownBlocked &&
                    (!previousPushFailed || lastAttempt?.outcome == org.nexus.developmental.world.WorldActionStatus.SUCCEEDED)
                ) {
                    return@mapNotNull obstacle to push
                }

                // If pushing is geometrically blocked, a pull-back is a
                // distinct alternative. Do not retry after insufficient force
                // or an immovable-object outcome.
                val retreat = WorldCell(origin.x - dx, origin.y - dy)
                val retreatClear = retreat.x in 0 until observation.worldWidth &&
                    retreat.y in 0 until observation.worldHeight &&
                    !memory.isKnownBlocked(retreat) &&
                    observation.visibleObjects.none { it.cell == retreat && it !is ObservedEnergySource }
                if ((pushDestinationKnownBlocked ||
                    lastAttempt?.outcome == org.nexus.developmental.world.WorldActionStatus.BLOCKED) &&
                    retreatClear
                ) {
                    val pull = WorldAction.MoveObject(
                        obstacle.id,
                        org.nexus.developmental.world.WorldInteractionDirection.PULL,
                        dx,
                        dy
                    )
                    if (memory.recentMoveCount(origin, pull) == 0) return@mapNotNull obstacle to pull
                }
                null
            }
            .sortedWith(
                compareBy<Pair<ObservedObstacle, WorldAction>> {
                    kotlin.math.abs(target.x - it.first.cell.x) +
                        kotlin.math.abs(target.y - it.first.cell.y)
                }.thenBy { it.first.id }
            )
        return candidates.firstOrNull()?.second
    }

    fun nextStepToward(
        origin: WorldCell,
        target: WorldCell,
        observation: AgentObservation,
        memory: AgentMemory
    ): WorldAction? = planRoute(origin, target, observation, memory)?.firstAction

    /**
     * Selects a reachable frontier target several cells ahead instead of
     * oscillating between immediately adjacent cells. The target is chosen
     * only from the agent's current local map and remembered obstacles.
     */
    fun chooseExplorationTarget(
        origin: WorldCell,
        observation: AgentObservation,
        memory: AgentMemory
    ): WorldCell? {
        val blocked = memory.snapshot().knownBlockedCells +
            observation.visibleObjects
                .filterIsInstance<ObservedObstacle>()
                .map { it.cell }
        val frontierDistance = observation.radius.coerceIn(1, DEFAULT_FRONTIER_DISTANCE)
        val candidates = linkedSetOf<WorldCell>()
        for (dx in -frontierDistance..frontierDistance) {
            val remaining = frontierDistance - abs(dx)
            val offsets = if (remaining == 0) listOf(0) else listOf(remaining, -remaining)
            offsets.forEach { dy ->
                val candidate = WorldCell(origin.x + dx, origin.y + dy)
                if (candidate.x in 0 until observation.worldWidth &&
                    candidate.y in 0 until observation.worldHeight &&
                    candidate !in blocked &&
                    observation.observedSurfaces[candidate] != WorldSurface.PIT
                ) candidates += candidate
            }
        }

        data class RankedTarget(
            val cell: WorldCell,
            val score: Double,
            val directionPriority: Int
        )

        return candidates.mapNotNull { candidate ->
            val route = planRoute(origin, candidate, observation, memory) ?: return@mapNotNull null
            val first = route.firstAction ?: return@mapNotNull null
            val directionPriority = when {
                first.dx > 0 -> 0
                first.dy > 0 -> 1
                first.dx < 0 -> 2
                else -> 3
            }
            val action = WorldAction.Move(first.dx, first.dy)
            val score = route.steps * 0.1 +
                memory.visitCount(candidate) * 4.0 +
                memory.recentVisitCount(candidate) * 16.0 +
                memory.recentMoveCount(origin, action) * 20.0 +
                memory.failedMoveCount(origin, action) * 100.0
            RankedTarget(candidate, score, directionPriority)
        }.minWithOrNull(
            compareBy<RankedTarget> { it.score }
                .thenBy { it.directionPriority }
                .thenBy { it.cell.x }
                .thenBy { it.cell.y }
        )?.cell
    }

    companion object { private const val DEFAULT_FRONTIER_DISTANCE = 4 }

    private fun distance(a: WorldCell, b: WorldCell): Int =
        abs(a.x - b.x) + abs(a.y - b.y)
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/agent/SurvivalHomeostasis.kt

Source Git blob SHA-1: `d5a1cc6476238e645359ad168c48c85a6ec22019`

```kotlin
package org.nexus.developmental.agent

import org.nexus.developmental.world.WorldSurface
import org.nexus.developmental.world.DevelopmentalWorld
import kotlin.math.floor
import kotlin.math.max

enum class SurvivalMode {
    NORMAL,
    LOW,
    CRITICAL,
    EXHAUSTED
}

data class EnergySourceRoute(
    val source: ObservedEnergySource,
    val route: PlannedRoute
)

data class SurvivalAssessment(
    val mode: SurvivalMode,
    val estimatedMoveEnergy: Double,
    val distanceToKnownEnergySource: Int?,
    val estimatedEnergyToReachSource: Double?,
    val reserveEnergy: Double,
    val availableMovementBudget: Int,
    val selectedEnergySourceId: String? = null
)

/**
 * Evaluates energy state using only observed objects and agent-known routes.
 * Route costs are supplied by AdaptiveActionPlanner; no objective map is read.
 */
class SurvivalHomeostasis(
    val lowBatteryThreshold: Double = 60.0,
    val criticalBatteryThreshold: Double = 25.0,
    val reserveMovementCount: Int = 2
) {
    init {
        require(lowBatteryThreshold in 0.0..100.0)
        require(criticalBatteryThreshold in 0.0..lowBatteryThreshold)
        require(reserveMovementCount >= 0)
    }

    /** Compatibility path for callers that have source positions but no route plan. */
    fun assess(
        observation: AgentObservation,
        knownEnergySources: List<ObservedEnergySource>
    ): SurvivalAssessment {
        val currentCell = observation.position.cell()
        val nearestDistance = knownEnergySources
            .filter { it.remainingEnergy > 0.0 }
            .minOfOrNull {
                kotlin.math.abs(it.cell.x - currentCell.x) +
                    kotlin.math.abs(it.cell.y - currentCell.y)
            }
        val estimatedMoveEnergy = estimateMoveEnergy(
            observation.tireWear,
            WorldSurface.NORMAL
        )
        return buildAssessment(
            observation = observation,
            estimatedMoveEnergy = estimatedMoveEnergy,
            distance = nearestDistance,
            travelEnergy = nearestDistance?.times(estimatedMoveEnergy),
            selectedSourceId = null
        )
    }

    /**
     * Preferred path: uses energy estimates from routes planned through the
     * agent's known map. A geometrically closer but energetically expensive
     * source does not automatically win.
     */
    fun assessWithRoutes(
        observation: AgentObservation,
        routes: List<EnergySourceRoute>
    ): SurvivalAssessment {
        val selected = routes
            .filter { it.source.remainingEnergy > 0.0 }
            .minWithOrNull(
                compareBy<EnergySourceRoute> { it.route.estimatedEnergyCost }
                    .thenBy { it.route.steps }
                    .thenBy { it.source.id }
            )
        val estimatedMoveEnergy = estimateMoveEnergy(
            observation.tireWear,
            WorldSurface.NORMAL
        )
        return buildAssessment(
            observation = observation,
            estimatedMoveEnergy = estimatedMoveEnergy,
            distance = selected?.route?.steps,
            travelEnergy = selected?.route?.estimatedEnergyCost,
            selectedSourceId = selected?.source?.id
        )
    }

    private fun buildAssessment(
        observation: AgentObservation,
        estimatedMoveEnergy: Double,
        distance: Int?,
        travelEnergy: Double?,
        selectedSourceId: String?
    ): SurvivalAssessment {
        val reserveEnergy = estimatedMoveEnergy * reserveMovementCount
        val criticalBoundary = max(
            criticalBatteryThreshold,
            (travelEnergy ?: 0.0) + reserveEnergy
        )
        val lowBoundary = max(
            lowBatteryThreshold,
            (travelEnergy ?: 0.0) + reserveEnergy + estimatedMoveEnergy
        )
        val mode = when {
            observation.battery <= 0.0 -> SurvivalMode.EXHAUSTED
            observation.battery <= criticalBoundary -> SurvivalMode.CRITICAL
            observation.battery <= lowBoundary -> SurvivalMode.LOW
            else -> SurvivalMode.NORMAL
        }

        return SurvivalAssessment(
            mode = mode,
            estimatedMoveEnergy = estimatedMoveEnergy,
            distanceToKnownEnergySource = distance,
            estimatedEnergyToReachSource = travelEnergy,
            reserveEnergy = reserveEnergy,
            availableMovementBudget = floor(
                observation.battery / estimatedMoveEnergy
            ).toInt(),
            selectedEnergySourceId = selectedSourceId
        )
    }

    companion object {
        fun estimateMoveEnergy(
            tireWear: Double,
            surface: WorldSurface
        ): Double {
            require(tireWear.isFinite() && tireWear in 0.0..1.0)
            val traction = (surface.traction * (1.0 - tireWear * 0.65))
                .coerceAtLeast(0.25)
            return DevelopmentalWorld.BASE_MOVEMENT_ENERGY_COST / traction +
                if (surface == WorldSurface.FIRE) DevelopmentalWorld.FIRE_CROSSING_ENERGY_COST else 0.0
        }
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/agent/WorldObservation.kt

Source Git blob SHA-1: `e3910f9173acd024490e46da9ecb58571c2264f0`

```kotlin
package org.nexus.developmental.agent

import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.AgentHeading
import org.nexus.developmental.world.DevelopmentalWorldSnapshot
import org.nexus.developmental.world.WorldCell
import org.nexus.developmental.world.WorldObstacle
import org.nexus.developmental.world.WorldSurface
import org.nexus.developmental.world.EnergySource
import org.nexus.developmental.world.WorldObjectProperties
import org.nexus.developmental.world.WorldObjectShape
import org.nexus.developmental.world.WorldDimensions
import org.nexus.developmental.world.WorldObjectPresetCatalog

data class ObservedVisualProperties(
    val shape: WorldObjectShape,
    val dimensions: WorldDimensions,
    val colorArgb: Long,
    val transparency: Double,
    val lightTransmission: Double,
    val imageDistortion: Double
)

sealed interface ObservedObject {
    val id: String
    val cell: WorldCell
    val visualProperties: ObservedVisualProperties?
    val observationClarity: Double
}

data class ObservedObstacle(
    override val id: String,
    override val cell: WorldCell,
    val blocksMovement: Boolean = true,
    override val visualProperties: ObservedVisualProperties? = null,
    override val observationClarity: Double = 1.0,
    /** Semantic affordance inferred from the observed station appearance/material signature. */
    val providesRepair: Boolean = false
) : ObservedObject

data class ObservedEnergySource(
    override val id: String,
    override val cell: WorldCell,
    val remainingEnergy: Double,
    val unlimited: Boolean = false,
    override val visualProperties: ObservedVisualProperties? = null,
    override val observationClarity: Double = 1.0
) : ObservedObject

/**
 * A bounded view of the world available to the agent.
 * It deliberately excludes the complete object list and global world state.
 */
data class AgentObservation(
    val tick: Long,
    val position: AgentPosition,
    val battery: Double,
    val tireWear: Double,
    val visibleObjects: List<ObservedObject>,
    val observedSurfaces: Map<WorldCell, WorldSurface>,
    val radius: Int = 10,
    val worldWidth: Int = 32,
    val worldHeight: Int = 32,
    val heading: AgentHeading = AgentHeading.NORTH,
    val fieldOfViewDegrees: Double = 120.0,
    val visibleCells: Set<WorldCell> = emptySet()
) {
    val visibleEnergySources: List<ObservedEnergySource>
        get() = visibleObjects.filterIsInstance<ObservedEnergySource>()
}

/** Converts objective world state into a bounded observation. */
class WorldPerception(
    val radius: Int = 10,
    val fieldOfViewDegrees: Double = DEFAULT_FIELD_OF_VIEW_DEGREES
) {
    init {
        require(radius >= 0)
        require(fieldOfViewDegrees.isFinite() && fieldOfViewDegrees in 1.0..360.0)
    }

    fun observe(snapshot: DevelopmentalWorldSnapshot): AgentObservation {
        val origin = snapshot.agentPosition.cell()
        val heading = snapshot.body.heading
        val blockers = snapshot.objects.filter { it.properties.optics.blocksVision }.map { it.cell }.toSet()

        fun isWithinRangeAndAngle(cell: WorldCell): Boolean {
            val dx = cell.x - origin.x
            val dy = cell.y - origin.y
            val distance = kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
            if (distance > radius || distance == 0.0) return distance <= radius
            val forwardDot = dx * heading.dx + dy * heading.dy
            val cosine = (forwardDot / distance).coerceIn(-1.0, 1.0)
            val angle = Math.toDegrees(kotlin.math.acos(cosine))
            return angle <= fieldOfViewDegrees / 2.0
        }

        fun hasLineOfSight(target: WorldCell): Boolean {
            val line = rasterLine(origin, target)
            return line.drop(1).dropLast(1).none { it in blockers }
        }

        fun clarityAt(cell: WorldCell): Double {
            val line = rasterLine(origin, cell)
            var clarity = 1.0
            line.drop(1).dropLast(1).forEach { intermediate ->
                snapshot.objects.filter { it.cell == intermediate }.forEach { item ->
                    val optics = item.properties.optics
                    clarity *= optics.lightTransmission * (1.0 - optics.imageDistortion)
                }
            }
            return clarity.coerceIn(0.0, 1.0)
        }

        fun isVisible(cell: WorldCell): Boolean =
            isWithinRangeAndAngle(cell) && hasLineOfSight(cell) && clarityAt(cell) > 0.01

        val visibleCells = buildSet {
            for (y in 0 until snapshot.height) {
                for (x in 0 until snapshot.width) {
                    val cell = WorldCell(x, y)
                    if (isVisible(cell)) add(cell)
                }
            }
        }

        val visibleObjects = snapshot.objects.filter {
            isVisible(it.cell) && it.properties.optics.visible
        }.mapNotNull { item ->
            when (item) {
                is WorldObstacle -> ObservedObstacle(
                    item.id, item.cell,
                    item.properties.collision.collisionEnabled && !item.properties.collision.traversable,
                    visualProperties(item.properties),
                    clarityAt(item.cell),
                    providesRepair = item.properties.material.id == WorldObjectPresetCatalog.REPAIR_STATION_MATERIAL.id
                )
                is EnergySource -> ObservedEnergySource(
                    item.id, item.cell,
                    if (item.unlimited) Double.MAX_VALUE else item.remainingEnergy,
                    item.unlimited,
                    visualProperties(item.properties),
                    clarityAt(item.cell)
                )
            }
        }

        return AgentObservation(
            tick = snapshot.tick,
            position = snapshot.agentPosition,
            battery = snapshot.body.battery,
            tireWear = snapshot.body.tireWear,
            visibleObjects = visibleObjects,
            observedSurfaces = snapshot.surfaces.filterKeys(::isVisible),
            radius = radius,
            worldWidth = snapshot.width,
            worldHeight = snapshot.height,
            heading = heading,
            fieldOfViewDegrees = fieldOfViewDegrees,
            visibleCells = visibleCells
        )
    }

    private fun visualProperties(properties: WorldObjectProperties): ObservedVisualProperties =
        ObservedVisualProperties(
            shape = properties.shape,
            dimensions = properties.dimensions,
            colorArgb = properties.colorArgb,
            transparency = properties.optics.transparency,
            lightTransmission = properties.optics.lightTransmission,
            imageDistortion = properties.optics.imageDistortion
        )

    private fun rasterLine(start: WorldCell, end: WorldCell): List<WorldCell> {
        val result = mutableListOf<WorldCell>()
        var x = start.x
        var y = start.y
        val dx = kotlin.math.abs(end.x - start.x)
        val dy = kotlin.math.abs(end.y - start.y)
        val sx = if (start.x < end.x) 1 else -1
        val sy = if (start.y < end.y) 1 else -1
        var error = dx - dy
        while (true) {
            result += WorldCell(x, y)
            if (x == end.x && y == end.y) break
            val doubled = 2 * error
            if (doubled > -dy) {
                error -= dy
                x += sx
            }
            if (doubled < dx) {
                error += dx
                y += sy
            }
        }
        return result
    }

    companion object {
        const val DEFAULT_FIELD_OF_VIEW_DEGREES: Double = 120.0
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/world/DevelopmentalWorld.kt

Source Git blob SHA-1: `f80498ade213188ad0346030a47d6cfe4d517c89`

```kotlin
package org.nexus.developmental.world

import kotlin.math.floor
import kotlin.math.max

/** Integer address of a world cell. Agent position itself remains continuous. */
data class WorldCell(val x: Int, val y: Int)

enum class WorldSurface(
    val traction: Double,
    val tireWearFactor: Double
) {
    NORMAL(1.0, 1.0),
    ROUGH(0.85, 1.5),
    SAND(0.65, 1.2),
    WATER(0.38, 1.45),
    FIRE(0.72, 1.25),
    PIT(0.0, 0.0)
}

data class AgentPosition(val x: Double, val y: Double) {
    init {
        require(x.isFinite() && y.isFinite())
    }

    fun cell(): WorldCell = WorldCell(floor(x).toInt(), floor(y).toInt())
}

enum class AgentHeading(val dx: Int, val dy: Int) {
    NORTH(0, -1),
    EAST(1, 0),
    SOUTH(0, 1),
    WEST(-1, 0);

    companion object {
        fun fromDelta(dx: Int, dy: Int): AgentHeading = when {
            dx > 0 -> EAST
            dx < 0 -> WEST
            dy > 0 -> SOUTH
            else -> NORTH
        }
    }
}

data class AgentBodyState(
    val battery: Double = 100.0,
    val tireWear: Double = 0.0,
    val heading: AgentHeading = AgentHeading.NORTH,
    /** Elapsed simulated time in the current uninterrupted repair session. */
    val repairElapsedSeconds: Double = 0.0,
    /** Tire wear at the beginning of the current repair session. */
    val repairInitialTireWear: Double = 0.0
) {
    init {
        require(battery.isFinite() && battery in 0.0..100.0)
        require(tireWear.isFinite() && tireWear in 0.0..1.0)
        require(repairElapsedSeconds.isFinite() && repairElapsedSeconds in 0.0..DevelopmentalWorld.REPAIR_DURATION_SECONDS)
        require(repairInitialTireWear.isFinite() && repairInitialTireWear in 0.0..1.0)
    }
}

sealed interface WorldObject {
    val id: String
    val cell: WorldCell
    val properties: WorldObjectProperties
}

data class WorldObstacle(
    override val id: String,
    override val cell: WorldCell,
    override val properties: WorldObjectProperties = WorldObjectPresetCatalog.GRANITE_BLOCK.properties
) : WorldObject {
    init { require(id.isNotBlank()) }
}

data class EnergySource(
    override val id: String,
    override val cell: WorldCell,
    val remainingEnergy: Double,
    val unlimited: Boolean = false,
    override val properties: WorldObjectProperties = WorldObjectPresetCatalog.CHARGING_STATION.properties,
    val swapProgressSeconds: Double = 0.0
) : WorldObject {
    init {
        require(id.isNotBlank())
        require(remainingEnergy.isFinite() && remainingEnergy >= 0.0)
        require(swapProgressSeconds.isFinite() && swapProgressSeconds >= 0.0)
    }
}

data class DevelopmentalWorldSnapshot(
    val width: Int,
    val height: Int,
    val seed: Long,
    val tick: Long,
    val agentPosition: AgentPosition,
    val body: AgentBodyState,
    val surfaces: Map<WorldCell, WorldSurface>,
    val objects: List<WorldObject>
)

sealed interface WorldAction {
    data class Move(val dx: Int, val dy: Int) : WorldAction {
        init {
            require(kotlin.math.abs(dx) + kotlin.math.abs(dy) == 1) {
                "Move must be one cardinal cell."
            }
        }
    }

    data class CollectEnergy(val sourceId: String) : WorldAction {
        init { require(sourceId.isNotBlank()) }
    }

    /**
     * Interact with one adjacent movable object. dx/dy points from the rover
     * toward the object. PUSH moves it one cell farther; PULL makes the rover
     * retreat one cell while the object moves into the rover's former cell.
     */
    data class MoveObject(
        val objectId: String,
        val direction: WorldInteractionDirection,
        val dx: Int,
        val dy: Int
    ) : WorldAction {
        init {
            require(objectId.isNotBlank())
            require(kotlin.math.abs(dx) + kotlin.math.abs(dy) == 1) {
                "Object interaction must use one cardinal direction."
            }
        }
    }

    data object Wait : WorldAction
}

enum class WorldActionStatus {
    SUCCEEDED,
    BLOCKED,
    INSUFFICIENT_ENERGY,
    RESOURCE_UNAVAILABLE,
    NO_CAPACITY,
    INSUFFICIENT_FORCE,
    OBJECT_NOT_MOVABLE
}

data class WorldActionResult(
    val action: WorldAction,
    val status: WorldActionStatus,
    val tickBefore: Long,
    val tickAfter: Long,
    val energyCost: Double,
    val energyGained: Double,
    val tireWearAdded: Double,
    val interactionAssessment: WorldInteractionAssessment? = null,
    val before: DevelopmentalWorldSnapshot,
    val after: DevelopmentalWorldSnapshot
) {
    val succeeded: Boolean get() = status == WorldActionStatus.SUCCEEDED
}

/**
 * Small deterministic environment for the first Developmental MVP slice.
 *
 * The world owns objective state. This class exposes snapshots and action
 * outcomes; it does not expose a separate agent's beliefs or observations.
 */
class DevelopmentalWorld(
    val width: Int = 32,
    val height: Int = 32,
    val seed: Long = 1L,
    initialPosition: AgentPosition = AgentPosition(1.0, 1.0),
    initialBody: AgentBodyState = AgentBodyState(),
    surfaces: Map<WorldCell, WorldSurface> = emptyMap(),
    objects: List<WorldObject> = emptyList()
) {
    private var currentTick: Long = 0L
    private var position: AgentPosition = initialPosition
    private var body: AgentBodyState = initialBody
    private val surfaceMap = surfaces.toMutableMap()
    private val worldObjects = linkedMapOf<String, WorldObject>()

    init {
        require(width > 0 && height > 0)
        require(isInside(initialPosition.cell()))
        require(objects.map { it.id }.distinct().size == objects.size)
        require(objects.all { isInside(it.cell) })
        require(surfaces.keys.all(::isInside))
        objects.forEach { worldObjects[it.id] = it }
    }

    @Synchronized
    fun snapshot(): DevelopmentalWorldSnapshot = DevelopmentalWorldSnapshot(
        width = width,
        height = height,
        seed = seed,
        tick = currentTick,
        agentPosition = position,
        body = body,
        surfaces = surfaceMap.toMap(),
        objects = worldObjects.values.toList()
    )

    @Synchronized
    fun addObject(item: WorldObject) {
        require(item.id.isNotBlank())
        require(isInside(item.cell))
        require(item.id !in worldObjects) { "World object ID already exists." }
        require(worldObjects.values.none { it.cell == item.cell }) { "The selected cell is already occupied." }
        val storedItem = if (surfaceMap[item.cell] == WorldSurface.PIT) {
            require(item is WorldObstacle && item.properties.collision.movable) {
                "A pit can only be filled by a movable solid block."
            }
            surfaceMap.remove(item.cell)
            makePitFill(item)
        } else item
        worldObjects[storedItem.id] = storedItem
    }

    @Synchronized
    fun removeObject(id: String): WorldObject? = worldObjects.remove(id)

    @Synchronized
    fun moveObject(id: String, destination: WorldCell): WorldObject {
        require(isInside(destination))
        val current = worldObjects[id] ?: throw IllegalArgumentException("Unknown world object.")
        require(worldObjects.values.none { it.id != id && it.cell == destination }) {
            "The destination cell is already occupied."
        }
        val fillsPit = surfaceMap[destination] == WorldSurface.PIT
        if (fillsPit) {
            require(current is WorldObstacle && current.properties.collision.movable) {
                "A pit can only be filled by a movable solid block."
            }
            surfaceMap.remove(destination)
        }
        val moved = when (current) {
            is WorldObstacle -> {
                val relocated = current.copy(cell = destination)
                if (fillsPit) makePitFill(relocated) else relocated
            }
            is EnergySource -> current.copy(cell = destination, swapProgressSeconds = 0.0)
        }
        worldObjects[id] = moved
        return moved
    }

    @Synchronized
    fun updateObjectProperties(id: String, properties: WorldObjectProperties): WorldObject {
        val current = worldObjects[id] ?: throw IllegalArgumentException("Unknown world object.")
        val updated = when (current) {
            is WorldObstacle -> current.copy(properties = properties)
            is EnergySource -> current.copy(properties = properties)
        }
        worldObjects[id] = updated
        return updated
    }

    @Synchronized
    fun replaceLayout(configuration: WorldMapConfiguration) {
        require(configuration.width == width && configuration.height == height) {
            "A saved map must match the current world dimensions."
        }
        require(configuration.objects.map { it.id }.distinct().size == configuration.objects.size)
        require(configuration.objects.map { it.cell }.distinct().size == configuration.objects.size)
        require(configuration.objects.all { isInside(it.cell) })
        require(configuration.surfaces.keys.all(::isInside))
        surfaceMap.clear()
        surfaceMap.putAll(configuration.surfaces)
        worldObjects.clear()
        configuration.objects.forEach { worldObjects[it.id] = it }
    }

    @Synchronized
    fun setSurface(cell: WorldCell, surface: WorldSurface?) {
        require(isInside(cell))
        if (surface != null && surface != WorldSurface.NORMAL) {
            require(worldObjects.values.none { it.cell == cell }) {
                "A surface feature cannot be placed underneath an existing object."
            }
        }
        if (surface == null || surface == WorldSurface.NORMAL) surfaceMap.remove(cell)
        else surfaceMap[cell] = surface
    }

    @Synchronized
    fun execute(action: WorldAction): WorldActionResult {
        val before = snapshot()
        var status = WorldActionStatus.SUCCEEDED
        var energyCost = 0.0
        var energyGained = 0.0
        var tireWearAdded = 0.0
        var interactionAssessment: WorldInteractionAssessment? = null

        when (action) {
            is WorldAction.Move -> {
                body = body.copy(heading = AgentHeading.fromDelta(action.dx, action.dy))
                val destination = WorldCell(
                    position.cell().x + action.dx,
                    position.cell().y + action.dy
                )
                val blocked = !isInside(destination) ||
                    surfaceMap[destination] == WorldSurface.PIT ||
                    worldObjects.values.any {
                        it.properties.collision.collisionEnabled && !it.properties.collision.traversable && it.cell == destination
                    }
                if (blocked) {
                    status = WorldActionStatus.BLOCKED
                } else {
                    val surface = surfaceMap[destination] ?: WorldSurface.NORMAL
                    val traction = max(0.25, surface.traction * (1.0 - body.tireWear * 0.65))
                    energyCost = BASE_MOVEMENT_ENERGY_COST / traction +
                        if (surface == WorldSurface.FIRE) FIRE_CROSSING_ENERGY_COST else 0.0
                    tireWearAdded = 0.0005 * surface.tireWearFactor
                    if (body.battery < energyCost) {
                        status = WorldActionStatus.INSUFFICIENT_ENERGY
                        energyCost = 0.0
                        tireWearAdded = 0.0
                    } else {
                        val previousCell = position.cell()
                        position = AgentPosition(
                            position.x + action.dx.toDouble(),
                            position.y + action.dy.toDouble()
                        )
                        worldObjects.values.filterIsInstance<EnergySource>()
                            .filter { !it.unlimited && it.cell == previousCell && it.swapProgressSeconds > 0.0 }
                            .forEach { source ->
                                worldObjects[source.id] = source.copy(swapProgressSeconds = 0.0)
                            }
                        body = AgentBodyState(
                            battery = (body.battery - energyCost).coerceAtLeast(0.0),
                            tireWear = (body.tireWear + tireWearAdded).coerceAtMost(1.0),
                            heading = body.heading,
                            repairElapsedSeconds = body.repairElapsedSeconds,
                            repairInitialTireWear = body.repairInitialTireWear
                        )
                    }
                }
            }

            is WorldAction.CollectEnergy -> {
                val source = worldObjects[action.sourceId] as? EnergySource
                if (source == null || source.cell != position.cell() || (!source.unlimited && source.remainingEnergy <= 0.0)) {
                    status = WorldActionStatus.RESOURCE_UNAVAILABLE
                } else if (body.battery >= 100.0) {
                    status = WorldActionStatus.NO_CAPACITY
                } else {
                    if (source.unlimited) {
                        // Permanent stations restore an empty battery in ~20 seconds.
                        energyGained = minOf(
                            100.0 - body.battery,
                            UNLIMITED_CHARGE_UNITS_PER_SECOND * SIMULATION_TICK_SECONDS
                        ).coerceAtLeast(0.0)
                        body = body.copy(battery = (body.battery + energyGained).coerceAtMost(100.0))
                    } else {
                        // A finite source represents a battery pack replacement:
                        // the operation takes at least five seconds, regardless of
                        // how much capacity the rover still needs.
                        val progress = (source.swapProgressSeconds + SIMULATION_TICK_SECONDS)
                            .coerceAtMost(FINITE_BATTERY_SWAP_SECONDS)
                        if (progress + 1e-9 < FINITE_BATTERY_SWAP_SECONDS) {
                            worldObjects[source.id] = source.copy(swapProgressSeconds = progress)
                        } else {
                            energyGained = minOf(source.remainingEnergy, 100.0 - body.battery)
                                .coerceAtLeast(0.0)
                            body = body.copy(battery = (body.battery + energyGained).coerceAtMost(100.0))
                            val remaining = (source.remainingEnergy - energyGained).coerceAtLeast(0.0)
                            if (remaining <= 1e-9) worldObjects.remove(source.id)
                            else worldObjects[source.id] = source.copy(
                                remainingEnergy = remaining,
                                swapProgressSeconds = 0.0
                            )
                        }
                    }
                }
            }

            is WorldAction.MoveObject -> {
                val objectItem = worldObjects[action.objectId] as? WorldObstacle
                val adjacentCell = WorldCell(
                    position.cell().x + action.dx,
                    position.cell().y + action.dy
                )
                if (objectItem == null || objectItem.cell != adjacentCell) {
                    status = WorldActionStatus.BLOCKED
                } else if (!objectItem.properties.collision.movable ||
                    !objectItem.properties.collision.collisionEnabled
                ) {
                    status = WorldActionStatus.OBJECT_NOT_MOVABLE
                } else {
                    val currentCell = position.cell()
                    val objectDeltaX = if (action.direction == WorldInteractionDirection.PUSH) action.dx else -action.dx
                    val objectDeltaY = if (action.direction == WorldInteractionDirection.PUSH) action.dy else -action.dy
                    val objectDestination = WorldCell(
                        objectItem.cell.x + objectDeltaX,
                        objectItem.cell.y + objectDeltaY
                    )
                    val roverDestination = if (action.direction == WorldInteractionDirection.PULL) {
                        WorldCell(currentCell.x - action.dx, currentCell.y - action.dy)
                    } else currentCell
                    val destinationBlocked = !isInside(objectDestination) ||
                        worldObjects.values.any { it.id != objectItem.id &&
                            it.properties.collision.collisionEnabled &&
                            !it.properties.collision.traversable && it.cell == objectDestination
                        } ||
                        (action.direction == WorldInteractionDirection.PULL &&
                            (!isInside(roverDestination) || worldObjects.values.any { it.id != objectItem.id &&
                                it.properties.collision.collisionEnabled &&
                                !it.properties.collision.traversable && it.cell == roverDestination
                            }))
                    if (destinationBlocked) {
                        status = WorldActionStatus.BLOCKED
                    } else {
                        val surface = surfaceMap[currentCell] ?: WorldSurface.NORMAL
                        val assessment = WorldInteractionPhysics.assessHorizontalMovement(
                            direction = action.direction,
                            objectProperties = objectItem.properties,
                            rover = RoverActuation(
                                maxForceNewtons = DEFAULT_ROVER_MAX_FORCE_NEWTONS,
                                wheelTraction = surface.traction,
                                tireWear = body.tireWear
                            ),
                            displacementMeters = 1.0,
                            // Object sliding resistance and rover wheel traction
                            // are separate factors; do not use wheel traction twice.
                            floorResistanceCoefficient = 1.0
                        )
                        interactionAssessment = assessment
                        // The battery is represented as 0..100 abstract capacity
                        // units; convert SI joules through an explicit MVP scale.
                        val batteryEnergyCost = assessment.estimatedEnergyJoules * BATTERY_UNITS_PER_JOULE
                        if (assessment.status == WorldInteractionStatus.OBJECT_NOT_MOVABLE) {
                            status = WorldActionStatus.OBJECT_NOT_MOVABLE
                        } else if (!assessment.succeeded) {
                            status = WorldActionStatus.INSUFFICIENT_FORCE
                            energyCost = batteryEnergyCost
                        } else {
                            energyCost = batteryEnergyCost
                            if (body.battery + 1e-9 < energyCost) {
                                status = WorldActionStatus.INSUFFICIENT_ENERGY
                                energyCost = 0.0
                                interactionAssessment = null
                            } else {
                                // A movable solid block can fill a one-cell pit. The pit
                                // surface is consumed; the block now occupies that cell.
                                val fillsPit = surfaceMap[objectDestination] == WorldSurface.PIT
                                if (fillsPit) surfaceMap.remove(objectDestination)
                                val movedObject = objectItem.copy(cell = objectDestination)
                                worldObjects[objectItem.id] = if (fillsPit) makePitFill(movedObject) else movedObject
                                if (action.direction == WorldInteractionDirection.PULL) {
                                    position = AgentPosition(roverDestination.x.toDouble(), roverDestination.y.toDouble())
                                    worldObjects.values.filterIsInstance<EnergySource>()
                                        .filter { !it.unlimited && it.cell == currentCell && it.swapProgressSeconds > 0.0 }
                                        .forEach { source ->
                                            worldObjects[source.id] = source.copy(swapProgressSeconds = 0.0)
                                        }
                                }
                                tireWearAdded = 0.0002 * (surfaceMap[currentCell] ?: WorldSurface.NORMAL).tireWearFactor
                                body = body.copy(
                                    battery = (body.battery - energyCost).coerceAtLeast(0.0),
                                    tireWear = (body.tireWear + tireWearAdded).coerceAtMost(1.0)
                                )
                            }
                        }
                        if (status == WorldActionStatus.INSUFFICIENT_FORCE && body.battery + 1e-9 < energyCost) {
                            status = WorldActionStatus.INSUFFICIENT_ENERGY
                            energyCost = 0.0
                            interactionAssessment = null
                        } else if (status == WorldActionStatus.INSUFFICIENT_FORCE) {
                            body = body.copy(battery = (body.battery - energyCost).coerceAtLeast(0.0))
                        }
                    }
                }
            }

            WorldAction.Wait -> Unit
        }

        applyRepairZone()
        currentTick += 1L
        val after = snapshot()
        return WorldActionResult(
            action = action,
            status = status,
            tickBefore = before.tick,
            tickAfter = after.tick,
            energyCost = energyCost,
            energyGained = energyGained,
            tireWearAdded = tireWearAdded,
            interactionAssessment = interactionAssessment,
            before = before,
            after = after
        )
    }

    private fun applyRepairZone() {
        val occupiedRepairZone = worldObjects.values.any {
            it.properties.material.id == WorldObjectPresetCatalog.REPAIR_STATION_MATERIAL.id &&
                it.cell == position.cell()
        }
        if (!occupiedRepairZone || body.tireWear <= 0.0) {
            if (body.repairElapsedSeconds != 0.0 || body.repairInitialTireWear != 0.0) {
                body = body.copy(repairElapsedSeconds = 0.0, repairInitialTireWear = 0.0)
            }
            return
        }

        val initialWear = if (body.repairElapsedSeconds <= 0.0) {
            body.tireWear
        } else {
            body.repairInitialTireWear
        }
        val elapsed = (body.repairElapsedSeconds + SIMULATION_TICK_SECONDS)
            .coerceAtMost(REPAIR_DURATION_SECONDS)
        val remainingFraction = ((REPAIR_DURATION_SECONDS - elapsed) / REPAIR_DURATION_SECONDS)
            .coerceIn(0.0, 1.0)
        val repairedWear = initialWear * remainingFraction
        body = if (elapsed >= REPAIR_DURATION_SECONDS) {
            body.copy(
                tireWear = 0.0,
                repairElapsedSeconds = 0.0,
                repairInitialTireWear = 0.0
            )
        } else {
            body.copy(
                tireWear = repairedWear,
                repairElapsedSeconds = elapsed,
                repairInitialTireWear = initialWear
            )
        }
    }

    private fun makePitFill(block: WorldObstacle): WorldObstacle =
        block.copy(
            properties = block.properties.copy(
                collision = CollisionProperties(
                    collisionEnabled = false,
                    traversable = true,
                    movable = false,
                    destructible = block.properties.collision.destructible
                )
            )
        )

    private fun isInside(cell: WorldCell): Boolean =
        cell.x in 0 until width && cell.y in 0 until height

    companion object {
        /** Experimental baseline: substantially reduced to support longer exploration. */
        const val BASE_MOVEMENT_ENERGY_COST: Double = 0.10
        /** Provisional, configurable-by-source MVP actuation baseline (shared by push/pull). */
        const val DEFAULT_ROVER_MAX_FORCE_NEWTONS: Double = 150.0
        const val SIMULATION_TICK_SECONDS: Double = 0.55
        const val UNLIMITED_CHARGE_UNITS_PER_SECOND: Double = 5.0
        const val FINITE_BATTERY_SWAP_SECONDS: Double = 5.0
        const val REPAIR_DURATION_SECONDS: Double = 30.0
        const val FIRE_CROSSING_ENERGY_COST: Double = 0.75
        /** Converts calculated mechanical joules into the MVP's 0..100 battery units. */
        const val BATTERY_UNITS_PER_JOULE: Double = 0.001

        fun restore(snapshot: DevelopmentalWorldSnapshot): DevelopmentalWorld {
            require(snapshot.tick >= 0L)
            val restored = DevelopmentalWorld(
                width = snapshot.width,
                height = snapshot.height,
                seed = snapshot.seed,
                initialPosition = snapshot.agentPosition,
                initialBody = snapshot.body,
                surfaces = snapshot.surfaces,
                objects = snapshot.objects
            )
            restored.currentTick = snapshot.tick
            return restored
        }
    }
}

```


---

## FILE: app/src/main/java/org/nexus/contracts/CanonicalDigest.kt

Source Git blob SHA-1: `9f67aef19364beaecd5e9addb2bc9cc237ce1358`

```kotlin
package org.nexus.contracts

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** Stable SHA-256 helper for already-canonical UTF-8 payloads. */
object CanonicalDigest {
    fun sha256Utf8(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun isSha256(value: String): Boolean =
        value.matches(Regex("[a-f0-9]{64}"))
}

```


---

## FILE: app/src/main/java/org/nexus/decision/DecisionContracts.kt

Source Git blob SHA-1: `d61de19591c5751d8c1fe58bdd5937348fad9c58`

```kotlin
package org.nexus.decision

import org.nexus.contracts.CanonicalDigest

enum class EvidenceOrigin {
    OBSERVED,
    REMEMBERED,
    INFERRED,
    SIMULATED,
    USER_REPORTED,
    EXTERNAL,
    SENSOR,
    DERIVED
}

enum class EvidenceEpistemicStatus {
    VERIFIED,
    UNVERIFIED,
    UNKNOWN,
    STALE,
    CONTRADICTED
}

enum class EvidenceDomain {
    SIMULATION,
    DIGITAL,
    PHYSICAL,
    INTERNAL
}

enum class EvidenceAccessClass {
    AGENT_VISIBLE,
    SAFETY_GATE_ONLY,
    LAB_ONLY
}

data class EvidenceReference(
    val evidenceId: String,
    val sourceId: String,
    val sourceVersion: String,
    val origin: EvidenceOrigin,
    val domain: EvidenceDomain,
    val epistemicStatus: EvidenceEpistemicStatus,
    val accessClass: EvidenceAccessClass,
    val observedAtTick: Long,
    val validUntilTick: Long,
    val quality: Double? = null,
    val parentEvidenceIds: List<String> = emptyList()
) {
    init {
        require(evidenceId.isNotBlank())
        require(sourceId.isNotBlank() && sourceVersion.isNotBlank())
        require(observedAtTick >= 0L && validUntilTick >= observedAtTick)
        require(quality == null || quality.isFinite() && quality in 0.0..1.0)
        require(parentEvidenceIds.none { it.isBlank() || it == evidenceId })
        require(parentEvidenceIds.distinct().size == parentEvidenceIds.size)
    }
}

enum class GoalLifecycle {
    PROPOSED,
    ACTIVE,
    SUSPENDED,
    SATISFIED,
    ABANDONED,
    EXPIRED
}

data class GoalDescriptor(
    val goalId: String,
    val goalKind: String,
    val desiredOutcome: String,
    val originProducerId: String,
    val importance: Double,
    val urgency: Double,
    val createdAtTick: Long,
    val reviewAtTick: Long,
    val expiresAtTick: Long?,
    val successEvidenceIds: List<String>,
    val deadlineTick: Long? = null,
    val costOfDelay: Double? = null,
    val timeHorizon: String = "UNSPECIFIED",
    val dependencyGoalIds: List<String> = emptyList(),
    val conflictGoalIds: List<String> = emptyList(),
    val lifecycle: GoalLifecycle = GoalLifecycle.PROPOSED
) {
    init {
        require(goalId.isNotBlank() && goalKind.isNotBlank() && desiredOutcome.isNotBlank())
        require(originProducerId.isNotBlank())
        require(importance.isFinite() && importance in 0.0..1.0)
        require(urgency.isFinite() && urgency in 0.0..1.0)
        require(createdAtTick >= 0L && reviewAtTick >= createdAtTick)
        require(expiresAtTick == null || expiresAtTick >= createdAtTick)
        require(deadlineTick == null || deadlineTick >= createdAtTick)
        require(costOfDelay == null || costOfDelay.isFinite() && costOfDelay >= 0.0)
        require(deadlineTick == null || costOfDelay != null)
        require(timeHorizon.isNotBlank())
        require(successEvidenceIds.none { it.isBlank() })
        require(dependencyGoalIds.none { it.isBlank() } && conflictGoalIds.none { it.isBlank() })
        require(successEvidenceIds.distinct().size == successEvidenceIds.size)
        require(dependencyGoalIds.distinct().size == dependencyGoalIds.size)
        require(conflictGoalIds.distinct().size == conflictGoalIds.size)
    }
}

enum class ResourceCostStatus {
    KNOWN,
    ESTIMATED,
    UNKNOWN
}

data class ResourceRequirement(
    val resourceId: String,
    val unit: String,
    val status: ResourceCostStatus,
    val expectedAmount: Double?,
    val conservativeUpperBound: Double?,
    val evidenceIds: List<String> = emptyList()
) {
    init {
        require(resourceId.isNotBlank() && unit.isNotBlank())
        require(expectedAmount == null || expectedAmount.isFinite() && expectedAmount >= 0.0)
        require(conservativeUpperBound == null || conservativeUpperBound.isFinite() && conservativeUpperBound >= 0.0)
        require(status == ResourceCostStatus.UNKNOWN || expectedAmount != null || conservativeUpperBound != null)
        require(status != ResourceCostStatus.UNKNOWN || expectedAmount == null && conservativeUpperBound == null)
        require(expectedAmount == null || conservativeUpperBound == null || conservativeUpperBound >= expectedAmount)
        require(evidenceIds.none { it.isBlank() } && evidenceIds.distinct().size == evidenceIds.size)
        require(status == ResourceCostStatus.UNKNOWN || evidenceIds.isNotEmpty())
    }
}

enum class ActionReversibility {
    REVERSIBLE,
    PARTIALLY_REVERSIBLE,
    IRREVERSIBLE,
    UNKNOWN
}

enum class ActionConsequenceClass {
    LOW,
    MODERATE,
    HIGH,
    CRITICAL,
    UNKNOWN
}

data class ActionIntent(
    val actionIntentId: String,
    val actionTypeId: String,
    val payloadCanonical: String,
    val canonicalizationVersion: String,
    val payloadDigest: String,
    val goalId: String,
    val preconditionEvidenceIds: List<String>,
    val predictedEffectDescriptors: List<String>,
    val resourceRequirements: List<ResourceRequirement> = emptyList(),
    val expectedDurationTicks: Long? = null,
    val reversibility: ActionReversibility,
    val consequenceClass: ActionConsequenceClass,
    val agentStateVersion: Long,
    val worldTick: Long,
    val expiresAtTick: Long
) {
    init {
        require(actionIntentId.isNotBlank() && actionTypeId.isNotBlank())
        require(payloadCanonical.isNotBlank() && canonicalizationVersion.isNotBlank())
        require(CanonicalDigest.isSha256(payloadDigest))
        require(goalId.isNotBlank())
        require(preconditionEvidenceIds.none { it.isBlank() })
        require(predictedEffectDescriptors.none { it.isBlank() })
        require(preconditionEvidenceIds.distinct().size == preconditionEvidenceIds.size)
        require(resourceRequirements.map { it.resourceId }.distinct().size == resourceRequirements.size)
        require(expectedDurationTicks == null || expectedDurationTicks >= 0L)
        require(agentStateVersion >= 0L && worldTick >= 0L && expiresAtTick >= worldTick)
    }

    fun hasValidPayloadDigest(): Boolean =
        CanonicalDigest.sha256Utf8(payloadCanonical) == payloadDigest
}

enum class CandidateFeasibility {
    CONFIRMED_FEASIBLE,
    ESTIMATED_FEASIBLE,
    UNCONFIRMED,
    UNREACHABLE,
    UNKNOWN
}

data class CandidateProposal(
    val candidateId: String,
    val idempotencyKey: String,
    val producerId: String,
    val producerVersion: String,
    val goal: GoalDescriptor,
    val action: ActionIntent,
    val createdAtTick: Long,
    val observedAtTick: Long,
    val expiresAtTick: Long,
    val evidenceReferences: List<EvidenceReference>,
    val feasibility: CandidateFeasibility,
    val feasibilityEvidenceIds: List<String>,
    val expectedBenefit: Double?,
    val benefitMetricId: String?,
    val uncertainty: Double?,
    val candidatePolicyVersion: String,
    val rationaleCode: String
) {
    init {
        require(candidateId.isNotBlank() && idempotencyKey.isNotBlank())
        require(producerId.isNotBlank() && producerVersion.isNotBlank())
        require(candidatePolicyVersion.isNotBlank() && rationaleCode.isNotBlank())
        require(createdAtTick >= goal.createdAtTick && observedAtTick >= 0L)
        require(observedAtTick <= createdAtTick)
        require(expiresAtTick >= createdAtTick)
        require(evidenceReferences.map { it.evidenceId }.distinct().size == evidenceReferences.size)
        require(feasibilityEvidenceIds.none { it.isBlank() } && feasibilityEvidenceIds.distinct().size == feasibilityEvidenceIds.size)
        require(expectedBenefit == null || expectedBenefit.isFinite())
        require(benefitMetricId == null || benefitMetricId.isNotBlank())
        require(uncertainty == null || uncertainty.isFinite() && uncertainty in 0.0..1.0)
    }
}

enum class CandidateValidationStatus {
    ACCEPTED,
    INCOMPLETE,
    REJECTED
}

enum class CandidateValidationCode {
    UNAUTHORIZED_PRODUCER,
    FUTURE_DATED,
    EXPIRED,
    STATE_VERSION_MISMATCH,
    GOAL_ACTION_MISMATCH,
    ACTION_TICK_MISMATCH,
    ACTION_PAYLOAD_DIGEST_MISMATCH,
    GOAL_NOT_ACTIVE,
    NO_EVIDENCE,
    HIDDEN_EVIDENCE_REFERENCE,
    EVIDENCE_UNKNOWN,
    EVIDENCE_UNVERIFIED,
    EVIDENCE_STALE,
    EVIDENCE_CONTRADICTED,
    EVIDENCE_EXPIRED,
    EVIDENCE_REFERENCE_MISSING,
    EVIDENCE_PROVENANCE_CYCLE,
    RESOURCE_COST_UNKNOWN,
    COST_BOUND_MISSING,
    FEASIBILITY_UNKNOWN,
    FEASIBILITY_UNCONFIRMED,
    FEASIBILITY_EVIDENCE_MISSING,
    CANDIDATE_UNREACHABLE,
    UNCERTAINTY_UNKNOWN,
    REVERSIBILITY_UNKNOWN,
    CONSEQUENCE_CLASS_UNKNOWN,
    BENEFIT_METRIC_MISMATCH,
    DUPLICATE_CANDIDATE_ID,
    DUPLICATE_IDEMPOTENCY_KEY
}

data class CandidateValidation(
    val status: CandidateValidationStatus,
    val reasonCodes: List<CandidateValidationCode>
) {
    init {
        require(reasonCodes.distinct().size == reasonCodes.size)
        require((status == CandidateValidationStatus.ACCEPTED) == reasonCodes.isEmpty())
        require(status != CandidateValidationStatus.REJECTED ||
            reasonCodes.any { it in REJECTION_CODES })
    }

    companion object {
        private val REJECTION_CODES = setOf(
            CandidateValidationCode.UNAUTHORIZED_PRODUCER,
            CandidateValidationCode.FUTURE_DATED,
            CandidateValidationCode.EXPIRED,
            CandidateValidationCode.GOAL_ACTION_MISMATCH,
            CandidateValidationCode.ACTION_TICK_MISMATCH,
            CandidateValidationCode.ACTION_PAYLOAD_DIGEST_MISMATCH,
            CandidateValidationCode.GOAL_NOT_ACTIVE,
            CandidateValidationCode.HIDDEN_EVIDENCE_REFERENCE,
            CandidateValidationCode.EVIDENCE_PROVENANCE_CYCLE,
            CandidateValidationCode.CANDIDATE_UNREACHABLE,
            CandidateValidationCode.BENEFIT_METRIC_MISMATCH,
            CandidateValidationCode.DUPLICATE_CANDIDATE_ID,
            CandidateValidationCode.DUPLICATE_IDEMPOTENCY_KEY
        )
    }
}

object CandidateProposalValidator {
    fun validate(
        proposal: CandidateProposal,
        nowTick: Long,
        currentAgentStateVersion: Long,
        authorizedProducerVersions: Map<String, Set<String>>
    ): CandidateValidation {
        require(nowTick >= 0L && currentAgentStateVersion >= 0L)
        val reasons = linkedSetOf<CandidateValidationCode>()

        if (authorizedProducerVersions[proposal.producerId]?.contains(proposal.producerVersion) != true) {
            reasons += CandidateValidationCode.UNAUTHORIZED_PRODUCER
        }
        if (proposal.createdAtTick > nowTick ||
            proposal.observedAtTick > nowTick ||
            proposal.action.worldTick > nowTick
        ) reasons += CandidateValidationCode.FUTURE_DATED
        if (proposal.expiresAtTick < nowTick || proposal.action.expiresAtTick < nowTick ||
            proposal.goal.expiresAtTick?.let { it < nowTick } == true
        ) reasons += CandidateValidationCode.EXPIRED
        if (proposal.action.agentStateVersion != currentAgentStateVersion) {
            reasons += CandidateValidationCode.STATE_VERSION_MISMATCH
        }
        if (proposal.action.goalId != proposal.goal.goalId ||
            proposal.goal.originProducerId != proposal.producerId
        ) reasons += CandidateValidationCode.GOAL_ACTION_MISMATCH
        if (proposal.goal.lifecycle !in setOf(GoalLifecycle.PROPOSED, GoalLifecycle.ACTIVE)) {
            reasons += CandidateValidationCode.GOAL_NOT_ACTIVE
        }
        if (proposal.action.worldTick != proposal.observedAtTick) {
            reasons += CandidateValidationCode.ACTION_TICK_MISMATCH
        }
        if (!proposal.action.hasValidPayloadDigest()) {
            reasons += CandidateValidationCode.ACTION_PAYLOAD_DIGEST_MISMATCH
        }
        when (proposal.feasibility) {
            CandidateFeasibility.CONFIRMED_FEASIBLE,
            CandidateFeasibility.ESTIMATED_FEASIBLE -> if (proposal.feasibilityEvidenceIds.isEmpty()) {
                reasons += CandidateValidationCode.FEASIBILITY_EVIDENCE_MISSING
            }
            CandidateFeasibility.UNCONFIRMED -> reasons += CandidateValidationCode.FEASIBILITY_UNCONFIRMED
            CandidateFeasibility.UNKNOWN -> reasons += CandidateValidationCode.FEASIBILITY_UNKNOWN
            CandidateFeasibility.UNREACHABLE -> reasons += CandidateValidationCode.CANDIDATE_UNREACHABLE
        }
        if (proposal.uncertainty == null) reasons += CandidateValidationCode.UNCERTAINTY_UNKNOWN
        if (proposal.action.reversibility == ActionReversibility.UNKNOWN) {
            reasons += CandidateValidationCode.REVERSIBILITY_UNKNOWN
        }
        if (proposal.action.consequenceClass == ActionConsequenceClass.UNKNOWN) {
            reasons += CandidateValidationCode.CONSEQUENCE_CLASS_UNKNOWN
        }
        if ((proposal.expectedBenefit == null) != (proposal.benefitMetricId == null)) {
            reasons += CandidateValidationCode.BENEFIT_METRIC_MISMATCH
        }
        proposal.action.resourceRequirements.forEach { requirement ->
            when {
                requirement.status == ResourceCostStatus.UNKNOWN -> reasons += CandidateValidationCode.RESOURCE_COST_UNKNOWN
                requirement.conservativeUpperBound == null -> reasons += CandidateValidationCode.COST_BOUND_MISSING
                else -> Unit
            }
        }
        if (proposal.evidenceReferences.isEmpty()) {
            reasons += CandidateValidationCode.NO_EVIDENCE
        }
        val evidenceById = proposal.evidenceReferences.associateBy { it.evidenceId }
        val evidenceIds = evidenceById.keys
        if (!evidenceIds.containsAll(proposal.action.preconditionEvidenceIds) ||
            !evidenceIds.containsAll(proposal.goal.successEvidenceIds) ||
            !evidenceIds.containsAll(proposal.feasibilityEvidenceIds) ||
            !evidenceIds.containsAll(proposal.action.resourceRequirements.flatMap { it.evidenceIds }) ||
            !evidenceIds.containsAll(proposal.evidenceReferences.flatMap { it.parentEvidenceIds })
        ) reasons += CandidateValidationCode.EVIDENCE_REFERENCE_MISSING

        val visitingEvidence = mutableSetOf<String>()
        val visitedEvidence = mutableSetOf<String>()
        fun hasProvenanceCycle(evidenceId: String): Boolean {
            if (evidenceId in visitingEvidence) return true
            if (evidenceId in visitedEvidence) return false
            visitingEvidence += evidenceId
            val cycleFound = evidenceById[evidenceId]?.parentEvidenceIds
                ?.any { parentId -> parentId in evidenceById && hasProvenanceCycle(parentId) } == true
            visitingEvidence -= evidenceId
            visitedEvidence += evidenceId
            return cycleFound
        }
        if (evidenceIds.any { hasProvenanceCycle(it) }) {
            reasons += CandidateValidationCode.EVIDENCE_PROVENANCE_CYCLE
        }

        proposal.evidenceReferences.forEach { evidence ->
            if (evidence.accessClass != EvidenceAccessClass.AGENT_VISIBLE) {
                reasons += CandidateValidationCode.HIDDEN_EVIDENCE_REFERENCE
            }
            if (evidence.observedAtTick > nowTick || evidence.observedAtTick > proposal.observedAtTick) {
                reasons += CandidateValidationCode.FUTURE_DATED
            }
            if (evidence.validUntilTick < nowTick) {
                reasons += CandidateValidationCode.EVIDENCE_EXPIRED
            }
            when (evidence.epistemicStatus) {
                EvidenceEpistemicStatus.VERIFIED -> Unit
                EvidenceEpistemicStatus.UNVERIFIED -> reasons += CandidateValidationCode.EVIDENCE_UNVERIFIED
                EvidenceEpistemicStatus.UNKNOWN -> reasons += CandidateValidationCode.EVIDENCE_UNKNOWN
                EvidenceEpistemicStatus.STALE -> reasons += CandidateValidationCode.EVIDENCE_STALE
                EvidenceEpistemicStatus.CONTRADICTED -> reasons += CandidateValidationCode.EVIDENCE_CONTRADICTED
            }
        }

        val ordered = reasons.toList()
        val rejected = ordered.any {
            it in setOf(
                CandidateValidationCode.UNAUTHORIZED_PRODUCER,
                CandidateValidationCode.FUTURE_DATED,
                CandidateValidationCode.EXPIRED,
                CandidateValidationCode.GOAL_ACTION_MISMATCH,
                CandidateValidationCode.ACTION_TICK_MISMATCH,
                CandidateValidationCode.ACTION_PAYLOAD_DIGEST_MISMATCH,
                CandidateValidationCode.GOAL_NOT_ACTIVE,
                CandidateValidationCode.HIDDEN_EVIDENCE_REFERENCE,
                CandidateValidationCode.EVIDENCE_PROVENANCE_CYCLE,
                CandidateValidationCode.CANDIDATE_UNREACHABLE,
                CandidateValidationCode.BENEFIT_METRIC_MISMATCH
            )
        }
        val incomplete = ordered.isNotEmpty()
        return CandidateValidation(
            status = when {
                rejected -> CandidateValidationStatus.REJECTED
                incomplete -> CandidateValidationStatus.INCOMPLETE
                else -> CandidateValidationStatus.ACCEPTED
            },
            reasonCodes = ordered
        )
    }
}

data class CandidateBatchItemValidation(
    val index: Int,
    val candidateId: String,
    val validation: CandidateValidation
) {
    init {
        require(index >= 0 && candidateId.isNotBlank())
    }
}

data class CandidateBatchValidation(
    val items: List<CandidateBatchItemValidation>
) {
    init {
        require(items.map { it.index }.distinct().size == items.size)
        require(items.map { it.index }.sorted() == items.indices.toList())
    }
}

object CandidateBatchValidator {
    fun validate(
        proposals: List<CandidateProposal>,
        nowTick: Long,
        currentAgentStateVersion: Long,
        authorizedProducerVersions: Map<String, Set<String>>
    ): CandidateBatchValidation {
        val duplicateIds = proposals.groupingBy { it.candidateId }.eachCount()
            .filterValues { it > 1 }.keys
        val duplicateKeys = proposals.groupingBy { it.idempotencyKey }.eachCount()
            .filterValues { it > 1 }.keys

        val items = proposals.mapIndexed { index, proposal ->
            val base = CandidateProposalValidator.validate(
                proposal, nowTick, currentAgentStateVersion, authorizedProducerVersions
            )
            val reasons = base.reasonCodes.toMutableSet()
            if (proposal.candidateId in duplicateIds) reasons += CandidateValidationCode.DUPLICATE_CANDIDATE_ID
            if (proposal.idempotencyKey in duplicateKeys) reasons += CandidateValidationCode.DUPLICATE_IDEMPOTENCY_KEY
            val ordered = reasons.toList()
            val rejected = base.status == CandidateValidationStatus.REJECTED ||
                CandidateValidationCode.DUPLICATE_CANDIDATE_ID in reasons ||
                CandidateValidationCode.DUPLICATE_IDEMPOTENCY_KEY in reasons
            CandidateBatchItemValidation(
                index = index,
                candidateId = proposal.candidateId,
                validation = CandidateValidation(
                    status = when {
                        rejected -> CandidateValidationStatus.REJECTED
                        ordered.isNotEmpty() -> CandidateValidationStatus.INCOMPLETE
                        else -> CandidateValidationStatus.ACCEPTED
                    },
                    reasonCodes = ordered
                )
            )
        }
        return CandidateBatchValidation(items)
    }
}

enum class CandidateDisposition {
    ACCEPTED,
    INCOMPLETE,
    REJECTED,
    EXPIRED,
    SUPERSEDED
}

data class CandidateDispositionRecord(
    val candidateId: String,
    val disposition: CandidateDisposition,
    val reasonCodes: List<CandidateValidationCode>
) {
    init {
        require(candidateId.isNotBlank())
        require(reasonCodes.distinct().size == reasonCodes.size)
    }
}

enum class CriterionEvidenceStatus {
    VERIFIED,
    ESTIMATED,
    UNKNOWN,
    NOT_APPLICABLE,
    POLICY_DERIVED
}

data class CandidateCriterionAssessment(
    val criterionId: String,
    val value: Double?,
    val unit: String,
    val evidenceStatus: CriterionEvidenceStatus,
    val evidenceIds: List<String>
) {
    init {
        require(criterionId.isNotBlank() && unit.isNotBlank())
        require(value == null || value.isFinite())
        require(evidenceIds.none { it.isBlank() } && evidenceIds.distinct().size == evidenceIds.size)
        require(
            when (evidenceStatus) {
                CriterionEvidenceStatus.VERIFIED,
                CriterionEvidenceStatus.ESTIMATED -> value != null && evidenceIds.isNotEmpty()
                CriterionEvidenceStatus.UNKNOWN,
                CriterionEvidenceStatus.NOT_APPLICABLE -> value == null
                CriterionEvidenceStatus.POLICY_DERIVED -> value != null && evidenceIds.isEmpty()
            }
        )
    }
}

enum class ParetoDisposition {
    NON_DOMINATED,
    DOMINATED,
    INCOMPARABLE,
    NOT_COMPUTED
}

data class CandidateComparisonRecord(
    val candidateId: String,
    val criteria: List<CandidateCriterionAssessment>,
    val paretoDisposition: ParetoDisposition,
    val comparedCandidateIds: List<String>
) {
    init {
        require(candidateId.isNotBlank())
        require(criteria.isNotEmpty())
        require(criteria.map { it.criterionId }.distinct().size == criteria.size)
        require(comparedCandidateIds.none { it.isBlank() || it == candidateId })
        require(comparedCandidateIds.distinct().size == comparedCandidateIds.size)
    }
}

enum class ArbitrationStatus {
    SELECTED,
    NO_ADMISSIBLE_CANDIDATE,
    REASSESSMENT_REQUIRED,
    CONTEXT_STALE,
    ARBITRATION_INCOMPLETE
}

data class ArbitrationResult(
    val decisionId: String,
    val status: ArbitrationStatus,
    val selectedCandidateId: String?,
    val dispositions: List<CandidateDispositionRecord>,
    val comparisonRecords: List<CandidateComparisonRecord> = emptyList(),
    val conflictResolutionCodes: List<String> = emptyList(),
    val policyVersion: String,
    val agentStateVersion: Long,
    val worldTick: Long,
    val createdAtTick: Long,
    val expiresAtTick: Long,
    val rationaleCode: String
) {
    init {
        require(decisionId.isNotBlank() && policyVersion.isNotBlank() && rationaleCode.isNotBlank())
        require(agentStateVersion >= 0L && worldTick >= 0L)
        require(createdAtTick >= worldTick && expiresAtTick >= createdAtTick)
        require(dispositions.map { it.candidateId }.distinct().size == dispositions.size)
        require(comparisonRecords.map { it.candidateId }.distinct().size == comparisonRecords.size)
        require(comparisonRecords.all { record -> dispositions.any { it.candidateId == record.candidateId } })
        require(conflictResolutionCodes.none { it.isBlank() } && conflictResolutionCodes.distinct().size == conflictResolutionCodes.size)
        if (status == ArbitrationStatus.SELECTED) {
            require(selectedCandidateId != null)
            require(dispositions.any {
                it.candidateId == selectedCandidateId && it.disposition == CandidateDisposition.ACCEPTED
            })
        } else {
            require(selectedCandidateId == null)
        }
        if (status == ArbitrationStatus.NO_ADMISSIBLE_CANDIDATE) {
            require(dispositions.none { it.disposition == CandidateDisposition.ACCEPTED })
        }
    }
}

```


---

## FILE: app/src/main/java/org/nexus/decision/AgentCandidateGenerator.kt

Source Git blob SHA-1: `c2012474f9d17f342301170e00ebba153c59ac85`

```kotlin
package org.nexus.decision

import org.nexus.contracts.CanonicalDigest
import org.nexus.developmental.agent.AdaptiveActionPlanner
import org.nexus.developmental.agent.AgentGoal
import org.nexus.developmental.agent.AgentMemory
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.ObservedEnergySource
import org.nexus.developmental.agent.ObservedObstacle
import org.nexus.developmental.agent.SurvivalHomeostasis
import org.nexus.developmental.world.WorldAction
import org.nexus.developmental.world.WorldSurface

/** Isolated proposal producer: reads AgentObservation/AgentMemory only and never executes actions. */
class AgentCandidateGenerator(
    private val producerId: String = PRODUCER_ID,
    private val producerVersion: String = PRODUCER_VERSION,
    private val policyVersion: String = POLICY_VERSION,
    private val energyNeedThreshold: Double = 60.0,
    private val planner: AdaptiveActionPlanner = AdaptiveActionPlanner()
) {
    init {
        require(producerId.isNotBlank() && producerVersion.isNotBlank())
        require(policyVersion.isNotBlank())
        require(energyNeedThreshold in 0.0..100.0)
    }

    fun generate(
        observation: AgentObservation,
        memory: AgentMemory,
        agentStateVersion: Long,
        activeGoal: AgentGoal? = null
    ): List<CandidateProposal> {
        require(agentStateVersion >= 0L)
        val tick = observation.tick
        val origin = observation.position.cell()
        val proposals = mutableListOf<CandidateProposal>()

        // Preserve separate alternatives for every known reachable charging source.
        val perceivedSources = observation.visibleObjects.filterIsInstance<ObservedEnergySource>()
        val knownSources = (
            observation.visibleEnergySources + perceivedSources + memory.knownEnergySources().map {
                ObservedEnergySource(
                    id = it.id,
                    cell = it.cell,
                    remainingEnergy = it.remainingEnergy,
                    unlimited = it.remainingEnergy == Double.MAX_VALUE
                )
            }
        ).distinctBy { it.id }.filter { it.remainingEnergy > 0.0 }

        if (observation.battery < 99.999 || activeGoal is AgentGoal.Recharge) {
            knownSources.forEach { source ->
                val route = planner.planRoute(origin, source.cell, observation, memory)
                    ?: return@forEach
                val action = if (origin == source.cell) WorldAction.CollectEnergy(source.id)
                    else route.firstAction ?: WorldAction.Wait
                val urgency = ((energyNeedThreshold - observation.battery) /
                    energyNeedThreshold.coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
                val moveCost = if (action is WorldAction.Move) {
                    val destination = org.nexus.developmental.world.WorldCell(
                        origin.x + action.dx, origin.y + action.dy
                    )
                    SurvivalHomeostasis.estimateMoveEnergy(
                        observation.tireWear,
                        observation.observedSurfaces[destination] ?: WorldSurface.NORMAL
                    )
                } else 0.0
                proposals += proposal(
                    kind = "RECHARGE",
                    targetId = source.id,
                    action = action,
                    observation = observation,
                    agentStateVersion = agentStateVersion,
                    importance = 1.0,
                    urgency = maxOf(0.15, urgency),
                    uncertainty = if (perceivedSources.any { it.id == source.id } ||
                        observation.visibleEnergySources.any { it.id == source.id }) 0.15 else 0.35,
                    rationale = if (perceivedSources.any { it.id == source.id } ||
                        observation.visibleEnergySources.any { it.id == source.id })
                        "RECHARGE_SOURCE_OBSERVED" else "RECHARGE_SOURCE_REMEMBERED",
                    expectedDurationTicks = if (origin == source.cell) 1L else route.steps.toLong(),
                    expectedEnergyCost = moveCost,
                    isActiveGoal = activeGoal is AgentGoal.Recharge &&
                        activeGoal.sourceId == source.id && activeGoal.target == source.cell
                )
            }
        }

        // Repair proposals are grounded only in currently perceived stations.
        if (observation.tireWear > 0.0) {
            observation.visibleObjects.filterIsInstance<ObservedObstacle>()
                .filter { it.providesRepair }
                .forEach { station ->
                    val route = planner.planRoute(origin, station.cell, observation, memory)
                        ?: return@forEach
                    val action = if (origin == station.cell) WorldAction.Wait
                        else route.firstAction ?: WorldAction.Wait
                    val moveCost = if (action is WorldAction.Move) {
                        SurvivalHomeostasis.estimateMoveEnergy(observation.tireWear, WorldSurface.NORMAL)
                    } else 0.0
                    proposals += proposal(
                        kind = "REPAIR",
                        targetId = station.id,
                        action = action,
                        observation = observation,
                        agentStateVersion = agentStateVersion,
                        importance = 0.65,
                        urgency = observation.tireWear.coerceIn(0.0, 1.0),
                        uncertainty = 0.2,
                        rationale = "REPAIR_STATION_PERCEIVED",
                        expectedDurationTicks = route.steps.toLong().coerceAtLeast(1L),
                        expectedEnergyCost = moveCost,
                        isActiveGoal = activeGoal is AgentGoal.Repair &&
                            activeGoal.stationId == station.id && activeGoal.target == station.cell
                    )
                }
        }

        // Preserve several reachable exploration frontiers as genuine alternatives.
        // This avoids making the planner's single legacy target a hidden preselection.
        explorationAlternatives(origin, observation, memory, activeGoal).forEach { alternative ->
            val action = alternative.route.firstAction ?: return@forEach
            val destination = org.nexus.developmental.world.WorldCell(
                origin.x + action.dx,
                origin.y + action.dy
            )
            val moveCost = SurvivalHomeostasis.estimateMoveEnergy(
                observation.tireWear,
                observation.observedSurfaces[destination] ?: WorldSurface.NORMAL
            )
            proposals += proposal(
                kind = "EXPLORE",
                targetId = "${alternative.target.x},${alternative.target.y}",
                action = action,
                observation = observation,
                agentStateVersion = agentStateVersion,
                importance = 0.35,
                urgency = 0.2,
                uncertainty = 0.3,
                rationale = "KNOWN_MAP_FRONTIER",
                expectedDurationTicks = alternative.route.steps.toLong(),
                expectedEnergyCost = moveCost,
                isActiveGoal = activeGoal is AgentGoal.Explore &&
                    activeGoal.target == alternative.target
            )
        }

        return proposals.distinctBy { it.candidateId }
            .sortedWith(compareBy<CandidateProposal> { it.goal.goalKind }.thenBy { it.candidateId })
    }

    private data class ExplorationAlternative(
        val target: org.nexus.developmental.world.WorldCell,
        val route: org.nexus.developmental.agent.PlannedRoute,
        val score: Double,
        val directionPriority: Int
    )

    /**
     * Enumerates a bounded set of reachable cells on the local frontier ring.
     * It uses only AgentObservation and AgentMemory; unknown World state is never read.
     */
    private fun explorationAlternatives(
        origin: org.nexus.developmental.world.WorldCell,
        observation: AgentObservation,
        memory: AgentMemory,
        activeGoal: AgentGoal?
    ): List<ExplorationAlternative> {
        val blocked = memory.snapshot().knownBlockedCells +
            observation.visibleObjects
                .filterIsInstance<ObservedObstacle>()
                .map { it.cell }
        val frontierDistance = observation.radius.coerceIn(1, 4)
        val candidates = linkedSetOf<org.nexus.developmental.world.WorldCell>()
        val retainedExploreTarget = (activeGoal as? AgentGoal.Explore)?.target
        if (retainedExploreTarget != null &&
            retainedExploreTarget.x in 0 until observation.worldWidth &&
            retainedExploreTarget.y in 0 until observation.worldHeight &&
            retainedExploreTarget !in blocked &&
            observation.observedSurfaces[retainedExploreTarget] != WorldSurface.PIT
        ) {
            candidates += retainedExploreTarget
        }
        for (dx in -frontierDistance..frontierDistance) {
            val remaining = frontierDistance - kotlin.math.abs(dx)
            val offsets = if (remaining == 0) listOf(0) else listOf(remaining, -remaining)
            offsets.forEach { dy ->
                val candidate = org.nexus.developmental.world.WorldCell(
                    origin.x + dx, origin.y + dy
                )
                if (candidate.x in 0 until observation.worldWidth &&
                    candidate.y in 0 until observation.worldHeight &&
                    candidate !in blocked &&
                    observation.observedSurfaces[candidate] != WorldSurface.PIT
                ) candidates += candidate
            }
        }

        return candidates.mapNotNull { target ->
            val route = planner.planRoute(origin, target, observation, memory)
                ?: return@mapNotNull null
            val first = route.firstAction ?: return@mapNotNull null
            val action = WorldAction.Move(first.dx, first.dy)
            val directionPriority = when {
                first.dx > 0 -> 0
                first.dy > 0 -> 1
                first.dx < 0 -> 2
                else -> 3
            }
            val continuityPreference = if (target == retainedExploreTarget) -1000.0 else 0.0
            val score = continuityPreference + route.steps * 0.1 +
                memory.visitCount(target) * 4.0 +
                memory.recentVisitCount(target) * 16.0 +
                memory.recentMoveCount(origin, action) * 20.0 +
                memory.failedMoveCount(origin, action) * 100.0
            ExplorationAlternative(target, route, score, directionPriority)
        }.sortedWith(
            compareBy<ExplorationAlternative> { it.score }
                .thenBy { it.directionPriority }
                .thenBy { it.target.x }
                .thenBy { it.target.y }
        ).take(MAX_EXPLORATION_ALTERNATIVES)
    }

    private fun proposal(
        kind: String,
        targetId: String,
        action: WorldAction,
        observation: AgentObservation,
        agentStateVersion: Long,
        importance: Double,
        urgency: Double,
        uncertainty: Double,
        rationale: String,
        expectedDurationTicks: Long,
        expectedEnergyCost: Double,
        isActiveGoal: Boolean = false
    ): CandidateProposal {
        val tick = observation.tick
        val payload = canonicalAction(action)
        val digest = CanonicalDigest.sha256Utf8(payload)
        val targetToken = CanonicalDigest.sha256Utf8(targetId).take(10)
        val candidateId = "agent-$kind-$tick-$targetToken-${digest.take(12)}"
        // Goal identity is stable across observation ticks; proposal/action identity is not.
        val goalId = "goal-$kind-${targetToken}"
        val evidenceId = "obs-$tick-${digest.take(12)}"
        val expiresAt = tick + 1L
        val evidence = EvidenceReference(
            evidenceId = evidenceId,
            sourceId = "agent-perception",
            sourceVersion = "observation-v1",
            origin = EvidenceOrigin.OBSERVED,
            domain = EvidenceDomain.SIMULATION,
            epistemicStatus = EvidenceEpistemicStatus.VERIFIED,
            accessClass = EvidenceAccessClass.AGENT_VISIBLE,
            observedAtTick = tick,
            validUntilTick = expiresAt
        )
        val goal = GoalDescriptor(
            goalId = goalId,
            goalKind = kind,
            desiredOutcome = "$kind:$targetId",
            originProducerId = producerId,
            importance = importance.coerceIn(0.0, 1.0),
            urgency = urgency.coerceIn(0.0, 1.0),
            createdAtTick = tick,
            reviewAtTick = tick,
            expiresAtTick = expiresAt,
            successEvidenceIds = emptyList(),
            timeHorizon = if (kind == "EXPLORE") "SHORT" else "IMMEDIATE",
            lifecycle = if (isActiveGoal) GoalLifecycle.ACTIVE else GoalLifecycle.PROPOSED
        )
        val resources = if (expectedEnergyCost > 0.0) {
            listOf(
                ResourceRequirement(
                    resourceId = "BATTERY",
                    unit = "capacity_units",
                    status = ResourceCostStatus.ESTIMATED,
                    expectedAmount = expectedEnergyCost,
                    conservativeUpperBound = expectedEnergyCost * 1.25,
                    evidenceIds = listOf(evidenceId)
                )
            )
        } else emptyList()
        val actionIntent = ActionIntent(
            actionIntentId = "intent-$candidateId",
            actionTypeId = actionType(action),
            payloadCanonical = payload,
            canonicalizationVersion = "nexus-world-action-v1",
            payloadDigest = digest,
            goalId = goalId,
            preconditionEvidenceIds = listOf(evidenceId),
            predictedEffectDescriptors = listOf("WORLD_ACTION:$kind"),
            resourceRequirements = resources,
            expectedDurationTicks = expectedDurationTicks.coerceAtLeast(0L),
            reversibility = when (action) {
                is WorldAction.CollectEnergy, is WorldAction.MoveObject ->
                    ActionReversibility.PARTIALLY_REVERSIBLE
                else -> ActionReversibility.REVERSIBLE
            },
            consequenceClass = if (action is WorldAction.MoveObject)
                ActionConsequenceClass.MODERATE else ActionConsequenceClass.LOW,
            agentStateVersion = agentStateVersion,
            worldTick = tick,
            expiresAtTick = expiresAt
        )
        return CandidateProposal(
            candidateId = candidateId,
            idempotencyKey = "idem-$candidateId",
            producerId = producerId,
            producerVersion = producerVersion,
            goal = goal,
            action = actionIntent,
            createdAtTick = tick,
            observedAtTick = tick,
            expiresAtTick = expiresAt,
            evidenceReferences = listOf(evidence),
            feasibility = CandidateFeasibility.ESTIMATED_FEASIBLE,
            feasibilityEvidenceIds = listOf(evidenceId),
            expectedBenefit = null,
            benefitMetricId = null,
            uncertainty = uncertainty.coerceIn(0.0, 1.0),
            candidatePolicyVersion = policyVersion,
            rationaleCode = rationale
        )
    }

    private fun canonicalAction(action: WorldAction): String = when (action) {
        is WorldAction.Move -> """{"type":"MOVE","dx":${action.dx},"dy":${action.dy}}"""
        is WorldAction.CollectEnergy ->
            """{"type":"COLLECT_ENERGY","sourceId":"${escape(action.sourceId)}"}"""
        is WorldAction.MoveObject ->
            """{"type":"MOVE_OBJECT","objectId":"${escape(action.objectId)}","direction":"${action.direction.name}","dx":${action.dx},"dy":${action.dy}}"""
        WorldAction.Wait -> """{"type":"WAIT"}"""
    }

    private fun actionType(action: WorldAction): String = when (action) {
        is WorldAction.Move -> "MOVE"
        is WorldAction.CollectEnergy -> "COLLECT_ENERGY"
        is WorldAction.MoveObject -> "MOVE_OBJECT"
        WorldAction.Wait -> "WAIT"
    }

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        const val PRODUCER_ID = "agent-candidate-generator"
        const val PRODUCER_VERSION = "0.1.0"
        const val POLICY_VERSION = "agent-candidate-policy-v0.2-frontiers"
        private const val MAX_EXPLORATION_ALTERNATIVES = 4
    }
}

```


---

## FILE: app/src/main/java/org/nexus/decision/DecisionNexusArbitrator.kt

Source Git blob SHA-1: `44c849a4e22d4eaf4adb31e82b2bc2ae5ca88eff`

```kotlin
package org.nexus.decision

/**
 * Deterministic first-pass Decision Nexus arbitration.
 *
 * It validates proposals, excludes incomplete/rejected candidates, preserves
 * criterion-by-criterion comparisons, and chooses only from the Pareto
 * non-dominated set. No opaque weighted reward is calculated.
 *
 * Importance, urgency and uncertainty are policy annotations supplied by
 * candidate producers. They are explicitly marked POLICY_DERIVED rather than
 * being presented as independently observed evidence.
 */
class DecisionNexusArbitrator(
    private val policyVersion: String = POLICY_VERSION
) {
    init {
        require(policyVersion.isNotBlank())
    }

    fun arbitrate(
        proposals: List<CandidateProposal>,
        nowTick: Long,
        currentAgentStateVersion: Long,
        authorizedProducerVersions: Map<String, Set<String>>,
        decisionId: String
    ): ArbitrationResult {
        require(nowTick >= 0L && currentAgentStateVersion >= 0L)
        require(decisionId.isNotBlank())

        val batch = CandidateBatchValidator.validate(
            proposals = proposals,
            nowTick = nowTick,
            currentAgentStateVersion = currentAgentStateVersion,
            authorizedProducerVersions = authorizedProducerVersions
        )

        val grouped = batch.items.groupBy { it.candidateId }
        val dispositions = grouped.map { (candidateId, items) ->
            val reasons = items.flatMap { it.validation.reasonCodes }.distinct()
            val duplicate = items.size > 1
            val status = when {
                duplicate || items.any { it.validation.status == CandidateValidationStatus.REJECTED } ->
                    CandidateDisposition.REJECTED
                items.any { it.validation.status == CandidateValidationStatus.INCOMPLETE } ->
                    CandidateDisposition.INCOMPLETE
                else -> CandidateDisposition.ACCEPTED
            }
            CandidateDispositionRecord(candidateId, status, reasons)
        }.sortedBy { it.candidateId }.toMutableList()

        val dispositionById = dispositions.associateBy { it.candidateId }.toMutableMap()
        val proposalById = proposals.distinctBy { it.candidateId }.associateBy { it.candidateId }
        val initiallyAccepted = dispositions
            .filter { it.disposition == CandidateDisposition.ACCEPTED }
            .mapNotNull { proposalById[it.candidateId] }

        // This MVP has no authoritative completed-goal registry. A dependency
        // cannot be treated as satisfied merely because another proposal exists.
        val dependencyBlockedIds = initiallyAccepted.filter { proposal ->
            proposal.goal.dependencyGoalIds.isNotEmpty()
        }.map { it.candidateId }.toSet()

        if (dependencyBlockedIds.isNotEmpty()) {
            dependencyBlockedIds.forEach { candidateId ->
                dispositionById[candidateId] = CandidateDispositionRecord(
                    candidateId = candidateId,
                    disposition = CandidateDisposition.INCOMPLETE,
                    reasonCodes = emptyList()
                )
            }
            dispositions.clear()
            dispositions.addAll(dispositionById.values.sortedBy { it.candidateId })
        }

        val eligible = dispositions
            .filter { it.disposition == CandidateDisposition.ACCEPTED }
            .mapNotNull { proposalById[it.candidateId] }

        if (eligible.isEmpty()) {
            val hasIncomplete = dispositions.any { it.disposition == CandidateDisposition.INCOMPLETE }
            return ArbitrationResult(
                decisionId = decisionId,
                status = if (hasIncomplete) ArbitrationStatus.REASSESSMENT_REQUIRED
                    else ArbitrationStatus.NO_ADMISSIBLE_CANDIDATE,
                selectedCandidateId = null,
                dispositions = dispositions,
                policyVersion = policyVersion,
                agentStateVersion = currentAgentStateVersion,
                worldTick = nowTick,
                createdAtTick = nowTick,
                expiresAtTick = nowTick,
                conflictResolutionCodes = dependencyBlockedIds.sorted()
                    .map { "GOAL_DEPENDENCY_UNAVAILABLE:$it" },
                rationaleCode = if (hasIncomplete) "CANDIDATES_REQUIRE_REASSESSMENT"
                    else "NO_ADMISSIBLE_CANDIDATE"
            )
        }

        val comparisons = eligible.map { candidate ->
            val peers = eligible.filter { it.candidateId != candidate.candidateId }
            val dominated = peers.any { other -> dominates(other, candidate) }
            val hasTradeOff = peers.any { other ->
                !dominates(other, candidate) && !dominates(candidate, other) &&
                    criteriaDiffer(other, candidate)
            }
            CandidateComparisonRecord(
                candidateId = candidate.candidateId,
                criteria = criteria(candidate),
                paretoDisposition = when {
                    dominated -> ParetoDisposition.DOMINATED
                    hasTradeOff -> ParetoDisposition.INCOMPARABLE
                    else -> ParetoDisposition.NON_DOMINATED
                },
                comparedCandidateIds = peers.map { it.candidateId }.sorted()
            )
        }

        val comparisonById = comparisons.associateBy { it.candidateId }
        val nonDominated = eligible.filter {
            comparisonById[it.candidateId]?.paretoDisposition != ParetoDisposition.DOMINATED
        }
        // Explicit lexicographic tie-break: urgency, then importance, then lower
        // uncertainty, then stable candidate ID. This is policy, not a reward sum.
        val selected = nonDominated.sortedWith(
            compareByDescending<CandidateProposal> { it.goal.urgency }
                .thenByDescending { it.goal.importance }
                .thenBy { it.uncertainty ?: 1.0 }
                .thenBy { it.candidateId }
        ).first()

        return ArbitrationResult(
            decisionId = decisionId,
            status = ArbitrationStatus.SELECTED,
            selectedCandidateId = selected.candidateId,
            dispositions = dispositions,
            comparisonRecords = comparisons,
            conflictResolutionCodes = buildList {
                dependencyBlockedIds.sorted().forEach { add("GOAL_DEPENDENCY_UNAVAILABLE:$it") }
                if (nonDominated.size > 1) add("PARETO_TIEBREAK_LEXICOGRAPHIC")
            },
            policyVersion = policyVersion,
            agentStateVersion = currentAgentStateVersion,
            worldTick = nowTick,
            createdAtTick = nowTick,
            expiresAtTick = selected.expiresAtTick,
            rationaleCode = if (nonDominated.size > 1) "PARETO_SET_TIEBREAK"
                else "PARETO_NON_DOMINATED"
        )
    }

    private fun criteria(candidate: CandidateProposal): List<CandidateCriterionAssessment> {
        return listOf(
            CandidateCriterionAssessment(
                criterionId = "goal-importance",
                value = candidate.goal.importance,
                unit = "normalized-0-to-1",
                evidenceStatus = CriterionEvidenceStatus.POLICY_DERIVED,
                evidenceIds = emptyList()
            ),
            CandidateCriterionAssessment(
                criterionId = "goal-urgency",
                value = candidate.goal.urgency,
                unit = "normalized-0-to-1",
                evidenceStatus = CriterionEvidenceStatus.POLICY_DERIVED,
                evidenceIds = emptyList()
            ),
            CandidateCriterionAssessment(
                criterionId = "inverse-uncertainty",
                value = 1.0 - (candidate.uncertainty ?: 1.0),
                unit = "normalized-0-to-1",
                evidenceStatus = CriterionEvidenceStatus.POLICY_DERIVED,
                evidenceIds = emptyList()
            )
        )
    }

    private fun dominates(a: CandidateProposal, b: CandidateProposal): Boolean {
        val av = values(a)
        val bv = values(b)
        val noWorse = av.indices.all { av[it] >= bv[it] }
        val strictlyBetter = av.indices.any { av[it] > bv[it] }
        return noWorse && strictlyBetter
    }

    private fun criteriaDiffer(a: CandidateProposal, b: CandidateProposal): Boolean =
        values(a) != values(b)

    private fun values(candidate: CandidateProposal): List<Double> = listOf(
        candidate.goal.importance,
        candidate.goal.urgency,
        1.0 - (candidate.uncertainty ?: 1.0)
    )

    companion object {
        const val POLICY_VERSION = "decision-nexus-pareto-v0.1"
    }
}

```


---

## FILE: app/src/main/java/org/nexus/safety/SafetyGateContracts.kt

Source Git blob SHA-1: `c1a51d48241b346b0252900345503376f60db10a`

```kotlin
package org.nexus.safety

import org.nexus.contracts.CanonicalDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class SafetyEvidenceStatus {
    CLEAR_CONFIRMED,
    HAZARD_PRESENT,
    UNKNOWN,
    STALE,
    CONTRADICTED,
    MISSING
}

enum class SafetyEvidenceAccessClass {
    SAFETY_GATE_ONLY
}

data class SafetyEvidenceItem(
    val evidenceId: String,
    val sourceId: String,
    val sourceVersion: String,
    val hazardCode: String,
    val status: SafetyEvidenceStatus,
    val accessClass: SafetyEvidenceAccessClass,
    val observedAtTick: Long,
    val validUntilTick: Long
) {
    init {
        require(evidenceId.isNotBlank() && sourceId.isNotBlank() && sourceVersion.isNotBlank())
        require(hazardCode.isNotBlank())
        require(observedAtTick >= 0L && validUntilTick >= observedAtTick)
    }
}

data class SafetyEvidenceSnapshot(
    val providerId: String,
    val providerVersion: String,
    val requestId: String,
    val agentStateVersion: Long,
    val worldTick: Long,
    val evidence: List<SafetyEvidenceItem>
) {
    init {
        require(providerId.isNotBlank() && providerVersion.isNotBlank() && requestId.isNotBlank())
        require(agentStateVersion >= 0L && worldTick >= 0L)
        require(evidence.map { it.evidenceId }.distinct().size == evidence.size)
        require(evidence.all { it.accessClass == SafetyEvidenceAccessClass.SAFETY_GATE_ONLY })
        require(evidence.all { it.observedAtTick <= worldTick })
    }

    fun isBoundTo(request: ExecutionAuthorizationRequest): Boolean =
        requestId == request.requestId &&
            agentStateVersion == request.agentStateVersion &&
            worldTick == request.worldTick
}

fun interface SafetyEvidenceProvider {
    /** Supplies an independent Gate-only snapshot; DN does not provide this evidence. */
    fun snapshotFor(request: ExecutionAuthorizationRequest): SafetyEvidenceSnapshot
}

data class ExecutionAuthorizationRequest(
    val requestId: String,
    val decisionId: String,
    val candidateId: String,
    val actionTypeId: String,
    val payloadCanonical: String,
    val canonicalizationVersion: String,
    val actionDigest: String,
    val agentStateVersion: Long,
    val worldTick: Long,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val nonce: String
) {
    init {
        require(requestId.isNotBlank() && decisionId.isNotBlank() && candidateId.isNotBlank())
        require(actionTypeId.isNotBlank() && payloadCanonical.isNotBlank())
        require(canonicalizationVersion.isNotBlank() && CanonicalDigest.isSha256(actionDigest))
        require(agentStateVersion >= 0L && worldTick >= 0L)
        require(createdAtEpochMs >= 0L && expiresAtEpochMs >= createdAtEpochMs)
        require(nonce.isNotBlank())
    }

    fun hasValidActionDigest(): Boolean =
        CanonicalDigest.sha256Utf8(payloadCanonical) == actionDigest

    fun requestDigest(): String = CanonicalDigest.sha256Utf8(
        listOf(
            requestId, decisionId, candidateId, actionTypeId, payloadCanonical,
            canonicalizationVersion, actionDigest, agentStateVersion.toString(),
            worldTick.toString(), createdAtEpochMs.toString(), expiresAtEpochMs.toString(), nonce
        ).joinToString(separator = "") { field -> "${field.length}:$field" }
    )
}

enum class SafetyGateResultStatus {
    PERMIT,
    VETO,
    REASSESS,
    GATE_UNAVAILABLE
}

enum class SafetyReasonCode {
    ACTION_NOT_ALLOWED,
    ACTION_PAYLOAD_INVALID,
    HARD_LIMIT_EXCEEDED,
    HAZARD_CONFIRMED,
    SAFETY_EVIDENCE_MISSING,
    SAFETY_EVIDENCE_UNKNOWN,
    SAFETY_EVIDENCE_STALE,
    SAFETY_EVIDENCE_CONTRADICTED,
    STATE_VERSION_MISMATCH,
    WORLD_TICK_MISMATCH,
    REQUEST_EXPIRED,
    POLICY_UNAVAILABLE,
    GATE_INTEGRITY_FAILURE
}

class SafetyPermit internal constructor(
    val permitId: String,
    val requestId: String,
    val actionDigest: String,
    val requestDigest: String,
    val agentStateVersion: Long,
    val worldTick: Long,
    val policyVersion: String,
    val issuedAtEpochMs: Long,
    val expiresAtEpochMs: Long
) {
    init {
        require(permitId.isNotBlank() && requestId.isNotBlank())
        require(CanonicalDigest.isSha256(actionDigest) && CanonicalDigest.isSha256(requestDigest))
        require(agentStateVersion >= 0L && worldTick >= 0L)
        require(policyVersion.isNotBlank())
        require(issuedAtEpochMs >= 0L && expiresAtEpochMs >= issuedAtEpochMs)
    }
}

data class SafetyGateDecision(
    val requestId: String,
    val status: SafetyGateResultStatus,
    val policyVersion: String,
    val reasonCodes: List<SafetyReasonCode>,
    val permit: SafetyPermit? = null
) {
    init {
        require(requestId.isNotBlank() && policyVersion.isNotBlank())
        require(reasonCodes.distinct().size == reasonCodes.size)
        require((status == SafetyGateResultStatus.PERMIT) == (permit != null))
        require(permit == null || permit.requestId == requestId && permit.policyVersion == policyVersion)
        if (status == SafetyGateResultStatus.PERMIT) require(reasonCodes.isEmpty())
        else require(reasonCodes.isNotEmpty())
    }
}

enum class PermitConsumptionResult {
    CONSUMED,
    UNKNOWN_PERMIT,
    EXPIRED,
    REQUEST_MISMATCH,
    ACTION_MISMATCH,
    STATE_MISMATCH,
    WORLD_TICK_MISMATCH,
    ALREADY_CONSUMED
}

/**
 * In-memory prototype of Gate-owned, atomic one-time permit consumption.
 * This is logical process-level isolation only, not a security boundary against
 * arbitrary code in the same Android process or a substitute for hardware interlocks.
 */
internal class InMemorySafetyPermitAuthority {
    private data class Entry(
        val permit: SafetyPermit,
        val consumed: AtomicBoolean = AtomicBoolean(false)
    )

    private val entries = ConcurrentHashMap<String, Entry>()
    private val issuedRequestIds = ConcurrentHashMap<String, String>()

    fun issue(
        request: ExecutionAuthorizationRequest,
        policyVersion: String,
        issuedAtEpochMs: Long,
        expiresAtEpochMs: Long
    ): SafetyPermit {
        require(request.hasValidActionDigest())
        require(policyVersion.isNotBlank())
        require(issuedAtEpochMs >= request.createdAtEpochMs)
        require(issuedAtEpochMs <= request.expiresAtEpochMs)
        require(expiresAtEpochMs >= issuedAtEpochMs)
        require(expiresAtEpochMs <= request.expiresAtEpochMs)
        val permitId = UUID.randomUUID().toString()
        check(issuedRequestIds.putIfAbsent(request.requestId, permitId) == null) {
            "A permit has already been issued for this request. Create a fresh request to retry."
        }
        val permit = SafetyPermit(
            permitId = permitId,
            requestId = request.requestId,
            actionDigest = request.actionDigest,
            requestDigest = request.requestDigest(),
            agentStateVersion = request.agentStateVersion,
            worldTick = request.worldTick,
            policyVersion = policyVersion,
            issuedAtEpochMs = issuedAtEpochMs,
            expiresAtEpochMs = expiresAtEpochMs
        )
        check(entries.putIfAbsent(permit.permitId, Entry(permit)) == null)
        return permit
    }

    fun consume(
        permit: SafetyPermit,
        request: ExecutionAuthorizationRequest,
        currentAgentStateVersion: Long,
        currentWorldTick: Long,
        nowEpochMs: Long
    ): PermitConsumptionResult {
        val entry = entries[permit.permitId] ?: return PermitConsumptionResult.UNKNOWN_PERMIT
        if (entry.permit !== permit) return PermitConsumptionResult.REQUEST_MISMATCH
        if (nowEpochMs < permit.issuedAtEpochMs || nowEpochMs > permit.expiresAtEpochMs ||
            nowEpochMs > request.expiresAtEpochMs
        ) return PermitConsumptionResult.EXPIRED
        if (permit.requestId != request.requestId) return PermitConsumptionResult.REQUEST_MISMATCH
        if (permit.actionDigest != request.actionDigest || !request.hasValidActionDigest()) {
            return PermitConsumptionResult.ACTION_MISMATCH
        }
        if (permit.requestDigest != request.requestDigest()) return PermitConsumptionResult.REQUEST_MISMATCH
        if (permit.agentStateVersion != currentAgentStateVersion ||
            request.agentStateVersion != currentAgentStateVersion
        ) return PermitConsumptionResult.STATE_MISMATCH
        if (permit.worldTick != currentWorldTick || request.worldTick != currentWorldTick) {
            return PermitConsumptionResult.WORLD_TICK_MISMATCH
        }
        if (!entry.consumed.compareAndSet(false, true)) {
            return PermitConsumptionResult.ALREADY_CONSUMED
        }
        return PermitConsumptionResult.CONSUMED
    }
}

```


---

## FILE: app/src/main/java/org/nexus/safety/SafetyGateEvaluator.kt

Source Git blob SHA-1: `ead45702ff96c1902b6cdcfed170f20b37bdf45b`

```kotlin
package org.nexus.safety

/**
 * Explicit allow-list policy for the first virtual-world Safety Gate slice.
 *
 * A rule states which hazard channels must be affirmatively cleared before an
 * action can be authorized. Provider identity and version are independently
 * allow-listed by the policy. This is a conservative software gate, not a
 * physical safety certification or an OS/process security boundary.
 */
data class SafetyActionRule(
    val actionTypeId: String,
    val requiredHazardCodes: Set<String>
) {
    init {
        require(actionTypeId.isNotBlank())
        require(requiredHazardCodes.isNotEmpty())
        require(requiredHazardCodes.none { it.isBlank() })
    }
}

data class SafetyGatePolicy(
    val policyVersion: String,
    val authorizedProviders: Map<String, Set<String>>,
    val actionRules: Map<String, SafetyActionRule>,
    val permitLifetimeMs: Long = 250L
) {
    init {
        require(policyVersion.isNotBlank())
        require(authorizedProviders.isNotEmpty())
        require(authorizedProviders.keys.none { it.isBlank() })
        require(authorizedProviders.values.all { versions ->
            versions.isNotEmpty() && versions.none { it.isBlank() }
        })
        require(actionRules.isNotEmpty())
        require(actionRules.all { (actionTypeId, rule) ->
            actionTypeId == rule.actionTypeId
        })
        require(permitLifetimeMs > 0L)
    }
}

/**
 * Fail-closed evaluator. It never trusts safety evidence supplied by DN:
 * evidence is fetched from the separately injected SafetyEvidenceProvider.
 *
 * PERMIT is possible only when the action is allow-listed, request and live
 * state bindings match, the provider is authorized, and every required hazard
 * channel has fresh CLEAR_CONFIRMED evidence.
 */
class SafetyGateEvaluator(
    private val policy: SafetyGatePolicy,
    private val evidenceProvider: SafetyEvidenceProvider
) {
    private val permitAuthority = InMemorySafetyPermitAuthority()

    fun evaluate(
        request: ExecutionAuthorizationRequest,
        currentAgentStateVersion: Long,
        currentWorldTick: Long,
        nowEpochMs: Long
    ): SafetyGateDecision {
        if (nowEpochMs < 0L || currentAgentStateVersion < 0L || currentWorldTick < 0L) {
            return unavailable(request, SafetyReasonCode.GATE_INTEGRITY_FAILURE)
        }

        if (nowEpochMs < request.createdAtEpochMs || nowEpochMs > request.expiresAtEpochMs) {
            return reassess(request, SafetyReasonCode.REQUEST_EXPIRED)
        }
        if (!request.hasValidActionDigest()) {
            return veto(request, SafetyReasonCode.ACTION_PAYLOAD_INVALID)
        }
        if (request.agentStateVersion != currentAgentStateVersion) {
            return reassess(request, SafetyReasonCode.STATE_VERSION_MISMATCH)
        }
        if (request.worldTick != currentWorldTick) {
            return reassess(request, SafetyReasonCode.WORLD_TICK_MISMATCH)
        }

        val rule = policy.actionRules[request.actionTypeId]
            ?: return veto(request, SafetyReasonCode.ACTION_NOT_ALLOWED)

        val snapshot = try {
            evidenceProvider.snapshotFor(request)
        } catch (_: Exception) {
            return unavailable(request, SafetyReasonCode.SAFETY_EVIDENCE_MISSING)
        }

        if (!snapshot.isBoundTo(request)) {
            return reassess(request, SafetyReasonCode.GATE_INTEGRITY_FAILURE)
        }
        if (policy.authorizedProviders[snapshot.providerId]?.contains(snapshot.providerVersion) != true) {
            return unavailable(request, SafetyReasonCode.POLICY_UNAVAILABLE)
        }

        val relevant = snapshot.evidence.filter { it.hazardCode in rule.requiredHazardCodes }
        val reasons = linkedSetOf<SafetyReasonCode>()

        rule.requiredHazardCodes.sorted().forEach { hazardCode ->
            val matching = relevant.filter { it.hazardCode == hazardCode }
            if (matching.isEmpty()) {
                reasons += SafetyReasonCode.SAFETY_EVIDENCE_MISSING
            } else {
                if (matching.any { it.status == SafetyEvidenceStatus.HAZARD_PRESENT }) {
                    reasons += SafetyReasonCode.HAZARD_CONFIRMED
                }
                if (matching.any { it.status == SafetyEvidenceStatus.UNKNOWN }) {
                    reasons += SafetyReasonCode.SAFETY_EVIDENCE_UNKNOWN
                }
                if (matching.any { it.status == SafetyEvidenceStatus.MISSING }) {
                    reasons += SafetyReasonCode.SAFETY_EVIDENCE_MISSING
                }
                if (matching.any {
                        it.status == SafetyEvidenceStatus.STALE ||
                            it.validUntilTick < request.worldTick
                    }) {
                    reasons += SafetyReasonCode.SAFETY_EVIDENCE_STALE
                }
                if (matching.any { it.status == SafetyEvidenceStatus.CONTRADICTED }) {
                    reasons += SafetyReasonCode.SAFETY_EVIDENCE_CONTRADICTED
                }
            }
        }

        if (SafetyReasonCode.HAZARD_CONFIRMED in reasons) {
            return veto(request, SafetyReasonCode.HAZARD_CONFIRMED)
        }
        if (reasons.isNotEmpty()) {
            return reassess(request, *reasons.toTypedArray())
        }

        val permitExpiry = minOf(
            request.expiresAtEpochMs,
            safeAdd(nowEpochMs, policy.permitLifetimeMs)
        )
        val permit = try {
            permitAuthority.issue(
                request = request,
                policyVersion = policy.policyVersion,
                issuedAtEpochMs = nowEpochMs,
                expiresAtEpochMs = permitExpiry
            )
        } catch (_: Exception) {
            return unavailable(request, SafetyReasonCode.GATE_INTEGRITY_FAILURE)
        }

        return SafetyGateDecision(
            requestId = request.requestId,
            status = SafetyGateResultStatus.PERMIT,
            policyVersion = policy.policyVersion,
            reasonCodes = emptyList(),
            permit = permit
        )
    }

    /** Atomically consumes a permit issued by this evaluator for one exact request. */
    fun consumePermit(
        permit: SafetyPermit,
        request: ExecutionAuthorizationRequest,
        currentAgentStateVersion: Long,
        currentWorldTick: Long,
        nowEpochMs: Long
    ): PermitConsumptionResult = permitAuthority.consume(
        permit = permit,
        request = request,
        currentAgentStateVersion = currentAgentStateVersion,
        currentWorldTick = currentWorldTick,
        nowEpochMs = nowEpochMs
    )

    private fun veto(
        request: ExecutionAuthorizationRequest,
        reason: SafetyReasonCode
    ) = SafetyGateDecision(
        requestId = request.requestId,
        status = SafetyGateResultStatus.VETO,
        policyVersion = policy.policyVersion,
        reasonCodes = listOf(reason)
    )

    private fun reassess(
        request: ExecutionAuthorizationRequest,
        vararg reasons: SafetyReasonCode
    ) = SafetyGateDecision(
        requestId = request.requestId,
        status = SafetyGateResultStatus.REASSESS,
        policyVersion = policy.policyVersion,
        reasonCodes = reasons.distinct()
    )

    private fun unavailable(
        request: ExecutionAuthorizationRequest,
        reason: SafetyReasonCode
    ) = SafetyGateDecision(
        requestId = request.requestId,
        status = SafetyGateResultStatus.GATE_UNAVAILABLE,
        policyVersion = policy.policyVersion,
        reasonCodes = listOf(reason)
    )

    private fun safeAdd(a: Long, b: Long): Long =
        if (Long.MAX_VALUE - a < b) Long.MAX_VALUE else a + b
}

```


---

## FILE: app/src/main/java/org/nexus/safety/DevelopmentalWorldSafetyEvidenceProvider.kt

Source Git blob SHA-1: `c912387ab2b816185b2f15ad91b82bcd57802646`

```kotlin
package org.nexus.safety

import org.nexus.developmental.world.DevelopmentalWorldSnapshot
import org.nexus.developmental.world.EnergySource
import org.nexus.developmental.world.WorldCell
import org.nexus.developmental.world.WorldSurface

/**
 * Read-only source of objective World state for the Safety Gate.
 *
 * Implementations must return the exact immutable snapshot for the requested
 * tick. They must not expose this snapshot to the Agent or Decision Nexus.
 */
interface WorldSafetyStateSource {
    fun snapshotAtTick(tick: Long): DevelopmentalWorldSnapshot?
    fun currentAgentStateVersion(): Long
}

/**
 * First concrete safety evidence adapter for the existing virtual World.
 * It reads objective World state independently from DN proposal evidence.
 *
 * Supported action types intentionally match the current candidate generator:
 * MOVE, COLLECT_ENERGY and WAIT. MOVE_OBJECT remains deny-by-default until its
 * force, destination and pull side effects receive a separately tested rule.
 */
class DevelopmentalWorldSafetyEvidenceProvider(
    private val stateSource: WorldSafetyStateSource,
    private val providerId: String = PROVIDER_ID,
    private val providerVersion: String = PROVIDER_VERSION
) : SafetyEvidenceProvider {

    init {
        require(providerId.isNotBlank() && providerVersion.isNotBlank())
    }

    override fun snapshotFor(request: ExecutionAuthorizationRequest): SafetyEvidenceSnapshot {
        require(request.hasValidActionDigest()) { "Invalid action digest." }
        check(stateSource.currentAgentStateVersion() == request.agentStateVersion) {
            "Agent state version changed before safety assessment."
        }
        val world = stateSource.snapshotAtTick(request.worldTick)
            ?: throw IllegalStateException("Exact World snapshot is unavailable.")
        check(world.tick == request.worldTick) { "World snapshot tick mismatch." }

        val evidence = when (request.actionTypeId) {
            MOVE -> moveEvidence(request, world)
            COLLECT_ENERGY -> collectEnergyEvidence(request, world)
            WAIT -> waitEvidence(request, world)
            else -> emptyList()
        }

        return SafetyEvidenceSnapshot(
            providerId = providerId,
            providerVersion = providerVersion,
            requestId = request.requestId,
            agentStateVersion = request.agentStateVersion,
            worldTick = request.worldTick,
            evidence = evidence
        )
    }

    private fun moveEvidence(
        request: ExecutionAuthorizationRequest,
        world: DevelopmentalWorldSnapshot
    ): List<SafetyEvidenceItem> {
        val move = CanonicalWorldActionDecoder.decodeMove(request.payloadCanonical)
            ?: return listOf(item(request, "MOVE_PAYLOAD_VALID", SafetyEvidenceStatus.UNKNOWN))
        val origin = world.agentPosition.cell()
        val destination = WorldCell(origin.x + move.first, origin.y + move.second)
        val inBounds = destination.x in 0 until world.width && destination.y in 0 until world.height
        val surface = world.surfaces[destination] ?: WorldSurface.NORMAL
        val blocked = world.objects.any { obj ->
            obj.cell == destination && obj.properties.collision.collisionEnabled &&
                !obj.properties.collision.traversable
        }
        return listOf(
            item(request, "DESTINATION_IN_WORLD", clearUnless(inBounds)),
            item(request, "DESTINATION_NOT_PIT", clearUnless(inBounds && surface != WorldSurface.PIT)),
            item(request, "DESTINATION_NOT_BLOCKED", clearUnless(inBounds && !blocked)),
            item(request, "DESTINATION_NOT_FIRE", clearUnless(inBounds && surface != WorldSurface.FIRE))
        )
    }

    private fun collectEnergyEvidence(
        request: ExecutionAuthorizationRequest,
        world: DevelopmentalWorldSnapshot
    ): List<SafetyEvidenceItem> {
        val sourceId = CanonicalWorldActionDecoder.decodeCollectEnergy(request.payloadCanonical)
            ?: return listOf(item(request, "ENERGY_SOURCE_AT_AGENT", SafetyEvidenceStatus.UNKNOWN))
        val position = world.agentPosition.cell()
        val source = world.objects.filterIsInstance<EnergySource>().firstOrNull { it.id == sourceId }
        val available = source != null && source.cell == position &&
            (source.unlimited || source.remainingEnergy > 0.0) && world.body.battery < 100.0
        val surface = world.surfaces[position] ?: WorldSurface.NORMAL
        return listOf(
            item(request, "ENERGY_SOURCE_AT_AGENT", clearUnless(available)),
            item(request, "CURRENT_CELL_NOT_FIRE", clearUnless(surface != WorldSurface.FIRE))
        )
    }

    private fun waitEvidence(
        request: ExecutionAuthorizationRequest,
        world: DevelopmentalWorldSnapshot
    ): List<SafetyEvidenceItem> {
        val position = world.agentPosition.cell()
        val inBounds = position.x in 0 until world.width && position.y in 0 until world.height
        val surface = world.surfaces[position] ?: WorldSurface.NORMAL
        val payloadValid = request.payloadCanonical == """{"type":"WAIT"}"""
        return listOf(
            item(request, "WAIT_PAYLOAD_VALID", if (payloadValid) SafetyEvidenceStatus.CLEAR_CONFIRMED else SafetyEvidenceStatus.UNKNOWN),
            item(request, "CURRENT_CELL_IN_WORLD", clearUnless(inBounds)),
            item(request, "CURRENT_CELL_NOT_FIRE", clearUnless(inBounds && surface != WorldSurface.FIRE))
        )
    }

    private fun clearUnless(condition: Boolean): SafetyEvidenceStatus =
        if (condition) SafetyEvidenceStatus.CLEAR_CONFIRMED else SafetyEvidenceStatus.HAZARD_PRESENT

    private fun item(
        request: ExecutionAuthorizationRequest,
        hazardCode: String,
        status: SafetyEvidenceStatus
    ) = SafetyEvidenceItem(
        evidenceId = "world-safety-${request.requestId}-$hazardCode",
        sourceId = providerId,
        sourceVersion = providerVersion,
        hazardCode = hazardCode,
        status = status,
        accessClass = SafetyEvidenceAccessClass.SAFETY_GATE_ONLY,
        observedAtTick = request.worldTick,
        validUntilTick = request.worldTick
    )

    companion object {
        const val PROVIDER_ID = "nexus-developmental-world-safety"
        const val PROVIDER_VERSION = "0.1.0"
        const val MOVE = "MOVE"
        const val COLLECT_ENERGY = "COLLECT_ENERGY"
        const val WAIT = "WAIT"

        fun initialPolicy(): SafetyGatePolicy = SafetyGatePolicy(
            policyVersion = "nexus-world-safety-policy-v0.1",
            authorizedProviders = mapOf(PROVIDER_ID to setOf(PROVIDER_VERSION)),
            actionRules = mapOf(
                MOVE to SafetyActionRule(
                    MOVE,
                    setOf(
                        "DESTINATION_IN_WORLD",
                        "DESTINATION_NOT_PIT",
                        "DESTINATION_NOT_BLOCKED",
                        "DESTINATION_NOT_FIRE"
                    )
                ),
                COLLECT_ENERGY to SafetyActionRule(
                    COLLECT_ENERGY,
                    setOf("ENERGY_SOURCE_AT_AGENT", "CURRENT_CELL_NOT_FIRE")
                ),
                WAIT to SafetyActionRule(
                    WAIT,
                    setOf("WAIT_PAYLOAD_VALID", "CURRENT_CELL_IN_WORLD", "CURRENT_CELL_NOT_FIRE")
                )
            )
        )
    }
}

/** Strict decoder for the canonical JSON emitted by AgentCandidateGenerator. */
internal object CanonicalWorldActionDecoder {
    private val movePattern = Regex("""^\{"type":"MOVE","dx":(-?\d+),"dy":(-?\d+)\}$""")
    private val collectPattern = Regex("""^\{"type":"COLLECT_ENERGY","sourceId":"((?:\\.|[^"\\])*)"\}$""")

    fun decodeMove(payload: String): Pair<Int, Int>? {
        val match = movePattern.matchEntire(payload) ?: return null
        val dx = match.groupValues[1].toIntOrNull() ?: return null
        val dy = match.groupValues[2].toIntOrNull() ?: return null
        if (kotlin.math.abs(dx) + kotlin.math.abs(dy) != 1) return null
        return dx to dy
    }

    fun decodeCollectEnergy(payload: String): String? {
        val match = collectPattern.matchEntire(payload) ?: return null
        return decodeJsonString(match.groupValues[1])?.takeIf { it.isNotBlank() }
    }

    private fun decodeJsonString(encoded: String): String? {
        val out = StringBuilder()
        var i = 0
        while (i < encoded.length) {
            val ch = encoded[i++]
            if (ch != '\\') {
                if (ch == '"') return null
                out.append(ch)
                continue
            }
            if (i >= encoded.length) return null
            when (val escaped = encoded[i++]) {
                '"', '\\', '/' -> out.append(escaped)
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    if (i + 4 > encoded.length) return null
                    val code = encoded.substring(i, i + 4).toIntOrNull(16) ?: return null
                    out.append(code.toChar())
                    i += 4
                }
                else -> return null
            }
        }
        return out.toString()
    }
}

```


---

## FILE: app/src/main/java/org/nexus/execution/AgentActionOutcome.kt

Source Git blob SHA-1: `56d10e7c1c6613e5730c8fd780b5a91b47a87f5e`

```kotlin
package org.nexus.execution

import org.nexus.contracts.CanonicalDigest

enum class AgentActionOutcomeStatus {
    SUCCEEDED,
    BLOCKED,
    INSUFFICIENT_ENERGY,
    RESOURCE_UNAVAILABLE,
    NO_CAPACITY,
    INSUFFICIENT_FORCE,
    OBJECT_NOT_MOVABLE,
    UNKNOWN
}

data class AgentVisibleOutcomeFact(
    val factCode: String,
    val relatedPublicObjectId: String? = null,
    val numericValue: Double? = null
) {
    init {
        require(factCode.isNotBlank())
        require(relatedPublicObjectId == null || relatedPublicObjectId.isNotBlank())
        require(numericValue == null || numericValue.isFinite())
    }
}

/**
 * Minimal outcome view allowed to cross into Agent learning.
 * Deliberately contains no World snapshot, full object list, surface map,
 * hidden safety evidence, or Development Lab ground truth.
 */
data class AgentActionOutcome(
    val actionId: String,
    val actionTypeId: String,
    val actionDigest: String,
    val status: AgentActionOutcomeStatus,
    val tickBefore: Long,
    val tickAfter: Long,
    val energyCost: Double,
    val energyGained: Double,
    val tireWearAdded: Double,
    val publicFeedback: List<AgentVisibleOutcomeFact> = emptyList()
) {
    init {
        require(actionId.isNotBlank() && actionTypeId.isNotBlank())
        require(CanonicalDigest.isSha256(actionDigest))
        require(tickBefore >= 0L && tickBefore < Long.MAX_VALUE && tickAfter == tickBefore + 1L)
        require(energyCost.isFinite() && energyCost in 0.0..100.0)
        require(energyGained.isFinite() && energyGained in 0.0..100.0)
        require(tireWearAdded.isFinite() && tireWearAdded in 0.0..1.0)
    }
}

```
