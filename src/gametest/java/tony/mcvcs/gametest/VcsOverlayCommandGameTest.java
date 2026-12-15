package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;

import tony.mcvcs.client.OverlayCommandSender;
import tony.mcvcs.network.OverlayCommandResultPayload;

/**
 * Commands the overlay runs through {@link OverlayCommandSender} come back with whether they worked and their replies.
 * By default the replies go to chat as if typed; given a handler, nothing reaches chat and the handler decides.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsOverlayCommandGameTest extends VcsGameTest {
	private static final String BUILD_NAME = "gametest-overlay-command";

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

			// Nothing selected: the handler hears the refusal, and chat stays empty.
			clearChat(context);
			OverlayCommandResultPayload refused = runWithHandler(context, "vcs deselect");
			assertResult(refused, false, "Nothing selected");
			assertChat(context, List.of());

			// Without a handler the same reply lands in chat, as if typed.
			clearChat(context);
			context.runOnClient(client -> OverlayCommandSender.run("vcs deselect"));
			context.waitTicks(5);
			assertChat(context, List.of("Nothing selected"));

			// A command the dispatcher does not understand fails with its own reply.
			OverlayCommandResultPayload unknown = runWithHandler(context, "vcs nosuchthing");
			if (unknown.success() || unknown.messages().isEmpty()) {
				throw new AssertionError("Expected a failure with a reply for an unknown command but got " + describe(unknown));
			}

			BlockPos min = playerPos(singleplayer).offset(2, 0, 2);
			BlockPos max = min.offset(2, 1, 1);
			fillBox(singleplayer, min, max, Blocks.STONE.defaultBlockState(), min, Blocks.STONE.defaultBlockState());
			create(context, singleplayer, BUILD_NAME, min, max);

			// With a build selected, the same command works.
			clearChat(context);
			OverlayCommandResultPayload deselected = runWithHandler(context, "vcs deselect");
			assertResult(deselected, true, "Deselected " + BUILD_NAME);
			assertChat(context, List.of());
		}
	}

	/** Runs {@code command} with a handler and waits for its answer. */
	private static OverlayCommandResultPayload runWithHandler(ClientGameTestContext context, String command) {
		AtomicReference<OverlayCommandResultPayload> answer = new AtomicReference<>();
		context.runOnClient(client -> OverlayCommandSender.run(command, answer::set));
		context.waitFor(client -> answer.get() != null);
		return answer.get();
	}

	private static void clearChat(ClientGameTestContext context) {
		context.runOnClient(client -> RECEIVED.clear());
	}

	private static void assertResult(OverlayCommandResultPayload result, boolean success, String message) {
		if (result.success() != success || result.messages().size() != 1 || !VcsTestSupport.withoutPrefix(result.messages().get(0)).getString().startsWith(message)) {
			throw new AssertionError("Expected " + (success ? "success" : "failure") + " with '" + message + "' but got " + describe(result));
		}
	}

	private static void assertChat(ClientGameTestContext context, List<String> expected) {
		List<String> received = context.computeOnClient(client -> RECEIVED.stream().map(Component::getString).toList());
		if (!received.equals(expected)) {
			throw new AssertionError("Expected chat " + expected + " but got " + received);
		}
	}

	private static String describe(OverlayCommandResultPayload result) {
		return (result.success() ? "success" : "failure") + " " + result.messages().stream().map(Component::getString).toList();
	}
}
