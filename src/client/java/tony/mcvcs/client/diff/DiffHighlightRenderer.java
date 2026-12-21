package tony.mcvcs.client.diff;

import java.util.Arrays;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ARGB;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.MCVCS;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.diff.ChangeKind;

/**
 * Draws the highlighted diff as the translucent, outlined shell of each region of changed blocks (see
 * {@link DiffHighlights}), in the colors the settings give each kind of change: by default green where blocks were
 * added since the compared version, red where they were removed, light blue where they were swapped for others.
 * <p>
 * Unlike the build labels, the shell is hidden by the blocks in front of it, so only changes in plain sight show:
 * drawn through walls, the changes of a big build pile up into one blur. {@link ClientConfig.Settings#changesOnTop}
 * draws it through walls all the same, for builds small enough to take it.
 * <p>
 * The shell is packed for the GPU on a worker thread and kept there as a {@link DiffMesh} until the diff goes or the
 * colors change, so a frame costs the same however many blocks changed. Drawn right after the see-through blocks,
 * or at the very end of the world's drawing when on top. Only touched on the render thread, but for the packing.
 */
public final class DiffHighlightRenderer {
	/** Opacity of the faces relative to the outline, which is as opaque as {@link ClientConfig.Settings#changesOpacity} says. */
	public static final float FILL_ALPHA = 0.3f;

	private static @Nullable DiffMesh mesh;
	/** The shell {@link #mesh} was packed from, and the session of its diff, see {@link ClientDiff#session}. */
	private static DiffHighlights.@Nullable Shell meshShell;
	private static long meshSession;
	/** The next mesh on its way to the GPU, which takes over from {@link #mesh} once it is all up, and what it was packed from. */
	private static DiffMesh.@Nullable Upload uploading;
	private static DiffHighlights.@Nullable Shell uploadingShell;
	private static long uploadingSession;
	/** The shell being packed, or last asked for, and its colors; anything else asks for a new mesh. */
	private static DiffHighlights.@Nullable Shell wanted;
	private static int @Nullable [] wantedColors;
	/** Bumped whenever another mesh is wanted, so one still being packed for what is no longer shown is dropped. */
	private static int generation;

	private DiffHighlightRenderer() {
	}

	public static void register() {
		// Right after the world's own render pass, since the mesh cannot open its own inside that one, and while its depth
		// is still there to hide the shell behind blocks: END_MAIN comes after the pass for always-on-top gizmos (the build
		// labels among them), which clears that depth.
		LevelRenderEvents.AFTER_RENDER_PASS.register(context -> draw(context, false));
		LevelRenderEvents.END_MAIN.register(context -> draw(context, true));
		// GPU memory can only be freed on the render thread, which is the client thread.
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			if (client.isSameThread()) {
				drop();
			} else {
				client.execute(DiffHighlightRenderer::drop);
			}
		});
	}

	/** The color (opaque ARGB) the settings highlight {@code kind}'s changes in. */
	public static int color(ChangeKind kind) {
		return ARGB.opaque(ClientConfig.settings().color(kind));
	}

	/** Whether the shell of the active diff is on the GPU in the colors the settings ask for, so it is drawn as it should be. */
	public static boolean drawn() {
		ClientDiff diff = DiffManager.active();
		return diff != null && mesh != null && meshShell == diff.shell() && mesh.colored(colors());
	}

	/** Draws the shell of the active diff, if it is in this dimension and drawn {@code onTop} or not as the settings say. */
	private static void draw(LevelRenderContext context, boolean onTop) {
		Minecraft client = Minecraft.getInstance();
		ClientDiff diff = DiffManager.active();
		follow(diff);
		if (!onTop) {
			stepUpload();
		}
		ClientConfig.Settings settings = ClientConfig.settings();
		DiffMesh shown = mesh;
		// A live update keeps drawing the mesh of the diff before it until its own is packed, so nothing flickers.
		if (settings.changesOnTop() != onTop || diff == null || shown == null || meshShell == null || meshSession != diff.session() || client.level == null
			|| !diff.dimension().equals(client.level.dimension())) {
			return;
		}

		// From the camera to the mesh's corner, worked out in doubles so a diff far from the world's origin does not
		// wobble; nudged towards the camera first, as the game nudges its gizmos, so outlines win over faces they lie on.
		CameraRenderState camera = context.levelState().cameraRenderState;
		BlockPos origin = shown.origin();
		Matrix4f modelView = new Matrix4f(camera.viewRotationMatrix);
		RenderSystem.getProjectionType().applyLayeringTransform(modelView, 1.0f);
		modelView.translate((float) (origin.getX() - camera.pos.x), (float) (origin.getY() - camera.pos.y), (float) (origin.getZ() - camera.pos.z));
		RenderTarget target = client.gameRenderer.mainRenderTarget();
		shown.draw(modelView, settings.changesOpacity() / 100.0f, onTop, target.getColorTextureView(), target.getDepthTextureView());
	}

	/**
	 * Packs the shell of {@code diff} if no mesh is packed or being packed for it in the colors the settings ask for,
	 * and drops the mesh of a diff that is gone. New colors, or a live update of the same diff, keep the mesh until the
	 * new one is done; another diff drops it at once.
	 */
	private static void follow(@Nullable ClientDiff diff) {
		if (diff == null) {
			if (wanted != null || mesh != null || uploading != null) {
				drop();
			}
			return;
		}
		DiffHighlights.Shell shell = diff.shell();
		int[] colors = colors();
		if (wanted == shell && Arrays.equals(wantedColors, colors)) {
			return;
		}
		if (mesh != null && meshSession != diff.session()) {
			drop();
		}

		generation++;
		wanted = shell;
		wantedColors = colors;
		if (mesh != null && meshShell == shell && mesh.colored(colors)) {
			// Back to the colors the mesh it has was packed in.
			cancelUpload();
			return;
		}

		int started = generation;
		Minecraft client = Minecraft.getInstance();
		DiffManager.work(() -> {
			if (generation != started) {
				return;
			}
			DiffMesh.Packed packed;
			try {
				packed = DiffMesh.pack(shell, diff.diff().box().min(), colors);
			} catch (RuntimeException e) {
				MCVCS.LOGGER.error("Failed to pack the changes of '{}' v{} for drawing", diff.name(), diff.version(), e);
				return;
			}
			client.execute(() -> {
				if (generation != started) {
					packed.free();
					return;
				}
				cancelUpload();
				uploading = DiffMesh.upload(packed);
				uploadingShell = shell;
				uploadingSession = diff.session();
				stepUpload();
			});
		});
	}

	/** Puts the next few pieces of the mesh on its way on the GPU, and swaps it in for the one drawn once it is all up. */
	private static void stepUpload() {
		if (uploading == null) {
			return;
		}
		DiffMesh done = uploading.step();
		if (done == null) {
			return;
		}
		if (mesh != null) {
			mesh.close();
		}
		mesh = done;
		meshShell = uploadingShell;
		meshSession = uploadingSession;
		uploading = null;
		uploadingShell = null;
	}

	/** Gives up the mesh on its way to the GPU, if any. */
	private static void cancelUpload() {
		if (uploading != null) {
			uploading.close();
			uploading = null;
			uploadingShell = null;
		}
	}

	/** The colors (RGB) the settings highlight each kind of change in, by ordinal. */
	private static int[] colors() {
		ChangeKind[] kinds = ChangeKind.values();
		int[] colors = new int[kinds.length];
		for (ChangeKind kind : kinds) {
			colors[kind.ordinal()] = ClientConfig.settings().color(kind) & 0xFFFFFF;
		}
		return colors;
	}

	/** Frees the mesh and forgets what it was packed from, dropping one still being packed. */
	private static void drop() {
		generation++;
		wanted = null;
		wantedColors = null;
		meshShell = null;
		cancelUpload();
		if (mesh != null) {
			mesh.close();
			mesh = null;
		}
	}
}
