package tony.mcvcs.command;

import java.util.List;
import java.util.Optional;

import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import tony.mcvcs.network.ChatButtons;

/**
 * {@code /vcs help}: tells how to start a build, then lists every subcommand with a one-line summary, see
 * {@link VcsHelp}. {@code /vcs help <command>} and {@code /vcs <command> -h} show the whole help of one subcommand.
 * Subcommands the player may not run are left out.
 */
public final class VcsCommandHelp {
	static final VcsHelp HELP = new VcsHelp("help", "/vcs help [command]",
		"this list, or help on one command",
		"Without a command: how to get started and one line per command. With one: everything about that command, the same as `/vcs save " + VcsHelp.FLAG + "` does for save.");

	/** Every subcommand's help, in the order {@code /vcs help} lists them. */
	static final List<VcsHelp> ALL = List.of(
		VcsCommandCreate.HELP,
		VcsCommandCreate.CANCEL_HELP,
		VcsCommandCommit.HELP,
		VcsCommandTag.HELP,
		VcsCommandTag.UNTAG_HELP,
		VcsCommandPlace.HELP,
		VcsCommandPlace.CONFIRM_HELP,
		VcsCommandPlace.CANCEL_HELP,
		VcsCommandUndo.HELP,
		VcsCommandUnplace.HELP,
		VcsCommandUnplace.CONFIRM_HELP,
		VcsCommandSelect.HELP,
		VcsCommandBuilds.HELP,
		VcsCommandDeselect.HELP,
		VcsCommandPreview.HELP,
		VcsCommandDiff.HELP,
		VcsCommandFit.HELP,
		VcsCommandResize.HELP,
		VcsCommandResize.CONFIRM_HELP,
		VcsCommandResize.CANCEL_HELP,
		VcsCommandCheckout.HELP,
		VcsCommandDelete.HELP,
		VcsCommandDelete.CONFIRM_HELP,
		VcsCommandRename.HELP,
		VcsCommandTp.HELP,
		VcsCommandVersion.HELP,
		HELP);

	private VcsCommandHelp() {
	}

	/** The overview: a bordered {@code Help} box with how to get going, then the listing. */
	static int run(CommandSourceStack source) {
		VcsMessages.success(source, () -> VcsMessages.header("MCVCS Help"));
		VcsMessages.success(source, () -> Component.literal("MCVCS saves versions of your builds. Run ").append(ChatButtons.template("/vcs create <buildname>"))
			.append(" and hit any block of your build to save it as version 1. Keep building and run ")
			.append(ChatButtons.command("/vcs save")).append(" to save the next version. Press B to see all your builds. Click ? next to a command for details.").withStyle(ChatFormatting.WHITE));
		List<VcsHelp> usable = ALL.stream().filter(help -> usable(source, help)).toList();
		for (VcsHelp help : usable) {
			VcsMessages.success(source, help::listingLine);
		}
		return usable.size();
	}

	/** {@code /vcs help <command>}: the whole help of the subcommand called {@code name}. */
	static int run(CommandSourceStack source, String name) {
		Optional<VcsHelp> help = ALL.stream().filter(candidate -> candidate.name().equals(name) && usable(source, candidate)).findFirst();
		if (help.isEmpty()) {
			VcsMessages.failure(source, Component.literal("No command /vcs " + name + "; run ").append(ChatButtons.command("/vcs help")).append(" to list them"));
			return 0;
		}
		help.get().send(source);
		return 1;
	}

	/**
	 * Whether {@code source} may run the subcommand {@code help} describes, as its node in the {@code /vcs} tree says;
	 * help on the others, such as {@code delete} below {@link VcsCommand#DELETE_PERMISSION}, is not shown.
	 */
	private static boolean usable(CommandSourceStack source, VcsHelp help) {
		CommandNode<CommandSourceStack> vcs = source.getServer().getCommands().getDispatcher().getRoot().getChild("vcs");
		CommandNode<CommandSourceStack> node = vcs == null ? null : vcs.getChild(help.name());
		return node == null || node.canUse(source);
	}
}
