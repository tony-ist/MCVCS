package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.cellOf;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.moveAway;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.waitForReady;
import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.lookAt;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.putItem;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;
import static tony.mcvcs.gametest.VcsTestSupport.teleport;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;

import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.Orientation;
import tony.mcvcs.client.place.PlacePreviewBlocks;
import tony.mcvcs.client.preview.PreviewManager;

/**
 * Signs show in the previews of a build, with what is written on them: in the builds overlay, in the copy
 * {@code /vcs place} shows before it is placed, where they turn with the copy, and in the version {@code /vcs preview}
 * shows in place of the build. Told by the colours on the screen: the sign is the only teal thing in the build and its
 * text the only red one. A chest, drawn the same way, shows too.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsPreviewSignGameTest extends VcsGameTest {
	private static final String SIGN_NAME = "gametest-preview-sign";
	private static final String CHEST_NAME = "gametest-preview-chest";
	/** Solid blocks of colour once drawn, so there are plenty of pixels to find. */
	private static final String LINE = "█".repeat(8);
	/** Fewest pixels of a colour that count as the thing being drawn rather than a stray blend of others. */
	private static final int ENOUGH = 20;

	/** How many pixels are teal, as the board of a warped sign is, and how many red, as its text is. */
	private record Colors(int board, int text) {
	}

	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> check(context, singleplayer));
	}

	private static void check(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		runCommand(context, "gamemode spectator");

		// White concrete with a sign on its south side, the side the overlay's previews show while they are held still.
		BlockPos start = playerPos(singleplayer);
		BlockPos block = start.offset(4, 3, 4);
		BlockPos sign = block.south();
		setBlock(singleplayer, block, Blocks.CONCRETE.pick(DyeColor.WHITE).defaultBlockState());
		setBlock(singleplayer, sign, Blocks.WARPED_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, Direction.SOUTH));
		singleplayer.getServer().runOnServer(server -> {
			SignText.Mutable text = SignText.EMPTY.asMutable().setColor(DyeColor.RED).setTextGlowing(true);
			for (int line = 0; line < 4; line++) {
				text.setLine(line, Component.literal(LINE));
			}
			((SignBlockEntity) server.overworld().getBlockEntity(sign)).setText(text.asImmutable(), SignTextSlot.FRONT);
		});
		create(context, singleplayer, SIGN_NAME, block, sign);

		// A build of nothing but a chest with something in it.
		BlockPos chest = start.offset(-4, 3, 4);
		setBlock(singleplayer, chest, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH));
		putItem(singleplayer, chest, 0, new ItemStack(Items.DIAMOND));
		create(context, singleplayer, CHEST_NAME, chest, chest);

		open(context);
		waitForReady(context, SIGN_NAME, 1);
		waitForReady(context, CHEST_NAME, 1);
		moveAway(context);
		context.waitTicks(5);
		Path overlay = screenshotLastFrame(context, "mcvcs-builds-overlay-sign");
		ScreenRectangle cell = cellOf(context, SIGN_NAME);
		double width = context.computeOnClient(client -> (double) client.getWindow().getGuiScaledWidth());
		assertShown(colors(overlay, cell, width), "the builds overlay");
		if (wooden(overlay, cellOf(context, CHEST_NAME), width) < ENOUGH) {
			throw new AssertionError("Expected the chest in the builds overlay, see " + overlay);
		}
		close(context);

		// The copy being placed, high up and seen from the south, where nothing else is red or teal.
		BlockPos feet = start.offset(0, 20, 20);
		teleport(singleplayer, feet);
		context.waitTicks(2);
		runCommand(context, "vcs place " + SIGN_NAME);
		context.waitFor(client -> PreviewManager.place() != null && PlacePreviewBlocks.drawn());
		BuildBox box = context.computeOnClient(client -> PreviewManager.place().box());
		fillBox(singleplayer, box.min(), box.max(), Blocks.AIR.defaultBlockState(), box.min(), Blocks.AIR.defaultBlockState());
		teleport(singleplayer, box.max().offset(0, -1, 3));
		context.waitTicks(2);
		lookAt(context, box.min(), box.max());
		context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
		context.waitTicks(10);
		// Only the middle of the screen, where the copy is: the build itself stands in the distance below.
		ScreenRectangle middle = context.computeOnClient(client -> {
			int w = client.getWindow().getGuiScaledWidth();
			int h = client.getWindow().getGuiScaledHeight();
			return new ScreenRectangle(w / 4, h / 4, w / 2, h / 2);
		});
		Path placing = screenshotLastFrame(context, "mcvcs-vcs-place-sign");
		assertShown(colors(placing, middle, width), "the copy being placed");

		// Turned halfway round, the sign is behind the block, so its text faces away.
		turn(context, Orientation.of(Rotation.CLOCKWISE_180));
		Path turned = screenshotLastFrame(context, "mcvcs-vcs-place-sign-turned");
		if (colors(turned, middle, width).text() >= ENOUGH) {
			throw new AssertionError("Expected the sign to turn away with the copy, see " + turned);
		}
		turn(context, Orientation.NONE);
		assertShown(colors(screenshotLastFrame(context, "mcvcs-vcs-place-sign-turned-back"), middle, width), "the copy turned back");
		runCommand(context, "vcs cancelPlace");

		checkVersion(context, singleplayer, block, sign, middle, width);
	}

	/** {@code /vcs preview} shows the signs of the version it shows, not the ones standing in the world. */
	private static void checkVersion(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos block, BlockPos sign,
									 ScreenRectangle middle, double width) {
		// v2 has no sign, so the world has nothing to show where the one of v1 was.
		setBlock(singleplayer, sign, Blocks.AIR.defaultBlockState());
		runCommand(context, "vcs select " + SIGN_NAME);
		runCommand(context, "vcs save");
		runCommand(context, "vcs preview 1");
		context.waitFor(client -> PreviewManager.active() != null && PreviewManager.active().version() == 1);
		teleport(singleplayer, sign.offset(0, -1, 3));
		context.waitTicks(2);
		lookAt(context, block, sign);
		assertShown(colors(screenshotWorld(context, singleplayer, "mcvcs-vcs-preview-sign"), middle, width), "the previewed version");

		// A real sign with nothing written on it does not show through the preview.
		setBlock(singleplayer, sign, Blocks.WARPED_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, Direction.SOUTH));
		assertShown(colors(screenshotWorld(context, singleplayer, "mcvcs-vcs-preview-sign-over-real"), middle, width), "the version previewed over a real sign");

		runCommand(context, "vcs preview off");
		context.waitFor(client -> PreviewManager.active() == null);
		Path off = screenshotWorld(context, singleplayer, "mcvcs-vcs-preview-sign-off");
		Colors real = colors(off, middle, width);
		if (real.board() < ENOUGH || real.text() >= ENOUGH) {
			throw new AssertionError("Expected the real, empty sign once the preview is off but found " + real + ", see " + off);
		}
	}

	/** A screenshot without chat, taken once the world's chunks are drawn as they are now. */
	private static Path screenshotWorld(ClientGameTestContext context, TestSingleplayerContext singleplayer, String name) {
		context.waitTicks(5);
		singleplayer.getConnection().waitForChunksRender();
		context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
		context.waitTicks(5);
		return screenshotLastFrame(context, name);
	}

	/** Turns the copy being placed to face {@code orientation} and waits until it is drawn that way. */
	private static void turn(ClientGameTestContext context, Orientation orientation) {
		context.runOnClient(client -> PreviewManager.turnPlace(orientation));
		context.waitTicks(2);
		context.waitFor(client -> PlacePreviewBlocks.drawn());
		context.waitTicks(10);
	}

	private static void assertShown(Colors colors, String where) {
		if (colors.board() < ENOUGH) {
			throw new AssertionError("Expected the sign in " + where + " but found " + colors);
		}
		if (colors.text() < ENOUGH) {
			throw new AssertionError("Expected the text of the sign in " + where + " but found " + colors);
		}
	}

	private static Colors colors(Path screenshot, ScreenRectangle area, double guiWidth) {
		int[] found = new int[2];
		pixels(screenshot, area, guiWidth, (r, g, b) -> {
			// Clearly more green and blue than red, and neither the green of the outline nor the blue of the sky.
			if (g > r + 35 && b > r + 35 && Math.abs(g - b) < 25) {
				found[0]++;
			}
			if (r > g + 70 && r > b + 70) {
				found[1]++;
			}
		});
		return new Colors(found[0], found[1]);
	}

	/** How many pixels of {@code area} are the brown of a chest. */
	private static int wooden(Path screenshot, ScreenRectangle area, double guiWidth) {
		int[] found = new int[1];
		pixels(screenshot, area, guiWidth, (r, g, b) -> {
			if (r > g + 20 && g > b + 20) {
				found[0]++;
			}
		});
		return found[0];
	}

	@FunctionalInterface
	private interface Pixel {
		void accept(int r, int g, int b);
	}

	/** Hands over every pixel of {@code screenshot} in {@code area}, in GUI coordinates of a screen {@code guiWidth} wide. */
	private static void pixels(Path screenshot, ScreenRectangle area, double guiWidth, Pixel pixel) {
		BufferedImage image;
		try {
			image = ImageIO.read(screenshot.toFile());
		} catch (IOException e) {
			throw new AssertionError("Failed to read " + screenshot, e);
		}
		double scale = image.getWidth() / guiWidth;
		int left = (int) (area.left() * scale);
		int top = (int) (area.top() * scale);
		int right = Math.min(image.getWidth(), (int) (area.right() * scale));
		int bottom = Math.min(image.getHeight(), (int) (area.bottom() * scale));
		for (int y = top; y < bottom; y++) {
			for (int x = left; x < right; x++) {
				int rgb = image.getRGB(x, y);
				pixel.accept(rgb >> 16 & 0xFF, rgb >> 8 & 0xFF, rgb & 0xFF);
			}
		}
	}
}
