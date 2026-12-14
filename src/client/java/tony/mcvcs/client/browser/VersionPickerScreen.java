package tony.mcvcs.client.browser;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.command.VcsCommandPlace;
import tony.mcvcs.network.BuildSummary;

/**
 * Asks which version the builds overlay's {@code Place} button means, see {@link VersionGridScreen}, and whether to
 * paste it: the {@link #PASTE} checkbox runs {@code /vcs place -p}, which puts only the version's blocks down, without
 * its air, and makes no copy of the build. The checkbox starts unticked every time the window opens. Clicking a
 * version closes the window and the overlay and runs {@code /vcs place} for that version, as if typed. {@code Cancel}
 * goes back to the overlay.
 */
public final class VersionPickerScreen extends VersionGridScreen {
	/** Labels of the window's button and checkbox. */
	public static final String CANCEL = "Cancel";
	public static final String PASTE = "Overlapping paste";

	/** Height of the strip at the top of the window holding its header. */
	private static final int HEADER = 24;
	/** Height of the strip at the bottom of the window holding the checkbox and the cancel button. */
	private static final int FOOTER = 32;
	private static final int CANCEL_WIDTH = 80;
	private static final int ROW = 20;

	/** Whether the paste checkbox is ticked; kept while the window is resized, but not for the next window. */
	private boolean paste;

	public VersionPickerScreen(BuildBrowserScreen parent, BuildSummary build) {
		super(Component.literal("Which version of " + build.name() + " to place?"), parent, build);
	}

	/** The command that places {@code version} of {@code build}, or pastes it, without the slash. */
	static String placeCommand(BuildSummary build, BuildSummary.Version version, boolean paste) {
		return "vcs place " + build.name() + " " + version.version() + (paste ? " " + VcsCommandPlace.PASTE : "");
	}

	@Override
	protected int headerHeight() {
		return HEADER;
	}

	@Override
	protected int footerHeight() {
		return FOOTER;
	}

	@Override
	protected int minWidth() {
		// Room for the checkbox and Cancel side by side.
		int footer = GAP + Checkbox.getBoxSize(font) + 4 + font.width(PASTE) + 2 * GAP + CANCEL_WIDTH + GAP;
		return Math.max(super.minWidth(), footer);
	}

	@Override
	protected void extractHeader(GuiGraphicsExtractor graphics, Layout layout, int top) {
		graphics.centeredText(font, fit(title.getString(), layout.width() - 2 * GAP), width / 2, top + (HEADER - font.lineHeight) / 2 + 1, WHITE);
	}

	@Override
	protected void initFooter(Layout layout) {
		int row = layout.gridBottom() + (FOOTER - ROW) / 2;
		Checkbox checkbox = Checkbox.builder(Component.literal(PASTE), font)
			.pos(layout.left() + GAP, row + (ROW - Checkbox.getBoxSize(font)) / 2)
			.selected(paste)
			.onValueChange((box, value) -> paste = value)
			.build();
		checkbox.setTooltip(Tooltip.create(Component.literal(
			"Check this if you need to paste overlapping another build. The placed copy does not become tracked in MCVCS, and cannot overwrite any blocks.")));
		addRenderableWidget(checkbox);
		addRenderableWidget(Button.builder(Component.literal(CANCEL), button -> onClose())
			.bounds(layout.right() - GAP - CANCEL_WIDTH, row, CANCEL_WIDTH, ROW)
			.build());
	}

	@Override
	protected Component tooltip(BuildSummary.Version version) {
		return Component.literal((paste ? "Paste " : "Put ") + version.label() + " where you stand");
	}

	/** Closes the window and the overlay and runs {@code /vcs place} for {@code version}, as if typed. */
	@Override
	protected void clicked(BuildSummary.Version version) {
		LocalPlayer player = minecraft == null ? null : minecraft.player;
		if (minecraft != null) {
			minecraft.setScreen(null);
		}
		if (player != null) {
			// Sent as a command, so the server checks the permission and answers in chat the way it does for the command.
			player.connection.sendCommand(placeCommand(build, version, paste));
		}
	}

	/** The button or checkbox labelled {@code label}, for tests to click; null if there is none shown. */
	public @Nullable AbstractWidget widgetOf(String label) {
		return children().stream()
			.filter(child -> child instanceof AbstractWidget widget && widget.visible && widget.getMessage().getString().equals(label))
			.map(AbstractWidget.class::cast)
			.findFirst().orElse(null);
	}
}
