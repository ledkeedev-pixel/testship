# AncientShips 0.1.4 — model orientation fix

Target: **Paper for Minecraft Java 26.4, Java 25**. Server plugin; no Java client mod required.

## 0.1.4 orientation correction

The Minecraft 26.4 ItemDisplay client renderer applies an extra 180-degree Y rotation after the display transformation. The plugin now cancels it with a model-space right rotation. All ten existing ship models, their seats and ladders now use the same orientation as their collision and hull regions. No ship coordinates, configs, recipes, saved data or resource-pack geometry changed. The 0.1.3 Java resource pack remains compatible.

## Upgrade

Back up the existing plugins/AncientShips folder, replace the previous plugin JAR,
and restart. Missing default ship definitions are installed without replacing existing
configurations, model assets, cargo, ownership, recipes or saved ship positions.
The Greek Trireme display name is now Trireme (the existing greek_trireme ID remains).
The Java resource pack is regenerated in plugins/AncientShips/AncientShips_resource_pack.zip
on startup and /ships reload. Update the hosted/server resource pack and its hash
or install it manually on Java clients. The plugin does not host or force-send the pack.

## Fleet

Ten ships: Egyptian Reed Boat, Viking Longship, Trireme, Roman Corbita,
Celtic Veneti Ship, Phoenician Cargo Ship, Penteconter, Bireme, Quinquereme, Liburna.
The new models are original custom cuboid models using the supplied palette;
their deck, hull, rails, oar banks, sails and rams differ. All have recipes,
helm/passenger seats, ship navigation, ladders and native deck collision.
Bireme and Liburna have nine cargo slots; Quinquereme has 27.

Admin: /ships give penteconter, /ships give bireme, /ships give quinquereme,
or /ships give liburna. /ships opens the recipes menu.

## Seats and ladders

- All stock ship benches are generated against unobstructed actual model deck
  surfaces. Invisible non-solid vanilla armor stand markers hold riders at the
  bench attachment point. No Happy Ghast seat collision surfaces are added.
- Two ladders are generated per stock ship, reaching from the water to the side
  of the deck. Right-click near a ladder or swim against it and hold Jump.
  Sneak to release. The climb uses upward velocity; a safe deck exit is selected
  when reaching the top. /ships climb starts the same climb.
- /ships board near a ladder provides a safe direct deck transfer for clients
  that cannot interact with the ladder. On deck it selects a nearby free seat.
- /ships helm switches from the deck or a passenger seat to the helm.
- Sneak and right-click a ship to open cargo (owner/admin only).

## Driving and performance

W: cruise; Sprint + W: full configured speed; S: brake then reverse;
A/D: steer; Space: brake. Sneak to dismount.
When people are standing or climbing, the default moving-deck speed is
limited to 8 blocks/sec and turning to 24 degrees/sec. This reduces drift
and extreme rotation corrections. Both values can be changed in ship.yml:

    walking-speed-limit: 8
    walking-turn-limit: 24
    ladders: true
    visible-seats: true
    look-steering: false

The native temporary colliders, seats, display and click targets move within
the same world without firing separate Bukkit teleports per entity. The plugin
reuses collision entities across headings and waits for a player's pending
position acknowledgement before issuing the next relative platform correction.
Client/server latency may still cause movement jitter; the collision mechanism
is approximate and axis-aligned, with a budget of 256 colliders per ship.

## Geyser (experimental gameplay fallback)

An actual Geyser/Bedrock client was not available for end-to-end testing.
The vanilla mount entities and text commands avoid relying entirely on Java
display click targets. /ships board near a ladder and /ships helm on deck
are useful fallbacks. While at the helm, /ships steer accepts forward,
reverse, left, right, straight, boost and stop. Commands expire after ten
seconds; normal movement keys cancel command steering.

This is NOT a full Bedrock visual port. Java's item-display models and Java
resource pack are not natively supported by Bedrock. A separate Bedrock
resource pack and custom Geyser entity/item mapping/extension are necessary
for equivalent visual presentation; native collision prediction and mounts
through Geyser still require live testing.

## Custom geometry and build

For old stock ship IDs, deck/hull element indices are built in. New stock ships
have explicit deck-elements, collision-detail-elements and hull-elements arrays
in ship.yml. Custom ships can supply those arrays or explicit local regions:

    deck-regions:
      - [-2.0, 2.0, -8.0, 8.0, 1.75]
    hull-regions:
      - [-2.0, 2.0, -8.0, 8.0, 1.75]

Each region: [minimum side, maximum side, minimum forward, maximum forward, height].
Exact arbitrary rotated polygon collision is unavailable with the vanilla
axis-aligned Happy Ghast mechanism. Decorative oars, rigging and sails are not solid.
The model uses NONE item display transforms; stock bow points +Z.
Old stock yaw-offset 180 is corrected unless preserve-model-yaw-offset is true.

Build with Java 25 and an initialized Paper 26.4 server directory:
    .\build.ps1 -PaperDirectory 'C:\path\to\paper-server'

The provided tests/DeckProbe.java uses a separate Paper test server. It verifies
stock-model geometry, recipe registration/load, controls, seat positions,
ladder mesh counts, lack of seat colliders, native rider attachment, open-water
and obstacle navigation, native collisions at 0 and 45 degrees, reconstructed 26.4 client-rendered geometry and seat/ladder alignment at five headings, and entity cleanup.
Do not load the probe in production. Live player movement, climbing, rendering,
network latency, and Geyser/Bedrock require playtesting.

