package tony.mcvcs.client.browser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.build.Build;
import tony.mcvcs.network.BuildSummary;

/**
 * The {@code Labels} item of a cell's menu in the builds overlay: every version of the build, see
 * {@link VersionGridScreen}, and below them the labels of the picked version, a field for a label and the buttons.
 * <ul>
 *   <li>Clicking a version picks it and shows its labels, each with a {@code ×} that runs
 *       {@code /vcs unlabel <label> <buildname>} as if typed.</li>
 *   <li>{@code Save label}, or Enter in the field, runs {@code /vcs label <version> <label> <buildname>}.</li>
 *   <li>Clicking a label changes it instead: the field takes it, and {@code Change label} runs
 *       {@code /vcs label <version> <label> <buildname> <old label>}, which renames it, moves it to the picked version,
 *       or both, in one step. Clicking it again stops changing it.</li>
 * </ul>
 * After each of these the window stays open, and opens again with the build as the server then has it. The button can
 * only be pressed once a version is picked and the field holds a label the build does not have yet. {@code Close} goes
 * back to the overlay.
 */
public final class LabelScreen extends VersionGridScreen {
	/** Labels of the window's buttons. */
	public static final String SAVE = "Save label";
	public static final String CHANGE = "Change label";
	public static final String CLOSE = "Close";
	/** Label of the button beside each label that removes it. */
	public static final String REMOVE = "×";

	private static final int PADDING = 6;
	private static final int ROW = 20;
	private static final int CHIP_GAP = 3;
	private static final int REMOVE_WIDTH = 16;
	private static final int BUTTON_WIDTH = 80;
	private static final int FIELD_MAX = 64;

	private BuildSummary.@Nullable Version chosen;
	/** What the field holds, kept across a resize of the window. */
	private String label;
	/** The label being changed, or null while a new one is being added. */
	private @Nullable String editing;
	/** Labels removed since the window opened, hidden until the window opens again with the build as it is now. */
	private final Set<String> removed = new HashSet<>();
	private @Nullable EditBox field;
	private @Nullable Button save;
	private final Map<String, Button> removeButtons = new HashMap<>();
	/** Top of the row of labels, where it says so when there are none. */
	private int chipTop;

	public LabelScreen(BuildBrowserScreen parent, BuildSummary build) {
		this(parent, build, null, "", null);
	}

	/** The window for {@code build} with version {@code chosen} picked, {@code label} typed and {@code editing} being changed. */
	private LabelScreen(BuildBrowserScreen parent, BuildSummary build, @Nullable Integer chosen, String label, @Nullable String editing) {
		super(Component.literal("Labels of " + build.name()), parent, build);
		this.label = label;
		this.editing = editing != null && versionOf(editing) != null ? editing : null;
		this.chosen = versions.stream().filter(version -> chosen != null && version.version() == chosen).findFirst().orElse(null);
		// With only one version there is nothing to pick.
		if (this.chosen == null && versions.size() == 1) {
			this.chosen = versions.getFirst();
		}
	}

	@Override
	protected boolean downloadsEveryPreview() {
		return true;
	}

	/** The version that has {@code tag}, unless it was removed; null if none has. */
	private BuildSummary.@Nullable Version versionOf(String tag) {
		if (removed.contains(tag)) {
			return null;
		}
		return versions.stream().filter(version -> version.tags().contains(tag)).findFirst().orElse(null);
	}

	@Override
	protected int minWidth() {
		// Room for both buttons side by side and for the hint on one line, even with a single version.
		int buttons = 2 * BUTTON_WIDTH + PADDING + 2 * PADDING;
		return Math.max(super.minWidth(), Math.max(buttons, font.width(hint()) + 2 * PADDING));
	}

	/** The line under the title saying what to do. */
	private String hint() {
		return editing == null ? "Pick a version and type a label" : "Type a new label or pick a version";
	}

	@Override
	protected int headerHeight() {
		return PADDING + font.lineHeight + 2 + font.lineHeight + PADDING;
	}

	@Override
	protected int footerHeight() {
		int rows = Math.max(1, chipRows(chips()));
		return PADDING + rows * ROW + (rows - 1) * CHIP_GAP + PADDING / 2 + ROW + PADDING / 2 + ROW + PADDING;
	}

	@Override
	protected void extractHeader(GuiGraphicsExtractor graphics, Layout layout, int top) {
		int y = top + PADDING;
		graphics.centeredText(font, fit(title.getString(), layout.width() - 2 * PADDING), width / 2, y, WHITE);
		graphics.centeredText(font, fit(hint(), layout.width() - 2 * PADDING), width / 2, y + font.lineHeight + 2, GREY);
	}

	/** The labels shown below the grid: the picked version's, and the one being changed wherever it is. */
	private List<String> chips() {
		List<String> chips = new ArrayList<>();
		if (chosen != null) {
			chosen.tags().stream().filter(tag -> !removed.contains(tag)).forEach(chips::add);
		}
		if (editing != null && !chips.contains(editing)) {
			chips.add(editing);
		}
		return chips;
	}

	/** How wide the button of {@code tag} is, short enough for it and its {@code ×} to fit one row. */
	private int chipWidth(String tag) {
		return Math.min(font.width(tag) + 10, panelWidth() - 2 * PADDING - REMOVE_WIDTH);
	}

	/** How many rows {@code chips} take, each a label and its {@code ×}, as many to a row as fit. */
	private int chipRows(List<String> chips) {
		int available = panelWidth() - 2 * PADDING;
		int rows = 0;
		int x = available;
		for (String tag : chips) {
			int width = chipWidth(tag) + REMOVE_WIDTH;
			if (x + CHIP_GAP + width > available) {
				rows++;
				x = width;
			} else {
				x += CHIP_GAP + width;
			}
		}
		return rows;
	}

	@Override
	protected void initFooter(Layout layout) {
		chipTop = layout.gridBottom() + PADDING;
		removeButtons.clear();
		List<String> chips = chips();
		int available = layout.width() - 2 * PADDING;
		int left = layout.left() + PADDING;
		int x = available;
		int y = chipTop - ROW - CHIP_GAP;
		for (String tag : chips) {
			int chipWidth = chipWidth(tag);
			if (x + CHIP_GAP + chipWidth + REMOVE_WIDTH > available) {
				x = 0;
				y += ROW + CHIP_GAP;
			} else {
				x += CHIP_GAP;
			}
			boolean changing = tag.equals(editing);
			Component message = changing ? Component.literal(tag).withStyle(ChatFormatting.GREEN) : Component.literal(tag);
			addRenderableWidget(Button.builder(message, button -> edit(tag))
				.bounds(left + x, y, chipWidth, ROW)
				.tooltip(Tooltip.create(Component.literal(changing ? "Stop changing this label" : "Change this label")))
				.build());
			removeButtons.put(tag, addRenderableWidget(Button.builder(Component.literal(REMOVE), button -> remove(tag))
				.bounds(left + x + chipWidth, y, REMOVE_WIDTH, ROW)
				.tooltip(Tooltip.create(Component.literal("Remove label " + tag)))
				.build()));
			x += chipWidth + REMOVE_WIDTH;
		}

		int fieldTop = layout.bottom() - PADDING - ROW - PADDING / 2 - ROW;
		int buttonTop = fieldTop + ROW + PADDING / 2;
		EditBox box = new EditBox(font, left, fieldTop, available, ROW, Component.literal("Label"));
		box.setMaxLength(FIELD_MAX);
		box.setHint(Component.literal("Label, e.g. with-roof").withStyle(ChatFormatting.DARK_GRAY));
		box.setValue(label);
		box.setResponder(value -> {
			label = value;
			updateSave();
		});
		addRenderableWidget(box);
		field = box;

		int buttonsLeft = width / 2 - BUTTON_WIDTH - PADDING / 2;
		save = addRenderableWidget(Button.builder(Component.literal(editing == null ? SAVE : CHANGE), button -> save())
			.bounds(buttonsLeft, buttonTop, BUTTON_WIDTH, ROW)
			.build());
		addRenderableWidget(Button.builder(Component.literal(CLOSE), button -> onClose())
			.bounds(buttonsLeft + BUTTON_WIDTH + PADDING, buttonTop, BUTTON_WIDTH, ROW)
			.build());
		updateSave();
		setInitialFocus(box);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		if (chips().isEmpty()) {
			String text = chosen == null ? "Pick a version to see its labels" : "v" + chosen.version() + " has no labels yet";
			graphics.centeredText(font, fit(text, panelWidth() - 2 * PADDING), width / 2, chipTop + (ROW - font.lineHeight) / 2, GREY);
		}
	}

	/** Lays the footer out again for what is picked and changed now, keeping the field focused. */
	private void refreshFooter() {
		rebuildWidgets();
		if (field != null) {
			setFocused(field);
		}
	}

	/** Why the label cannot be saved as it stands, or null when it can. */
	private @Nullable String refusal() {
		if (chosen == null) {
			return "Pick a version";
		}
		if (label.isEmpty()) {
			return "Type a label";
		}
		if (!Build.isValidTag(label)) {
			return "Use letters, digits, - _ + and dots, but not only digits";
		}
		if (editing != null && label.equals(editing) && chosen == versionOf(editing)) {
			return "Type a new label or pick another version";
		}
		for (BuildSummary.Version version : versions) {
			if (!label.equals(editing) && !removed.contains(label) && version.tags().contains(label)) {
				return "v" + version.version() + " already has this label";
			}
		}
		return null;
	}

	/** What pressing the button does, as its tooltip says when it can be pressed. */
	private String action() {
		BuildSummary.Version version = chosen;
		if (version == null) {
			return "";
		}
		if (editing == null) {
			return "Label v" + version.version() + " as " + label;
		}
		boolean moves = version != versionOf(editing);
		if (!moves) {
			return "Change label " + editing + " to " + label;
		}
		if (label.equals(editing)) {
			return "Move label " + editing + " to v" + version.version();
		}
		return "Change label " + editing + " to " + label + " and move it to v" + version.version();
	}

	/** Lets the button be pressed only when it can go ahead, and says why not otherwise. */
	private void updateSave() {
		if (save == null) {
			return;
		}
		String refusal = refusal();
		save.active = refusal == null;
		save.setTooltip(Tooltip.create(Component.literal(refusal == null ? action() : refusal)));
	}

	@Override
	protected boolean highlighted(BuildSummary.Version version) {
		return version == chosen;
	}

	@Override
	protected Component tooltip(BuildSummary.Version version) {
		return Component.literal((editing == null ? "Label " : "Move " + editing + " to ") + version.label());
	}

	@Override
	protected void clicked(BuildSummary.Version version) {
		chosen = version;
		refreshFooter();
	}

	/** Starts changing {@code tag}, putting it in the field, or stops if it is being changed already. */
	private void edit(String tag) {
		if (tag.equals(editing)) {
			editing = null;
			label = "";
		} else {
			editing = tag;
			label = tag;
		}
		refreshFooter();
	}

	/**
	 * Runs {@code /vcs unlabel} as if typed, leaving the window open; the label is hidden until the window opens again
	 * with the build as the server has it then.
	 */
	private void remove(String tag) {
		LocalPlayer player = minecraft == null ? null : minecraft.player;
		if (player == null) {
			return;
		}
		player.connection.sendCommand("vcs unlabel " + tag + " " + build.name());
		BuildBrowser.refreshAfterCommand();
		removed.add(tag);
		if (tag.equals(editing)) {
			editing = null;
			label = "";
		}
		refreshFooter();
	}

	/**
	 * Runs {@code /vcs label} as if typed, so the server checks the permission and the label and answers in chat the way
	 * it does for the command, and empties the field, leaving the window open; it opens again with the build as the
	 * server has it once the list arrives.
	 */
	private void save() {
		BuildSummary.Version version = chosen;
		LocalPlayer player = minecraft == null ? null : minecraft.player;
		if (version == null || refusal() != null || player == null) {
			return;
		}
		String replacing = editing;
		player.connection.sendCommand("vcs label " + version.version() + " " + label + " " + build.name() + (replacing == null ? "" : " " + replacing));
		BuildBrowser.refreshAfterCommand();
		if (replacing != null) {
			removed.add(replacing);
		}
		editing = null;
		label = "";
		refreshFooter();
	}

	/** Opens the window again once the server's list holds the build as it is now, keeping what was picked and typed. */
	@Override
	public void tick() {
		super.tick();
		if (minecraft == null || BuildBrowser.listState() != BuildBrowser.ListState.LOADED) {
			return;
		}
		BuildSummary fresh = BuildBrowser.builds().stream().filter(summary -> summary.name().equals(build.name())).findFirst().orElse(null);
		if (fresh == null) {
			onClose();
		} else if (!fresh.equals(build)) {
			minecraft.setScreen(new LabelScreen(parent, fresh, chosen == null ? null : chosen.version(), label, editing));
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		boolean typing = field != null && field.isFocused();
		if (event.isConfirmation() && typing) {
			save();
			return true;
		}
		// Typed into the field, the overlay's key is just a letter.
		if (typing && BuildBrowserKey.KEY.matches(event)) {
			return field.keyPressed(event);
		}
		return super.keyPressed(event);
	}

	/** Whether the save or change button can be pressed, for tests. */
	public boolean canPressSave() {
		return save != null && save.active;
	}

	/** The button labelled {@code label} as it is laid out now, for tests to click; null if there is none. */
	public @Nullable ScreenRectangle widgetOf(String label) {
		return children().stream()
			.filter(child -> child instanceof AbstractWidget widget && widget.getMessage().getString().equals(label))
			.map(child -> ((AbstractWidget) child).getRectangle())
			.findFirst().orElse(null);
	}

	/** The labels shown under the grid, in order, for tests. */
	public List<String> chipLabels() {
		return chips();
	}

	/** The {@code ×} beside label {@code tag} as it is laid out now, for tests to click; null if it is not shown. */
	public @Nullable ScreenRectangle removeButtonOf(String tag) {
		Button button = removeButtons.get(tag);
		return button == null ? null : button.getRectangle();
	}
}
