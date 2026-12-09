# MasterBall Traders API 0.4.1

Compatibility hotfix for MasterBall Traders Co. 1.4.1. Minecraft 1.21.1, Java 21, Fabric and NeoForge.

- **Fake players can no longer crash the server.** Create deployers, ComputerCraft turtles and other machines that act as a "fake player" have no real network connection; sending them data threw an error on the server thread. They are now skipped.
- **Packets the other side cannot receive are skipped instead of crashing** (NeoForge), for example when a client or server is missing the mod's network channel.
- **Fabric: the jar now declares Minecraft 1.21.1 exactly** instead of accepting 1.21.2 and newer.
- No changes to cards, packs, rarities or save data.
