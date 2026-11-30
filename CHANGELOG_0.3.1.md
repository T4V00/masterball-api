# MasterBall Traders API 0.3.1

Required by MasterBall Traders Co. 1.2.0 (which refuses to load with 0.3.0). Minecraft 1.21.1, Java 21. Fabric and NeoForge.

## Pack odds

- **Big hits are a little less rare.** About **1 in 100** opened packs now holds a **Special Illustration Rare**, about **1 in 100** a **Hyper Rare**, and **god packs** come up **1 in 100** (they were about 1 in 667). Normal / semi-god / god packs are now 98.2 / 0.8 / 1 %.
  - The Special Illustration and Hyper weights of the luck slot are worked out from those 1 % targets, counting normal, semi-god and god packs alike, so every opened pack has the same chance. The plain Rare weight of the luck slot absorbs the difference; the other luck-slot families, the semi-god slots and the god-pack slots (full art only) are unchanged.
- **Pack and box prices are unchanged.** `PackContents.expectedValue` still uses the separate pricing reference table. With the new odds a modern booster box pays for itself more often than in 0.3.0: in MasterBall Traders Co.'s "box_odds" simulation, about 17-19 % of boxes for a typical content-priced modern set (about 35 % at most), and still almost never for vintage and collector sets.

## For mod developers

- `PackContents`: `GOD_CHANCE` is now `0.01`. New constants `SIR_PACK_CHANCE` and `HYPER_PACK_CHANCE` (the per-pack targets, `0.01`), `LUCK_SIR` and `LUCK_HYPER` (the solved luck-slot weights), and `packHitChance(Rarity.Family, boolean includeGod)`, the exact chance that one sealed pack holds at least one card of a family (for diagnostics and tests).
- `ClientPlatform.emissiveFaces(Block...)`: block-model elements marked `"shade": false` in those blocks' models are drawn at full brightness whatever the world light (glow inlays, flames, lamp panes). On Fabric this goes through the Fabric Renderer API (Indigo, Sodium...; nothing changes when no renderer implements it); on NeoForge the quads get the maximum baked light. Item models are not affected. MasterBall Traders Co. 1.2.0 uses it for its luxury statues.
