package tony.mcvcs.command;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.MCVCS;
import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.BuildPlacement;
import tony.mcvcs.build.BuildRegistry;
import tony.mcvcs.build.BuildStorage;
import tony.mcvcs.build.Orientation;
import tony.mcvcs.diff.BuildDiff;
import tony.mcvcs.network.UndoPayload;

/**
 * {@code /vcs undo}: takes back the player's last {@code /vcs place} or {@code /vcs place -p}, whichever came last.
 * Only that one action is remembered, in memory, and forgotten when the player leaves.
 * <p>
 * A placed copy is removed the way {@code /vcs unplace} removes one, and whatever a forced placement overwrote is put
 * back. A paste has its blocks emptied again; it never overwrote anything, so nothing else needs putting back.
 * <p>
 * Undo is refused when anything it would take back has changed since: a copy that was saved, loaded, resized or
 * removed since it was placed is forgotten, since there is no going back to before that, and a copy or paste whose
 * blocks were built on is refused but remembered, so the player can put them back and undo after all.
 */
public final class VcsCommandUndo {
	/** Each player's last place or paste, by player UUID. */
	private static final Map<UUID, Undo> LAST = new HashMap<>();

	/** Something {@code /vcs undo} can take back. */
	sealed interface Undo permits PlaceUndo, PasteUndo {
		String build();

		ResourceKey<Level> dimension();

		UndoPayload payload();
	}

	/**
	 * A copy {@code placement} of {@code build}, placed at {@code version} into {@code box} facing {@code orientation}.
	 *
	 * @param overwritten what stood in the box before, if a forced placement overwrote anything; null if it was all air
	 */
	record PlaceUndo(String build, String placement, int version, ResourceKey<Level> dimension, BuildBox box, Orientation orientation,
		@Nullable BoxSnapshot overwritten) implements Undo {
		@Override
		public UndoPayload payload() {
			return new UndoPayload(build, placement, version);
		}
	}

	/** Version {@code version} of {@code build} pasted as {@code pasted}, whose blocks that are not air were set. */
	record PasteUndo(String build, int version, ResourceKey<Level> dimension, BoxSnapshot pasted) implements Undo {
		@Override
		public UndoPayload payload() {
			return new UndoPayload(build, "", version);
		}
	}

	static final VcsHelp HELP = new VcsHelp("undo", "/vcs undo",
		"undo your last place",
		"Removes the copy you placed last, or the blocks you pasted last, and brings back any blocks it overwrote. Refuses if they changed since, or if the copy was saved or loaded since.");

	private VcsCommandUndo() {
	}

	/** Registers the payload, which must happen on both sides, and forgets a player's undo when they leave. */
	static void register() {
		PayloadTypeRegistry.clientboundPlay().register(UndoPayload.TYPE, UndoPayload.STREAM_CODEC);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> LAST.remove(handler.player.getUUID()));
	}

	/** Makes {@code undo} what {@code player}'s next {@code /vcs undo} takes back, instead of whatever came before. */
	static void remember(ServerPlayer player, Undo undo) {
		LAST.put(player.getUUID(), undo);
		send(player, undo.payload());
	}

	private static void forget(ServerPlayer player) {
		if (LAST.remove(player.getUUID()) != null) {
			send(player, UndoPayload.NONE);
		}
	}

	private static void send(ServerPlayer player, UndoPayload payload) {
		if (ServerPlayNetworking.canSend(player, UndoPayload.TYPE)) {
			ServerPlayNetworking.send(player, payload);
		}
	}

	/** {@code /vcs undo}. */
	static int run(CommandSourceStack source) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		Undo undo = LAST.get(player.getUUID());
		if (undo == null) {
			VcsMessages.failure(source, Component.literal("Nothing to undo; undo takes back the last copy you placed"));
			return 0;
		}
		ServerLevel level = source.getServer().getLevel(undo.dimension());
		if (level == null) {
			forget(player);
			VcsMessages.failure(source, Component.literal("Can't undo: it is in " + undo.dimension().identifier() + ", which does not exist here"));
			return 0;
		}
		return switch (undo) {
			case PlaceUndo place -> undoPlace(source, player, level, place);
			case PasteUndo paste -> undoPaste(source, player, level, paste);
		};
	}

	private static int undoPlace(CommandSourceStack source, ServerPlayer player, ServerLevel level, PlaceUndo undo) {
		MinecraftServer server = source.getServer();
		String label = undo.build() + Build.LABEL_SEPARATOR + undo.placement();
		// Saved, loaded, resized, renamed or removed since: the copy is no longer the one that was placed.
		Optional<BuildPlacement> found = BuildRegistry.find(server, undo.build()).flatMap(build -> BuildPlacement.of(build, undo.placement()))
			.filter(placement -> placement.head() == undo.version() && placement.box().equals(undo.box())
				&& placement.orientation().equals(undo.orientation()) && placement.dimension().equals(undo.dimension()));
		if (found.isEmpty()) {
			forget(player);
			VcsMessages.failure(source, Component.literal("Can't undo: ").append(VcsMessages.name(label)).append(" was saved, loaded or removed since you placed it"));
			return 0;
		}
		BuildPlacement placement = found.get();

		int changed = changesSince(placement, level, player);
		if (changed != 0) {
			VcsMessages.failure(source, Component.literal("Can't undo: ").append(VcsMessages.placement(placement)).append(" has "
				+ (changed < 0 ? "changes" : VcsMessages.unsavedChanges(changed)) + " since you placed it, which undo would delete"));
			return 0;
		}

		// With blocks to put back, the box is left standing and then has its old blocks laid over it in one go.
		BoxSnapshot overwritten = undo.overwritten();
		if (!VcsCommandUnplace.untrack(source, player, placement, overwritten != null)) {
			return 0;
		}
		if (overwritten != null) {
			BuildPlacer.restore(level, overwritten);
		}
		forget(player);
		MCVCS.LOGGER.info("{} undid placing '{}' at {} in {}", player.getGameProfile().name(), label, undo.box().min().toShortString(),
			undo.dimension().identifier());

		int restored = overwritten == null ? 0 : nonAir(overwritten);
		VcsMessages.success(source, () -> Component.literal("Removed ").append(VcsMessages.placement(placement)).append(", the copy you placed")
			.append(restored == 0 ? "" : ", and put back the " + restored + (restored == 1 ? " block" : " blocks") + " it overwrote"));
		return 1;
	}

	private static int undoPaste(CommandSourceStack source, ServerPlayer player, ServerLevel level, PasteUndo undo) {
		BoxSnapshot pasted = undo.pasted();
		// Only the blocks the paste set count: whatever was built in its gaps stays, and is not in the way.
		long changed = BuildDiff.between(pasted, BoxSnapshot.ofLevel(pasted.box(), level)).changes().stream()
			.filter(change -> !change.from().isAir()).count();
		if (changed > 0) {
			VcsMessages.failure(source, Component.literal("Can't undo: " + changed + (changed == 1 ? " block" : " blocks") + " you pasted of ")
				.append(VcsMessages.name(undo.build())).append(changed == 1 ? " has" : " have").append(" changed since, which undo would delete"));
			return 0;
		}

		BuildPlacer.unpaste(level, pasted);
		forget(player);
		int count = nonAir(pasted);
		MCVCS.LOGGER.info("{} undid pasting '{}' v{} at {} in {}, {} blocks", player.getGameProfile().name(), undo.build(), undo.version(),
			pasted.box().min().toShortString(), undo.dimension().identifier(), count);
		VcsMessages.success(source, () -> Component.literal("Removed the " + count + (count == 1 ? " block" : " blocks") + " of ")
			.append(VcsMessages.name(undo.build())).append(" you pasted"));
		return 1;
	}

	/**
	 * How many blocks of {@code placement}'s box differ from the version it holds, or -1 if that cannot be told, which
	 * refuses the undo rather than emptying a box on the strength of a comparison that could not be made.
	 */
	private static int changesSince(BuildPlacement placement, ServerLevel level, ServerPlayer player) {
		BuildBox box = placement.box();
		try {
			return BuildDiff.between(
				BoxSnapshot.ofSchematic(box, BuildStorage.readSchematic(placement.build().name(), placement.head()), box, placement.orientation()),
				BoxSnapshot.ofLevel(box, level)).size();
		} catch (NoSuchFileException e) {
			MCVCS.LOGGER.warn("No schematic for '{}' v{} at {}, so {} cannot undo placing it", placement.label(), placement.head(), e.getFile(),
				player.getGameProfile().name());
			return -1;
		} catch (IOException | IllegalArgumentException e) {
			MCVCS.LOGGER.error("Failed to compare '{}' with v{} for {}", placement.label(), placement.head(), player.getGameProfile().name(), e);
			return -1;
		}
	}

	private static int nonAir(BoxSnapshot blocks) {
		int count = 0;
		for (int index = 0; index < blocks.size(); index++) {
			if (!blocks.state(index).isAir()) {
				count++;
			}
		}
		return count;
	}
}
