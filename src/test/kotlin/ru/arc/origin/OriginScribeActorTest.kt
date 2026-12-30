package ru.arc.origin

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.PacketEventsAPI
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.npc.NPCRegistry
import net.citizensnpcs.trait.CommandTrait
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Interaction
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.entity.Villager
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.ServicePriority
import org.bukkit.util.BoundingBox
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.origin.api.ArcOriginNpcHolograms
import ru.arc.origin.scene.OriginAmbientScenesModule
import ru.arc.paper.api.ArcVisualPacketBudget
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.function.Consumer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginScribeActorTest {
    private val home = JobPoint(43.9, 71.0, -37.89)

    @Test
    fun `native scale and handedness survive a full turn and the same profile follows the gaze`() {
        val skin: () -> ItemStack = { error("the pose must not resolve or fetch a skin") }
        for (npc in listOf(399, 402)) for (angle in -180..180 step 15) {
            val yaw = Math.toRadians(angle.toDouble())
            val pose = ScribePose(home, angle.toDouble(), home.offset(-sin(yaw), 1.65, cos(yaw)))
            val parts = scribeActorFrame(npc, pose, skin)
            assertEquals(parts.size, parts.map { it.key }.distinct().size)
            assertTrue(parts.size <= 32)
            val head = parts.single { it.material == Material.PLAYER_HEAD }
            assertSame(skin, head.item)
            assertTrue(head.fixed)
            assertEquals(1.0, head.width)
            assertEquals(home.y + 1.656, head.at.y, .001)
            val face = head.rotation().transform(Vector3f(.0f, .0f, 1f))
            assertEquals(-sin(yaw), face.x.toDouble(), .001)
            assertEquals(cos(yaw), face.z.toDouble(), .001)
            val right = parts.single { it.key == "right-hand" }.at
            assertTrue(right.near(home.offset(-cos(yaw) * .356, .812, -sin(yaw) * .356), .034))
            assertEquals(npc == 399, parts.any { it.key == "beard" })
            assertEquals(npc == 402, parts.any { it.key == "apron" })
            assertEquals(parts, scribeActorFrame(npc, pose.copy(
                left = scribeRestHand(pose, false), right = scribeRestHand(pose, true),
            ), skin))
        }
    }

    @Test
    fun `crossing the vertical arm axis or looking past the back never flips the cuffs or head`() {
        val frames = (-30..30).map { tick ->
            val x = tick * .004
            val pose = ScribePose(home, 180.0, home.offset(x, 1.65, 1.0), home.offset(.357, .69, x))
            scribeActorFrame(399, pose).associateBy { it.key }
        }
        for ((a, b) in frames.zipWithNext()) {
            for (part in listOf("head", "right-sleeve", "right-cuff", "right-forearm")) {
                assertTrue(abs(a.getValue(part).rotation().dot(b.getValue(part).rotation())) > .999f, part)
            }
        }
    }

    @Test
    fun `articulated sleeves meet forearms and both grips through crouch and stride`() {
        for (tick in 0..40) {
            val step = tick * PI / 20
            val right = home.offset(.264, 1.11 + .16 * sin(step), -.603)
            val left = home.offset(-.413, .827, -.352)
            val pose = ScribePose(home, 180.0, right, right, left, .52, .22, step)
            val parts = scribeActorFrame(402, pose).associateBy { it.key }
            fun end(part: JobPart, fraction: Double): JobPoint {
                val v = part.rotation().transform(Vector3f(.0f, (part.height * fraction).toFloat(), .0f))
                return part.at.offset(v.x.toDouble(), v.y.toDouble(), v.z.toDouble())
            }
            for ((side, grip) in listOf("right" to right, "left" to left)) {
                assertEquals(grip, parts.getValue("$side-hand").at)
                val sleeve = parts.getValue("$side-sleeve")
                val forearm = parts.getValue("$side-forearm")
                assertTrue(end(sleeve, -.5).near(end(forearm, .5), .093))
                assertTrue(end(forearm, -.5).near(grip, .07))
                val boot = parts.getValue("$side-boot")
                assertTrue(boot.at.y - boot.height / 2 >= home.y - 1e-8)
            }
            assertTrue(parts.values.filter { it.key.endsWith("-boot") }.any { it.at.y - it.height / 2 <= home.y + 1e-8 })
            assertTrue(parts.getValue("head").at.z < home.z - .28)
        }
    }

    @Test
    fun `a villager and every moving part exchange visibility together for each approaching viewer`() = villager(false)

    @Test
    fun `Chris keeps the service name while working with papers and on release`() = villager(false, Artisan.CHRIS)

    @Test
    fun `two jobs and idle share the same body and hitbox until both observers leave`() = villager(true)

    @Test
    fun `desk and bank models keep native tracking, names and the original click through shutdown`() {
        val previous = PacketEvents.getAPI()
        try {
            PacketEvents.setAPI(mockk<PacketEventsAPI<Any>>(relaxed = true))
            mockkConstructor(OriginScribeTracking::class)
            every { anyConstructed<OriginScribeTracking>().set(any(), any(), any()) } returns true
            every { anyConstructed<OriginScribeTracking>().admitted(any()) } returns true
            every { anyConstructed<OriginScribeTracking>().selected(any()) } returns true
            mockkObject(OriginAmbientScenesModule)
            every { OriginAmbientScenesModule.bankVisible(any(), any(), any()) } returns true
            every { OriginAmbientScenesModule.bankCue(any()) } returns null
            every { OriginAmbientScenesModule.bankWallGuest() } returns
                OriginBankWallGuest(home, home.offset(dx = .64), home.offset(dx = -2.0, dz = 1.0))
            val stage = BankStage(home, home, home, home.offset(dz = 1.0), home)
            for (guest in listOf(BankVisitor.PASSBOOK, BankVisitor.TICKET)) {
                every { OriginAmbientScenesModule.waitingCue(guest.actorId) } returns
                    BankCue(guest.cycle, "idle", 0, stage)
            }
            for (role in Artisan.entries.filter { it.greetsVisitors || it.bankActor }) villager(true, role)
        } finally {
            unmockkObject(OriginAmbientScenesModule)
            unmockkConstructor(OriginScribeTracking::class)
            PacketEvents.setAPI(previous)
        }
    }

    @Test
    fun `Doran accepts a new repair click after two ticks and cancellation does not consume it`() {
        mockkStatic(::openDoranRepair)
        try {
            every { openDoranRepair(any(), any()) } just Runs
            villager(true, Artisan.DORAN)
        } finally {
            unmockkStatic(::openDoranRepair)
        }
    }

    private fun villager(resident: Boolean, role: Artisan = Artisan.REMI) {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.loadSimplePlugin(ControlledArcOriginPlugin::class.java)
            val holograms = mockk<ArcOriginNpcHolograms>(relaxed = true)
            paper.server.servicesManager.register(ArcOriginNpcHolograms::class.java, holograms, plugin, ServicePriority.Normal)
            if (role.greetsVisitors || role.bankActor) {
                paper.createSimplePlugin("packetevents")
                paper.server.servicesManager.register(ArcVisualPacketBudget::class.java, mockk(relaxed = true),
                    plugin, ServicePriority.Normal)
            }
            val world = mockk<World>(relaxed = true)
            val registry = mockk<NPCRegistry>()
            val npc = mockk<NPC>()
            val source: LivingEntity = if (role.villager) mockk<Villager>(relaxed = true)
                else mockk<Player>(relaxed = true)
            val nearby = mockk<Player>(relaxed = true)
            val approaching = mockk<Player>(relaxed = true)
            val hit = mockk<Interaction>(relaxed = true)
            val displays = mockk<PaperPacketDisplays>(relaxed = true)
            var distance = 25.0
            var nearDistance = 3.0
            var draws = 0
            var admitted: ((Player) -> Boolean)? = null
            mockkStatic(::diningRegistry)
            mockkConstructor(OriginJobScene::class)
            val actor = OriginScribeActor(world, displays, 2, role.id, role.uuid, home)
            try {
                every { anyConstructed<OriginJobScene>().show(any()) } answers { draws++ }
                every { displays.createAudienceGroup(any()) } answers { admitted = firstArg(); mockk(relaxed = true) }
                every { diningRegistry() } returns registry
                every { registry.getById(any()) } returns null
                every { registry.getById(role.id) } returns npc
                every { source.equipment!!.itemInMainHand } returns ItemStack.empty()
                every { source.equipment!!.itemInOffHand } returns ItemStack.empty()
                if (source is Player) every { source.playerProfile.hasTextures() } returns true
                every { npc.id } returns role.id
                every { npc.uniqueId } returns role.uuid
                every { npc.isSpawned } returns true
                every { npc.entity } returns source
                every { npc.minecraftUniqueId } returns role.uuid
                every { source.uniqueId } returns role.uuid
                every { source.world } returns world
                every { source.isValid } returns true
                every { source.isVisibleByDefault } returns true
                every { source.location } answers { home.inWorld(world) }
                every { source.eyeLocation } answers { home.offset(dy = 1.62).inWorld(world) }
                every { world.name } returns GUILD_WORLD
                every { world.uid } returns UUID(7, 2)
                every { world.players } returns listOf(nearby, approaching)
                every { world.isChunkLoaded(any<Int>(), any()) } returns true
                every { world.spawn(any(), Interaction::class.java, any<Consumer<in Interaction>>()) } answers {
                    thirdArg<Consumer<in Interaction>>().accept(hit)
                    hit
                }
                every { hit.isValid } returns true
                every { hit.location } answers { home.inWorld(world) }
                every { hit.teleport(any<Location>()) } returns true
                for (viewer in listOf(nearby, approaching)) {
                    every { viewer.world } returns world
                    if (source is Player) every { viewer.canSee(source) } returns true
                    else every { viewer.canSee(source) } returns true
                    every { viewer.isOnline } returns true
                }
                every { nearby.location } answers { home.offset(dz = nearDistance).inWorld(world) }
                every { approaching.location } answers { home.offset(dx = distance).inWorld(world) }
                if (resident) {
                    OriginScribeCast(displays, LifecycleTaskScope(TestTaskScheduler())).use scene@ { cast ->
                        val both = listOf(nearby, approaching)
                        cast.tick(world, both)
                        val original = checkNotNull(OriginScribeCast.active[role.id])
                        val group = original.group()
                        if (role == Artisan.NINA) {
                            assertEquals(2, draws, "The same mount paints the cashier and the silent spectator")
                            verify(exactly = 1) { world.spawn(any(), Interaction::class.java, any<Consumer<in Interaction>>()) }
                        }
                        if (role == Artisan.GUIDE) {
                            verify { hit.interactionWidth = 1.095f }
                            verify(atLeast = 2) { hit.interactionHeight = match { it in 2.74f..2.89f } }
                        }
                        assertTrue(admitted!!(nearby))
                        assertFalse(admitted!!(approaching))
                        if (role == Artisan.DORAN) {
                            assertTrue(actor.start())
                            verify(exactly = 1) { holograms.setNameHiddenTemporarily(role.id, "origin-scribe-${role.id}", true) }
                            every { nearby.canSee(hit) } returns true
                            every { nearby.getAttribute(any()) } returns null
                            every { nearby.eyeLocation } answers {
                                home.offset(dy = 1.32, dz = 2.0).inWorld(world).apply { yaw = 180f }
                            }
                            every { hit.boundingBox } returns BoundingBox(home.x - .36, home.y, home.z - .36,
                                home.x + .36, home.y + 1.86, home.z + .36)
                            every { world.rayTraceBlocks(any(), any(), any(), any(), any()) } returns null
                            var count = 0
                            paper.server.pluginManager.registerEvents(object : Listener {
                                @EventHandler fun talk(event: NPCRightClickEvent) {
                                    assertSame(npc, event.npc)
                                    actor.close()
                                    if (++count == 4) event.isCancelled = true
                                }
                            }, plugin)
                            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                                every { nearby.gameMode } returns mode
                                paper.callEvent(PlayerInteractEntityEvent(nearby, hit, EquipmentSlot.OFF_HAND))
                                paper.callEvent(PlayerInteractEntityEvent(nearby, hit, EquipmentSlot.HAND))
                                if (mode == GameMode.SURVIVAL) {
                                    verify(exactly = 1) { holograms.setNameHiddenTemporarily(role.id, "origin-scribe-${role.id}", false) }
                                    verify(exactly = 1) { openDoranRepair(nearby, npc) }
                                    paper.callEvent(PlayerInteractEntityEvent(nearby, hit, EquipmentSlot.HAND))
                                    verify(exactly = 1) { openDoranRepair(nearby, npc) }
                                    paper.performTicks(1)
                                    paper.callEvent(PlayerInteractEntityEvent(nearby, hit, EquipmentSlot.HAND))
                                    verify(exactly = 1) { openDoranRepair(nearby, npc) }
                                    paper.performTicks(1)
                                    paper.callEvent(PlayerInteractEntityEvent(nearby, hit, EquipmentSlot.HAND))
                                    verify(exactly = 1) { openDoranRepair(nearby, npc) }
                                    assertTrue(actor.start())
                                }
                            }
                            assertEquals(5, count)
                            verify(exactly = 2) { openDoranRepair(nearby, npc) }
                            verify(exactly = 0) { npc.getTraitNullable(CommandTrait::class.java) }
                            return@scene
                        }
                        if (role.greetsVisitors || role.bankActor) {
                            if (role == Artisan.GRIGORY || role == Artisan.MATEO) {
                                assertTrue(actor.start())
                                assertTrue(actor.show(ScribePose(home, 45.0, home.offset(dy = 1.0, dz = .7))))
                                actor.close()
                            }
                            var sneaking = false
                            var tracked = true
                            every { source.isTrackedBy(nearby) } answers { tracked }
                            every { nearby.isSneaking } answers { sneaking }
                            every { nearby.canSee(hit) } returns true
                            every { nearby.getAttribute(any()) } returns null
                            every { nearby.eyeLocation } answers {
                                home.offset(dy = 1.32, dz = 2.0).inWorld(world).apply { yaw = 180f }
                            }
                            every { hit.boundingBox } returns BoundingBox(home.x - .36, home.y, home.z - .36,
                                home.x + .36, home.y + 1.86, home.z + .36)
                            every { world.rayTraceBlocks(any(), any(), any(), any(), any()) } returns null
                            val commands = mockk<CommandTrait>(relaxed = true)
                            every { npc.getTraitNullable(CommandTrait::class.java) } returns commands
                            val clicks = mutableListOf<Boolean>()
                            paper.server.pluginManager.registerEvents(object : Listener {
                                @EventHandler fun order(event: NPCRightClickEvent) {
                                    assertSame(npc, event.npc)
                                    clicks += event.clicker.isSneaking
                                    if (event.clicker.isSneaking) event.isCancelled = true
                                }
                            }, plugin)
                            fun click() = paper.callEvent(PlayerInteractEntityEvent(nearby, hit, EquipmentSlot.HAND))
                            val speech = if (role == Artisan.GUIDE) {
                                every { OriginAmbientScenesModule.busy(role.id) } returns false
                                every { nearby.gameMode } returns GameMode.SURVIVAL
                                every { nearby.hasLineOfSight(source) } returns true
                                val parts = List(2) { mockk<PacketTextDisplay>(relaxed = true) }
                                every { displays.spawnText(any(), any()) } returnsMany parts
                                cast.tick(world, both)
                                verify(exactly = 2) { displays.spawnText(any(), any()) }
                                parts
                            } else emptyList()
                            click()
                            for (part in speech) verify(exactly = 1) { part.remove() }
                            sneaking = true
                            click()
                            tracked = false
                            click()
                            if (role == Artisan.ZINAIDA || role == Artisan.TAISIYA) {
                                tracked = true
                                sneaking = false
                                every { OriginAmbientScenesModule.waitingCue(role.id) } returns null
                                cast.tick(world, both)
                                verify(exactly = 1) { nearby.hideEntity(plugin, hit) }
                                // Even a stale click packet cannot reach a customer who has left.
                                click()
                            }
                            assertEquals(listOf(false, true), clicks)
                            verify(exactly = 1) { commands.dispatch(nearby, CommandTrait.Hand.RIGHT) }
                            cast.greetings = DeskGreetingSettings(enabled = false)
                            cast.tick(world, both)
                            assertEquals(role == Artisan.MATEO || role.bankActor, role.id in OriginScribeCast.active)
                            cast.close()
                            assertNull(OriginScribeCast.active[role.id])
                            verify(exactly = 1) {
                                anyConstructed<OriginScribeTracking>().set(nearby, source, true)
                                anyConstructed<OriginScribeTracking>().set(nearby, source, false)
                                nearby.showEntity(plugin, hit)
                                hit.remove()
                                group.close()
                            }
                            verify(exactly = 0) {
                                nearby.hideEntity(plugin, source)
                                nearby.showEntity(plugin, source)
                                source.isInvisible = any()
                                holograms.setNameHiddenTemporarily(role.id, any(), any())
                            }
                            return@scene
                        }
                        distance = 23.9
                        cast.tick(world, both)
                        assertTrue(admitted!!(approaching))
                        for (action in 0..1) {
                            assertTrue(actor.start())
                            assertSame(group, actor.audienceAt!!(home))
                            assertTrue(actor.show(ScribePose(home, 45.0, home.offset(dy = 1.0, dz = .7))))
                            actor.close()
                            distance = 25.0
                            repeat(6) { cast.tick(world, both) }
                            val count = draws
                            repeat(6) { cast.tick(world, both) }
                            assertEquals(count, draws, "standing still must not rebuild any part")
                            assertSame(original, OriginScribeCast.active[role.id])
                            assertTrue(admitted!!(approaching))
                            verify(exactly = 0) {
                                nearby.showEntity(plugin, source)
                                approaching.showEntity(plugin, source)
                                hit.remove()
                                group.close()
                            }
                        }
                        verify(exactly = 1) {
                            world.spawn(any(), Interaction::class.java, any<Consumer<in Interaction>>())
                            nearby.hideEntity(plugin, source)
                            nearby.showEntity(plugin, hit)
                            approaching.hideEntity(plugin, source)
                        }
                        distance = 28.1
                        cast.tick(world, both)
                        assertFalse(admitted!!(approaching))
                        assertTrue(admitted!!(nearby))
                        nearDistance = 29.0
                        cast.tick(world, both)
                        assertNull(OriginScribeCast.active[role.id])
                        verify(exactly = 1) {
                            nearby.showEntity(plugin, source)
                            approaching.showEntity(plugin, source)
                            hit.remove()
                            group.close()
                        }
                    }
                    return@use
                }
                assertTrue(actor.start())
                val audience = requireNotNull(actor.audienceAt)
                val group = audience(home)
                assertSame(group, audience(home.offset(dx = 1.4)))
                assertTrue(admitted!!(nearby))
                assertFalse(admitted!!(approaching))
                verify(exactly = 0) { approaching.hideEntity(plugin, source) }
                distance = 23.9
                assertTrue(actor.show(ScribePose(home, 0.0, home.offset(dz = 1.0))))
                assertTrue(admitted!!(approaching))
                verify(exactly = 1) { approaching.hideEntity(plugin, source) }
                distance = 24.1
                assertTrue(actor.show(ScribePose(home, 0.0, home.offset(dz = 1.0))))
                assertFalse(admitted!!(approaching))
                actor.close()
                verify(exactly = 0) { holograms.setNameHiddenTemporarily(role.id, any(), any()) }
                verify(exactly = 1) {
                    approaching.showEntity(plugin, source)
                    nearby.showEntity(plugin, source)
                    hit.remove()
                    group.close()
                }
            } finally {
                actor.close()
                unmockkConstructor(OriginJobScene::class)
                unmockkStatic(::diningRegistry)
            }
        }
    }

    @Test
    fun `only the exact visible citizen lends a target and losing it releases the original viewer and desk`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.loadSimplePlugin(ControlledArcOriginPlugin::class.java)
            val holograms = mockk<ArcOriginNpcHolograms>(relaxed = true)
            paper.server.servicesManager.register(ArcOriginNpcHolograms::class.java, holograms, plugin, ServicePriority.Normal)
            val registry = mockk<NPCRegistry>()
            val npc = mockk<NPC>()
            val world = mockk<World>(relaxed = true)
            val source = mockk<Player>(relaxed = true)
            val viewer = mockk<Player>(relaxed = true)
            val hit = mockk<Interaction>(relaxed = true)
            val master = OriginMaster.IRIS
            val desk = OriginJobDeskListener(OriginSideJobRewardPolicy(), 1, null, LifecycleTaskScope(TestTaskScheduler()))
            val work = JobPoint(42.13, 71.0, -37.04)
            var at = home.inWorld(world)
            val commands = mockk<CommandTrait>(relaxed = true)
            mockkStatic(::diningRegistry)
            mockkConstructor(OriginJobScene::class)
            val actor = OriginScribeActor(world, mockk(relaxed = true), 2, master.npcId, master.uuid, home)
            try {
                every { anyConstructed<OriginJobScene>().show(any()) } just Runs
                every { diningRegistry() } returns registry
                every { registry.getById(master.npcId) } returns npc
                every { npc.id } returns master.npcId
                every { npc.uniqueId } returns master.uuid
                every { npc.isSpawned } returns true
                every { npc.entity } returns source
                every { npc.getTraitNullable(CommandTrait::class.java) } returns commands
                every { npc.minecraftUniqueId } returns UUID.fromString("4cc8cb2a-9df2-2e14-bc3b-8f4894c96f0d")
                every { source.uniqueId } returns npc.minecraftUniqueId
                every { world.name } returns GUILD_WORLD
                every { world.uid } returns UUID(7, 1)
                every { world.players } returns listOf(viewer)
                every { world.isChunkLoaded(any<Int>(), any()) } returns true
                every { world.spawn(any(), Interaction::class.java, any<Consumer<in Interaction>>()) } answers {
                    thirdArg<Consumer<in Interaction>>().accept(hit)
                    hit
                }
                every { source.world } returns world
                every { source.isValid } returns true
                every { source.isVisibleByDefault } returns true
                every { source.location } answers { home.inWorld(world) }
                every { source.eyeLocation } answers { home.offset(dy = 1.62).inWorld(world) }
                every { source.playerProfile.hasTextures() } returns true
                every { viewer.world } returns world
                every { viewer.gameMode } returns GameMode.SURVIVAL
                every { viewer.isOnline } returns true
                every { viewer.location } answers { work.offset(dx = -4.4).inWorld(world) }
                every { viewer.canSee(source) } returns false
                every { hit.isValid } returns true
                every { hit.location } answers { at }
                every { hit.teleport(any<Location>()) } answers { at = firstArg(); true }
                every { hit.boundingBox } answers { BoundingBox(at.x - .36, at.y, at.z - .36, at.x + .36, at.y + 1.8, at.z + .36) }
                assertFalse(actor.start())
                verify(exactly = 0) { viewer.hideEntity(plugin, source) }
                every { viewer.canSee(source) } returns true
                assertFalse(desk.near(viewer, master, npc))
                assertTrue(actor.start())
                val late = mockk<Player>(relaxed = true)
                every { late.world } returns world
                every { late.canSee(source) } returns true
                every { late.isOnline } returns true
                paper.callEvent(PlayerChangedWorldEvent(late, mockk()))
                verify(exactly = 1) { late.hideEntity(plugin, source) }
                assertTrue(actor.show(ScribePose(work, 180.0, work.offset(.0, 1.6, -1.0))))
                assertTrue(desk.near(viewer, master, npc))
                assertNull(OriginScribeActor.irisFeet(mockk()))
                every { viewer.canSee(hit) } returns true
                every { viewer.eyeLocation } answers { work.offset(dy = 1.32, dz = 2.0).inWorld(world).apply { yaw = 180f } }
                every { viewer.getAttribute(any()) } returns null
                every { world.rayTraceBlocks(any(), any(), any(), any(), any()) } returns null
                paper.callEvent(PlayerInteractEntityEvent(viewer, hit, EquipmentSlot.OFF_HAND))
                paper.callEvent(PlayerInteractEntityEvent(viewer, hit, EquipmentSlot.HAND))
                paper.callEvent(PrePlayerAttackEntityEvent(viewer, hit, true))
                verify(exactly = 1) { commands.dispatch(viewer, CommandTrait.Hand.LEFT) }
                paper.server.pluginManager.registerEvents(object : Listener {
                    @EventHandler fun consume(event: NPCRightClickEvent) { event.isCancelled = true }
                }, plugin)
                paper.callEvent(PlayerInteractEntityEvent(viewer, hit, EquipmentSlot.HAND))
                verify(exactly = 1) { commands.dispatch(viewer, CommandTrait.Hand.RIGHT) }
                every { npc.uniqueId } returns UUID(1, 2)
                assertFalse(actor.show(ScribePose(home, .0, work)))
                actor.close()
                assertNull(OriginScribeActor.irisFeet(source))
                verify(exactly = 1) { hit.remove(); viewer.showEntity(plugin, source); late.showEntity(plugin, source) }
                verify(exactly = 0) { source.teleport(any<Location>()) }
                verify(exactly = 0) { holograms.setNameHiddenTemporarily(master.npcId, any(), any()) }
                every { npc.uniqueId } returns master.uuid
                assertFalse(desk.near(viewer, master, npc))
                assertTrue(actor.start())
                actor.close()
                verify(exactly = 2) { viewer.hideEntity(plugin, source); viewer.showEntity(plugin, source) }
                verify(exactly = 0) { holograms.setNameHiddenTemporarily(master.npcId, any(), any()) }
            } finally {
                actor.close()
                desk.close()
                unmockkConstructor(OriginJobScene::class)
                unmockkStatic(::diningRegistry)
            }
        }
    }
}
