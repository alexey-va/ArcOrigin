# ArcOrigin

ArcOrigin is the standalone Paper plugin for RusCrafting's Origin worlds and content. It owns Origin gameplay while depending on ARC for host services and service registration.

The runtime and its Java API have independent immutable Maven coordinates. Read the version fields in [gradle.properties](gradle.properties).

- Runtime plugin `ru.ruscrafting:ArcOrigin` uses `pluginVersion`.
- Java API `ru.ruscrafting.arc:arc-origin-api` uses `originApiVersion`.

ARC shades the API once. ArcOrigin consumes it as `compileOnly`; add-ons should do the same and must not embed the API or shared provider implementations. Change `originApiVersion` before publishing a contract change. Runtime releases do not require an API version change.

Animated citizens require ARC to provide `arc-origin-api` 0.1.5. Use the host's
`ArcOriginViewerGlow` with a stable source for a personal NPC highlight. Keep the
original Citizens entity as the target even when a Display figure replaces it.
ArcOrigin binds the visible figure per viewer and releases it after restoring the
actor. Clear that source on shutdown so other active requests remain intact.

## Spawn plaza

The portal module reads optional `plaza-decor` settings from ARC's
`modules/origin-spawn.yml`. Only `rc_origin_spawn` receives the packet displays.
Enable `new-year.enabled` to show the `new-year.props` list. Each placement uses
an `item`, a FIXED model origin (`x`, `y`, `z`), `yaw` in degrees and
`scale`. Optional `scale-x` sets a cable span independently of its drop.
Use `scale-y` to change a tree's height and adjust its origin to keep its
foot on the ground. The module accepts up to 192 props. The path lantern,
wreath, stockings, bells and candy cane use native PAPER item models under
`arc_frost`. Other placements continue to use their ItemsAdder item IDs.

Fir trees have a 36-block tracking radius and native client culling bounds.
Their FIXED origin stays unchanged. Keep new meshes within a one-block
horizontal radius around the pivot and model Y 0–32 before scaling.

Enable `new-year.santa.enabled` with one `arc_frost:ded_moroz` placement
(the existing item ID for Santa) and one nearby `arc_frost:presents` marked
`daily-gift: true`. The animated model greets visible visitors. Right-clicking
the parcels awards three gingerbread cookies once per Moscow calendar day.
The label is personal. A full inventory leaves the gift available. The claim
date is stored in the player's persistent data on Spawn.

`new-year.atmosphere.enabled` sets a fixed per-player `time` in ticks.
With `snowfall: true`, the server sends the native snowy plains biome for
nearby chunks already sent to that player, then enables personal downfall.
Minecraft draws the snow and tests the roof. Custom clocks and clear weather
are respected. A reload restores the real loaded palettes and releases owned
weather and time. No world biome, global weather or game rule changes.

`new-year.ground-snow` sculpts vanilla drifts along surveyed outdoor verges.
In `origin-winter-snow.txt`, rows are inclusive `x1 x2 y z layers` runs.
Banks rise to eight layers. Surveyed walking lanes stay clear or have one
non-colliding layer. If a lawn's recorded surface is one or two
blocks too high, the controller checks each intervening block for air. It
skips covered ground and larger discrepancies without altering the map's
height data. A chunk journal records the exact depth installed in empty air
and any snowy grass sides changed by the module. Only unchanged drifts and
the grass beneath them are protected from fading. Older journals are read
as one layer. The controller processes at most four chunks and 256 cells per
tick and releases unchanged layers at shutdown or saving unload. It prepares
each chunk on its first load. After an unload, a clean chunk waits until Paper
sends it to a player before the controller installs snow again.
Use a journal-aware build when disabling winter after an unclean shutdown.

Façade lighting has its own switch, `plaza-decor.facade-lighting.enabled`.
Each entry under `groups` is a building name and a list of integer
`[x, y, z, level]` rows. The list is limited to 1,024 unique positions across
the plaza and 256 per chunk. Use levels 1–15. The lights use the public winter clock while it
is fixed, then follow world time from 12000 inclusive to 23500 exclusive.
An individual player's custom clock cannot change the light for other viewers.

Only loaded chunks in `rc_origin_spawn` receive invisible `LIGHT` blocks.
The controller borrows ordinary air, journals its positions and levels in
chunk data and releases unchanged dry lights at dawn, on a normal saving
unload or at shutdown. A later load reconciles any interrupted changes.
Existing light sources, water and construction are left alone. To retire
the feature, disable it and load its chunks on a build that supports the
journal before reverting to an older version.

`new-biomes-repair` has its own `enabled` switch and a single placement.
Its caption fits the repair screen model. It is shown only while the
`survival` entrance is disabled and the screen is beside its anchor.
Reopening the portal removes both the screen and caption on reload.
This screen and the seasonal displays leave the portal routes intact.

Bran's training cycle uses the exercise dummy when the station is free.
A player approach, a trainer interaction or an active exercise takes priority.
Practice moves the sword and plays a contact effect without dealing damage,
changing the dummy's health or recording an exercise hit. The smiths align
their mace handles to the hand and their striking faces to the forge target.

At the forge, click the worker during the wind-up. The work stops at the
current position, including any partner's shared props. Doran's display
opens the same repair task as a direct click on his Citizens NPC. His native
hammer stays stowed on the idle display. A worker can walk back after the
last nearby visitor closes the menu. A new customer can interrupt the next
job immediately. Bran only travels to demonstrate when someone is close
enough to see the drill.

Savva rests on a temporary spruce stump by the yard. The seat releases
before his ore delivery and clears the private cart when a player takes
the job. His home, the seat top and the space beside the cart are configured
together in the forge section of `modules/origin-scenes.yml`.

### Snowballs and snowmen

In `rc_origin_spawn`, click a managed drift with either mouse button to pick
up snow. Aim elsewhere to throw, or scoop again. On the fourth scoop a
ball starts rolling directly ahead of you. Walk forward, sidestep, back up
or turn in place. The centre follows your horizontal view immediately,
even through walls and corners. Each block of walking adds 0.06 to its
diameter, from 0.70 to 8.00 blocks. Turning the camera gives no growth.
Left-click for a one-block push. After release the ball can roll off
a ledge under its own momentum. A failed landing keeps the last foothold.

A short title confirms attachment. Only the owner sees the placement
outline. A mint ring marks the resulting position on the ground or the
next tier. A red cross means the target cannot accept the ball. Right-click
once to place. A miss or obstruction keeps it rolling with you. Right-click
the placed ball to resume at its current size. Switching slots releases a
loose ball within reach and frees normal interaction. Placement still
requires an unobstructed target with room for the whole ball. Only one
ball follows you at a time.

Even a small ball can be parked on the ground. Both balls need a diameter
of at least 1.00 block to stack. Aim at your own base and right-click to
add the next tier. Before attaching decorations, right-click bare snow away
from the markers to roll the top ball again. The third tier unlocks the
decorations. Every ball keeps its own diameter, so the head can be larger
than the base. A very small upper tier sits slightly towards the builder
so it remains visible from the street.

Bring one carrot, two stone blocks and two sticks. Hold the material and
click a highlighted spot for each piece. Anyone can help. Add red wool on
top for a hat and at the neck for a scarf, one block each. Ordinary play
uses only plain items. Creative consumes nothing and also accepts an empty
hand on the markers, with optional clothing available after the face and
arms. A snowball hit grows a finished figure in proportion, adding 0.045 to
the widest ball up to 9.50 blocks if the larger figure fits.

`OriginSnowGame` routes gestures and flights. `OriginSnowSculptures` owns the
public models and private targets. `OriginSnowSites` checks the placement
under the crosshair, `OriginSnowGround` checks the street and
`OriginSnowFigure` scales the attached parts. Snow is never mined. Leaving
clears all loose balls. Released balls expire after two minutes, bare stacks after
five minutes and decorated figures after 30 minutes without a new piece or
growth. A reload or restart clears the scenes. There can be three anchored
builds per player and 24 across Spawn. Each player can roll up to three
balls side by side. At capacity, builders can still bring one ball at a time
to finish an existing stack. Moving balls share the flight display budget.
Only a successful placement transfers a base to the static scenery. Check with
`./gradlew :test --tests 'ru.arc.origin.OriginSnow*Test' --tests ru.arc.origin.OriginWinterSnowTest`.

### Snow forts

Place one rolled ball on open ground. Look at it and left-click with any
shovel to turn it into a wall across your line of sight. A larger ball
produces a taller wall, 3 to 11 blocks wide. Place several walls end to end
or at right angles. Left-click your wall with the shovel to cut a firing
slit. Snowballs break the struck brick and unsupported sections fall.
Scoop snow from a drift, then right-click a gap to patch it or left-click
to fire through. Walls stop thrown snowballs, loose balls and paper planes.
Players may walk through them. There are no block changes or drops.
Up to nine walls per owner share the 24-site limit. A wall lasts five
minutes after the last edit and disappears when the builder leaves.

### Paper planes and chalk

In the Spawn inventory grid, use one plain sheet of paper for a plane or
combine bone meal with one of the 16 dyes for a reusable chalk stick.
The item models and translated labels come from the shared `arc_fair` pack.
Hold a plane in the main hand. Sneak and right-click to add a short note
to one sheet. Launch in the direction of your gaze with either button.
Aim at a plane and click with an empty hand to catch it in flight or pick
it up within 45 seconds of landing. One sheet moves from hand to flight
and back even in Creative. Up to three planes can be out per thrower,
and 32 across Spawn. Unclaimed planes disappear when the thrower leaves.

Hold either mouse button and trace a chalk line over the pavement, steps
or snow. Sneak to erase your marks. Nearby players see the drawing.
Rain washes away exposed marks over time. In dry weather they last up
to 20 minutes, with a rolling limit of 192 points per player and 512
across Spawn. All three activities use temporary displays.

## Build and verification

Use JDK 25. Unit tests use the shared Paper test kit. Redis integration tests run against disposable services and require Docker.

For the Paper 26.3 classpath, set `PAPER_TEST_INIT` to
`.github/actions/paper-tests/paper263.init.gradle` from the arc-core commit
pinned in [CI](.github/workflows/ci.yml). CI also runs
`./gradlew --init-script "$PAPER_TEST_INIT" integrationTest` on a disposable runner.

```bash
./gradlew --init-script "$PAPER_TEST_INIT" test
./gradlew shadowJar
./scripts/verify-shadow-jar.sh
```

CI runs the pinned `arc-core` consumer verifier, unit and integration tests, deterministic packaging, and JAR ownership checks. A green push or manual CI run on `main` publishes the runtime JAR/POM and API JAR, sources JAR, POM, and Gradle module metadata to the RusCrafting Maven repository. The publisher checks all immutable coordinates before upload and verifies public readback. There is no GitHub Release step.

If only the Maven upload or readback times out, rerun the failed `publish`
job. For seven days it can reuse the exact archive from the successful
verification job. The download checks its digest. An expired archive
requires a new build.

For composite development, set `arcCoreDir` to a local `arc-core` checkout. CI uses the release pinned in [arc-core-consumer.toml](arc-core-consumer.toml).

## Pillory on the Origin plaza

Enable `plugins/ARC/modules/origin-pillory.yml` only on Spawn with Origin Spawn enabled.
With `stocks-skeleton: true`, an empty stage shows a skeleton in the stocks.
It disappears while any of the three places is occupied. The separate
`winter-accessories` setting adds a cap to the skeleton and a scarf to Skoren.

ARC authenticates `/pillory` with
`arc.origin.pillory.admin` (op by default). Completion combines visible players
on Spawn, Survival and Parkour. The player's current backend confirms their
identity before placement. ProxyARC checks with Spawn before a server switch.
ArcOrigin reserves the destination for 20 seconds during a
transfer. If a teleport is refused during login, it retries once per second
while the bay remains safe and the original reservation is valid. The 1–60
minute sentence starts only after successful placement.
Disconnecting frees the place and freezes the remaining time and stains.
On return, the player resumes in the original place or another free one.
If all three are occupied, the timer stays paused until a place opens.
Placement is silent by default.
Add `--announce` to invite the network on first placement only. The prisoner
gets a private message and a countdown above the screen. The stage shows their
name in place of the usual nameplate and pauses PlayerParticles while seated.

Use `/pillory Player` to choose the place, public offence (1–64 characters)
and duration, or `/pillory stocks|cage|hanging|dunk|spin Player [minutes] [--announce] offence`.
Right-click a prisoner to move them to a free place, keeping their deadline,
reason, opener and stains. Use `/pillory list` for occupied places.
`/pillory release Player` also cancels a paused sentence.

The five fixtures share three places on the bank stage at Y=68. Each type may
run once at a time. The dunk tank prefers the middle and the spinning chair
prefers the left. If occupied, a free bay is used.
Install the `origin_pillory_platform` world scene in `rc_origin_spawn`
before using these anchors. The piles and exit stay at Y=67. The displays have a
48-block view range. ArcCore checks direction and line of sight for each
fixture, including the piles and the skeleton. Each observer sees the current
scene when returning. Auction pedestals, fair scenery and workshop models
share the same visibility policy, with reduced animation at a distance.
The thrower's nearby flight and the server hit clock keep their full cadence.
Either mouse button picks up a prop from a glowing pile.
Left-click to throw. Right-click also works when the client sends a use event,
except for the administrator's move action. A miss flies up to ten blocks or to
the first wall. Select the same pile again, change slots or wait 12 seconds to
clear the prop. The prop never enters inventory. Hitting the target beside the
dunk tank with a tomato tips the chair, splashes the
rider into the water and raises them back up. Visitors can hit each other near
the stage without losing health. Their stains last 30 seconds from the last hit.
Both tomatoes and manure can hit the animated Santa beside the stage.
He flinches on contact. Throwing does not claim the daily gift.
The held item, its flight and the burst share one display owner,
`arcorigin:pillory-flights`. It captures motion every tick independently of
the bank scenery, with the same four-millisecond time limit and global packet
limits. The local console and online players with `arc.origin.admin` can use
`/arcorigin admin` to see module readiness. Only the local console can run
`/arcorigin debug` to identify blocked modules, check the ticker and count launches, active shots and
landings including misses. These counts describe the simulation. Check
received positions on the client to measure actual motion.

Prisoners keep their stains on Spawn for 15 minutes after release, including
across reconnects. Only hits on prisoners reduce health and time.
A direct hit on the spinning chair's
rider also turns the seat through one complete revolution.
The player's name sits above a meter that fills in 12 manure hits.
Six tomato stains fit separately. Each hit removes one second and half a heart,
including hits at the stain limit. A hit never lowers health below half a heart.
Each actual loss of health triggers the vanilla red hurt flash for the prisoner
and nearby observers. Hits still show a floating word at the health floor.

For five seconds after a hit, the prisoner can left-click to throw the same
kind of prop back once. Right-click also works when the client sends a use
event. The latest hit replaces the previous opportunity. The throw aims at
the original thrower's position at release, within ten blocks and in clear
sight. Stepping aside avoids the stain. A return cannot hurt anyone.
During the same window, swap hands (default F) once to talk back in a local
speech bubble. An early reply waits until the hit word clears at tick 26.
Neither action needs an inventory item. The skeleton still answers manure
automatically. No reply is sent to chat.

Players can see stains on their own model in third person. The wearer sees
a brief spray at the edges of the screen on contact. When looking down,
only obstructing pieces are hidden from the wearer. Restoring a saved stain
does not replay the hit.

The optional `relic` position keeps the two piles and a reclining skeleton
beside the stage available even when all seats are empty. `relic-name` is
display text only. The prop occupies no bay and never resolves a player account.
Aim at its bones to make the skull move. It keeps the latest eight splats
until 30 seconds pass without another hit. When someone is within ten blocks,
the skeleton occasionally recites a passage from `relic-monologue`. Separate
lines with `|` (up to six per passage, 23 characters each). Each bubble shows
up to two lines for three seconds, or 2.3 seconds for a single line. An opening
`«…»` marks an excerpt from his ex's letter. Its attribution stays visible
through the closing bubble. His own words always start on a fresh bubble.
A hit takes priority and the interrupted bubble replays in full after ten quiet seconds.
Without `relic`, the last prisoner
leaving clears the piles, held props and flights.

## Spawn fair

Set `fair.enabled` in the same Spawn module. Use `fair.acts: [catapult, tavern]`
to run just those two scenes. An empty list parks all scenes. Older configs
without the list still load all six. Only enabled scenes read their anchors
(`x,y,z,yaw`). The goose uses the skeleton's `relic` position. The bank
and its punishments continue to work when the fair is off.

Aim `catapult` at `hay`. Old 10–17 block pitches keep their short arc.
For a 50–100 block crossing the six-second flight gains height before
passing the eaves and descends into the stack. Survey the whole curve,
both exits and the loaded chunks before moving either endpoint. At Spawn
the crossing runs from the meadow behind the inn over the square. The
96-block crossing rises 50 blocks above the line from release to impact.

* At the bank, hit the goose with a tomato while it carries the skull.
  Pick up the fallen skull and aim at a friend to pass it, or return it to
  the skeleton. The skeleton stays quiet while a prisoner is on display.
* Click a fish on either end of the log. When the bell rings, aim at your
  opponent and swing. Spectators can throw tomatoes from the front crate.
  Only a fish can knock a rider into the water.
* Sit in the bucket, then click again or press jump to fire yourself.
  A friend can still pull the red lever. The outhouse has a separate
  button for a second player.
* Take either ready mug from the tray. Walk to a table and use either
  mouse button to throw. A seated guest or passing waiter can intercept the
  flight. Players see their own foam cap in third person for ten seconds
  and a short cream-coloured splash at impact. Repeated hits refresh the
  same cap. Foam and a short reaction leave meals, health and service intact.
  Empty-handed clicks keep their ordinary dining actions. A miss hits the
  nearest solid surface or lands on the floor. Hit the innkeeper to make
  him throw back. Step aside after the release to dodge. Two guests breaking
  mugs within eight seconds can still start a broom chase in the courtyard.
* Chase the goblin and click to catch him. He borrows a visual copy of the
  player's head and imitates their movements.

Use either mouse button on the props, sneak to leave a ride, or change slots
to put down a held prop. The props do not replace inventory contents. The
scenes award no currency and do not assign or extend sentences.

## Enchantment hall

The Spawn override in `modules/origin-charms.yml` enables two independent
scenes. Upstairs, Kaspar (399) borrows the two south-facing lecterns below
the bookshelf. Moving either support or putting a real book on it stops
the scene. No blocks or inventories change. Downstairs, Iris (402) borrows
the public scribe desk only while both workstations are idle. The first
shift reservation returns it immediately, before asynchronous admission.
The scene can resume after the last worker leaves. Check both kinds of order,
cancellation during admission, and the last of two workers leaving.

A temporary, nonpersistent click target follows each animated figure.
The real Citizens actor stays at home. Clicks use the current ray,
Citizens events and the original command trait. Check both mouse buttons
during a gesture and again after cleanup. The Denizen reagent cycle
belongs to Oliver alone.

## Contract desks on Spawn

Mila (350), Arthur (367), Grigory (390) and Mateo (439) use the existing
packet display figures. Citizens still owns their names, positions, equipment
and interactions. ArcContracts chooses the direction of each visitor's speech
bubble independently. Turning a figure leaves that direction unchanged.

An idle clerk greets a visible arrival within seven blocks with a nod and
two waves of the free hand. A group shares one greeting. Standing beside the
counter does not trigger a loop. The guest must leave the outer radius
(8.5 blocks by default) and approach again after the cooldown. A job or a
scripted scene takes priority.

At his configured restaurant counter, Mateo faces east into the hall between
tasks. This resting pose is local to the figure. It also anchors the napkin,
saucer and shaker gestures. Moving Citizens and the bartender's pouring scene
keep their own headings.

The optional `contract-greetings` section of `plugins/ARC/modules/origin-spawn.yml`
defaults to `enabled: true`, `range: 7.0`, `duration-ticks: 46` and
`cooldown-ticks: 200`. Disabling it restores the three native clerks and
keeps Mateo's existing restaurant animations.

For a smoke test, walk west along the carpet from the restaurant entrance.
Check the wave with a clear view of the counter. Verify that a right-click
offers food delivery and that a sneaking right-click still opens waiter work.
Close both menus without accepting a shift or handing in an order.

## Seated guests and hand-held props

The four restaurant guests and seven bar guests keep their Citizens seats,
names and interactions. Each nearby viewer sees one animated figure per guest.
Outside the exit radius the native actor is visible again. Right-click the
waitstaff at both venues in Survival and Creative to check the ordinary menus.

Each arm and its props share a packet display pose group. The head and its
accessory share another. Watch a fork rise from the plate, a tankard tip at
the mouth and a napkin cross the face. The hand and held object must arrive
together even when a client receives two network reads several ticks apart.
Edgar and Doran share the same groups between the persistent body and the
temporary hammer. Check Jasper's cap and Edgar's glasses when they turn.

## Bank visitors on the second floor

At Nina's counter, watch one guest rise, argue, hand over a prop and return
to the bench. Look away during the walk, then turn back. The entire body
should resume at its current position. Nina must still open the bank once.
The paper tail follows the speaker's hat or head, with extra space for a
raised pick or sword. Nina's permanent name stays below her speech.

The bank samples active poses and speech every server tick at both ends of
the hall. Heads, speech and their tails move in world space with two ticks
of client interpolation. Watch the guest cross the old 12-block boundary
and walk more than two blocks without a jump or change of pace. Check the
short nods as well as a full turn. Other stations keep their two-tick clock.
Rigid details still share an item model. Knees, hands, props and turning
pages retain independent pivots. Only seated extras have a staggered arrival.

To regenerate the meshes from the pose tests, set `ORIGIN_BANK_MODELS` to an
empty output directory and run
`./gradlew :test --tests ru.arc.origin.OriginBankModelTest --rerun-tasks`.
Mirror the generated `assets/arc/{items,models/item}/blokbank` directories
under `plugins/ItemsAdder/contents/arc/resourcepack/arc` in both classic
trees. Verify all five client packs contain the generated files before
activating the plugin. Keep the pack available until the old plugin has
resumed if rolling back.

## Controlled NPC movement

Dining, ambient scenes and the furniture workshop share
`src/main/kotlin/ru/arc/npc/NpcRouteController.kt`; continuous path geometry is in
`NpcRouteMotion.kt`. ArcOrigin reads the existing host configuration through
`ArcOriginConfiguration.legacyDataPath()`: on Spawn these are still
`plugins/ARC/modules/origin-dining.yml`, `origin-scenes.yml` and
`origin-furniture-workshop.yml`, not an `ArcOrigin/modules` directory.

Routing uses eight-way A* with distance-weighted diagonal steps and the same
full-body swept collision check. `obstacle-clearance` (default 0.25 blocks) adds
a soft 25% cost near obstacles, preferring space for the body without closing
narrow passages. Ordered waypoints, forbidden cells, furniture obstacles and
per-profile surface/step limits remain authoritative. Each waypoint leg then
loses unnecessary bends only when the entire shortcut is clear. The configured
`path-shortcut-max-deviation` (default 1.0 block) bounds total shortcut and corner
departure from that leg's planned polyline; the corner budget is reserved first.
Both settings are read through the existing module reload lifecycle.
Shortcuts never skip between waypoint legs; transit-waypoint corners keep their
existing small rounding allowance, without a forced stop at each anchor.
Setting the departure budget to zero disables both path reshaping stages.
Short flat corners are
rounded only after checking the swept body against collision shapes and blocked
cells. `corner-smoothing-distance` bounds the approach; the existing
`corner-smoothing-lead` bounds departure from the original polyline. With the
usual 0.75 / 0.30 settings a quadratic corner departs by at most 0.1875 blocks.
Unsafe corners and height transitions stay sharp. Every physical movement step
is checked again; rejected steps stop instead of pushing into an obstacle.

The same swept-body checks apply to humans, horses and larger animals. Search
bounds constrain the path center; forbidden cells, adjacent furniture and native
collision shapes constrain the whole body. Consecutive transit legs share a path,
including group moves with the same ordered actors and route profile. Intermediate
waypoints do not stop the actors or apply an idle pose; a pickup, wait or other
scene action remains an explicit boundary.

One NPC rotation owner turns physical and rendered body/head together,
starting from the actual body yaw and following velocity with the per-tick yaw cap.
Stationary scene actions share that owner and tick budget with navigation, so
serving, gestures and cleanup cannot snap the body or double-turn during a handoff.
Final authored poses and workshop focus points are reached with the same bounded
turn before the scene advances; no endpoint snap is needed.
`heading-look-ahead-cells` is retained for configuration compatibility but no
longer drives a separate direction that can disagree with the moving body.
NPC step height is still restricted only during the route and restored afterward.
Focused verification: `./gradlew test --tests ru.arc.npc.NpcRouteControllerTest
--tests ru.arc.npc.NpcRouteMotionTest --tests ru.arc.npc.NpcRouteRotationTest`. Passing geometry tests does not establish
native-client visual acceptance.

## Player waiter work

`OriginWaiterGame` adds repeatable deliveries to the existing dining scene in
`modules/origin-dining.yml` (`waiter-game`). Right-click Remi at the brewery
(NPC 405) or sneak and right-click Mateo at the restaurant (NPC 439) to see
the shift offer. An ordinary right-click on Mateo opens food procurement.
Existing installations should set `waiter-game.venues.restaurant.sneak-only`
to `true`. Both bartenders use the same guarded Bukkit/Citizens interaction path.

The bartender reserves one existing guest through `OriginSceneCoordinator`.
Visit that guest to take the order, return to the same bartender after ten
seconds of kitchen preparation, collect the dish, then deliver it to that exact
guest. The order expires after 180 seconds. Personal glow and the action bar
identify the next actor; the native dialog exposes pickup and cancellation.
Ordinary dining, the configured menu, table ownership and ambient meal lifecycle
remain owned by `OriginDiningModule`. A failed serving display cannot trigger
payment.

`OriginWaiterProgress` owns the transient ordered handoffs and exact request ID.
`OriginWaiterCarry` mounts one shared, non-pickupable packet ItemDisplay to the
player and updates its body-relative pose, including crouching. It reuses each
dining dish's verified GROUND transform, scale and surface correction; it never
adds an inventory item. Cancellation, timeout, leaving the venue, teleport,
quit and module reload release the reservation, remove the prop and clear
personal glow. Pending callbacks are fenced by the lifecycle epoch and request.

`OriginSideJobRewards` owns one asynchronous Redis ledger at
`arc.origin-waiter-rewards.v1`. Each completed order durably consumes one slot
of the shared UTC-day quota and adds its frozen reward to the shift balance.
The configured defaults are 20 coins per order and 100 orders per UUID per UTC
day across all four jobs. Finishing, leaving, death or disconnect pays all
completed work in one transfer after the durable claim and recipient verification.
Settlement captures the player's online name or reads the saved name for that UUID
on a worker. If the economy cannot verify the account, the earnings remain available
for the next settlement attempt. Unfinished work is cancelled. There is no payout
cooldown. Idle time earns nothing.

The optional earnings/receipt fields preserve legacy receipts and unresolved
claims. Reload/startup recovers unclaimed balances; late earned-order writes
survive module closure and are also recovered at the next admission. Settlement
does not consume quota a second time, including across midnight. Unknown provider
outcomes retain the complete balance and block automatic replay; only a proven
pre-call failure can release the claim. A confirmed receipt requires the final
journal acknowledgement. The host reason is audit text, not a provider idempotency
key. There are no item rewards, XP or earning multipliers.

Focused verification covers both Villager entry routes, preserved trading,
duplicate clicks, exact recipient and kitchen, pickup timing, failed displays,
cleanup, late dialog replies, and durable payout failures:

```bash
./gradlew test --tests 'ru.arc.origin.OriginWaiter*Test' \
  --tests ru.arc.origin.OriginSideJobRewardsTest \
  --tests 'ru.arc.origin.OriginDining*Test' \
  --tests ru.arc.origin.scene.OriginSceneCoordinatorTest
```

Packet and model checks establish source behavior and geometry. They do not
establish native-client interaction, attachment motion or visual acceptance.

## Mount-yard and forge work

`OriginOddJobsModule` owns the shifts configured in `modules/origin-odd-jobs.yml`.
Right-click Senya (440), Edgar (349), Savva (351) or Luka (354) to start.
The employer assigns the next order automatically. Victor (365) retains the
auction entry; his retired paid-work route is not re-enabled.

Edgar rotates forging, cart transport and engraving without consecutive craft
families. Every smithing order starts with a separate request-bound stock item,
including repairs and matching horseshoes. Finished work returns to the
original employer. The cart route loads three baskets, requires player movement
to push the cart, unloads into the stock chest, then returns the empty cart.
Engraving progressively cuts the assigned word into a plate. Savva and Luka
also retain their specialist shifts.

Stable work takes an empty bucket from supplies, fills it at the actual water
cauldron and lets the selected animal drink. Hay remains inside Buran's stall
while he approaches and eats. Grooming and preparation orders first lead Wind
to the cross-tie station. The worker attaches two visible ropes to separate
highlighted wall fittings before brushing or saddling. Both ropes must be
removed before Wind can be escorted to Senya for handoff; grooming-only orders
retain their shorter care step without a saddle.
The existing mount-care boost and Bran's training challenge remain separate
activities with their existing rewards.

Scene anchors and actual workstation surfaces come from `origin-scenes.yml`.
Work reserves the required actors through the ambient scene coordinator, so
background scenes cannot reclaim an active work surface or animal. Packet
props, temporary supplies and guidance are fenced by player and request token.
Stable movement uses the existing collision-checked NPC route controller;
cleanup restores native animal equipment and holds the lease during the bounded
return route. Cancellation, expiry, departure and reload invalidate late callbacks.

All side jobs share the cashier described above. Existing receipts and
pending claims continue to count; adding a worksite does not reset the quota.
The default pooled cap is 2,000 coins per UUID per UTC day, reset at 03:00 Moscow
time; it is not a rolling 24-hour or network-wide limit. While working, the HUD
and employer dialog show earned money; only the final receipt says it was received.

Focused verification includes `OriginOddJob*Test`, `OriginWorkShiftTest` and
`OriginSideJob*Test`. Unit tests and offline geometry previews do not
establish native-client gameplay, rendered motion or an observed live payout.
## Daily quest integration

When ArcRanks is enabled, completed side-job orders (waiter, forge, mountyard,
auction) and successfully delivered workshop furniture report through the typed
`arc-ranks-api:0.1.0` service. Quota rejection, cancelled work and failed inventory
delivery do not count. The existing durable order/claim UUID and player UUID form
the event identity; retries retain it. Gameplay rewards and limits are unchanged.
Quest delivery retries at most three times after the first asynchronous attempt.
There is no durable publication outbox: a crash, reload or unavailable ArcRanks
service can leave a completed action without quest progress. ArcRanks owns and
embeds the API classes; ArcOrigin must not embed them.
