# Showcase seeds

`candidate-seeds.json` lists 15 community-sourced Minecraft Java seeds, three per showcase archetype, each generated on the vanilla 26.3 server and measured over a 512 by 512 block window.

`preview-manifest.json` lists the 64-chunk shader screenshots to take for them: dimension, time of day and a `/tp` pose for each shot. A pose is `[x, y, z, yaw, pitch]`; yaw -90 faces east (sunrise) and 90 faces west (sunset).

The times (sunrise 23200, day 6000, sunset 12800), 1920x1080, FOV 70 and GUI scale 3 are the values of `GalleryPreset` on branch `feat/unified-gallery-64chunk-5459`. Vanilla shows at most 32 chunks, so the shots need a pregenerated world and the Voxy LOD renderer for chunks 32 to 64.

Every candidate is `verified-in-mc26.3` only in the sense that its terrain was generated and measured; none has been rendered or looked at yet.
