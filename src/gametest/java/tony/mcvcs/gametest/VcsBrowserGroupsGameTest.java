package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.BRIDGE;
import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.TOWER;
import static tony.mcvcs.gametest.BrowserTestSupport.bridge;
import static tony.mcvcs.gametest.BrowserTestSupport.cellOf;
import static tony.mcvcs.gametest.BrowserTestSupport.clickHeader;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.tower;
import static tony.mcvcs.gametest.BrowserTestSupport.visibleHeaderButton;
import static tony.mcvcs.gametest.BrowserTestSupport.waitForReady;
import static tony.mcvcs.gametest.VcsTestSupport.buildFile;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import java.util.function.Consumer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.BuildGroup;
import tony.mcvcs.client.config.ClientConfig;

/**
 * The builds overlay's groups: creating a build records its author, which saving and renaming keep, and puts it under
 * "My builds"; one by another player, or by nobody known, goes under "Other". Groups start unfolded, clicking one folds
 * it, and it stays folded when the overlay is opened again. A group without builds is left out. Groups only show once
 * switched on in the settings; until then every build is listed together.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBrowserGroupsGameTest extends VcsGameTest {
	private static final String RENAMED = TOWER + "-renamed";

	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> checkGroups(context, singleplayer));
	}

	private static void checkGroups(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		tower(context, singleplayer, 2);
		hall(context, singleplayer);
		bridge(context, singleplayer);

		UUID player = singleplayer.getServer().computeOnServer(server -> server.getPlayerList().getPlayers().get(0).getUUID());
		assertAuthor(TOWER, player);
		runCommand(context, "vcs rename " + TOWER + " " + RENAMED);
		assertAuthor(RENAMED, player);

		// Groups are off unless switched on, so the builds have no rows above them.
		openDrawn(context);
		assertShown(context, BuildGroup.MINE, false);
		assertShown(context, BuildGroup.OTHER, false);
		assertListed(context, RENAMED, true);
		assertListed(context, HALL, true);
		assertListed(context, BRIDGE, true);
		screenshot(context, "mcvcs-builds-groups-off");
		close(context);
		context.runOnClient(client -> ClientConfig.override(ClientConfig.settings().withGroups(true)));

		// While every build is the player's own, there is nothing to show under Other.
		openDrawn(context);
		assertShown(context, BuildGroup.MINE, true);
		assertShown(context, BuildGroup.OTHER, false);
		close(context);

		// The hall as an older version of the mod wrote it, and the bridge as another player made it.
		editBuild(HALL, build -> build.remove("author"));
		editBuild(BRIDGE, build -> build.getAsJsonObject("author").addProperty("uuid", UUID.randomUUID().toString()));
		openDrawn(context);
		waitForReady(context, RENAMED, 2);
		assertShown(context, BuildGroup.MINE, true);
		assertShown(context, BuildGroup.OTHER, true);
		int other = context.computeOnClient(client -> visibleHeaderButton(client, BuildGroup.OTHER.label()).getY());
		if (cellOf(context, RENAMED).bottom() > other || cellOf(context, HALL).top() < other || cellOf(context, BRIDGE).top() < other) {
			throw new AssertionError("Expected only " + RENAMED + " above Other");
		}
		screenshot(context, "mcvcs-builds-groups");

		// Folding My builds hides its cells and moves Other up.
		clickHeader(context, BuildGroup.MINE.label());
		assertListed(context, RENAMED, false);
		assertListed(context, HALL, true);
		if (context.computeOnClient(client -> visibleHeaderButton(client, BuildGroup.OTHER.label()).getY()) >= other) {
			throw new AssertionError("Expected Other to move up once My builds is folded");
		}
		screenshot(context, "mcvcs-builds-groups-folded");

		// It is still folded when the overlay is opened again, until it is clicked once more.
		close(context);
		openDrawn(context);
		assertListed(context, RENAMED, false);
		clickHeader(context, BuildGroup.MINE.label());
		assertListed(context, RENAMED, true);

		clickHeader(context, BuildGroup.OTHER.label());
		assertListed(context, RENAMED, true);
		assertListed(context, HALL, false);
		assertListed(context, BRIDGE, false);
		// Folded groups outlive the world, so leave them all unfolded for the tests that follow.
		clickHeader(context, BuildGroup.OTHER.label());
		assertListed(context, HALL, true);
		close(context);
	}

	/** Opens the overlay and lets it draw its list once, which is when the groups' rows take their places. */
	private static void openDrawn(ClientGameTestContext context) {
		open(context);
		context.waitTicks(2);
	}

	private static void assertShown(ClientGameTestContext context, BuildGroup group, boolean expected) {
		boolean shown = context.computeOnClient(client -> visibleHeaderButton(client, group.label()) != null);
		if (shown != expected) {
			throw new AssertionError("Expected the group " + group.label() + (expected ? " to show" : " not to show"));
		}
	}

	private static void assertListed(ClientGameTestContext context, String name, boolean expected) {
		boolean listed = context.computeOnClient(client -> ((BuildBrowserScreen) client.gui.screen()).cellOf(name) != null);
		if (listed != expected) {
			throw new AssertionError("Expected " + (expected ? "a cell" : "no cell") + " for " + name);
		}
	}

	private static void assertAuthor(String name, UUID expected) {
		JsonObject author = readBuild(name).getAsJsonObject("author");
		if (author == null || !author.get("uuid").getAsString().equals(expected.toString()) || author.get("name").getAsString().isEmpty()) {
			throw new AssertionError("Expected " + expected + " with a name as the author of " + name + " but got " + author);
		}
	}

	private static JsonObject readBuild(String name) {
		try {
			return JsonParser.parseString(Files.readString(buildFile(name))).getAsJsonObject();
		} catch (IOException e) {
			throw new AssertionError("Failed to read " + buildFile(name), e);
		}
	}

	private static void editBuild(String name, Consumer<JsonObject> edit) {
		JsonObject build = readBuild(name);
		edit.accept(build);
		try {
			Files.writeString(buildFile(name), build.toString());
		} catch (IOException e) {
			throw new AssertionError("Failed to write " + buildFile(name), e);
		}
	}
}
