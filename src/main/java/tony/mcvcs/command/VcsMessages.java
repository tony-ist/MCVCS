package tony.mcvcs.command;

import java.util.function.Supplier;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.BuildPlacement;
import tony.mcvcs.network.ChatButtons;

/** Chat text more than one {@code /vcs} command puts together the same way. */
final class VcsMessages {
	/** The mod's name as it heads every chat message, between square brackets. */
	private static final String MOD_NAME = "MCVCS";

	private VcsMessages() {
	}

	/** Sends {@code message} to chat after the mod's name; commands reply with this rather than {@code sendSuccess}. */
	static void success(CommandSourceStack source, Supplier<Component> message) {
		source.sendSuccess(() -> prefixed(message.get()), false);
	}

	/** Sends {@code message} to chat in red after the mod's name; commands refuse with this rather than {@code sendFailure}. */
	static void failure(CommandSourceStack source, Component message) {
		source.sendFailure(prefixed(message));
	}

	/** {@code [MCVCS] } in front of {@code message}: the name in gold, the brackets white even when the message is red. */
	private static MutableComponent prefixed(Component message) {
		MutableComponent prefix = Component.literal("[").withStyle(ChatFormatting.WHITE)
			.append(Component.literal(MOD_NAME).withStyle(ChatFormatting.GOLD))
			.append("] ");
		return Component.empty().append(prefix).append(message);
	}

	/** A build's name as it appears in chat: light blue, so it stands out without quotes around it. */
	static MutableComponent name(String name) {
		return Component.literal(name).withStyle(ChatFormatting.AQUA);
	}

	/** A placement as it appears in chat: its build and its own name, light blue, e.g. {@code tower/testrig}. */
	static MutableComponent placement(BuildPlacement placement) {
		return name(placement.label());
	}

	/**
	 * The mod's key {@code key.mcvcs.<name>} in green, named by the player's own client, so it follows however they
	 * bound it. Only for replies to players with the mod: a client without it does not know the key.
	 */
	static MutableComponent key(String name) {
		return Component.keybind("key.mcvcs." + name).withStyle(ChatFormatting.GREEN);
	}

	/** E.g. {@code press B and click Hide changes}, for replies to the overlay: the key that opens it and {@code button} in it. */
	static MutableComponent clickInOverlay(String button) {
		return Component.literal("press ").append(key("open_builds")).append(" and click " + button);
	}

	/** What a command that needs a selected placement says when there is none. */
	static MutableComponent noPlacementSelected() {
		return Component.literal("Nothing selected; run ").append(ChatButtons.command("/vcs select"))
			.append(" and hit a block of a build, or ").append(ChatButtons.template("/vcs create <buildname>")).append(" to start one");
	}

	/** What a command says when {@code placement} is in a dimension this server does not have. */
	static MutableComponent missingDimension(BuildPlacement placement) {
		return Component.empty().append(placement(placement)).append(" is in " + placement.dimension().identifier() + ", which does not exist here");
	}

	/** What a command says when the file of version {@code version} of {@code build} is missing. */
	static MutableComponent missingVersion(String build, int version) {
		return Component.literal("Can't find the saved file of ").append(name(build)).append(" v" + version);
	}

	/** E.g. {@code 3 unsaved changes}. */
	static String unsavedChanges(int count) {
		return count + (count == 1 ? " unsaved change" : " unsaved changes");
	}

	/** What a command says when two copies would overlap. */
	static final String NO_OVERLAP = "; copies can't overlap";

	/** E.g. {@code 3x2x2}. */
	static String size(BuildBox box) {
		return box.sizeX() + "x" + box.sizeY() + "x" + box.sizeZ();
	}

	/**
	 * A line of yellow {@code =} with {@code title} in the middle, as wide as the chat leaves after the mod's name, the
	 * way WorldEdit heads its {@code //help} box. The server cannot measure text, so the width comes from
	 * {@link #textWidth}.
	 */
	static MutableComponent header(String title) {
		String middle = " " + title + " ";
		int sideWidth = Math.max(0, (CHAT_WIDTH - textWidth("[" + MOD_NAME + "] ") - textWidth(middle)) / 2);
		String side = "=".repeat(sideWidth / textWidth("="));
		return Component.literal(side).withStyle(ChatFormatting.YELLOW)
			.append(Component.literal(middle).withStyle(ChatFormatting.WHITE))
			.append(Component.literal(side).withStyle(ChatFormatting.YELLOW));
	}

	/** Width of the chat, in the pixels of the default font at GUI scale 1, on a client that has not changed it. */
	private static final int CHAT_WIDTH = 320;

	/**
	 * How wide {@code text} is in the default font, in pixels including the one after each glyph. Most glyphs take 6;
	 * the narrow ones are listed here, and anything not in the default font is taken to be 6 as well.
	 */
	private static int textWidth(String text) {
		int width = 0;
		for (char c : text.toCharArray()) {
			width += switch (c) {
				case 'i', '!', '.', ',', ':', ';', '|', '\'' -> 2;
				case 'l', '`' -> 3;
				case ' ', 'I', 't', '[', ']' -> 4;
				case '(', ')', '{', '}', '"' -> 5;
				default -> 6;
			};
		}
		return width;
	}
}
