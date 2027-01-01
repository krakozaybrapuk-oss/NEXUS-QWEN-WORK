# Supporting source bundle — simulation and execution path

These files are from the same immutable NEXUS source commit `8cdd002ba9aa4a796093a7a1f0d544b302a7c2e3`. They are included to let the reviewer verify the actual simulation lifecycle, World dispatch path, and existing experiment-controller integration.


---

## FILE: app/src/main/java/org/nexus/developmental/simulation/DevelopmentalSimulation.kt

Source Git blob SHA-1: `6364c7f66a2e2077c92ed5802ec70323be3a250a`

```kotlin
package org.nexus.developmental.simulation

import org.nexus.developmental.agent.AgentDecision
import org.nexus.developmental.agent.AgentObservation
import org.nexus.developmental.agent.AgentTraceEvent
import org.nexus.developmental.agent.DevelopmentalAgent
import org.nexus.developmental.agent.WorldPerception
import org.nexus.developmental.lab.DevelopmentLab
import org.nexus.developmental.lab.AgentMemoryMetrics
import org.nexus.developmental.persistence.DevelopmentalCheckpoint
import org.nexus.developmental.persistence.DevelopmentLabJournal
import org.nexus.developmental.lab.DevelopmentLabRecord
import org.nexus.developmental.world.DevelopmentalWorld
import org.nexus.developmental.world.DevelopmentalWorldSnapshot
import org.nexus.developmental.world.WorldActionResult
import org.nexus.developmental.world.EnergySource
import org.nexus.developmental.world.WorldObject
import org.nexus.developmental.world.WorldObjectProperties
import org.nexus.developmental.world.WorldCell
import org.nexus.developmental.world.WorldSurface
import org.nexus.developmental.world.WorldMapConfiguration

data class DevelopmentalSimulationStep(
    val worldBefore: DevelopmentalWorldSnapshot,
    val observationBefore: AgentObservation,
    val decision: AgentDecision,
    val actionResult: WorldActionResult,
    val observationAfter: AgentObservation,
    val agentEvents: List<AgentTraceEvent>
)

class DevelopmentalSimulation(
    private val world: DevelopmentalWorld,
    val agent: DevelopmentalAgent,
    private val perception: WorldPerception = WorldPerception(),
    val lab: DevelopmentLab = DevelopmentLab(),
    private val labJournal: DevelopmentLabJournal? = null
) {
    private var worldEnvironmentVersion: Int = if (
        world.snapshot().objects.any { it is EnergySource && it.unlimited }
    ) 1 else 0
    private var worldEditSequence: Long = 0L
    private var pendingWorldEditPayload: String? = null

    /** Duration of the most recently completed simulation step, measured monotonically. */
    var lastStepDurationNanos: Long = 0L
        private set

    @Synchronized
    fun checkpoint(): DevelopmentalCheckpoint {
        val worldSnapshot = world.snapshot()
        return DevelopmentalCheckpoint(
        world = worldSnapshot,
        agent = agent.snapshot(),
        perceptionRadius = perception.radius,
        perceptionFieldOfViewDegrees = perception.fieldOfViewDegrees,
        worldEnvironmentVersion = worldEnvironmentVersion,
        worldEditSequence = worldEditSequence,
        pendingWorldEditPayload = pendingWorldEditPayload,
        labSequence = lab.recordCount()
    )
    }

    @Synchronized
    fun currentWorldSnapshot(): DevelopmentalWorldSnapshot = world.snapshot()

    @Synchronized
    fun addWorldObject(item: WorldObject) = world.addObject(item)

    @Synchronized
    fun removeWorldObject(id: String): WorldObject? = world.removeObject(id)

    @Synchronized
    fun moveWorldObject(id: String, cell: WorldCell): WorldObject =
        world.moveObject(id, cell)

    @Synchronized
    fun updateWorldObjectProperties(id: String, properties: WorldObjectProperties): WorldObject =
        world.updateObjectProperties(id, properties)

    @Synchronized
    fun setWorldSurface(cell: WorldCell, surface: WorldSurface?) =
        world.setSurface(cell, surface)

    @Synchronized
    fun replaceWorldLayout(configuration: WorldMapConfiguration) =
        world.replaceLayout(configuration)

    @Synchronized
    fun prepareWorldEdit(payload: String): Long {
        require(pendingWorldEditPayload == null) { "A world edit transaction is already pending." }
        worldEditSequence += 1L
        pendingWorldEditPayload = payload
        return worldEditSequence - 1L
    }

    @Synchronized
    fun completeWorldEdit() {
        pendingWorldEditPayload = null
    }

    @Synchronized
    fun step(
        persistCheckpoint: ((DevelopmentalCheckpoint) -> Unit)? = null
    ): DevelopmentalSimulationStep {
        val stepStartedNs = System.nanoTime()
        val worldBefore = world.snapshot()
        val observationBefore = perception.observe(worldBefore)
        val decision = agent.decide(observationBefore)
        val actionResult = world.execute(decision.action)
        val observationAfter = perception.observe(actionResult.after)
        val outcomeEvents = agent.observeOutcome(
            observationBefore = observationBefore,
            decision = decision,
            result = actionResult,
            observationAfter = observationAfter
        )
        val allEvents = decision.events + outcomeEvents

        val step = DevelopmentalSimulationStep(
            worldBefore = worldBefore,
            observationBefore = observationBefore,
            decision = decision,
            actionResult = actionResult,
            observationAfter = observationAfter,
            agentEvents = allEvents
        )

        val labRecord = DevelopmentLabRecord(
            sequence = lab.recordCount(),
            worldBefore = worldBefore,
            agentObservationBefore = observationBefore,
            decision = decision,
            actionResult = actionResult,
            agentObservationAfter = observationAfter,
            agentEvents = allEvents,
            agentMemoryMetricsAfter = AgentMemoryMetrics(
                experienceCount = agent.memory.experienceCount(),
                visitedCellCount = agent.memory.visitedCellCount(),
                knownBlockedCellCount = agent.memory.knownBlockedCellCount(),
                knownEnergySourceCount = agent.memory.knownEnergySources().size
            )
        )

        val nextLabSequence = labRecord.sequence + 1L
        if (labJournal != null && persistCheckpoint != null) {
            // Transactional outbox: first persist the post-step agent/world
            // checkpoint together with the exact pending archive payload.
            // Then append+fsync the journal record, and finally clear the
            // pending payload in a second atomic checkpoint write.
            val payload = labJournal.encodeRecordPayload(labRecord)
            val committedCheckpoint = checkpoint().copy(labSequence = nextLabSequence)
            persistCheckpoint(
                committedCheckpoint.copy(pendingLabRecordPayload = payload)
            )
            labJournal.ensureAppended(labRecord.sequence, payload)
            persistCheckpoint(committedCheckpoint)
        } else {
            // Compatibility path for deterministic unit simulations that do
            // not persist checkpoints between steps.
            labJournal?.append(labRecord)
            persistCheckpoint?.invoke(checkpoint().copy(labSequence = nextLabSequence))
        }

        lab.record(labRecord)
        lastStepDurationNanos = (System.nanoTime() - stepStartedNs).coerceAtLeast(0L)
        return step
    }

    companion object {
        fun restore(
            checkpoint: DevelopmentalCheckpoint,
            lab: DevelopmentLab = DevelopmentLab(),
            labJournal: DevelopmentLabJournal? = null
        ): DevelopmentalSimulation {
            val restored = DevelopmentalSimulation(
                world = checkpoint.restoreWorld(),
                agent = checkpoint.restoreAgent(),
                perception = WorldPerception(
                    checkpoint.perceptionRadius,
                    checkpoint.perceptionFieldOfViewDegrees
                ),
                lab = lab,
                labJournal = labJournal
            )
            restored.worldEnvironmentVersion = checkpoint.worldEnvironmentVersion
            restored.worldEditSequence = checkpoint.worldEditSequence
            restored.pendingWorldEditPayload = checkpoint.pendingWorldEditPayload
            return restored
        }
    }
}

```


---

## FILE: app/src/test/java/org/nexus/developmental/simulation/DevelopmentalSimulationTest.kt

Source Git blob SHA-1: `48ff46c42671de5fc376e32062a89f89c741f818`

```kotlin
package org.nexus.developmental.simulation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nexus.developmental.agent.AgentGoal
import org.nexus.developmental.lab.DevelopmentLab
import org.nexus.developmental.agent.DevelopmentalAgent
import org.nexus.developmental.agent.WorldPerception
import org.nexus.developmental.world.AgentBodyState
import org.nexus.developmental.world.AgentHeading
import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.DevelopmentalWorld
import org.nexus.developmental.world.EnergySource
import org.nexus.developmental.world.WorldCell

class DevelopmentalSimulationTest {

    @Test
    fun agentDiscoversMovesToAndCollectsEnergyUsingExperienceLoop() {
        val world = DevelopmentalWorld(
            width = 8,
            height = 8,
            initialPosition = AgentPosition(1.0, 1.0),
            initialBody = AgentBodyState(battery = 20.0, tireWear = 0.0, heading = AgentHeading.EAST),
            objects = listOf(EnergySource("cell", WorldCell(3, 1), 30.0, unlimited = true))
        )
        val agent = DevelopmentalAgent(energyNeedThreshold = 60.0)
        val simulation = DevelopmentalSimulation(world, agent)

        val first = simulation.step()
        val second = simulation.step()
        val third = simulation.step()

        assertEquals(AgentGoal.Recharge("cell", WorldCell(3, 1)), first.decision.goal)
        assertEquals(3.0, second.observationAfter.position.x, 0.0)
        assertEquals(3.0, third.observationAfter.position.x, 0.0)
        assertTrue(third.actionResult.energyGained > 0.0)
        assertTrue(third.observationAfter.battery > third.observationBefore.battery)
        assertEquals(3L, simulation.lab.recordCount())
        assertEquals(3, agent.memory.experienceCount())
        val finalLabRecord = simulation.lab.records().last()
        assertEquals(3, finalLabRecord.agentMemoryMetricsAfter.experienceCount)
        assertEquals(agent.memory.visitedCellCount(), finalLabRecord.agentMemoryMetricsAfter.visitedCellCount)
        assertEquals(agent.memory.knownBlockedCellCount(), finalLabRecord.agentMemoryMetricsAfter.knownBlockedCellCount)
    }

    @Test
    fun laboratoryRetainsObjectiveWorldStateBeyondAgentObservation() {
        val world = DevelopmentalWorld(
            width = 12,
            height = 12,
            initialPosition = AgentPosition(1.0, 1.0),
            initialBody = AgentBodyState(battery = 90.0, tireWear = 0.0),
            objects = listOf(EnergySource("distant", WorldCell(10, 10), 25.0))
        )
        val simulation = DevelopmentalSimulation(
            world = world,
            agent = DevelopmentalAgent(),
            perception = WorldPerception(radius = 1)
        )

        val step = simulation.step()
        val record = simulation.lab.records().single()

        assertTrue(step.observationBefore.visibleObjects.isEmpty())
        assertEquals("distant", record.worldBefore.objects.single().id)
        assertTrue(record.agentObservationBefore.visibleObjects.isEmpty())
    }
    @Test
    fun inMemoryLabCacheStaysBoundedDuringLongExperiments() {
        val simulation = DevelopmentalSimulation(
            world = DevelopmentalWorld(
                width = 32,
                height = 32,
                initialPosition = AgentPosition(2.0, 2.0),
                initialBody = AgentBodyState(battery = 100.0)
            ),
            agent = DevelopmentalAgent()
        )

        repeat(300) { simulation.step() }

        assertEquals(300L, simulation.lab.recordCount())
        assertEquals(DevelopmentLab.IN_MEMORY_RECORD_CAPACITY, simulation.lab.records().size)
        assertEquals(44L, simulation.lab.records().first().sequence)
    }

}

```


---

## FILE: app/src/main/java/org/nexus/cognitive/DevelopmentalExperimentController.kt

Source Git blob SHA-1: `0719c325ac7d97fb2d9edeb7bc3b3ad72ed88ef3`

```kotlin
package org.nexus.cognitive

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import org.json.JSONObject
import org.nexus.developmental.agent.DevelopmentalAgent
import org.nexus.developmental.lab.DevelopmentLab
import org.nexus.developmental.persistence.DevelopmentalCheckpointStore
import org.nexus.developmental.persistence.DevelopmentLabJournal
import org.nexus.developmental.persistence.WorldEnvironmentMigrationJournal
import org.nexus.developmental.persistence.WorldEditJournal
import org.nexus.developmental.persistence.WorldObjectJsonCodec
import org.nexus.developmental.simulation.DevelopmentalSimulation
import org.nexus.developmental.simulation.DevelopmentalSimulationStep
import org.nexus.developmental.world.AgentPosition
import org.nexus.developmental.world.AgentBodyState
import org.nexus.developmental.world.AgentHeading
import org.nexus.developmental.world.DevelopmentalWorld
import org.nexus.developmental.world.DevelopmentalWorldSnapshot
import org.nexus.developmental.world.EnergySource
import org.nexus.developmental.world.WorldCell
import org.nexus.developmental.world.WorldObstacle
import org.nexus.developmental.world.WorldSurface
import org.nexus.developmental.world.WorldObject
import org.nexus.developmental.world.WorldObjectProperties
import org.nexus.developmental.world.WorldMapConfiguration
import org.nexus.cognitive.worldui.WorldSoundController
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-scoped owner of the developmental experiment.
 * Its lifetime is independent of WorldActivity and DevelopmentLabActivity.
 * It runs only while explicitly started by the user; process death does not auto-resume it.
 */
class DevelopmentalExperimentController(context: Context) {
    private val appContext = context.applicationContext
    private val soundController = WorldSoundController(appContext)
    private lateinit var checkpointStore: DevelopmentalCheckpointStore
    private lateinit var journal: DevelopmentLabJournal
    private lateinit var worldEditJournal: WorldEditJournal
    private lateinit var worldMigrationJournal: WorldEnvironmentMigrationJournal
    // Simulation and durable persistence must never execute on Android's UI thread.
    private val simulationThread = HandlerThread("NEXUS-Simulation").apply { start() }
    private val handler = Handler(simulationThread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var recoveryRequired = false
    @Volatile var lastStep: DevelopmentalSimulationStep? = null
        private set
    @Volatile var onStep: ((DevelopmentalSimulationStep) -> Unit)? = null
    @Volatile private var latestWorldSnapshot: DevelopmentalWorldSnapshot? = null
    private val singleStepInFlight = AtomicBoolean(false)
    val simulation: DevelopmentalSimulation

    private val runner = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                val stepDispatchNs = android.os.SystemClock.elapsedRealtimeNanos()
                android.util.Log.i(
                    "NEXUS_PAUSE_TRACE",
                    "event=runner.step.begin elapsedNs=$stepDispatchNs thread=${Thread.currentThread().name}"
                )
                performStep()
                val stepCompleteNs = android.os.SystemClock.elapsedRealtimeNanos()
                android.util.Log.i(
                    "NEXUS_PAUSE_TRACE",
                    "event=runner.step.complete elapsedNs=$stepCompleteNs " +
                        "durationMs=${(stepCompleteNs - stepDispatchNs) / 1_000_000.0} running=$running"
                )
                if (running) handler.postDelayed(this, STEP_INTERVAL_MS)
            } catch (_: Exception) {
                synchronized(this@DevelopmentalExperimentController) {
                    running = false
                    recoveryRequired = true
                    handler.removeCallbacks(this)
                }
            }
        }
    }

    init {
        val storageDirectory = File(appContext.filesDir, "nexus")
        checkpointStore = timedRecoveryStage(
            "checkpoint_store_init",
            File(storageDirectory, "developmental-agent-checkpoint.json")
        ) {
            DevelopmentalCheckpointStore(
                File(storageDirectory, "developmental-agent-checkpoint.json")
            )
        }
        val labJournalFile = File(storageDirectory, "development-lab.jsonl")
        val labIndexFile = File(storageDirectory, "development-lab.jsonl.index")
        RecoveryDiagnostics.record(
            "development_lab_index_preflight",
            "journalExists=${labJournalFile.isFile} journalBytes=${labJournalFile.length()} " +
                "journalMtime=${labJournalFile.lastModified()} indexExists=${labIndexFile.isFile} " +
                "indexBytes=${labIndexFile.length()} indexMtime=${labIndexFile.lastModified()}",
            durable = true
        )
        journal = timedRecoveryStage(
            "development_lab_journal_init",
            labJournalFile
        ) {
            DevelopmentLabJournal(
                file = labJournalFile,
                onRecoveryProgress = { count ->
                    RecoveryDiagnostics.stageProgress("development_lab_journal_init", count)
                },
                onRecoveryIndexDiagnostic = { diagnostic ->
                    RecoveryDiagnostics.record(
                        "development_lab_index_validation",
                        diagnostic,
                        durable = true
                    )
                }
            ).also { opened ->
                RecoveryDiagnostics.record(
                    "development_lab_index_postflight",
                    "indexUsed=${opened.recoveryIndexUsedForTesting} indexExists=${labIndexFile.isFile} " +
                        "indexBytes=${labIndexFile.length()} indexMtime=${labIndexFile.lastModified()} " +
                        "journalBytes=${labJournalFile.length()} journalMtime=${labJournalFile.lastModified()}",
                    durable = true
                )
            }
        }
        worldEditJournal = timedRecoveryStage(
            "world_edit_journal_init",
            File(storageDirectory, "world-edits.jsonl")
        ) {
            WorldEditJournal(File(storageDirectory, "world-edits.jsonl")) { count ->
                RecoveryDiagnostics.stageProgress("world_edit_journal_init", count)
            }
        }
        worldMigrationJournal = timedRecoveryStage(
            "world_migration_journal_init",
            File(storageDirectory, "world-environment-migrations.jsonl")
        ) {
            WorldEnvironmentMigrationJournal(File(storageDirectory, "world-environment-migrations.jsonl")) { count ->
                RecoveryDiagnostics.stageProgress("world_migration_journal_init", count)
            }
        }

        val stored = timedRecoveryStage(
            "checkpoint_load",
            File(storageDirectory, "developmental-agent-checkpoint.json")
        ) { checkpointStore.load() }
        simulation = if (stored == null) {
            check(journal.recordCount() == 0L && worldEditJournal.recordCount() == 0L) {
                "Development Lab journal exists without a matching agent checkpoint; refusing to reset the experiment."
            }
            timedRecoveryStage("initial_simulation_create", File(storageDirectory, "developmental-agent-checkpoint.json")) {
                createInitialSimulation()
            }
        } else {
            var recovered = stored
            val pending = recovered.pendingLabRecordPayload
            if (pending != null) {
                check(recovered.labSequence > 0L) { "Invalid pending Development Lab transaction." }
                val pendingLabSequence = recovered.labSequence
                timedRecoveryStage("pending_lab_record_reconcile", File(storageDirectory, "development-lab.jsonl")) {
                    journal.ensureAppended(pendingLabSequence - 1L, pending)
                }
                recovered = recovered.copy(pendingLabRecordPayload = null)
                val labReconciledCheckpoint = recovered
                timedRecoveryStage("pending_lab_checkpoint_commit", File(storageDirectory, "developmental-agent-checkpoint.json")) {
                    checkpointStore.save(labReconciledCheckpoint)
                }
            }
            val pendingWorldEdit = recovered.pendingWorldEditPayload
            if (pendingWorldEdit != null) {
                check(recovered.worldEditSequence > 0L) { "Invalid pending World Editor transaction." }
                val pendingWorldEditSequence = recovered.worldEditSequence
                timedRecoveryStage("pending_world_edit_reconcile", File(storageDirectory, "world-edits.jsonl")) {
                    worldEditJournal.ensureAppended(pendingWorldEditSequence - 1L, pendingWorldEdit)
                }
                recovered = recovered.copy(pendingWorldEditPayload = null)
                val worldEditReconciledCheckpoint = recovered
                timedRecoveryStage("pending_world_edit_checkpoint_commit", File(storageDirectory, "developmental-agent-checkpoint.json")) {
                    checkpointStore.save(worldEditReconciledCheckpoint)
                }
            }
            val expectedWorldEditSequence = recovered.worldEditSequence
            timedRecoveryStage("world_edit_sequence_validate", File(storageDirectory, "world-edits.jsonl")) {
                check(worldEditJournal.recordCount() == expectedWorldEditSequence) {
                    "World edit journal/checkpoint sequence mismatch; world history was preserved."
                }
            }
            if (recovered.worldEnvironmentVersion < 1) {
                val alreadyUnlimited = recovered.world.objects
                    .filterIsInstance<EnergySource>()
                    .any { it.unlimited }
                if (!alreadyUnlimited) {
                    val cell = findFreeCorner(recovered.world)
                    val existingIds = recovered.world.objects.map { it.id }.toSet()
                    var stationId = "energy-unlimited-01"
                    var suffix = 1
                    while (stationId in existingIds) {
                        stationId = "energy-unlimited-migrated-" + suffix
                        suffix += 1
                    }
                    val station = EnergySource(
                        stationId, cell, remainingEnergy = 0.0, unlimited = true
                    )
                    val payload = JSONObject()
                        .put("eventType", "StarterChargingStationAdded")
                        .put("schemaVersion", 1)
                        .put("tick", recovered.world.tick)
                        .put("objectId", stationId)
                        .put("cellX", cell.x)
                        .put("cellY", cell.y)
                        .put("reason", "Upgrade migration: add permanent starter energy source.")
                        .toString()
                    // Idempotent event ID makes a crash between journal append
                    // and checkpoint replacement safely recoverable.
                    timedRecoveryStage("world_migration_event_commit", File(storageDirectory, "world-environment-migrations.jsonl")) {
                        worldMigrationJournal.ensureRecorded("starter-charger-v1", payload)
                    }
                    recovered = recovered.copy(
                        world = recovered.world.copy(objects = recovered.world.objects + station)
                    )
                }
                recovered = recovered.copy(worldEnvironmentVersion = 1)
                val migratedCheckpoint = recovered
                timedRecoveryStage("world_migration_checkpoint_commit", File(storageDirectory, "developmental-agent-checkpoint.json")) {
                    checkpointStore.save(migratedCheckpoint)
                }
            }
            val expectedLabSequence = recovered.labSequence
            timedRecoveryStage("development_lab_sequence_validate", File(storageDirectory, "development-lab.jsonl")) {
                check(journal.recordCount() == expectedLabSequence) {
                    "Development Lab journal/checkpoint sequence mismatch; experiment history was preserved."
                }
            }
            val checkpointForRestore = recovered
            val restoredLabSequence = checkpointForRestore.labSequence
            timedRecoveryStage(
                "simulation_restore",
                File(storageDirectory, "developmental-agent-checkpoint.json")
            ) {
                DevelopmentalSimulation.restore(
                    checkpointForRestore,
                    DevelopmentLab(restoredLabSequence),
                    journal
                )
            }
        }
        latestWorldSnapshot = simulation.currentWorldSnapshot()
    }

    /** Immutable world-only snapshot for UI rendering; never waits for a simulation step. */
    fun uiWorldSnapshot(): DevelopmentalWorldSnapshot =
        checkNotNull(latestWorldSnapshot) { "World snapshot is not initialized." }

    private fun <T> timedRecoveryStage(
        stage: String,
        sourceFile: File,
        operation: () -> T
    ): T {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        RecoveryDiagnostics.stageStarted(
            stage,
            "file=" + sourceFile.name +
                " fileBytes=" + sourceFile.length() +
                " fileExists=" + sourceFile.exists()
        )
        android.util.Log.i(
            "NEXUS_RECOVERY",
            "stage_started name=$stage fileBytes=${sourceFile.length()} fileExists=${sourceFile.exists()}"
        )
        return try {
            operation().also {
                val durationMs = android.os.SystemClock.elapsedRealtime() - startedAt
                RecoveryDiagnostics.stageFinished(stage, durationMs)
                android.util.Log.i(
                    "NEXUS_RECOVERY",
                    "stage_finished name=$stage durationMs=$durationMs"
                )
            }
        } catch (failure: Throwable) {
            val durationMs = android.os.SystemClock.elapsedRealtime() - startedAt
            RecoveryDiagnostics.stageFailed(stage, durationMs, failure)
            android.util.Log.e(
                "NEXUS_RECOVERY",
                "stage_failed name=$stage durationMs=$durationMs",
                failure
            )
            throw failure
        }
    }

    @Synchronized
    fun addWorldObject(item: WorldObject, mode: String = "EXPERIMENT") {
        val details = JSONObject()
        applyWorldEdit("WorldObjectAdded", details, mode) {
            simulation.addWorldObject(item)
            val stored = simulation.currentWorldSnapshot().objects.first { it.id == item.id }
            details.put("object", encodeWorldObject(stored))
        }
    }

    @Synchronized
    fun removeWorldObject(id: String, mode: String = "EXPERIMENT"): WorldObject? {
        val before = simulation.currentWorldSnapshot().objects.firstOrNull { it.id == id } ?: return null
        var removed: WorldObject? = null
        val details = JSONObject().put("before", encodeWorldObject(before))
        applyWorldEdit("WorldObjectRemoved", details, mode) {
            removed = simulation.removeWorldObject(id)
        }
        return removed
    }

    @Synchronized
    fun moveWorldObject(id: String, cell: WorldCell, mode: String = "EXPERIMENT"): WorldObject {
        val before = simulation.currentWorldSnapshot().objects.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Unknown world object.")
        val details = JSONObject()
            .put("before", encodeWorldObject(before))
            .put("targetX", cell.x)
            .put("targetY", cell.y)
        var moved: WorldObject? = null
        applyWorldEdit("WorldObjectMoved", details, mode) {
            moved = simulation.moveWorldObject(id, cell)
            details.put("after", encodeWorldObject(moved!!))
        }
        return moved!!
    }

    @Synchronized
    fun updateWorldObjectProperties(
        id: String,
        properties: WorldObjectProperties,
        mode: String = "EXPERIMENT"
    ): WorldObject {
        val before = simulation.currentWorldSnapshot().objects.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Unknown world object.")
        val details = JSONObject()
            .put("before", encodeWorldObject(before))
            .put("newProperties", WorldObjectJsonCodec.encode(properties))
        var updated: WorldObject? = null
        applyWorldEdit("WorldObjectPropertiesChanged", details, mode) {
            updated = simulation.updateWorldObjectProperties(id, properties)
        }
        return updated!!
    }

    @Synchronized
    fun setWorldSurface(cell: WorldCell, surface: WorldSurface?, mode: String = "EXPERIMENT") {
        val before = simulation.currentWorldSnapshot().surfaces[cell]
        val details = JSONObject()
            .put("x", cell.x).put("y", cell.y)
            .put("before", before?.name ?: "NORMAL")
            .put("after", surface?.name ?: "NORMAL")
        applyWorldEdit("WorldSurfaceChanged", details, mode) {
            simulation.setWorldSurface(cell, surface)
        }
    }

    private fun applyWorldEdit(eventType: String, details: JSONObject, mode: String, mutation: () -> Unit) {
        check(!recoveryRequired) { "World editing is disabled until checkpoint recovery succeeds." }
        val tick = simulation.currentWorldSnapshot().tick
        mutation()
        latestWorldSnapshot = simulation.currentWorldSnapshot()
        if (mode == "CONSTRUCTION") {
            try {
                checkpointStore.save(simulation.checkpoint())
                return
            } catch (failure: Exception) {
                recoveryRequired = true
                running = false
                handler.removeCallbacks(runner)
                throw failure
            }
        }
        val payload = JSONObject()
            .put("schemaVersion", 1)
            .put("eventType", eventType)
            .put("mode", "EXPERIMENT")
            .put("tick", tick)
            .put("timestampMs", System.currentTimeMillis())
            .put("details", details)
            .toString()
        val sequence = simulation.prepareWorldEdit(payload)
        try {
            checkpointStore.save(simulation.checkpoint())
            worldEditJournal.ensureAppended(sequence, payload)
            simulation.completeWorldEdit()
            checkpointStore.save(simulation.checkpoint())
        } catch (failure: Exception) {
            recoveryRequired = true
            running = false
            handler.removeCallbacks(runner)
            throw failure
        }
    }

    private fun encodeWorldObject(item: WorldObject): JSONObject {
        val result = JSONObject()
            .put("id", item.id)
            .put("x", item.cell.x)
            .put("y", item.cell.y)
            .put("properties", WorldObjectJsonCodec.encode(item.properties))
        when (item) {
            is WorldObstacle -> result.put("type", "obstacle")
            is EnergySource -> result
                .put("type", "energy")
                .put("remainingEnergy", item.remainingEnergy)
                .put("unlimited", item.unlimited)
                .put("swapProgressSeconds", item.swapProgressSeconds)
        }
        return result
    }

    @Synchronized
    fun replaceWorldLayout(configuration: WorldMapConfiguration, mode: String = "EXPERIMENT") {
        val encodedObjects = org.json.JSONArray()
        configuration.objects.forEach { encodedObjects.put(encodeWorldObject(it)) }
        val encodedSurfaces = org.json.JSONArray()
        configuration.surfaces.forEach { (cell, surface) ->
            encodedSurfaces.put(
                JSONObject().put("x", cell.x).put("y", cell.y).put("surface", surface.name)
            )
        }
        val details = JSONObject()
            .put("width", configuration.width)
            .put("height", configuration.height)
            .put("seed", configuration.seed)
            .put("objects", encodedObjects)
            .put("surfaces", encodedSurfaces)
        applyWorldEdit("WorldMapLoaded", details, mode) {
            simulation.replaceWorldLayout(configuration)
        }
    }

    @Synchronized fun isRunning(): Boolean = running
    fun isSoundEnabled(): Boolean = soundController.enabled
    fun setSoundEnabled(enabled: Boolean) = soundController.setEnabled(enabled)
    fun soundVolume(): Int = soundController.volume
    fun setSoundVolume(volume: Int) = soundController.setVolume(volume)

    /** Fast UI snapshots sourced from the journals' verified in-memory tails. */
    @Synchronized
    fun recentLabSnapshot(maxRecords: Int = 250): org.nexus.developmental.persistence.DevelopmentLabJournalReadResult =
        journal.recentSnapshot(maxRecords)

    @Synchronized
    fun recentWorldEditRecords(maxRecords: Int = 150): List<JSONObject> =
        worldEditJournal.recentRecords(maxRecords)

    @Synchronized fun start() {
        if (running) return
        running = true
        handler.removeCallbacks(runner)
        handler.post(runner)
    }

    fun pause() {
        val requestNs = android.os.SystemClock.elapsedRealtimeNanos()
        android.util.Log.i(
            "NEXUS_PAUSE_TRACE",
            "event=controller.pause.request elapsedNs=$requestNs thread=${Thread.currentThread().name}"
        )
        synchronized(this) {
            val lockAcquiredNs = android.os.SystemClock.elapsedRealtimeNanos()
            android.util.Log.i(
                "NEXUS_PAUSE_TRACE",
                "event=controller.pause.lock_acquired elapsedNs=$lockAcquiredNs " +
                    "lockWaitMs=${(lockAcquiredNs - requestNs) / 1_000_000.0} " +
                    "thread=${Thread.currentThread().name}"
            )
            val tickAtPause = simulation.currentWorldSnapshot().tick
            running = false
            val removeStartedNs = android.os.SystemClock.elapsedRealtimeNanos()
            handler.removeCallbacks(runner)
            android.util.Log.i(
                "NEXUS_PERF",
                "stage=Pause.removeCallbacks tick=$tickAtPause durationMs=" +
                    ((android.os.SystemClock.elapsedRealtimeNanos() - removeStartedNs) / 1_000_000.0)
            )
            try {
                val persistStartedNs = android.os.SystemClock.elapsedRealtimeNanos()
                persistCheckpoint()
                android.util.Log.i(
                    "NEXUS_PERF",
                    "stage=Pause.persistCheckpoint tick=$tickAtPause durationMs=" +
                        ((android.os.SystemClock.elapsedRealtimeNanos() - persistStartedNs) / 1_000_000.0)
                )
            } catch (failure: Exception) {
                android.util.Log.e("NEXUS", "Unable to save checkpoint while pausing; last committed step remains recoverable", failure)
            } finally {
                val completedNs = android.os.SystemClock.elapsedRealtimeNanos()
                android.util.Log.i(
                    "NEXUS_PERF",
                    "stage=Pause.total tick=$tickAtPause durationMs=" +
                        ((completedNs - lockAcquiredNs) / 1_000_000.0)
                )
                android.util.Log.i(
                    "NEXUS_PAUSE_TRACE",
                    "event=controller.pause.complete elapsedNs=$completedNs " +
                        "totalMs=${(completedNs - requestNs) / 1_000_000.0} " +
                        "insideLockMs=${(completedNs - lockAcquiredNs) / 1_000_000.0} " +
                        "tick=$tickAtPause running=$running thread=${Thread.currentThread().name}"
                )
            }
        }
    }

    @Synchronized fun stepOnce(): DevelopmentalSimulationStep {
        pause()
        return performStep()
    }

    /** Executes a requested single step on the simulation thread. */
    fun stepOnceAsync(onComplete: (Result<DevelopmentalSimulationStep>) -> Unit) {
        if (!singleStepInFlight.compareAndSet(false, true)) {
            mainHandler.post {
                onComplete(Result.failure(IllegalStateException("A single step is already pending.")))
            }
            return
        }
        val accepted = handler.post {
            val result = runCatching {
                pause()
                performStep()
            }
            mainHandler.post {
                singleStepInFlight.set(false)
                onComplete(result)
            }
        }
        if (!accepted) {
            singleStepInFlight.set(false)
            mainHandler.post {
                onComplete(Result.failure(IllegalStateException("Simulation worker is unavailable.")))
            }
        }
    }

    @Synchronized fun persistCheckpoint() {
        if (!recoveryRequired) checkpointStore.save(simulation.checkpoint())
    }

    @Synchronized private fun performStep(): DevelopmentalSimulationStep {
        val stepStartedNs = android.os.SystemClock.elapsedRealtimeNanos()
        var stepTick = -1L
        try {
            val step = simulation.step { checkpoint -> checkpointStore.save(checkpoint) }
            stepTick = step.actionResult.tickAfter
            lastStep = step
            latestWorldSnapshot = step.actionResult.after
            val soundStartedNs = android.os.SystemClock.elapsedRealtimeNanos()
            soundController.play(step)
            android.util.Log.i(
                "NEXUS_PERF",
                "stage=performStep.sound tick=$stepTick durationMs=" +
                    ((android.os.SystemClock.elapsedRealtimeNanos() - soundStartedNs) / 1_000_000.0)
            )
            val observerStartedNs = android.os.SystemClock.elapsedRealtimeNanos()
            val observer = onStep
            if (observer != null) {
                mainHandler.post {
                    if (onStep === observer && lastStep === step) observer(step)
                }
            }
            android.util.Log.i(
                "NEXUS_PERF",
                "stage=performStep.observer tick=$stepTick durationMs=" +
                    ((android.os.SystemClock.elapsedRealtimeNanos() - observerStartedNs) / 1_000_000.0)
            )
            return step
        } catch (failure: Exception) {
            recoveryRequired = true
            running = false
            handler.removeCallbacks(runner)
            throw failure
        } finally {
            android.util.Log.i(
                "NEXUS_PERF",
                "stage=performStep.total tick=$stepTick durationMs=" +
                    ((android.os.SystemClock.elapsedRealtimeNanos() - stepStartedNs) / 1_000_000.0)
            )
        }
    }

    private fun findFreeCorner(world: org.nexus.developmental.world.DevelopmentalWorldSnapshot): WorldCell {
        val occupied = world.objects.map { it.cell }.toSet()
        val agentCell = world.agentPosition.cell()
        return (0 until world.height).flatMap { y ->
            (0 until world.width).map { x -> WorldCell(x, y) }
        }.asSequence()
            .filter { it != agentCell && it !in occupied }
            .sortedByDescending { kotlin.math.abs(it.x - agentCell.x) + kotlin.math.abs(it.y - agentCell.y) }
            .firstOrNull()
            ?: throw IllegalStateException("No free cell is available for the starter charging station.")
    }

    private fun createInitialSimulation(): DevelopmentalSimulation {
        val world = DevelopmentalWorld(
            width = 32,
            height = 32,
            seed = 20261225L,
            initialPosition = AgentPosition(2.0, 2.0),
            initialBody = AgentBodyState(heading = AgentHeading.EAST),
            surfaces = mapOf(
                WorldCell(5, 5) to WorldSurface.ROUGH,
                WorldCell(6, 5) to WorldSurface.ROUGH,
                WorldCell(7, 5) to WorldSurface.SAND,
                WorldCell(8, 5) to WorldSurface.SAND,
                WorldCell(18, 12) to WorldSurface.ROUGH
            ),
            objects = listOf(
                WorldObstacle("obstacle-01", WorldCell(12, 7)),
                WorldObstacle("obstacle-02", WorldCell(12, 8)),
                WorldObstacle("obstacle-03", WorldCell(12, 9)),
                WorldObstacle("obstacle-04", WorldCell(20, 18)),
                EnergySource("energy-01", WorldCell(8, 2), 80.0),
                EnergySource("energy-02", WorldCell(25, 24), 100.0),
                EnergySource("energy-unlimited-01", WorldCell(30, 30), 0.0, unlimited = true)
            )
        )
        return DevelopmentalSimulation(world, DevelopmentalAgent(), lab = DevelopmentLab(), labJournal = journal)
    }

    companion object { private const val STEP_INTERVAL_MS = 550L }
}

```
