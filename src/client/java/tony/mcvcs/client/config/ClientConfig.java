package tony.mcvcs.client.config;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.MCVCS;
import tony.mcvcs.diff.ChangeKind;

/**
 * The client's own settings, in {@code config/mcvcs.json} next to every other mod's config, holding what belongs to
 * neither the key binds screen nor the server: how the builds overlay draws its grid, see
 * {@link tony.mcvcs.client.browser.BuildBrowserScreen}, and whether placements are labelled and the selected one
 * outlined in the world.
 * <pre>
 * {
 *   "rotationSpeed": 36.0,
 *   "cellSize": 96,
 *   "autoDownloadLimit": 1000000,
 *   "showGroups": false,
 *   "showLabels": true,
 *   "showSelectionBox": true,
 *   "changesOpacity": 75,
 *   "changesOnTop": false,
 *   "liveChanges": true,
 *   "addedColor": "#4CE05A",
 *   "removedColor": "#F04A4A",
 *   "changedColor": "#7FAEFF"
 * }
 * </pre>
 * The settings can be changed in game on {@link ClientConfigScreen}, which the builds overlay's Settings item and Mod
 * Menu's Config button open.
 * The file is written with its defaults the first time the client starts without one, so there is something to edit,
 * and read again whenever a world or server is joined, so an edit takes hold without restarting the game. A file
 * that cannot be read is logged and ignored, leaving the settings as they were: a typo in it must not stop the mod
 * from working. Settings the file does not know, such as ones older versions of the mod wrote, are ignored.
 */
public final class ClientConfig {
	/** How fast the previews turn, in degrees per second, unless the config says otherwise: one turn every 10 seconds. */
	public static final double DEFAULT_ROTATION_SPEED = 36.0;
	/** Fastest the previews may turn: two turns a second, past which they only flicker. */
	public static final double MAX_ROTATION_SPEED = 720.0;
	/** Width and height of a preview in the overlay, in GUI pixels, unless the config says otherwise. */
	public static final int DEFAULT_CELL_SIZE = 96;
	/** Smallest preview the config may ask for; below this the name under it no longer fits. */
	public static final int MIN_CELL_SIZE = 48;
	/** Largest preview the config may ask for. */
	public static final int MAX_CELL_SIZE = 512;
	/** Biggest build, in blocks of its box, whose preview is downloaded as soon as the overlay opens, unless the config says otherwise. */
	public static final int DEFAULT_AUTO_DOWNLOAD_LIMIT = 1_000_000;
	/** How opaque the highlighted changes are, in percent, unless the config says otherwise. */
	public static final int DEFAULT_CHANGES_OPACITY = 75;
	/** Faintest the highlighted changes may be; any fainter and they are lost. */
	public static final int MIN_CHANGES_OPACITY = 10;
	/** Colors (RGB) of the highlighted changes, unless the config says otherwise: green added, red removed, light blue changed. */
	public static final int DEFAULT_ADDED_COLOR = 0x4CE05A;
	public static final int DEFAULT_REMOVED_COLOR = 0xF04A4A;
	public static final int DEFAULT_CHANGED_COLOR = 0x7FAEFF;
	/** Where the settings live, {@code config/mcvcs.json} in the game directory. */
	public static final String FILE = "mcvcs.json";

	/** An RGB color written as {@code #RRGGBB}, the way color pickers and the web spell it. */
	public static final Codec<Integer> COLOR_CODEC = Codec.STRING.comapFlatMap(
		text -> {
			Integer rgb = parseColor(text);
			return rgb == null ? DataResult.error(() -> "Not a #RRGGBB color: " + text) : DataResult.success(rgb);
		},
		ClientConfig::formatColor
	);

	/** {@code text} as an RGB color, with or without its leading {@code #}; null if it is not six hex digits. */
	public static @Nullable Integer parseColor(String text) {
		String hex = text.trim();
		if (hex.startsWith("#")) {
			hex = hex.substring(1);
		}
		if (!hex.matches("[0-9a-fA-F]{6}")) {
			return null;
		}
		return Integer.parseInt(hex, 16);
	}

	/** {@code rgb} as {@code #RRGGBB}. */
	public static String formatColor(int rgb) {
		return String.format("#%06X", rgb & 0xFFFFFF);
	}

	/**
	 * The settings as the file holds them. A value outside its range is refused by the codec, which leaves the whole
	 * file ignored rather than half applied.
	 *
	 * @param rotationSpeed     how fast the previews in the builds overlay turn, in degrees per second; 0 stops them
	 * @param cellSize          width and height of each preview in the builds overlay, in GUI pixels
	 * @param autoDownloadLimit biggest build, in blocks of its box, whose preview the overlay downloads by itself;
	 *                          bigger ones wait for a click, and 0 makes every one wait
	 * @param showGroups        whether the builds overlay sorts the builds into groups, see
	 *                          {@link tony.mcvcs.client.browser.BuildGroup}, or lists them all together
	 * @param showLabels        whether placements have their names floating above them, see
	 *                          {@link tony.mcvcs.client.label.BuildLabelRenderer}
	 * @param showSelectionBox  whether the selected placement is outlined, see
	 *                          {@link tony.mcvcs.client.selection.SelectionBoxRenderer}; a version previewed there is
	 *                          outlined either way
	 * @param changesOpacity    how opaque the highlighted changes are, in percent, see
	 *                          {@link tony.mcvcs.client.diff.DiffHighlightRenderer}
	 * @param changesOnTop      whether the highlighted changes show through the blocks in front of them
	 * @param liveChanges       whether the highlighted changes follow the world as blocks change, see
	 *                          {@link tony.mcvcs.network.LiveDiffSender}, or stay as they were when shown
	 * @param addedColor        color (RGB) of blocks added since the compared version
	 * @param removedColor      color (RGB) of blocks removed since the compared version
	 * @param changedColor      color (RGB) of blocks swapped for others since the compared version
	 */
	public record Settings(
		double rotationSpeed, int cellSize, int autoDownloadLimit, boolean showGroups, boolean showLabels, boolean showSelectionBox, int changesOpacity,
		boolean changesOnTop, boolean liveChanges, int addedColor, int removedColor, int changedColor
	) {
		public static final Settings DEFAULT = new Settings(DEFAULT_ROTATION_SPEED, DEFAULT_CELL_SIZE, DEFAULT_AUTO_DOWNLOAD_LIMIT, false, true, true, DEFAULT_CHANGES_OPACITY,
			false, true, DEFAULT_ADDED_COLOR, DEFAULT_REMOVED_COLOR, DEFAULT_CHANGED_COLOR);
		/** Reading only: a missing setting falls back to its default, so a file need only name what it changes. */
		public static final Codec<Settings> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.doubleRange(0.0, MAX_ROTATION_SPEED).optionalFieldOf("rotationSpeed", DEFAULT_ROTATION_SPEED).forGetter(Settings::rotationSpeed),
			Codec.intRange(MIN_CELL_SIZE, MAX_CELL_SIZE).optionalFieldOf("cellSize", DEFAULT_CELL_SIZE).forGetter(Settings::cellSize),
			Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("autoDownloadLimit", DEFAULT_AUTO_DOWNLOAD_LIMIT).forGetter(Settings::autoDownloadLimit),
			Codec.BOOL.optionalFieldOf("showGroups", false).forGetter(Settings::showGroups),
			Codec.BOOL.optionalFieldOf("showLabels", true).forGetter(Settings::showLabels),
			Codec.BOOL.optionalFieldOf("showSelectionBox", true).forGetter(Settings::showSelectionBox),
			Codec.intRange(MIN_CHANGES_OPACITY, 100).optionalFieldOf("changesOpacity", DEFAULT_CHANGES_OPACITY).forGetter(Settings::changesOpacity),
			Codec.BOOL.optionalFieldOf("changesOnTop", false).forGetter(Settings::changesOnTop),
			Codec.BOOL.optionalFieldOf("liveChanges", true).forGetter(Settings::liveChanges),
			COLOR_CODEC.optionalFieldOf("addedColor", DEFAULT_ADDED_COLOR).forGetter(Settings::addedColor),
			COLOR_CODEC.optionalFieldOf("removedColor", DEFAULT_REMOVED_COLOR).forGetter(Settings::removedColor),
			COLOR_CODEC.optionalFieldOf("changedColor", DEFAULT_CHANGED_COLOR).forGetter(Settings::changedColor)
		).apply(instance, Settings::new));

		/** These settings, with live changes switched as given. */
		public Settings withLiveChanges(boolean live) {
			return new Settings(rotationSpeed, cellSize, autoDownloadLimit, showGroups, showLabels, showSelectionBox, changesOpacity, changesOnTop, live, addedColor, removedColor, changedColor);
		}

		/** These settings, with the display of labels and of the selection box switched as given. */
		public Settings withDisplay(boolean labels, boolean selectionBox) {
			return new Settings(rotationSpeed, cellSize, autoDownloadLimit, showGroups, labels, selectionBox, changesOpacity, changesOnTop, liveChanges, addedColor, removedColor, changedColor);
		}

		/** These settings, with the previews turning at {@code speed}, {@code cellSize} big and loading up to {@code autoDownloadLimit} blocks by themselves. */
		public Settings withOverlay(double speed, int size, int limit) {
			return new Settings(speed, size, limit, showGroups, showLabels, showSelectionBox, changesOpacity, changesOnTop, liveChanges, addedColor, removedColor, changedColor);
		}

		/** These settings, with the groups in the builds overlay switched as given. */
		public Settings withGroups(boolean groups) {
			return new Settings(rotationSpeed, cellSize, autoDownloadLimit, groups, showLabels, showSelectionBox, changesOpacity, changesOnTop, liveChanges, addedColor, removedColor, changedColor);
		}

		/** These settings, with the highlighted changes shown through the blocks in front of them or not. */
		public Settings withChangesOnTop(boolean onTop) {
			return new Settings(rotationSpeed, cellSize, autoDownloadLimit, showGroups, showLabels, showSelectionBox, changesOpacity, onTop, liveChanges, addedColor, removedColor, changedColor);
		}

		/** These settings, with {@code kind}'s changes highlighted in {@code rgb}. */
		public Settings withColor(ChangeKind kind, int rgb) {
			int color = rgb & 0xFFFFFF;
			return new Settings(rotationSpeed, cellSize, autoDownloadLimit, showGroups, showLabels, showSelectionBox, changesOpacity, changesOnTop, liveChanges,
				kind == ChangeKind.ADDED ? color : addedColor, kind == ChangeKind.REMOVED ? color : removedColor, kind == ChangeKind.CHANGED ? color : changedColor);
		}

		/** The color (RGB) {@code kind}'s changes are highlighted in. */
		public int color(ChangeKind kind) {
			return switch (kind) {
				case ADDED -> addedColor;
				case REMOVED -> removedColor;
				case CHANGED -> changedColor;
			};
		}

		/** The color (RGB) {@code kind}'s changes are highlighted in unless the config says otherwise. */
		public static int defaultColor(ChangeKind kind) {
			return DEFAULT.color(kind);
		}

		/**
		 * The settings as they are written out, every one of them spelled out. {@link #CODEC} would do the encoding
		 * too, but an optional field whose value is its default is left out of what it writes, so a fresh config
		 * would come out as {@code {}} with nothing in it to change.
		 */
		JsonObject toJson() {
			JsonObject json = new JsonObject();
			json.addProperty("rotationSpeed", rotationSpeed);
			json.addProperty("cellSize", cellSize);
			json.addProperty("autoDownloadLimit", autoDownloadLimit);
			json.addProperty("showGroups", showGroups);
			json.addProperty("showLabels", showLabels);
			json.addProperty("showSelectionBox", showSelectionBox);
			json.addProperty("changesOpacity", changesOpacity);
			json.addProperty("changesOnTop", changesOnTop);
			json.addProperty("liveChanges", liveChanges);
			json.addProperty("addedColor", formatColor(addedColor));
			json.addProperty("removedColor", formatColor(removedColor));
			json.addProperty("changedColor", formatColor(changedColor));
			return json;
		}
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private static volatile Settings settings = Settings.DEFAULT;

	private ClientConfig() {
	}

	/** Reads the settings, writing the file first if there is none, and reads them again on every join. */
	public static void register() {
		load();
		// Editing the file and reconnecting is enough to try a new value out; no restart, and no reading per frame.
		ClientPlayConnectionEvents.INIT.register((handler, client) -> load());
	}

	/** The settings in force right now. */
	public static Settings settings() {
		return settings;
	}

	/** Replaces the settings in force until the file is next read, e.g. to hold the previews still for a test. */
	public static void override(Settings value) {
		settings = value;
	}

	/** Puts {@code value} in force and writes it to the file, as the settings screen does when it is closed. */
	public static void save(Settings value) {
		settings = value;
		write(file(), value);
	}

	/** Where the settings are read from. */
	public static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve(FILE);
	}

	/**
	 * Reads the file, keeping the settings as they are if it cannot be read. A missing file is not a fault: it is
	 * written with the defaults so there is something to edit.
	 */
	public static void load() {
		Path file = file();
		try (Reader reader = Files.newBufferedReader(file)) {
			JsonElement json = JsonParser.parseReader(reader);
			settings = Settings.CODEC.parse(JsonOps.INSTANCE, json)
				.getOrThrow(message -> new IOException("Malformed " + file + ": " + message));
			// A file from an older version lacks the newer settings, or holds ones since dropped: write it out again with
			// exactly the settings there are now, keeping every value it gave, so each one is there to be edited.
			if (!json.getAsJsonObject().keySet().equals(settings.toJson().keySet())) {
				write(file, settings);
			}
		} catch (NoSuchFileException e) {
			settings = Settings.DEFAULT;
			write(file, settings);
		} catch (IOException | JsonParseException e) {
			MCVCS.LOGGER.error("Failed to read {}; keeping the settings as they are", file, e);
		}
	}

	/** Writes {@code value} to {@code file}; a config that cannot be written is logged and otherwise ignored. */
	private static void write(Path file, Settings value) {
		try {
			Files.createDirectories(file.getParent());
			try (Writer writer = Files.newBufferedWriter(file)) {
				GSON.toJson(value.toJson(), writer);
			}
		} catch (IOException e) {
			MCVCS.LOGGER.error("Failed to write {}", file, e);
		}
	}
}
