# Daldon's Storage

A 3×3×2 bulk storage crate for Minecraft 1.20.1 and Forge 47.4.28. Install the same mod build on the server and each client.

Previously placed 4×2×1 crates keep their footprint. Picking one up and placing it again uses the new dimensions.

## In-game

1. Craft a crate with a barrel and eight matching planks. The clicked cell is the lower cell beneath its monitor. Leave the eighteen cells around the placement clear.
2. Right-click the green monitor to browse stock. Search by name or item ID, or use `@modid`. Switch between all items, Creative categories, and mod tabs using the grid icon.
3. Shift-click inventory stacks to deposit. Pick up a displayed stack with left-click, half with right-click, or send a stack directly to the player inventory with Shift-click.
4. Insert a Storage Upgrade into the small slot beside the monitor. Each one adds 27 normal slot equivalents to the base 270. The displayed count combines matching items, including their NBT and Forge capability data.
5. For packing, move the exact stacks you want into the 15 staging slots. Place a Shulker Box or a supported item inventory in **In**, then use **Pack Items** and collect the box from **Out**. Unpacked items remain staged. Closing returns the staged items and boxes to your inventory or drops them safely if it is full.
6. Use the crafting grid next to the stock list. The book button opens the Minecraft Recipe Book, including recipes supported by the crate. Choose a recipe to fill the grid from storage and your inventory. Use Packing to stage items in the same terminal.
7. For remote access, an owner right-clicks their crate with a Signal Connector and then right-clicks a terminal they placed. The connector keeps the signal in item data. The terminal works across dimensions and has no distance cap. Taking down or replacing the crate invalidates old signals.
8. The lock icon lets the owner set an optional four-digit PIN. A remote terminal can have its own PIN, and a crate PIN also applies through remote terminals. If the PINs differ, guests enter both. The owner can remove the lock from the same panel.
9. Right-click with dye to paint. Sneak-right-click with a water bucket to remove paint. Mine any part with an axe to dismantle the crate. It has obsidian hardness. The crate item retains its paint and the contents and upgrades drop as separate stacks. A player other than the owner cannot mine a locked crate. TNT does not break it.

## Mod interoperability

The lower anchor block exposes the standard Forge `IItemHandler` on all faces while the crate is unlocked. The anchor is directly below the upgrade port. Attach pipes, hoppers, or external-storage readers there. Locking the crate makes automation unavailable, including for previously cached handlers.

Packing supports vanilla Shulker Boxes, all 17 Daldon’s Cardboard Boxes 1.1.0 variants, and item inventories that expose a persistent, copy-safe Forge `IItemHandler` on their item stack. Boxes with private storage formats require an adapter for their exact mod and version.

## Build and verification

Use Java 17 and Python 3 with Pillow. Install Pillow in your Python environment, then run `./gradlew build` on Linux/macOS or `gradlew.bat build` on Windows. Set `-PassetPython=<path>` if needed. Gradle generates the pixel textures, models, blockstates, and recipes before packaging the JAR in `build/libs`.

Run `./gradlew runGameTestServer` for the Forge integration checks.
