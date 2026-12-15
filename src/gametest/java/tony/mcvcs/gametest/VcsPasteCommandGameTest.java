package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.VcsTestSupport.blockAt;
import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.lookAt;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;
import static tony.mcvcs.gametest.VcsTestSupport.teleport;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildRegistry;
import tony.mcvcs.client.place.PlacePreviewKeys;
import tony.mcvcs.client.place.PlacePreviewStatus;
import tony.mcvcs.client.preview.PlacePreview;
import tony.mcvcs.client.preview.PreviewManager;

/**
 * {@code /vcs place <buildname> -p} pastes a build the way WorldEdit's {@code //paste -a} does: only its blocks that
 * are not air go into the world, inside another placement if need be, and no placement is made for them. It never
 * overwrites a block: one standing where a pasted block would go refuses the paste, though blocks where the build only
 * has air are left alone and do not count.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsPasteCommandGameTest extends VcsGameTest {
	private static final String DECO = "gametest-paste-deco";
	private static final String HOUSE = "gametest-paste-house";

	/** Every game message the client has received, filled on the client thread. */
	private static final List<Component> RECEIVED = new ArrayList<>();

	static {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> { if (!overlay) RECEIVED.add(VcsTestSupport.withoutPrefix(message)); });
	}

	@Override
	protected void run(ClientGameTestContext context) {
		resetBuilds();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			singleplayer.getClientLevel().waitForChunksRender();
			// The paste lands below the player's feet, so they spectate to stay put.
			runCommand(context, "gamemode spectator");
			BlockPos start = playerPos(singleplayer);

			// The decoration: a 3x3x3 box of air with stone in one corner, glass in the middle and gold in the far corner.
			BlockPos decoMin = start.offset(2, 1, 2);
			BlockPos decoMax = decoMin.offset(2, 2, 2);
			fillBox(singleplayer, decoMin, decoMax, Blocks.AIR.defaultBlockState(), decoMin, Blocks.STONE.defaultBlockState());
			setBlock(singleplayer, decoMin.offset(1, 1, 1), Blocks.GLASS.defaultBlockState());
			setBlock(singleplayer, decoMax, Blocks.GOLD_BLOCK.defaultBlockState());
			create(context, singleplayer, DECO, decoMin, decoMax);

			// The house: a 5x5x5 box with a plank floor and air above it, for the decoration to go inside.
			BlockPos house = start.offset(0, 1, 20);
			BlockPos houseMax = house.offset(4, 4, 4);
			fillBox(singleplayer, house, houseMax, Blocks.AIR.defaultBlockState(), house, Blocks.AIR.defaultBlockState());
			fillBox(singleplayer, house, house.offset(4, 0, 4), Blocks.OAK_PLANKS.defaultBlockState(), house, Blocks.OAK_PLANKS.defaultBlockState());
			create(context, singleplayer, HOUSE, house, houseMax);

			// Hovering over the house, the decoration hangs below the player's feet, inside it, just above the floor.
			teleport(singleplayer, house.offset(1, 4, 1));
			context.waitTicks(2);
			BlockPos pasteMin = playerPos(singleplayer).offset(0, -3, 0);
			if (!pasteMin.equals(house.offset(1, 1, 1))) {
				throw new AssertionError("Expected the paste to start at " + house.offset(1, 1, 1).toShortString() + " but it starts at " + pasteMin.toShortString());
			}
			// Dirt where the gold block would go is in the way; dirt where the decoration only has air is not.
			BlockPos underGold = pasteMin.offset(2, 2, 2);
			BlockPos underAir = pasteMin.offset(1, 0, 0);
			setBlock(singleplayer, underGold, Blocks.DIRT.defaultBlockState());
			setBlock(singleplayer, underAir, Blocks.DIRT.defaultBlockState());

			assertOnlyMessage(run(context, "vcs place " + DECO + " -p"), "Showing " + DECO + " v1 to paste (3x3x3)");
			context.waitFor(client -> {
				PlacePreview preview = PreviewManager.place();
				return preview != null && preview.paste() && preview.name().equals(DECO);
			});
			// The client sees it the same way: overlapping the house is fine, the one block under the gold is not.
			waitForRefusal(context, "1 block in the way");
			lookAt(context, house, houseMax);
			screenshotLastFrame(context, "mcvcs-vcs-paste-refused");
			assertOnlyMessage(run(context, "vcs confirmPlace"), "Pasting build " + DECO + " here would overwrite 1 block in the way");
			// -f does not make a paste overwrite anything.
			assertOnlyMessage(run(context, "vcs confirmPlace -f"), "Pasting build " + DECO + " here would overwrite 1 block in the way");
			assertBlock(singleplayer, underGold, Blocks.DIRT.defaultBlockState());

			// With the way cleared, it can go.
			setBlock(singleplayer, underGold, Blocks.AIR.defaultBlockState());
			waitForRefusal(context, null);
			screenshotLastFrame(context, "mcvcs-vcs-paste-preview");
			assertOnlyMessage(run(context, "vcs confirmPlace"), "Pasted " + DECO + " v1 (3 blocks) at " + pasteMin.toShortString());
			context.waitFor(client -> PreviewManager.place() == null);

			// Its blocks are there, and the dirt where it only had air is still there too.
			assertBlock(singleplayer, pasteMin, Blocks.STONE.defaultBlockState());
			assertBlock(singleplayer, pasteMin.offset(1, 1, 1), Blocks.GLASS.defaultBlockState());
			assertBlock(singleplayer, underGold, Blocks.GOLD_BLOCK.defaultBlockState());
			assertBlock(singleplayer, underAir, Blocks.DIRT.defaultBlockState());
			// No copy was made of either build.
			assertPlacements(singleplayer, DECO, List.of(Build.MAIN));
			assertPlacements(singleplayer, HOUSE, List.of(Build.MAIN));
			lookAt(context, house, houseMax);
			screenshotLastFrame(context, "mcvcs-vcs-paste");

			// Pasting again in the same spot is refused, the decoration's own blocks now being in the way.
			assertOnlyMessage(run(context, "vcs place " + DECO + " latest -p"), "Showing " + DECO + " v1 to paste");
			assertOnlyMessage(run(context, "vcs confirmPlace"), "Pasting build " + DECO + " here would overwrite 3 blocks in the way");
			assertOnlyMessage(run(context, "vcs cancelPlace"), "Dropped the copy of " + DECO + "; nothing was placed");
		}
	}

	/** Waits for the client to say the copy cannot be placed for {@code reason}, or that it can when null. */
	private static void waitForRefusal(ClientGameTestContext context, String reason) {
		context.waitFor(client -> {
			PlacePreviewStatus.refresh(client);
			return Objects.equals(PlacePreviewKeys.refusal(), reason);
		});
	}

	private static void assertBlock(TestSingleplayerContext singleplayer, BlockPos pos, BlockState expected) {
		BlockState actual = blockAt(singleplayer, pos);
		if (actual != expected) {
			throw new AssertionError("Expected " + expected + " at " + pos.toShortString() + " but found " + actual);
		}
	}

	private static void assertPlacements(TestSingleplayerContext singleplayer, String build, List<String> expected) {
		List<String> actual = singleplayer.getServer().computeOnServer(server ->
			BuildRegistry.find(server, build).map(Build::placementNames).orElse(List.of()));
		if (!actual.equals(expected)) {
			throw new AssertionError("Expected " + build + " to have copies " + expected + " but got " + actual);
		}
	}

	/** Runs {@code command} and returns every game message it produced, in order. */
	private static List<Component> run(ClientGameTestContext context, String command) {
		context.waitTicks(5);
		context.runOnClient(client -> RECEIVED.clear());
		runCommand(context, command);
		context.waitTicks(5);
		return context.computeOnClient(client -> List.copyOf(RECEIVED));
	}

	private static void assertOnlyMessage(List<Component> messages, String prefix) {
		if (messages.size() != 1 || !messages.get(0).getString().startsWith(prefix)) {
			throw new AssertionError("Expected only a message starting with '" + prefix + "' but got " + messages.stream().map(Component::getString).toList());
		}
	}
}
