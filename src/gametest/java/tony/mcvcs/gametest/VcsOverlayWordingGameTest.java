package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.lwjgl.glfw.GLFW;

import tony.mcvcs.build.Build;
import tony.mcvcs.client.OverlayCommandSender;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.CheckoutScreen;
import tony.mcvcs.client.browser.CommitScreen;
import tony.mcvcs.client.place.PlacePreviewKeys;
import tony.mcvcs.network.OverlayCommandResultPayload;

/**
 * Replies to commands the overlay runs point to its buttons and the mod's keys, named as the player has them bound,
 * where the same reply to a typed command points to other commands.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsOverlayWordingGameTest extends VcsGameTest {
	private static final String BUILD_NAME = "gametest-overlay-wording";
	private static final String NEIGHBOUR_NAME = "gametest-overlay-neighbour";
	private static final String LABEL = BUILD_NAME + "/" + Build.MAIN;
	private static final String NEIGHBOUR_LABEL = NEIGHBOUR_NAME + "/" + Build.MAIN;

	@Override
	protected void run(ClientGameTestContext context) {
		resetBuilds();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			singleplayer.getConnection().waitForChunksRender();

			// A 2x2x2 stone cube in the air.
			BlockPos min = playerPos(singleplayer).offset(4, 3, 4);
			BlockPos max = min.offset(1, 1, 1);
			fillBox(singleplayer, min, max, Blocks.STONE.defaultBlockState(), min, Blocks.STONE.defaultBlockState());
			create(context, singleplayer, BUILD_NAME, min, max);

			// Placing and pasting.
			assertReply(context, "vcs place " + BUILD_NAME, "; hold Left Alt and scroll to move it, then press Numpad 5 to place it. To drop it, press B and click "
				+ withoutIcon(BuildBrowserScreen.CANCEL_PLACE));
			assertReply(context, "vcs place " + BUILD_NAME + " latest -p", "; hold Left Alt and scroll to move it, then press Numpad 5 to paste it. To drop it, press B and click "
				+ withoutIcon(BuildBrowserScreen.CANCEL_PLACE));

			// Rebound, the keys go by their new names.
			rebind(context, PlacePreviewKeys.CONFIRM, GLFW.GLFW_KEY_KP_0);
			rebind(context, PlacePreviewKeys.SCROLL, GLFW.GLFW_KEY_G);
			try {
				assertReply(context, "vcs place " + BUILD_NAME, "; hold G and scroll to move it, then press Numpad 0 to place it. To drop it, press B and click "
					+ withoutIcon(BuildBrowserScreen.CANCEL_PLACE));
			} finally {
				rebind(context, PlacePreviewKeys.CONFIRM, GLFW.GLFW_KEY_KP_5);
				rebind(context, PlacePreviewKeys.SCROLL, GLFW.GLFW_KEY_LEFT_ALT);
			}
			runCommand(context, "vcs cancelPlace");

			// Resizing, and confirming it with nothing moved.
			assertReply(context, "vcs resize", "; hold Left Alt and scroll to move the side you are looking at, then press Numpad 5 to save. To stop, press B and click "
				+ withoutIcon(BuildBrowserScreen.CANCEL_RESIZE));
			assertReply(context, "vcs confirmResize", " is unchanged; hold Left Alt and scroll to move a side first, or press B and click "
				+ withoutIcon(BuildBrowserScreen.CANCEL_RESIZE) + " to stop");
			runCommand(context, "vcs cancelResize");

			// Changes, with none yet and then with one.
			assertReply(context, "vcs changes", "; new changes will be highlighted as you build. To stop, press B and click " + BuildBrowserScreen.HIDE_DIFF);
			setBlock(singleplayer, max, Blocks.GOLD_BLOCK.defaultBlockState());
			assertReply(context, "vcs changes", "(0 added, 0 removed, 1 changed). To hide them, press B and click " + BuildBrowserScreen.HIDE_DIFF);
			runCommand(context, "vcs changes off");

			// Saved without fitting while a block touches the box; fitted after, v3 is one block wider than v1.
			BlockPos outside = max.east();
			setBlock(singleplayer, outside, Blocks.GOLD_BLOCK.defaultBlockState());
			assertReply(context, "vcs save", "were not saved; press B and click " + BuildBrowserScreen.COMMIT + ", then tick " + CommitScreen.FIT + " to save them too");
			runCommand(context, "vcs fit");

			// Back to v1, then v3 again with a block where it needs space, and with another build there.
			assertReply(context, "vcs load 1", "Loaded " + LABEL + " v1 (2x2x2, 8 blocks)");
			setBlock(singleplayer, outside, Blocks.DIRT.defaultBlockState());
			assertReply(context, "vcs load 3", "overwriting 1 block in the way; clear them or tick " + CheckoutScreen.OVERRIDE + " when you load to overwrite them");
			create(context, singleplayer, NEIGHBOUR_NAME, outside, outside);
			runCommand(context, "vcs select " + BUILD_NAME);
			assertReply(context, "vcs load 3", "overlapping " + NEIGHBOUR_LABEL + "; copies can't overlap. Select " + NEIGHBOUR_LABEL + ", then use "
				+ BuildBrowserScreen.RESIZE + " or " + BuildBrowserScreen.UNPLACE + " under " + BuildBrowserScreen.HEADER_MORE);

			// A name that is taken, by a build in this world and by one that is not.
			assertReply(context, "vcs create " + BUILD_NAME, " already exists; press B and click " + BuildBrowserScreen.SELECT + " on it, or choose another name");
			runCommand(context, "vcs unplace -f");
			assertReply(context, "vcs create " + BUILD_NAME, " already exists; press B and click " + BuildBrowserScreen.PLACE
				+ " on it to put it in this world, or choose another name");

			// Typed, the same replies keep naming commands, with the keys still named by the client. Shown in chat last, for
			// the screenshot, next to the overlay's.
			context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
			context.runOnClient(client -> OverlayCommandSender.run("vcs place " + BUILD_NAME));
			context.waitTicks(5);
			runCommand(context, "vcs place " + BUILD_NAME);
			context.waitTicks(5);
			screenshotLastFrame(context, "mcvcs-overlay-wording");
			runCommand(context, "vcs cancelPlace");
		}
	}

	/** {@code label} of a button without the icon and the space it starts with. */
	private static String withoutIcon(String label) {
		return label.substring(2);
	}

	private static void rebind(ClientGameTestContext context, KeyMapping mapping, int key) {
		context.runOnClient(client -> {
			mapping.setKey(InputConstants.Type.KEYSYM.getOrCreate(key));
			KeyMapping.resetMapping();
		});
	}

	/** Runs {@code command} as the overlay does; its last reply has to end with {@code ending}, and none may name a command. */
	private static void assertReply(ClientGameTestContext context, String command, String ending) {
		AtomicReference<OverlayCommandResultPayload> answer = new AtomicReference<>();
		context.runOnClient(client -> OverlayCommandSender.run(command, answer::set));
		context.waitFor(client -> answer.get() != null);
		List<String> replies = context.computeOnClient(client -> answer.get().messages().stream().map(message -> message.getString()).toList());
		if (replies.isEmpty() || !replies.getLast().endsWith(ending) || replies.stream().anyMatch(reply -> reply.contains("/vcs") || reply.contains("-f"))) {
			throw new AssertionError("Expected the reply to '" + command + "' to end with '" + ending + "' and name no command but got " + replies);
		}
	}
}
