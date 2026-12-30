package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.joml.Quaterniond
import org.joml.Vector3d
import ru.arc.origin.scene.OriginScenePoint
import java.io.File
import kotlin.math.PI

private val bankTestFeet = JobPoint(.0, .0, .0)
private val bankTestPose = ScribePose(bankTestFeet, .0, bankTestFeet.offset(dy = 1.65, dz = 2.0))
private val bankTestSkin: () -> ItemStack = { error("Baking a pose must not fetch or replace a Citizens skin") }

private fun wallSample() = OriginBankWallGuest(bankTestFeet, bankTestFeet.offset(dz = .64), bankTestFeet.offset(dx = -1.42, dz = .18))

private fun OriginBankModel.blocks(original: List<JobPart>) = original.filter {
    if (keys.isEmpty()) it.block && !it.key.startsWith("bank-") else it.key in keys
}

private fun props(turn: Double) = listOf(
    bankParcel(bankTestFeet, Math.toDegrees(turn)),
    buildList { bankPassbook(this, bankTestFeet, turn, turn * .37) },
    buildList { bankList(this, bankTestFeet, turn, turn * .52) },
    buildList { bankLedger(this, bankTestFeet, turn) },
)

private fun bankMeshes() = buildMap {
    fun bake(original: List<JobPart>, packed: List<JobPart>) {
        for (pivot in packed) {
            val model = pivot.item as? OriginBankModel ?: continue
            if (model.path !in this) put(model.path, OriginBankModelExport.mesh(pivot, model.blocks(original)))
        }
    }
    fun actor(id: Int, visitor: String?) {
        val raw = scribeActorFrame(id, bankTestPose, bankTestSkin, bankVisitor = visitor)
        bake(raw, OriginBankModels.actor(id, visitor, raw))
    }
    actor(Artisan.NINA.id, null)
    for (visitor in BankVisitor.entries) {
        actor(visitor.actorId, visitor.cycle)
        for (floor in listOf(.0, .0625)) {
            val frame = OriginBankModelExport.seat(visitor, floor)
            val raw = scribeActorFrame(visitor.actorId, frame.pose, bankTestSkin, bankVisitor = visitor.cycle)
            bake(raw + frame.parts, OriginBankModels.seated(visitor, frame, bankTestSkin))
        }
    }
    val wall = wallSample().frame(0)
    bake(wall, OriginBankModels.wall(wall))
    val bench = bankBenchParts(bankTestFeet, bankTestFeet.offset(dx = 2.0), .0)
    bake(bench, OriginBankModels.bench(bench))
    for (raw in props(.0)) bake(raw, OriginBankModels.held(raw))
}

/** Reapply the client's FIXED and element rotations, checking the directed local axes, not just the AABB. */
private fun Map<String, OriginBankModelExport.Mesh>.verify(raw: List<JobPart>, packed: List<JobPart>) {
    val accounted = mutableSetOf<String>()
    for (pivot in packed) {
        val model = pivot.item as? OriginBankModel
        if (model == null) {
            check(accounted.add(pivot.key))
            check(raw.single { it.key == pivot.key } == pivot) { pivot.key }
            continue
        }
        check(!pivot.block && pivot.material == Material.PAPER && pivot.worldLight && pivot.fixed)
        val mesh = getValue(model.path)
        val source = model.blocks(raw)
        if (model.keys.isNotEmpty()) check(source.map { it.key }.toSet() == model.keys)
        check(mesh.elements.size == source.size + if (model.path == "parcel") 6 else 0)
        val halfTurn = mesh.display.getValue("fixed").getValue("rotation")
        check(halfTurn == listOf(0, 180, 0))
        val orientation = Quaterniond(pivot.rotation()).normalize().rotateY(PI).rotateY(Math.toRadians(halfTurn[1].toDouble()))
        val scale = Vector3d(pivot.width, pivot.height, pivot.itemDepth)
        for ((i, original) in source.withIndex()) {
            check(accounted.add(original.key)) { "Duplicate surface ${original.key}" }
            val element = mesh.elements[i]
            val from = Vector3d(element.from.toDoubleArray())
            val to = Vector3d(element.to.toDoubleArray())
            val center = Vector3d(from).add(to).mul(.5)
            val rotation = Quaterniond()
            element.rotation?.let { r ->
                check(Vector3d(r.origin.toDoubleArray()).distance(center) < .000002)
                rotation.rotationZYX(Math.toRadians(r.z), Math.toRadians(r.y), Math.toRadians(r.x))
            }
            val point = orientation.transform(center.sub(8.0, 8.0, 8.0).mul(scale).div(16.0))
            check(pivot.at.offset(point.x, point.y, point.z).near(original.at, .000003)) {
                "${model.path} ${original.key} center $point"
            }
            val size = to.sub(from).div(16.0)
            val expected = Quaterniond(original.rotation()).normalize()
            val axes = listOf(Vector3d(1.0, .0, .0), Vector3d(.0, 1.0, .0), Vector3d(.0, .0, 1.0))
            for (axis in axes) {
                val actual = orientation.transform(rotation.transform(Vector3d(axis).mul(size)).mul(scale))
                val before = expected.transform(axis.mul(original.width, original.height, original.depth))
                // JobPart rounds three Euler angles to floats before constructing its quaternion.
                check(actual.distance(before) < .00001) { "${model.path} ${original.key} axis error ${actual.distance(before)}" }
            }
        }
    }
    check(accounted == raw.mapTo(mutableSetOf()) { it.key })
    check(packed.distinctBy { it.key }.size == packed.size)
}

class OriginBankModelTest : StringSpec({
    val meshes = bankMeshes()

    "the closed catalogue uses original block UVs and keeps one surface under the parcel ribbons" {
        meshes.size shouldBe 50
        for ((name, mesh) in meshes) {
            for ((i, element) in mesh.elements.withIndex()) {
                for (face in element.faces.values) {
                    check(mesh.textures.getValue(face.texture.removePrefix("#")).startsWith("minecraft:block/"))
                    if (name != "parcel" || i < 4) face.uv shouldBe listOf(.0, .0, 16.0, 16.0)
                    check(face.uv.all { it in .0..16.0 })
                }
            }
        }
        val bottom = meshes.getValue("parcel").elements.filter { "down" in it.faces && it.from[1] == 5.808 }
        check(bottom.size == 7)
        for ((i, a) in bottom.withIndex()) for (b in bottom.take(i)) {
            check(listOf(0, 2).any { d -> a.to[d] <= b.from[d] || b.to[d] <= a.from[d] })
        }
        val hay = meshes.getValue("farmer/head").elements.single { it.faces.getValue("up").texture == "#hay_block_top" }
        hay.faces.getValue("south").texture shouldBe "#hay_block_side"
        // ORIGIN_BANK_MODELS=/tmp/pack ./gradlew :test --tests ru.arc.origin.OriginBankModelTest --rerun-tasks
        System.getenv("ORIGIN_BANK_MODELS")?.let { root ->
            for ((path, mesh) in meshes) OriginBankModelExport.write(File(root), path, mesh)
        }
    }

    "all ten guests take two displays on both real seat heights and retain the original props and skins" {
        for (visitor in BankVisitor.entries) for (floor in listOf(78.0, 78.0625, 78.125)) {
            for (yaw in listOf(0f, 90f, -90f, 180f)) {
                val frame = OriginBankModelExport.seat(visitor, floor, yaw)
                val raw = scribeActorFrame(visitor.actorId, frame.pose, bankTestSkin, bankVisitor = visitor.cycle)
                val packed = OriginBankModels.seated(visitor, frame, bankTestSkin)
                if (floor != 78.125) packed.size shouldBe 2
                meshes.verify(raw + frame.parts, packed)
            }
        }
    }

    "the same display keys and suppliers survive the rise, walk, lean and grip gestures" {
        val turn = bankTestPose.copy(yaw = 123.6, lean = .21, stride = 1.2, strideWeight = .92,
            look = bankTestFeet.offset(.14, .96, .88), right = bankTestFeet.offset(-.50, 1.19, .28),
            left = bankTestFeet.offset(.10, 1.01, .40))
        for (visitor in BankVisitor.entries + null) {
            val id = visitor?.actorId ?: Artisan.NINA.id
            val frames = mutableListOf(bankTestPose, turn, turn.copy(yaw = -127.3, stride = 4.1, crouch = .137))
            if (visitor != null) {
                val seat = BankSeat(visitor, OriginScenePoint(.5, 78.0625, .5, 90f))
                val p = bankTestFeet
                val cue = BankCue(visitor.cycle, "idle", 0, BankStage(p, p, p, p, p))
                for (i in 0..20) frames += seat.frame(cue, i / 20.0).pose
            }
            var links: Map<String, (() -> ItemStack)?>? = null
            for (pose in frames) {
                val raw = scribeActorFrame(id, pose, bankTestSkin, bankVisitor = visitor?.cycle)
                val packed = OriginBankModels.actor(id, visitor?.cycle, raw)
                val next = packed.associate { it.key to it.item }
                if (links == null) links = next else check(next == links)
                check(packed.first { it.key == "head" }.at == scribeHead(pose).at)
                meshes.verify(raw, packed)
            }
        }
        val bystander = scribeActorFrame(399, turn)
        check(OriginBankModels.actor(399, "miner", bystander) === bystander)
    }

    "the wall guest keeps flat hands and a planted stagger, while the page and the book move separately" {
        val guest = wallSample()
        for (tick in 0..138 step 2) {
            val raw = guest.frame(tick)
            meshes.verify(raw, OriginBankModels.wall(raw))
        }
        for (angle in listOf(.0, .37, .82, 1.0, -1.35)) {
            for (raw in props(angle)) meshes.verify(raw, OriginBankModels.held(raw))
            val bench = bankBenchParts(bankTestFeet, bankTestFeet.offset(dx = 2.0), Math.toDegrees(angle))
            meshes.verify(bench, OriginBankModels.bench(bench))
        }
    }
})
