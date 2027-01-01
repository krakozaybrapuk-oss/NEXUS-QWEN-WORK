# Supporting source bundle — World and perception dependencies

These supporting files are from the same immutable NEXUS source commit `8cdd002ba9aa4a796093a7a1f0d544b302a7c2e3`. They provide implementation context for World side effects, map configuration, object properties, and observation/perception.


---

## FILE: app/src/main/java/org/nexus/developmental/world/WorldInteractionPhysics.kt

Source Git blob SHA-1: `3621aee2341b6f04fa6e166dbfa628e40d44f2eb`

```kotlin
package org.nexus.developmental.world

/** Direction of a rover's contact force. Both directions share one force limit. */
enum class WorldInteractionDirection {
    PUSH,
    PULL
}

enum class WorldInteractionStatus {
    MOVABLE,
    FORCE_INSUFFICIENT,
    OBJECT_NOT_MOVABLE
}

/**
 * Parameters of the rover's drive system relevant to horizontal object movement.
 * maxForceNewtons is deliberately shared by PUSH and PULL.
 */
data class RoverActuation(
    val maxForceNewtons: Double,
    val wheelTraction: Double = 1.0,
    val tireWear: Double = 0.0,
    val drivetrainEfficiency: Double = 0.75
) {
    init {
        require(maxForceNewtons.isFinite() && maxForceNewtons > 0.0)
        require(wheelTraction.isFinite() && wheelTraction in 0.0..1.0)
        require(tireWear.isFinite() && tireWear in 0.0..1.0)
        require(drivetrainEfficiency.isFinite() && drivetrainEfficiency in 0.05..1.0)
    }

    /** Traction degrades with wheel wear but never becomes mathematically zero. */
    val effectiveTraction: Double
        get() = (wheelTraction * (1.0 - tireWear * 0.65)).coerceIn(0.0, 1.0)
}

/** Deterministic assessment for one attempted horizontal displacement. */
data class WorldInteractionAssessment(
    val direction: WorldInteractionDirection,
    val status: WorldInteractionStatus,
    val availableForceNewtons: Double,
    val requiredForceNewtons: Double,
    val appliedForceNewtons: Double,
    val displacementMeters: Double,
    val mechanicalWorkJoules: Double,
    val estimatedEnergyJoules: Double
) {
    val succeeded: Boolean get() = status == WorldInteractionStatus.MOVABLE
}

/**
 * First-stage interaction mechanics.
 *
 * This is a bounded horizontal model, not a rigid-body solver. The material's
 * friction coefficient approximates resistance to sliding; the rover's wheel
 * traction limits how much of its rated force can reach the ground.
 *
 * The method is pure: it neither mutates the world nor reveals hidden object
 * properties to the agent. Callers must decide which observed action to take
 * and separately record the resulting assessment in the experiment journal.
 */
object WorldInteractionPhysics {
    private const val GRAVITY_M_PER_S2 = 9.80665
    private const val MIN_MOVEMENT_FORCE_NEWTONS = 1e-6

    fun assessHorizontalMovement(
        direction: WorldInteractionDirection,
        objectProperties: WorldObjectProperties,
        rover: RoverActuation,
        displacementMeters: Double,
        durationSeconds: Double = 1.0,
        floorResistanceCoefficient: Double = 1.0,
        effortEnergyJoulesPerNewtonSecond: Double = 0.01
    ): WorldInteractionAssessment {
        require(displacementMeters.isFinite() && displacementMeters > 0.0)
        require(durationSeconds.isFinite() && durationSeconds > 0.0)
        require(floorResistanceCoefficient.isFinite() && floorResistanceCoefficient in 0.0..3.0)
        require(effortEnergyJoulesPerNewtonSecond.isFinite() && effortEnergyJoulesPerNewtonSecond >= 0.0)

        val requiredForce = objectProperties.massKg *
            GRAVITY_M_PER_S2 *
            objectProperties.material.frictionCoefficient *
            floorResistanceCoefficient

        val availableForce = rover.maxForceNewtons * rover.effectiveTraction
        val appliedForce = minOf(availableForce, requiredForce)
        val movable = objectProperties.collision.movable &&
            objectProperties.collision.collisionEnabled
        val enoughForce = availableForce + MIN_MOVEMENT_FORCE_NEWTONS >= requiredForce

        val status = when {
            !movable -> WorldInteractionStatus.OBJECT_NOT_MOVABLE
            !enoughForce -> WorldInteractionStatus.FORCE_INSUFFICIENT
            else -> WorldInteractionStatus.MOVABLE
        }

        val work = if (status == WorldInteractionStatus.MOVABLE) {
            requiredForce * displacementMeters
        } else {
            0.0
        }
        // A stalled attempt still consumes electrical energy even though no
        // mechanical work is transferred to the object.
        val effortEnergy = appliedForce * durationSeconds * effortEnergyJoulesPerNewtonSecond

        return WorldInteractionAssessment(
            direction = direction,
            status = status,
            availableForceNewtons = availableForce,
            requiredForceNewtons = requiredForce,
            appliedForceNewtons = appliedForce,
            displacementMeters = displacementMeters,
            mechanicalWorkJoules = work,
            estimatedEnergyJoules = work / rover.drivetrainEfficiency + effortEnergy
        )
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/world/WorldMapConfiguration.kt

Source Git blob SHA-1: `1550652acdceabf6c9868e3b0bf81429821de23b`

```kotlin
package org.nexus.developmental.world

/** Reusable world layout without transient agent body, position, or experiment tick. */
data class WorldMapConfiguration(
    val width: Int,
    val height: Int,
    val seed: Long,
    val surfaces: Map<WorldCell, WorldSurface>,
    val objects: List<WorldObject>
) {
    init {
        require(width > 0 && height > 0)
        require(objects.map { it.id }.distinct().size == objects.size)
        require(objects.map { it.cell }.distinct().size == objects.size)
        require(objects.all { it.cell.x in 0 until width && it.cell.y in 0 until height })
        require(surfaces.keys.all { it.x in 0 until width && it.y in 0 until height })
    }

    companion object {
        fun from(snapshot: DevelopmentalWorldSnapshot): WorldMapConfiguration =
            WorldMapConfiguration(
                width = snapshot.width,
                height = snapshot.height,
                seed = snapshot.seed,
                surfaces = snapshot.surfaces.toMap(),
                objects = snapshot.objects.toList()
            )
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/world/WorldObjectPresetCatalog.kt

Source Git blob SHA-1: `a5005de8c1c2406dc274b8da43469bf7944cd1e1`

```kotlin
package org.nexus.developmental.world

/**
 * Practical starter materials. Densities and thermal values are rounded
 * reference values; friction, hardness and restitution are simulation
 * coefficients chosen for stable, understandable MVP behaviour.
 */
object WorldMaterialCatalog {
    val GRANITE = WorldMaterial(
        id = "granite", displayName = "Гранит",
        densityKgPerM3 = 2700.0, frictionCoefficient = 0.65,
        mohsHardness = 6.0, thermalConductivityWPerMK = 2.8,
        specificHeatJPerKgK = 790.0, restitution = 0.12,
        defaultColorArgb = 0xff777b7eL
    )
    val GLASS = WorldMaterial(
        id = "silicate-glass", displayName = "Силикатное стекло",
        densityKgPerM3 = 2500.0, frictionCoefficient = 0.45,
        mohsHardness = 5.5, thermalConductivityWPerMK = 1.0,
        specificHeatJPerKgK = 840.0, restitution = 0.18,
        defaultColorArgb = 0xffa8dce8L,
        defaultOptics = OpticalProperties.CLEAR_GLASS
    )
    val PINE = WorldMaterial(
        id = "pine-wood", displayName = "Сосна",
        densityKgPerM3 = 450.0, frictionCoefficient = 0.50,
        mohsHardness = 1.5, thermalConductivityWPerMK = 0.12,
        specificHeatJPerKgK = 1600.0, restitution = 0.28,
        defaultColorArgb = 0xffa8794eL
    )
    val STEEL = WorldMaterial(
        id = "steel", displayName = "Сталь",
        densityKgPerM3 = 7850.0, frictionCoefficient = 0.60,
        mohsHardness = 4.0, thermalConductivityWPerMK = 45.0,
        specificHeatJPerKgK = 490.0, restitution = 0.20,
        defaultColorArgb = 0xff68737bL
    )
    val ABS = WorldMaterial(
        id = "abs-plastic", displayName = "ABS-пластик",
        densityKgPerM3 = 1040.0, frictionCoefficient = 0.35,
        mohsHardness = 2.0, thermalConductivityWPerMK = 0.18,
        specificHeatJPerKgK = 1300.0, restitution = 0.35,
        defaultColorArgb = 0xff4c8792L
    )
    val RUBBER = WorldMaterial(
        id = "rubber", displayName = "Резина",
        densityKgPerM3 = 1100.0, frictionCoefficient = 0.90,
        mohsHardness = 1.5, thermalConductivityWPerMK = 0.15,
        specificHeatJPerKgK = 2000.0, restitution = 0.72,
        defaultColorArgb = 0xff303438L
    )
    val SAND = WorldMaterial(
        id = "dry-sand", displayName = "Сухой песок",
        densityKgPerM3 = 1600.0, frictionCoefficient = 0.80,
        mohsHardness = 2.0, thermalConductivityWPerMK = 0.25,
        specificHeatJPerKgK = 830.0, restitution = 0.05,
        defaultColorArgb = 0xffc2ad82L
    )

    val all: List<WorldMaterial> = listOf(GRANITE, GLASS, PINE, STEEL, ABS, RUBBER, SAND)
    fun byId(id: String): WorldMaterial? = all.firstOrNull { it.id == id }
}

/** A small catalogue that avoids manual parameter entry for common objects. */
object WorldObjectPresetCatalog {
    val GRANITE_BLOCK = WorldObjectPreset(
        "granite-block", "Каменный блок",
        WorldObjectProperties(
            material = WorldMaterialCatalog.GRANITE,
            shape = WorldObjectShape.BOX,
            dimensions = WorldDimensions(0.30, 0.30, 0.30),
            collision = CollisionProperties.MOVABLE_SOLID
        )
    )
    val GLASS_BLOCK = WorldObjectPreset(
        "glass-block", "Стеклянный блок",
        WorldObjectProperties(
            material = WorldMaterialCatalog.GLASS,
            shape = WorldObjectShape.BOX,
            dimensions = WorldDimensions(0.30, 0.30, 0.30),
            collision = CollisionProperties.SOLID
        )
    )
    val GLASS_PANEL = WorldObjectPreset(
        "glass-panel", "Прозрачная стеклянная панель",
        WorldObjectProperties(
            material = WorldMaterialCatalog.GLASS,
            shape = WorldObjectShape.PANEL,
            dimensions = WorldDimensions(0.90, 0.01, 0.90),
            collision = CollisionProperties.SOLID
        )
    )
    val FROSTED_GLASS_PANEL = WorldObjectPreset(
        "frosted-glass-panel", "Матовая стеклянная панель",
        WorldObjectProperties(
            material = WorldMaterialCatalog.GLASS,
            shape = WorldObjectShape.PANEL,
            dimensions = WorldDimensions(0.90, 0.01, 0.90),
            optics = OpticalProperties.FROSTED_GLASS,
            collision = CollisionProperties.SOLID
        )
    )
    val OPEN_GRATE_PANEL = WorldObjectPreset(
        "open-grate-panel", "Стальная решётчатая панель",
        WorldObjectProperties(
            material = WorldMaterialCatalog.STEEL,
            shape = WorldObjectShape.PANEL,
            dimensions = WorldDimensions(0.90, 0.03, 0.90),
            optics = OpticalProperties.OPEN_GRATE,
            collision = CollisionProperties.SOLID
        )
    )
    val PINE_BLOCK = WorldObjectPreset(
        "pine-block", "Деревянный блок",
        WorldObjectProperties(
            material = WorldMaterialCatalog.PINE,
            shape = WorldObjectShape.BOX,
            dimensions = WorldDimensions(0.40, 0.40, 0.40),
            collision = CollisionProperties.MOVABLE_SOLID
        )
    )
    val STEEL_BLOCK = WorldObjectPreset(
        "steel-block", "Стальной блок",
        WorldObjectProperties(
            material = WorldMaterialCatalog.STEEL,
            shape = WorldObjectShape.BOX,
            dimensions = WorldDimensions(0.20, 0.20, 0.20),
            collision = CollisionProperties.MOVABLE_SOLID
        )
    )
    val PLASTIC_BLOCK = WorldObjectPreset(
        "plastic-block", "Пластиковый блок",
        WorldObjectProperties(
            material = WorldMaterialCatalog.ABS,
            shape = WorldObjectShape.BOX,
            dimensions = WorldDimensions(0.30, 0.30, 0.30),
            collision = CollisionProperties.MOVABLE_SOLID
        )
    )
    val RUBBER_BLOCK = WorldObjectPreset(
        "rubber-block", "Резиновый блок",
        WorldObjectProperties(
            material = WorldMaterialCatalog.RUBBER,
            shape = WorldObjectShape.BOX,
            dimensions = WorldDimensions(0.30, 0.30, 0.30),
            collision = CollisionProperties.MOVABLE_SOLID
        )
    )
    val ENERGY_CELL = WorldObjectPreset(
        "energy-cell", "Сменный аккумулятор",
        WorldObjectProperties(
            material = WorldMaterialCatalog.ABS,
            shape = WorldObjectShape.BOX,
            dimensions = WorldDimensions(0.20, 0.20, 0.35),
            colorArgb = 0xff4bbfe0L,
            collision = CollisionProperties.NON_BLOCKING
        )
    )
    val CHARGING_STATION = WorldObjectPreset(
        "charging-station", "Зарядная станция",
        WorldObjectProperties(
            material = WorldMaterialCatalog.ABS,
            shape = WorldObjectShape.CYLINDER,
            dimensions = WorldDimensions(0.36, 0.36, 0.48),
            colorArgb = 0xff22c9f0L,
            collision = CollisionProperties.NON_BLOCKING
        )
    )

    val REPAIR_STATION_MATERIAL = WorldMaterialCatalog.ABS.copy(
        id = "repair-station",
        displayName = "Корпус ремонтной станции"
    )

    val REPAIR_STATION = WorldObjectPreset(
        "repair-station", "Зона ремонта",
        WorldObjectProperties(
            material = REPAIR_STATION_MATERIAL,
            shape = WorldObjectShape.BOX,
            dimensions = WorldDimensions(0.50, 0.30, 0.50),
            colorArgb = 0xffff8a24L,
            collision = CollisionProperties.NON_BLOCKING
        )
    )

    val NON_BLOCKING_MARKER = WorldObjectPreset(
        "non-blocking-marker", "Визуальная метка без столкновения",
        WorldObjectProperties(
            material = WorldMaterialCatalog.ABS,
            shape = WorldObjectShape.BOX,
            dimensions = WorldDimensions(0.25, 0.25, 0.25),
            optics = OpticalProperties.OPAQUE,
            collision = CollisionProperties.NON_BLOCKING
        )
    )

    val all: List<WorldObjectPreset> = listOf(
        GRANITE_BLOCK, GLASS_BLOCK, GLASS_PANEL, FROSTED_GLASS_PANEL, OPEN_GRATE_PANEL,
        PINE_BLOCK, STEEL_BLOCK, PLASTIC_BLOCK, RUBBER_BLOCK,
        ENERGY_CELL, CHARGING_STATION, REPAIR_STATION, NON_BLOCKING_MARKER
    )

    fun byId(id: String): WorldObjectPreset? = all.firstOrNull { it.id == id }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/world/WorldObjectProperties.kt

Source Git blob SHA-1: `a02f66f8ab79cede495632292f62a7ac3b08e4d9`

```kotlin
package org.nexus.developmental.world

import kotlin.math.PI

/**
 * SI-based material data. Values are engineering approximations suitable for
 * the first virtual-world scale, not a high-fidelity material solver.
 */
data class WorldMaterial(
    val id: String,
    val displayName: String,
    val densityKgPerM3: Double,
    val frictionCoefficient: Double,
    val mohsHardness: Double,
    val thermalConductivityWPerMK: Double,
    val specificHeatJPerKgK: Double,
    val restitution: Double,
    val defaultColorArgb: Long,
    val defaultOptics: OpticalProperties = OpticalProperties.OPAQUE
) {
    init {
        require(id.isNotBlank() && displayName.isNotBlank())
        require(densityKgPerM3.isFinite() && densityKgPerM3 > 0.0)
        require(frictionCoefficient.isFinite() && frictionCoefficient in 0.0..2.0)
        require(mohsHardness.isFinite() && mohsHardness >= 0.0)
        require(thermalConductivityWPerMK.isFinite() && thermalConductivityWPerMK >= 0.0)
        require(specificHeatJPerKgK.isFinite() && specificHeatJPerKgK > 0.0)
        require(restitution.isFinite() && restitution in 0.0..1.0)
        require(defaultColorArgb in 0L..0xffffffffL)
    }
}

/** Optical transmission and physical collision are deliberately independent. */
data class OpticalProperties(
    val visible: Boolean = true,
    val transparency: Double = 0.0,
    val lightTransmission: Double = 0.0,
    val imageDistortion: Double = 0.0,
    val blocksVision: Boolean = true
) {
    init {
        require(transparency.isFinite() && transparency in 0.0..1.0)
        require(lightTransmission.isFinite() && lightTransmission in 0.0..1.0)
        require(imageDistortion.isFinite() && imageDistortion in 0.0..1.0)
    }

    companion object {
        val OPAQUE = OpticalProperties()
        val CLEAR_GLASS = OpticalProperties(
            visible = true,
            transparency = 0.92,
            lightTransmission = 0.90,
            imageDistortion = 0.02,
            blocksVision = false
        )
        val FROSTED_GLASS = OpticalProperties(
            visible = true,
            transparency = 0.72,
            lightTransmission = 0.78,
            imageDistortion = 0.72,
            blocksVision = false
        )
        val OPEN_GRATE = OpticalProperties(
            visible = true,
            transparency = 0.35,
            lightTransmission = 0.65,
            imageDistortion = 0.05,
            blocksVision = false
        )
    }
}

data class CollisionProperties(
    val collisionEnabled: Boolean = true,
    val traversable: Boolean = false,
    val movable: Boolean = false,
    val destructible: Boolean = false
) {
    init {
        require(!collisionEnabled || !traversable) {
            "An object cannot simultaneously block movement and be traversable."
        }
    }

    companion object {
        val SOLID = CollisionProperties()
        val MOVABLE_SOLID = CollisionProperties(movable = true)
        val NON_BLOCKING = CollisionProperties(collisionEnabled = false, traversable = true)
    }
}

enum class WorldObjectShape {
    BOX,
    SPHERE,
    CYLINDER,
    PANEL
}

/** Dimensions are expressed in metres; width/depth/height describe the bounding box. */
data class WorldDimensions(
    val widthM: Double,
    val depthM: Double,
    val heightM: Double
) {
    init {
        require(widthM.isFinite() && widthM > 0.0)
        require(depthM.isFinite() && depthM > 0.0)
        require(heightM.isFinite() && heightM > 0.0)
    }

    fun volumeM3(shape: WorldObjectShape): Double = when (shape) {
        WorldObjectShape.BOX, WorldObjectShape.PANEL -> widthM * depthM * heightM
        WorldObjectShape.SPHERE -> {
            require(kotlin.math.abs(widthM - depthM) < 1e-9 &&
                kotlin.math.abs(widthM - heightM) < 1e-9) {
                "A sphere must have equal bounding-box dimensions."
            }
            val radius = widthM / 2.0
            4.0 / 3.0 * PI * radius * radius * radius
        }
        WorldObjectShape.CYLINDER -> {
            require(kotlin.math.abs(widthM - depthM) < 1e-9) {
                "A cylinder must have a circular cross-section."
            }
            PI * (widthM / 2.0) * (depthM / 2.0) * heightM
        }
    }
}

/**
 * Properties attached to a concrete object instance or preset.
 * Mass is derived from material density and geometric volume unless a later
 * object-specific mass override is introduced by the editor schema.
 */
data class WorldObjectProperties(
    val material: WorldMaterial,
    val shape: WorldObjectShape,
    val dimensions: WorldDimensions,
    val temperatureCelsius: Double = 20.0,
    val colorArgb: Long = material.defaultColorArgb,
    val optics: OpticalProperties = material.defaultOptics,
    val collision: CollisionProperties = CollisionProperties.SOLID
) {
    init {
        require(temperatureCelsius.isFinite())
        require(colorArgb in 0L..0xffffffffL)
    }

    val volumeM3: Double get() = dimensions.volumeM3(shape)
    val massKg: Double get() = material.densityKgPerM3 * volumeM3
    val weightNewtons: Double get() = massKg * 9.80665
}

/** Immutable reusable preset. Instances receive their own object ID and position. */
data class WorldObjectPreset(
    val id: String,
    val displayName: String,
    val properties: WorldObjectProperties
) {
    init {
        require(id.isNotBlank() && displayName.isNotBlank())
    }
}

```


---

## FILE: app/src/main/java/org/nexus/developmental/agent/ContactTemperatureSensor.kt

Source Git blob SHA-1: `8a8f0f7082484d1f8b2b0b077dae99e947a4194b`

```kotlin
package org.nexus.developmental.agent

/**
 * A contact-only temperature observation. It carries provenance so the agent
 * can associate a reading with the object and contact event without receiving
 * the object's hidden material constants.
 */
data class ContactTemperatureReading(
    val objectId: String,
    val contactTick: Long,
    val measuredTick: Long,
    val temperatureCelsius: Double,
    val maximumAbsoluteErrorCelsius: Double,
    val wasRangeClipped: Boolean
)

data class ContactTemperatureSensorConfig(
    val minimumCelsius: Double = -40.0,
    val maximumCelsius: Double = 125.0,
    val maximumAbsoluteErrorCelsius: Double = 1.0,
    val delayTicks: Long = 1L
) {
    init {
        require(minimumCelsius.isFinite() && maximumCelsius.isFinite())
        require(minimumCelsius < maximumCelsius)
        require(maximumAbsoluteErrorCelsius.isFinite() && maximumAbsoluteErrorCelsius >= 0.0)
        require(delayTicks >= 0L)
    }
}

/**
 * Discrete contact-temperature sensor model.
 *
 * The world supplies the actual surface temperature only to this sensor
 * boundary. The agent receives a delayed, bounded, noisy reading. Noise is an
 * explicit input so experiments can provide seeded/replayable noise instead
 * of relying on unrecorded randomness.
 */
class ContactTemperatureSensor(
    val config: ContactTemperatureSensorConfig = ContactTemperatureSensorConfig()
) {
    private data class PendingSample(
        val objectId: String,
        val contactTick: Long,
        val dueTick: Long,
        val trueSurfaceTemperatureCelsius: Double,
        val noiseCelsius: Double
    )

    private val pending = ArrayDeque<PendingSample>()
    private var lastContactTick: Long = -1L

    @Synchronized
    fun registerContact(
        objectId: String,
        surfaceTemperatureCelsius: Double,
        tick: Long,
        noiseCelsius: Double = 0.0
    ) {
        require(objectId.isNotBlank())
        require(surfaceTemperatureCelsius.isFinite())
        require(tick >= 0L && tick >= lastContactTick)
        require(noiseCelsius.isFinite())
        require(kotlin.math.abs(noiseCelsius) <= config.maximumAbsoluteErrorCelsius)

        pending.addLast(
            PendingSample(
                objectId = objectId,
                contactTick = tick,
                dueTick = tick + config.delayTicks,
                trueSurfaceTemperatureCelsius = surfaceTemperatureCelsius,
                noiseCelsius = noiseCelsius
            )
        )
        lastContactTick = tick
    }

    /** Returns all readings whose sensor delay has elapsed, in contact order. */
    @Synchronized
    fun poll(tick: Long): List<ContactTemperatureReading> {
        require(tick >= 0L)
        val readings = mutableListOf<ContactTemperatureReading>()
        while (pending.isNotEmpty() && pending.first().dueTick <= tick) {
            val sample = pending.removeFirst()
            val raw = sample.trueSurfaceTemperatureCelsius + sample.noiseCelsius
            val measured = raw.coerceIn(config.minimumCelsius, config.maximumCelsius)
            readings += ContactTemperatureReading(
                objectId = sample.objectId,
                contactTick = sample.contactTick,
                measuredTick = tick,
                temperatureCelsius = measured,
                maximumAbsoluteErrorCelsius = config.maximumAbsoluteErrorCelsius,
                wasRangeClipped = measured != raw
            )
        }
        return readings
    }

    @Synchronized
    fun pendingSampleCount(): Int = pending.size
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
