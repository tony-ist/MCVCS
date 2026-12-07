package tony.mcvcs.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.screens.DisconnectedScreen;

import tony.mcvcs.network.ModVersionPayload;
import tony.mcvcs.network.VersionCheck;

/** A client with the same version as the server stays in the world; one with another version is disconnected. */
@SuppressWarnings("UnstableApiUsage")
public class VcsVersionCheckGameTest extends VcsGameTest {
	@Override
	protected void run(ClientGameTestContext context) {
		// Not closed: the disconnect below already leaves the world, which closing it would refuse.
		TestSingleplayerContext singleplayer = context.worldBuilder().create();
		singleplayer.getConnection().waitForChunksRender();
		context.waitTicks(5);
		if (!context.computeOnClient(client -> client.player != null && client.gui.screen() == null)) {
			singleplayer.close();
			throw new AssertionError("Expected to stay in the world with matching versions");
		}

		context.runOnClient(client -> ClientPlayNetworking.send(new ModVersionPayload("0.0.1-other")));
		context.waitForScreen(DisconnectedScreen.class);
		String expected = VersionCheck.mismatch(VersionCheck.version(), "0.0.1-other").getString();
		String shown = context.computeOnClient(client -> screenText(client.gui.screen()));
		if (!shown.contains(expected)) {
			throw new AssertionError("Expected the disconnect screen to say '" + expected + "' but it says " + shown);
		}
		context.waitTicks(2);
		context.takeScreenshot("mcvcs-version-mismatch");
		// Back to the title screen, where the next test expects to start.
		context.runOnClient(client -> client.gui.setScreen(new net.minecraft.client.gui.screens.TitleScreen()));
	}

	/** Every piece of text the screen shows: its title and the text of its widgets. */
	private static String screenText(net.minecraft.client.gui.screens.Screen screen) {
		StringBuilder text = new StringBuilder(screen.getTitle().getString());
		screen.children().forEach(child -> {
			if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget) {
				text.append(" | ").append(widget.getMessage().getString());
			}
		});
		return text.toString();
	}
}
