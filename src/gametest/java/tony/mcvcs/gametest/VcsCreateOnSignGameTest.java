package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.VcsTestSupport.blockAt;
import static tony.mcvcs.gametest.VcsTestSupport.lookAt;
import static tony.mcvcs.gametest.VcsTestSupport.mainBox;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;

import java.nio.file.Files;
import java.util.Optional;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;

import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.BuildRegistry;
import tony.mcvcs.build.BuildStorage;
import tony.mcvcs.client.selection.PendingClickHighlight;

/**
 * The punch {@code /vcs create} waits for leaves a sign as it was on the client too, text included, though in creative
 * the client breaks what it punches without asking the server: whether the sign itself is punched or the block holding
 * it up, and however long the button is held.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsCreateOnSignGameTest extends VcsGameTest {
	private static final String SIGN_NAME = "gametest-sign-punched";
	private static final String SUPPORT_NAME = "gametest-sign-support";
	private static final String BOX_NAME = "gametest-sign-box";
	private static final String TEXT = "Hello";

	@Override
	protected void run(ClientGameTestContext context) {
		resetBuilds();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			singleplayer.getConnection().waitForChunksRender();
			runCommand(context, "gamemode creative");

			// In front of the player a stone with a sign on its near side, and to the right a stone with a sign on top.
			BlockPos player = playerPos(singleplayer);
			BlockPos stone = player.offset(0, 1, 3);
			BlockPos wallSign = stone.north();
			BlockPos support = player.offset(-2, 1, 2);
			BlockPos standingSign = support.above();
			setBlock(singleplayer, stone, Blocks.STONE.defaultBlockState());
			setBlock(singleplayer, wallSign, Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, Direction.NORTH));
			setBlock(singleplayer, support, Blocks.STONE.defaultBlockState());
			setBlock(singleplayer, standingSign, Blocks.OAK_SIGN.defaultBlockState());
			write(singleplayer, wallSign);
			write(singleplayer, standingSign);
			context.waitFor(client -> TEXT.equals(text(client, wallSign)) && TEXT.equals(text(client, standingSign)));

			// Punching the sign itself.
			arm(context, "vcs create " + SIGN_NAME);
			lookAt(context, wallSign, wallSign);
			context.getInput().pressKey(options -> options.keyAttack);
			assertTextStays(context, wallSign);
			assertBox(context, singleplayer, SIGN_NAME, new BuildBox(wallSign, stone));
			screenshotLastFrame(context, "mcvcs-vcs-create-on-sign");

			// Punching the block that holds a sign up.
			arm(context, "vcs create " + SUPPORT_NAME);
			lookAt(context, support, support);
			context.getInput().pressKey(options -> options.keyAttack);
			assertTextStays(context, standingSign);
			assertBox(context, singleplayer, SUPPORT_NAME, new BuildBox(support, standingSign));

			// Holding the button on the first of two corners picks just that corner and breaks nothing.
			arm(context, "vcs create " + BOX_NAME + " -b");
			lookAt(context, wallSign, wallSign);
			context.getInput().holdKey(options -> options.keyAttack);
			try {
				assertTextStays(context, wallSign);
			} finally {
				context.getInput().releaseKey(options -> options.keyAttack);
			}
			context.waitTicks(5);
			context.waitFor(client -> PendingClickHighlight.armed() && wallSign.equals(PendingClickHighlight.corner()));
			if (Files.exists(BuildStorage.directory(BOX_NAME)) || !blockAt(singleplayer, wallSign).is(Blocks.OAK_WALL_SIGN)) {
				throw new AssertionError("Expected a held punch to only pick the first corner");
			}
			runCommand(context, "vcs cancelCreate");
			context.waitFor(client -> !PendingClickHighlight.armed());

			// With nothing waiting for a click, a punch breaks the sign as it always does.
			context.getInput().pressKey(options -> options.keyAttack);
			context.waitTicks(5);
			if (!blockAt(singleplayer, wallSign).isAir()) {
				throw new AssertionError("Expected an ordinary punch to break the sign");
			}
		}
	}

	private static void arm(ClientGameTestContext context, String command) {
		runCommand(context, command);
		context.waitFor(client -> PendingClickHighlight.armed());
	}

	private static void write(TestSingleplayerContext singleplayer, BlockPos pos) {
		singleplayer.getServer().runOnServer(server -> {
			SignBlockEntity sign = (SignBlockEntity) server.overworld().getBlockEntity(pos);
			sign.updateText(text -> text.asMutable().setLine(0, Component.literal(TEXT)).asImmutable(), SignTextSlot.FRONT);
		});
	}

	/** The first line of the sign the client has at {@code pos}, or null if it has none there. */
	private static String text(Minecraft client, BlockPos pos) {
		return client.level.getBlockEntity(pos) instanceof SignBlockEntity sign ? sign.getText(SignTextSlot.FRONT).getMessages(false).getFirst().getString() : null;
	}

	/** The client shows the sign with its text on every one of the next ticks, long enough for the server to have answered. */
	private static void assertTextStays(ClientGameTestContext context, BlockPos pos) {
		for (int tick = 0; tick < 15; tick++) {
			String text = context.computeOnClient(client -> text(client, pos));
			if (!TEXT.equals(text)) {
				throw new AssertionError("Expected the client's sign to keep saying '" + TEXT + "' but after " + tick + " ticks it has " + text);
			}
			context.waitTick();
		}
	}

	private static void assertBox(ClientGameTestContext context, TestSingleplayerContext singleplayer, String name, BuildBox box) {
		Optional<Build> build = singleplayer.getServer().computeOnServer(server -> BuildRegistry.find(server, name));
		if (build.isEmpty() || !mainBox(build.get()).equals(box)) {
			throw new AssertionError("Expected build '" + name + "' with box " + box + " but got " + build.orElse(null));
		}
	}
}
