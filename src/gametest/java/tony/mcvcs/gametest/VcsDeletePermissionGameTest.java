package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.TOWER;
import static tony.mcvcs.gametest.BrowserTestSupport.clickButton;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.moveTo;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.tower;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;

import tony.mcvcs.build.BuildStorage;
import tony.mcvcs.client.browser.BuildBrowserScreen;

/**
 * A player at op level 2 uses the mod but may not delete builds: {@code /vcs delete} and {@code /vcs confirmDelete}
 * are unknown to them, {@code /vcs help} leaves them out, and the overlay greys out Delete with a tooltip saying why.
 * Back at the singleplayer owner's level, Delete works again.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsDeletePermissionGameTest extends VcsGameTest {
	/** Every game message the client has received, filled on the client thread. */
	private static final List<Component> RECEIVED = new ArrayList<>();

	static {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> { if (!overlay) RECEIVED.add(VcsTestSupport.withoutPrefix(message)); });
	}

	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> {
			tower(context, singleplayer, 1);
			try {
				setGuest(singleplayer, true);
				context.waitFor(client -> hasVcs(client) && !mayDelete(client));

				// Neither command runs, and the build stays.
				run(context, "vcs delete " + TOWER);
				run(context, "vcs confirmDelete");
				if (!Files.isDirectory(BuildStorage.directory(TOWER))) {
					throw new AssertionError("Expected a level-2 op not to delete " + TOWER);
				}

				// The help leaves out both, but still lists the rest.
				List<String> listing = run(context, "vcs help");
				if (listing.stream().anyMatch(line -> line.startsWith("? /vcs delete") || line.startsWith("? /vcs confirmDelete"))) {
					throw new AssertionError("Expected /vcs help to leave out delete for a level-2 op but got " + listing);
				}
				if (listing.stream().noneMatch(line -> line.startsWith("? /vcs save"))) {
					throw new AssertionError("Expected /vcs help to still list save but got " + listing);
				}
				List<String> deleteHelp = run(context, "vcs help delete");
				if (deleteHelp.size() != 1 || !deleteHelp.get(0).startsWith("No command /vcs delete")) {
					throw new AssertionError("Expected /vcs help delete to say there is no such command but got " + deleteHelp);
				}

				// In the overlay, Delete is greyed out and says why; clicking it opens nothing.
				open(context);
				clickButton(context, TOWER, BuildBrowserScreen.MORE);
				Button delete = context.computeOnClient(client -> ((BuildBrowserScreen) client.gui.screen()).buttonOf(BuildBrowserScreen.DELETE));
				if (delete == null || delete.active) {
					throw new AssertionError("Expected a greyed-out Delete in the menu but got " + delete);
				}
				// Hovered, so the screenshot shows the tooltip.
				moveTo(context, delete.getX() + delete.getWidth() / 2.0, delete.getY() + delete.getHeight() / 2.0);
				context.waitTicks(5);
				context.takeScreenshot("mcvcs-builds-overlay-delete-denied");
				context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
				context.waitTicks(5);
				if (!context.computeOnClient(client -> client.gui.screen() instanceof BuildBrowserScreen)) {
					throw new AssertionError("Expected a greyed-out Delete to open nothing");
				}
				close(context);
			} finally {
				setGuest(singleplayer, false);
			}

			// Back at the owner's level, the menu's Delete can be clicked again.
			context.waitFor(VcsDeletePermissionGameTest::mayDelete);
			open(context);
			clickButton(context, TOWER, BuildBrowserScreen.MORE);
			boolean active = context.computeOnClient(client -> {
				Button delete = ((BuildBrowserScreen) client.gui.screen()).buttonOf(BuildBrowserScreen.DELETE);
				return delete != null && delete.active;
			});
			if (!active) {
				throw new AssertionError("Expected Delete to be clickable for the singleplayer owner");
			}
			close(context);
		});
	}

	/**
	 * Makes the player a guest who may use commands, which is op level 2 as on a server, or the owner again. A world's
	 * owner has every permission whatever the ops list says, so the world is given another owner meanwhile.
	 */
	private static void setGuest(TestSingleplayerContext singleplayer, boolean guest) {
		singleplayer.getServer().runOnServer(server -> {
			server.setSingleplayerProfile(guest ? new GameProfile(new UUID(0, 1), "Owner") : server.getPlayerList().getPlayers().get(0).getGameProfile());
			// Also sends the player the commands they may run now.
			((IntegratedServer) server).setGuestCommandAccess(guest);
		});
	}

	/** The client's {@code /vcs} node, which the server sends only with the subcommands the player may run. */
	private static CommandNode<ClientSuggestionProvider> vcs(Minecraft client) {
		return client.getConnection().getCommands().getRoot().getChild("vcs");
	}

	private static boolean hasVcs(Minecraft client) {
		return vcs(client) != null;
	}

	private static boolean mayDelete(Minecraft client) {
		CommandNode<ClientSuggestionProvider> vcs = vcs(client);
		return vcs != null && vcs.getChild("delete") != null && vcs.getChild("confirmDelete") != null;
	}

	/** Runs {@code command} and returns the text of every game message it produced, in order. */
	private static List<String> run(ClientGameTestContext context, String command) {
		context.runOnClient(client -> RECEIVED.clear());
		runCommand(context, command);
		context.waitTicks(5);
		return context.computeOnClient(client -> RECEIVED.stream().map(Component::getString).toList());
	}
}
