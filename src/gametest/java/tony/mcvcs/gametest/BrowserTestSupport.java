package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.read;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.schematic;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;

import java.util.function.Consumer;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import tony.mcvcs.build.BuildBox;
import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserKey;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.Thumbnail;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.network.BuildSummary;

/** Builds, worlds and mouse helpers shared by the builds overlay's game tests. */
@SuppressWarnings("UnstableApiUsage")
final class BrowserTestSupport {
	static final String TOWER = "gametest-browser-tower";
	/** 48 blocks, past the download limit {@link #inWorld} sets, so its preview waits for a click. */
	static final String HALL = "gametest-browser-hall";
	/** Longer than {@link tony.mcvcs.build.PreviewGrid#MAX_SIDE}, so its preview is sampled at every second block. */
	static final String BRIDGE = "gametest-browser-bridge";

	private BrowserTestSupport() {
	}

	/** Overlay settings with the previews turning at {@code rotation} degrees a second and a download limit of 40 blocks. */
	static ClientConfig.Settings settings(double rotation) {
		return ClientConfig.Settings.DEFAULT.withOverlay(rotation, ClientConfig.DEFAULT_CELL_SIZE, 40);
	}

	/**
	 * Runs {@code test} in a fresh world with cheats on and no builds, its previews held still so the screenshots show
	 * the same side every run.
	 */
	static void inWorld(ClientGameTestContext context, Consumer<TestSingleplayerContext> test) {
		resetBuilds();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			singleplayer.getConnection().waitForChunksRender();
			ClientConfig.override(settings(0.0));
			test.accept(singleplayer);
		} finally {
			ClientConfig.load();
		}
	}

	/**
	 * A 3x4x3 tower of stone bricks with glass in the middle and leaves on top, hovering over the ground. With two
	 * versions, the second has a gold top corner and the label 2.0.0. Leaves the tower's main copy selected.
	 */
	static BuildBox tower(ClientGameTestContext context, TestSingleplayerContext singleplayer, int versions) {
		BlockPos min = playerPos(singleplayer).offset(4, 3, 4);
		BlockPos max = min.offset(2, 3, 2);
		fillBox(singleplayer, min, max, Blocks.STONE_BRICKS.defaultBlockState(), min, Blocks.STONE_BRICKS.defaultBlockState());
		fillBox(singleplayer, min.above(), max.below(2), Blocks.GLASS.defaultBlockState(), min.above(), Blocks.GLASS.defaultBlockState());
		// Persistent, or with no log near they decay at random during the test.
		BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
		fillBox(singleplayer, min.above(3), max, leaves, min.above(3), Blocks.GRASS_BLOCK.defaultBlockState());
		create(context, singleplayer, TOWER, min, max);
		read(schematic(TOWER, 1));
		if (versions >= 2) {
			setBlock(singleplayer, max, Blocks.GOLD_BLOCK.defaultBlockState());
			runCommand(context, "vcs select " + TOWER);
			runCommand(context, "vcs save 2.0.0");
			read(schematic(TOWER, 2));
		}
		return new BuildBox(min, max);
	}

	/** A 4x3x4 hall of planks with a gold corner. Leaves it selected. */
	static BuildBox hall(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		BlockPos min = playerPos(singleplayer).offset(-8, 3, 4);
		BlockPos max = min.offset(3, 2, 3);
		fillBox(singleplayer, min, max, Blocks.OAK_PLANKS.defaultBlockState(), min, Blocks.GOLD_BLOCK.defaultBlockState());
		create(context, singleplayer, HALL, min, max);
		read(schematic(HALL, 1));
		return new BuildBox(min, max);
	}

	/** A 140x3x3 bridge of stone bricks with a gold stripe along its top, high in the air. Leaves it selected. */
	static BuildBox bridge(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		BlockPos min = playerPos(singleplayer).offset(-70, 10, -12);
		BlockPos max = min.offset(139, 2, 2);
		fillBox(singleplayer, min, max, Blocks.STONE_BRICKS.defaultBlockState(), min, Blocks.STONE_BRICKS.defaultBlockState());
		fillBox(singleplayer, min.offset(0, 2, 1), max.offset(0, 0, -1), Blocks.GOLD_BLOCK.defaultBlockState(), min.offset(0, 2, 1), Blocks.GOLD_BLOCK.defaultBlockState());
		create(context, singleplayer, BRIDGE, min, max);
		read(schematic(BRIDGE, 1));
		return new BuildBox(min, max);
	}

	/** Opens the overlay with {@code B} and waits for its list. */
	static void open(ClientGameTestContext context) {
		context.getInput().pressKey(BuildBrowserKey.KEY);
		context.waitForScreen(BuildBrowserScreen.class);
		context.waitFor(client -> BuildBrowser.listState() == BuildBrowser.ListState.LOADED);
	}

	/** Closes the open overlay with {@code B}. */
	static void close(ClientGameTestContext context) {
		context.getInput().pressKey(BuildBrowserKey.KEY);
		context.waitFor(client -> client.gui.screen() == null);
	}

	static BuildSummary summary(String name) {
		return BuildBrowser.builds().stream().filter(build -> build.name().equals(name)).findFirst().orElse(null);
	}

	/** The version the overlay lists {@code name} at, or 0 if it does not list it. */
	static int version(String name) {
		BuildSummary build = summary(name);
		return build == null ? 0 : build.version();
	}

	static void assertVersion(ClientGameTestContext context, String name, int expected) {
		int actual = context.computeOnClient(client -> version(name));
		if (actual != expected) {
			throw new AssertionError("Expected the overlay to show " + name + " at v" + expected + " but it shows v" + actual);
		}
	}

	/** Waits for the overlay to list {@code name} at {@code version} with its preview downloaded. */
	static void waitForReady(ClientGameTestContext context, String name, int version) {
		context.waitFor(client -> {
			BuildSummary build = summary(name);
			if (build == null || build.version() != version) {
				return false;
			}
			Thumbnail thumbnail = BuildBrowser.thumbnail(build);
			if (thumbnail != null && thumbnail.state() == Thumbnail.State.FAILED) {
				throw new AssertionError("Preview of " + name + " v" + version + " failed: " + thumbnail.failure());
			}
			return thumbnail != null && thumbnail.state() == Thumbnail.State.READY;
		});
	}

	/** Waits for the preview of every version of {@code name} to download. */
	static void waitForAllVersions(ClientGameTestContext context, String name) {
		context.waitFor(client -> {
			BuildSummary build = summary(name);
			return build != null && build.versions().stream().allMatch(version -> {
				Thumbnail thumbnail = BuildBrowser.thumbnail(build, version);
				return thumbnail != null && thumbnail.state() == Thumbnail.State.READY;
			});
		});
	}

	static ScreenRectangle cellOf(ClientGameTestContext context, String name) {
		return context.computeOnClient(client -> {
			ScreenRectangle found = client.gui.screen() instanceof BuildBrowserScreen screen ? screen.cellOf(name) : null;
			if (found == null) {
				throw new AssertionError("Expected a cell for " + name + " on " + client.gui.screen());
			}
			return found;
		});
	}

	/** Clicks the top left corner of the preview of {@code name}'s cell, clear of its buttons, as a player would. */
	static void click(ClientGameTestContext context, String name) {
		ScreenRectangle cell = cellOf(context, name);
		clickAt(context, cell.left() + 8, cell.top() + 8);
	}

	/** Moves the mouse onto the label of {@code name}'s cell, so its buttons show with the tooltip below them. */
	static void hover(ClientGameTestContext context, String name) {
		ScreenRectangle cell = cellOf(context, name);
		moveTo(context, cell.left() + 8, cell.bottom() - 4);
		context.waitTick();
	}

	/** Hovers {@code name}'s cell and clicks its button labelled {@code label}. */
	static void clickButton(ClientGameTestContext context, String name, String label) {
		hover(context, name);
		ScreenRectangle button = context.computeOnClient(client -> {
			Button found = client.gui.screen() instanceof BuildBrowserScreen screen ? screen.buttonOf(label) : null;
			if (found == null) {
				throw new AssertionError("Expected a " + label + " button on the cell of " + name);
			}
			return found.getRectangle();
		});
		clickCentre(context, button);
	}

	/** Opens the menu of {@code name}'s cell with its three dots and clicks its item labelled {@code item}. */
	static void clickMenuItem(ClientGameTestContext context, String name, String item) {
		clickButton(context, name, BuildBrowserScreen.MORE);
		clickButton(context, name, item);
	}

	/** Clicks the button labelled {@code label} in the overlay's header. */
	static void clickHeader(ClientGameTestContext context, String label) {
		ScreenRectangle button = context.computeOnClient(client -> {
			Button found = headerButton(client, label);
			if (found == null) {
				throw new AssertionError("Expected a " + label + " button on " + client.gui.screen());
			}
			return found.getRectangle();
		});
		clickCentre(context, button);
	}

	/** The overlay's header button labelled {@code label}, or null if the overlay has none. */
	static Button headerButton(Minecraft client, String label) {
		return client.gui.screen() instanceof BuildBrowserScreen screen ? screen.children().stream()
			.filter(child -> child instanceof Button found && found.getMessage().getString().equals(label))
			.map(Button.class::cast).findFirst().orElse(null) : null;
	}

	/** The overlay's header button labelled {@code label} if it is shown, or null. */
	static Button visibleHeaderButton(Minecraft client, String label) {
		Button button = headerButton(client, label);
		return button != null && button.visible ? button : null;
	}

	/** The header button labelled {@code left} sits to the left of the one labelled {@code right}. */
	static void assertLeftOf(ClientGameTestContext context, String left, String right) {
		context.runOnClient(client -> {
			if (headerButton(client, left).getRight() > headerButton(client, right).getX()) {
				throw new AssertionError("Expected " + left + " to the left of " + right);
			}
		});
	}

	/** The header button labelled {@code label} is the first one in the overlay's top left corner. */
	static void assertTopLeft(ClientGameTestContext context, String label) {
		context.runOnClient(client -> {
			Button button = headerButton(client, label);
			if (button.getX() > 8 || button.getY() > 8) {
				throw new AssertionError("Expected " + label + " in the top left corner but it is at " + button.getX() + ", " + button.getY());
			}
		});
	}

	/** Puts {@code value} into the open window's text field. */
	static void setField(ClientGameTestContext context, String value) {
		context.runOnClient(client -> field(client).setValue(value));
	}

	/** The open window's text field. */
	static EditBox field(Minecraft client) {
		return client.gui.screen().children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
	}

	/** Clicks the middle of {@code area}. */
	static void clickCentre(ClientGameTestContext context, ScreenRectangle area) {
		clickAt(context, area.left() + area.width() / 2.0, area.top() + area.height() / 2.0);
	}

	/** Clicks at {@code (x, y)} in GUI coordinates. */
	static void clickAt(ClientGameTestContext context, double x, double y) {
		moveTo(context, x, y);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);
	}

	/** Moves the mouse off every cell, so no tooltip covers the previews in a screenshot. */
	static void moveAway(ClientGameTestContext context) {
		moveTo(context, 1, 1);
	}

	/** Moves the mouse to {@code (x, y)} in GUI coordinates, which the window scales up by the GUI scale. */
	static void moveTo(ClientGameTestContext context, double x, double y) {
		double scale = context.computeOnClient(client -> {
			Window window = client.getWindow();
			return (double) window.getScreenWidth() / window.getGuiScaledWidth();
		});
		context.getInput().setCursorPos(x * scale, y * scale);
		context.waitTick();
	}

	/** Moves the mouse off the previews, waits for them to draw and takes a screenshot called {@code name}. */
	static void screenshot(ClientGameTestContext context, String name) {
		moveAway(context);
		context.waitTicks(2);
		context.takeScreenshot(name);
	}
}
