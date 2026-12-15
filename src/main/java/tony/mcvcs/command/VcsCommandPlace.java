package tony.mcvcs.command;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import tony.mcvcs.MCVCS;
import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.BuildPlacement;
import tony.mcvcs.build.BuildRegistry;
import tony.mcvcs.build.BuildStorage;
import tony.mcvcs.build.Orientation;
import tony.mcvcs.build.Placement;
import tony.mcvcs.build.Schematic;
import tony.mcvcs.network.BuildSync;
import tony.mcvcs.network.ChatButtons;
import tony.mcvcs.network.OverlayCommands;
import tony.mcvcs.network.PlacePreviewMovePayload;
import tony.mcvcs.network.PlacePreviewTurnPayload;
import tony.mcvcs.network.PreviewSender;

/**
 * {@code /vcs place <buildname> [version | tag | latest] [placementname] [-f]}: shows another copy of a build where the
 * player stands, as a preview only; {@code /vcs confirmPlace [-f]} then puts it into the world as a placement of its
 * own, and {@code /vcs cancelPlace} drops it.
 * <p>
 * The copy starts with its top north-west corner one block below the player's feet, so the build hangs below them,
 * extending east and south. From there the player slides it about
 * with the numpad keys and the mouse wheel, which the client's {@code PlacePreviewKeys} handles, and the client tells the server where it
 * stands with a {@link PlacePreviewMovePayload}. The player can also turn and mirror it, which the client reports
 * with a {@link PlacePreviewTurnPayload}. Nothing in the world is touched until the placement is confirmed, and where
 * and which way it is confirmed fixes the placement's {@link Placement#origin} and {@link Placement#orientation} for
 * good; checking out another version there afterwards grows or shrinks its box around the build rather than moving it.
 * <p>
 * A client without the mod cannot draw the preview, so for those players {@code /vcs place} still places the copy
 * at once, where they stand, the way it always did.
 * <p>
 * The new placement lives its own life from then on: it holds the version it was placed at, can be modified and
 * checked out on its own, and a commit from it saves the build's next version like a commit from any other.
 * Placements may never overlap, and blocks already standing in the way are refused unless {@link VcsCommand#FORCE}
 * is given, which overwrites them for good.
 * <p>
 * With {@link #PASTE} instead of a placement name the copy is pasted the way WorldEdit's {@code //paste -a} pastes:
 * only the version's blocks that are not air go into the world, and no placement is made, so nothing tracks them.
 * It may stand inside or across other placements, whose unsaved changes the pasted blocks then become, but it never
 * overwrites a block: one non-air block where a pasted block would go refuses the whole paste, and {@code -f} does not
 * change that.
 */
public final class VcsCommandPlace {
	/** Flag that pastes the version's blocks instead of placing a tracked copy, see above. */
	public static final String PASTE = "-p";

	/** What each player's last {@code /vcs place} is waiting to put down, by player UUID. */
	private static final Map<UUID, Pending> PENDING = new HashMap<>();

	/**
	 * A copy being aligned: everything {@code /vcs confirmPlace} needs to put it down. Only {@link #box} and
	 * {@link #orientation} ever change, as the player moves, turns and mirrors the preview, and the box always keeps
	 * the size of the version's {@link #extent} turned that way.
	 *
	 * @param placement the name the placement will have, or null for a {@link #PASTE}, which makes none
	 * @param extent    the version's extent in build space, which the box is that turned
	 */
	private record Pending(String build, int version, String placement, boolean force, ResourceKey<Level> dimension, BuildBox extent,
		Orientation orientation, BuildBox box) {
		Pending movedTo(BlockPos min) {
			return turnedTo(min, orientation);
		}

		Pending turnedTo(BlockPos min, Orientation orientation) {
			return new Pending(build, version, placement, force, dimension, extent, orientation, sized(orientation.apply(extent), min));
		}

		boolean paste() {
			return placement == null;
		}

		String label() {
			return paste() ? build : build + Build.LABEL_SEPARATOR + placement;
		}
	}

	static final VcsHelp HELP = new VcsHelp("place",
		"/vcs place <buildname> [version | label | latest] [copyname [" + VcsCommand.FORCE + "] | " + PASTE + "]",
		"put another copy of a build in the world",
		"Shows a copy of the build where you stand. Hold Left Alt and scroll to move it, or use Numpad 8, 2, 4, 6, 7 and 9. Hold Left Control (sprint) and scroll to turn it, or hold it and left-click a side of the copy to mirror it. Press Numpad 5 or run `/vcs confirmPlace` to place it, or `/vcs cancelPlace` to drop it. Each copy can be changed, saved and loaded on its own.",
		new VcsHelp.Key(VcsCommand.FORCE, "overwrite the blocks where the copy goes"),
		new VcsHelp.Key(PASTE, "paste only the blocks, like WorldEdit, without making a copy: they can go inside other builds and are not tracked on their own, and air is skipped. Refuses if any block is in the way"));
	static final VcsHelp CONFIRM_HELP = new VcsHelp("confirmPlace", "/vcs confirmPlace [" + VcsCommand.FORCE + "]",
		"place the copy from `/vcs place`",
		"Places the copy from `/vcs place` where you moved it, and selects it. Refuses if it is too high or too low, overlaps another copy, or blocks are in the way.",
		new VcsHelp.Key(VcsCommand.FORCE, "overwrite the blocks in the way"));
	static final VcsHelp CANCEL_HELP = new VcsHelp("cancelPlace", "/vcs cancelPlace",
		"drop the copy from `/vcs place`",
		"Removes the copy from `/vcs place` without placing anything.");

	private VcsCommandPlace() {
	}

	/** Forgets a player's pending copy when they leave, and listens for the moves their client makes. */
	static void register() {
		// A copy left behind by a player who logged out must not be placed when they are back.
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> PENDING.remove(handler.player.getUUID()));
		ServerPlayNetworking.registerGlobalReceiver(PlacePreviewMovePayload.TYPE, (payload, context) -> move(context.player(), payload.min()));
		ServerPlayNetworking.registerGlobalReceiver(PlacePreviewTurnPayload.TYPE, (payload, context) -> turn(context.player(), payload.min(), payload.orientation()));
	}

	/**
	 * {@code /vcs place <buildname> [version] -p}: shows the version to be pasted rather than placed, see {@link #PASTE}.
	 *
	 * @param version the version to paste, by number or tag, or {@link VersionRef#DEFAULT} for the build's latest one
	 */
	static int runPaste(CommandSourceStack source, String buildName, VersionRef version) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		Optional<Build> found = BuildRegistry.find(source.getServer(), buildName);
		if (found.isEmpty()) {
			VcsMessages.failure(source, Component.literal("No build named ").append(VcsMessages.name(buildName)).append("; see ").append(ChatButtons.command("/vcs builds")));
			return 0;
		}
		Build build = found.get();
		Optional<Integer> resolved = version.resolve(source, build, build.version());
		if (resolved.isEmpty()) {
			return 0;
		}
		int pasted = resolved.get();

		ServerLevel level = player.level();
		BuildBox box = atFeet(build.extent(pasted), player.blockPosition());
		Schematic schematic = read(source, buildName, pasted, player);
		if (schematic == null) {
			return 0;
		}
		if (!PreviewSender.canSendPlace(player)) {
			return paste(source, player, level, build, pasted, box, Orientation.NONE, schematic);
		}

		PENDING.put(player.getUUID(), new Pending(buildName, pasted, null, false, level.dimension(), build.extent(pasted), Orientation.NONE, box));
		PreviewSender.sendPlace(player, buildName, pasted, level.dimension(), box, schematic, false, true);
		MCVCS.LOGGER.info("{} is pasting build '{}' v{}, previewed at {} in {}",
			player.getGameProfile().name(), buildName, pasted, box.min().toShortString(), level.dimension().identifier());

		VcsMessages.success(source, () -> Component.literal("Showing ").append(VcsMessages.name(buildName))
			.append(" " + build.versionLabel(pasted) + " to paste (" + VcsMessages.size(box) + ")")
			.append(howToPlace(source, "paste")));
		return 1;
	}

	/** How to move the copy just shown, then {@code verb} or drop it: with keys and buttons for the overlay, with commands if typed. */
	private static MutableComponent howToPlace(CommandSourceStack source, String verb) {
		MutableComponent move = Component.literal("; hold ").append(VcsMessages.key("place_scroll")).append(" and scroll to move it, then press ")
			.append(VcsMessages.key("place_confirm"));
		if (OverlayCommands.fromOverlay(source)) {
			return move.append(" to " + verb + " it. To drop it, ").append(VcsMessages.clickInOverlay("Cancel placing"));
		}
		return move.append(" or run ").append(ChatButtons.command("/vcs confirmPlace")).append(" to " + verb + " it, or ")
			.append(ChatButtons.command("/vcs cancelPlace")).append(" to drop it");
	}

	/**
	 * @param version       the version to place, by number or tag, or {@link VersionRef#DEFAULT} for the build's latest one
	 * @param placementName the name for the new placement, or null for the build's next free one
	 * @param force         whether to overwrite blocks standing where the copy goes instead of refusing
	 */
	static int run(CommandSourceStack source, String buildName, VersionRef version, String placementName, boolean force) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		Optional<Build> found = BuildRegistry.find(source.getServer(), buildName);
		if (found.isEmpty()) {
			VcsMessages.failure(source, Component.literal("No build named ").append(VcsMessages.name(buildName)).append("; see ").append(ChatButtons.command("/vcs builds")));
			return 0;
		}

		Build build = found.get();
		Optional<Integer> resolved = version.resolve(source, build, build.version());
		if (resolved.isEmpty()) {
			return 0;
		}
		int placed = resolved.get();
		String name = placementName == null ? build.freePlacementName() : placementName;
		if (!VcsCommandCreate.isPlacementNameValid(source, name)) {
			return 0;
		}
		if (build.placement(name).isPresent()) {
			VcsMessages.failure(source, Component.literal("Build ").append(VcsMessages.name(buildName)).append(" already has a copy called ").append(VcsMessages.name(name)));
			return 0;
		}

		ServerLevel level = player.level();
		BuildBox box = atFeet(build.extent(placed), player.blockPosition());
		Schematic schematic = read(source, buildName, placed, player);
		if (schematic == null) {
			return 0;
		}

		// Without the mod on the client there is nothing to align the copy with, so it goes down where they stand.
		if (!PreviewSender.canSendPlace(player)) {
			return place(source, player, level, build, name, placed, box, Orientation.NONE, force, schematic);
		}

		// A second /vcs place replaces whatever the first one was still showing, preview and all.
		PENDING.put(player.getUUID(), new Pending(buildName, placed, name, force, level.dimension(), build.extent(placed), Orientation.NONE, box));
		PreviewSender.sendPlace(player, buildName + Build.LABEL_SEPARATOR + name, placed, level.dimension(), box, schematic, force, false);
		MCVCS.LOGGER.info("{} is placing build '{}' v{} as placement '{}', previewed at {} in {}",
			player.getGameProfile().name(), buildName, placed, name, box.min().toShortString(), level.dimension().identifier());

		VcsMessages.success(source, () -> Component.literal("Showing ").append(VcsMessages.name(buildName + Build.LABEL_SEPARATOR + name))
			.append(" " + build.versionLabel(placed) + " (" + VcsMessages.size(box) + ", " + box.volume() + " blocks)")
			.append(howToPlace(source, "place")));
		return 1;
	}

	/** {@code /vcs confirmPlace [-f]}: puts the copy down where the player has moved it. */
	static int confirm(CommandSourceStack source, boolean force) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		Pending pending = PENDING.get(player.getUUID());
		if (pending == null) {
			VcsMessages.failure(source, Component.literal("Nothing to place; run ").append(ChatButtons.template("/vcs place <buildname>")).append(" first"));
			return 0;
		}

		MinecraftServer server = source.getServer();
		// The build may have gone, or the name been taken, since the copy was first shown.
		Optional<Build> found = BuildRegistry.find(server, pending.build());
		if (found.isEmpty()) {
			drop(player);
			VcsMessages.failure(source, Component.literal("No build named ").append(VcsMessages.name(pending.build())).append(" any more"));
			return 0;
		}
		Build build = found.get();
		if (!pending.paste() && build.placement(pending.placement()).isPresent()) {
			drop(player);
			VcsMessages.failure(source, Component.literal("Build ").append(VcsMessages.name(pending.build())).append(" already has a copy called ").append(VcsMessages.name(pending.placement())));
			return 0;
		}
		if (pending.version() > build.version()) {
			drop(player);
			VcsMessages.failure(source, Component.literal("Build ").append(VcsMessages.name(pending.build())).append(" only has versions 1 to " + build.version()));
			return 0;
		}
		ServerLevel level = server.getLevel(pending.dimension());
		if (level == null) {
			drop(player);
			VcsMessages.failure(source, Component.literal("The copy is in " + pending.dimension().identifier() + ", which does not exist here"));
			return 0;
		}

		Schematic schematic = read(source, pending.build(), pending.version(), player);
		if (schematic == null) {
			return 0;
		}
		// A paste never overwrites anything, so -f means nothing to it.
		int result = pending.paste()
			? paste(source, player, level, build, pending.version(), pending.box(), pending.orientation(), schematic)
			: place(source, player, level, build, pending.placement(), pending.version(), pending.box(), pending.orientation(), force || pending.force(), schematic);
		// A refused placement keeps the copy up, so it can be moved somewhere clear and confirmed again.
		if (result == 1) {
			drop(player);
		}
		return result;
	}

	/** {@code /vcs cancelPlace}. */
	static int cancel(CommandSourceStack source) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		Pending pending = PENDING.get(player.getUUID());
		if (pending == null) {
			VcsMessages.failure(source, Component.literal("Nothing to cancel; run ").append(ChatButtons.template("/vcs place <buildname>")).append(" first"));
			return 0;
		}

		drop(player);
		VcsMessages.success(source, () -> Component.literal("Dropped the copy of ").append(VcsMessages.name(pending.label())).append("; nothing was placed"));
		return 1;
	}

	/**
	 * The player's client moved the copy to {@code min}. Only the position is taken: the box keeps the size the
	 * version has, so a client cannot ask for a box of its own making.
	 */
	private static void move(ServerPlayer player, BlockPos min) {
		Pending pending = PENDING.get(player.getUUID());
		if (pending == null) {
			// The copy was confirmed or cancelled while the move was in flight; the client drops it when it hears.
			return;
		}
		PENDING.put(player.getUUID(), pending.movedTo(min));
	}

	/**
	 * The player's client turned or mirrored the copy, which now faces {@code orientation} and starts at {@code min}.
	 * The box is the version's own extent turned that way, whatever the client thinks it is.
	 */
	private static void turn(ServerPlayer player, BlockPos min, Orientation orientation) {
		Pending pending = PENDING.get(player.getUUID());
		if (pending == null) {
			return;
		}
		PENDING.put(player.getUUID(), pending.turnedTo(min, orientation));
	}

	/** Forgets the player's copy and stops their client drawing it. */
	private static void drop(ServerPlayer player) {
		PENDING.remove(player.getUUID());
		if (PreviewSender.canSendPlace(player)) {
			PreviewSender.clearPlace(player);
		}
	}

	/** Reads a version's schematic, reporting to {@code source} and returning null if it cannot be had. */
	private static Schematic read(CommandSourceStack source, String buildName, int version, ServerPlayer player) {
		try {
			return BuildStorage.readSchematic(buildName, version);
		} catch (NoSuchFileException e) {
			VcsMessages.failure(source, VcsMessages.missingVersion(buildName, version));
			return null;
		} catch (IOException e) {
			MCVCS.LOGGER.error("Failed to read build '{}' v{} for {}", buildName, version, player.getGameProfile().name(), e);
			VcsMessages.failure(source, Component.literal("Failed to load v" + version + ": " + e.getMessage()));
			return null;
		}
	}

	/**
	 * Puts {@code schematic}, version {@code placed} of {@code build}, turned {@code orientation}, into {@code box} as a
	 * new placement called {@code name} facing that way, and selects it. The last thing both the preview-less path and
	 * {@code /vcs confirmPlace} do.
	 */
	private static int place(CommandSourceStack source, ServerPlayer player, ServerLevel level, Build build, String name, int placed, BuildBox box,
		Orientation orientation, boolean force, Schematic schematic) {
		String buildName = build.name();
		// The turned extent's minimum corner goes on the box's, which says where build space (0, 0, 0) ends up.
		BuildBox turned = orientation.apply(build.extent(placed));
		BuildPlacement placement = new BuildPlacement(build, name, new Placement(level.dimension(), box.min().subtract(turned.min()), placed, orientation));

		if (!withinHeight(source, level, buildName, box)) {
			return 0;
		}
		// Every block belongs to at most one placement, whatever is standing there.
		Optional<BuildPlacement> overlapping = BuildRegistry.overlapping(source.getServer(), level.dimension(), box, null);
		if (overlapping.isPresent()) {
			VcsMessages.failure(source, Component.literal("Placing build ").append(VcsMessages.name(buildName)).append(" here would overlap ")
				.append(VcsMessages.placement(overlapping.get())).append(VcsMessages.NO_OVERLAP));
			return 0;
		}
		// Blocks that are in the way are not part of any build, so they are only overwritten when asked for.
		int inTheWay = nonAir(box, level);
		if (inTheWay > 0 && !force) {
			VcsMessages.failure(source, Component.literal("Placing build ").append(VcsMessages.name(buildName)).append(" here would overwrite " + inTheWay
				+ (inTheWay == 1 ? " block" : " blocks") + " in the way; move somewhere clear or add " + VcsCommand.FORCE + " to overwrite them"));
			return 0;
		}

		// What is overwritten is kept, for /vcs undo to put back; a box of nothing but air needs no keeping.
		BoxSnapshot overwritten = inTheWay > 0 ? BoxSnapshot.ofLevel(box, level) : null;
		try {
			BuildPlacer.place(level, List.of(box), schematic, box, orientation);
		} catch (IllegalArgumentException e) {
			MCVCS.LOGGER.error("Failed to place build '{}' v{} for {}", buildName, placed, player.getGameProfile().name(), e);
			VcsMessages.failure(source, Component.literal("Failed to place: " + e.getMessage()));
			return 0;
		}

		Build updated = placement.applied();
		try {
			BuildStorage.update(updated);
			// The placement is new to every client, not just to the one that made it.
			BuildSync.broadcast(source.getServer());
			BuildRegistry.select(player, updated, name);
		} catch (IOException e) {
			MCVCS.LOGGER.error("Failed to record placement '{}' of build '{}' for {}", name, buildName, player.getGameProfile().name(), e);
			VcsMessages.failure(source, Component.literal("Placed build ").append(VcsMessages.name(buildName)).append(" but failed to remember the copy: " + e.getMessage()));
			return 0;
		}
		VcsCommandUndo.remember(player, new VcsCommandUndo.PlaceUndo(buildName, name, placed, level.dimension(), box, orientation, overwritten));
		MCVCS.LOGGER.info("{} placed build '{}' v{} as placement '{}' at {} in {}, overwriting {} blocks",
			player.getGameProfile().name(), buildName, placed, name, box.min().toShortString(), level.dimension().identifier(), inTheWay);

		VcsMessages.success(source, () -> {
			MutableComponent message = Component.literal("Placed ").append(VcsMessages.name(buildName + Build.LABEL_SEPARATOR + name))
				.append(" " + build.versionLabel(placed) + " (" + VcsMessages.size(box) + ", " + box.volume() + " blocks) at " + box.min().toShortString());
			if (inTheWay > 0) {
				// Only a forced placement gets here; those blocks are gone for good.
				message.append(", overwriting " + inTheWay + (inTheWay == 1 ? " block" : " blocks") + " that stood there");
			}
			return message;
		});
		return 1;
	}

	/**
	 * Puts the blocks of {@code schematic}, version {@code pasted} of {@code build}, turned {@code orientation}, into
	 * {@code box}, skipping its air, as a {@link #PASTE}: no placement is made and nothing is selected. Refused if any
	 * block that would be set is not air now, whoever's it is.
	 */
	private static int paste(CommandSourceStack source, ServerPlayer player, ServerLevel level, Build build, int pasted, BuildBox box,
		Orientation orientation, Schematic schematic) {
		String buildName = build.name();
		if (!withinHeight(source, level, buildName, box)) {
			return 0;
		}

		BoxSnapshot blocks;
		try {
			blocks = BoxSnapshot.ofSchematic(box, schematic, box, orientation);
		} catch (IllegalArgumentException e) {
			MCVCS.LOGGER.error("Failed to paste build '{}' v{} for {}", buildName, pasted, player.getGameProfile().name(), e);
			VcsMessages.failure(source, Component.literal("Failed to paste: " + e.getMessage()));
			return 0;
		}
		int count = 0;
		int inTheWay = 0;
		for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
			if (!blocks.stateAt(pos).isAir()) {
				count++;
				if (!level.getBlockState(pos).isAir()) {
					inTheWay++;
				}
			}
		}
		if (inTheWay > 0) {
			VcsMessages.failure(source, Component.literal("Pasting build ").append(VcsMessages.name(buildName)).append(" here would overwrite " + inTheWay
				+ (inTheWay == 1 ? " block" : " blocks") + " in the way; move it somewhere clear"));
			return 0;
		}

		BuildPlacer.paste(level, blocks);
		VcsCommandUndo.remember(player, new VcsCommandUndo.PasteUndo(buildName, pasted, level.dimension(), blocks));
		MCVCS.LOGGER.info("{} pasted build '{}' v{} at {} in {}, {} blocks",
			player.getGameProfile().name(), buildName, pasted, box.min().toShortString(), level.dimension().identifier(), count);
		int pastedCount = count;
		VcsMessages.success(source, () -> Component.literal("Pasted ").append(VcsMessages.name(buildName))
			.append(" " + build.versionLabel(pasted) + " (" + pastedCount + (pastedCount == 1 ? " block" : " blocks") + ") at " + box.min().toShortString()));
		return 1;
	}

	/** Whether {@code box} fits within the build height of {@code level}, reporting to {@code source} if it does not. */
	private static boolean withinHeight(CommandSourceStack source, ServerLevel level, String buildName, BuildBox box) {
		// Blocks outside the build height cannot be set, so the copy would be cut off.
		if (box.max().getY() > level.getMaxY()) {
			VcsMessages.failure(source, Component.literal("Build ").append(VcsMessages.name(buildName)).append(" is too high here; move it down"));
			return false;
		}
		if (box.min().getY() < level.getMinY()) {
			VcsMessages.failure(source, Component.literal("Build ").append(VcsMessages.name(buildName)).append(" is too low here; move it up"));
			return false;
		}
		return true;
	}

	/**
	 * Where a version of extent {@code extent} lands for a player standing at {@code feet}: with its top north-west
	 * corner one block below their feet, so the build hangs below them and extends east and south.
	 */
	static BuildBox atFeet(BuildBox extent, BlockPos feet) {
		return sized(extent, new BlockPos(feet.getX(), feet.getY() - extent.sizeY(), feet.getZ()));
	}

	/** A box the size of {@code extent} with its minimum corner at {@code min}. */
	private static BuildBox sized(BuildBox extent, BlockPos min) {
		return new BuildBox(min, min.offset(extent.sizeX() - 1, extent.sizeY() - 1, extent.sizeZ() - 1));
	}

	/** How many blocks inside {@code box} are not air, i.e. how much placing there would overwrite. */
	private static int nonAir(BuildBox box, ServerLevel level) {
		int count = 0;
		for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
			if (!level.getBlockState(pos).isAir()) {
				count++;
			}
		}
		return count;
	}
}
