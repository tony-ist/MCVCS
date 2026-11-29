package tony.mcvcs.client.place;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import tony.mcvcs.MCVCS;
import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.Orientation;
import tony.mcvcs.build.PreviewGrid;
import tony.mcvcs.client.browser.ThumbnailMesh;
import tony.mcvcs.client.browser.ThumbnailMesher;
import tony.mcvcs.client.preview.PlacePreview;
import tony.mcvcs.client.preview.PreviewManager;

/**
 * Draws the blocks of the copy a {@code /vcs place} is showing, see-through, where it stands.
 * <p>
 * The copy is meshed when it arrives, on a thread of its own, and the mesh stays on the GPU until the copy goes.
 * Moving the copy only changes where the mesh is drawn, so a step costs nothing whatever the copy's size. The mesh is
 * drawn by the mod itself after the world's translucent blocks rather than meshed into the world's chunks, so it shows
 * whichever renderer draws the chunks, Sodium included. Only the copy's nearest surface is drawn, faded over the world,
 * so a big copy does not show all its insides at once, see {@link PlacePreviewPipelines}.
 * <p>
 * Turning or mirroring the copy keeps the mesh it has and draws it turned and mirrored on the GPU, so the copy turns
 * at once however big it is, see {@link PlacePreviewMotion}. Its blocks are laid out the new way and meshed again in
 * the background, and the new mesh takes over once it is done: it looks the same, but for blocks whose look does not
 * simply turn with them, such as faces shaded by the way they face. A mesh still being made when the copy is turned
 * again is given up.
 * <p>
 * A copy with more faces than {@link ThumbnailMesher#MAX_VERTICES} allows is drawn coarser: cubes of 2, 4 and so on
 * blocks a side each drawn as one block, see {@link PreviewGrid}. Meshing the same copy again starts at the coarseness
 * that did last time, a turn changing neither how many blocks it has nor, much, how many faces. Every face is lit
 * fully, the world's light plays no part, and fluids and block entities are left out, as in the builds overlay. Only
 * touched from the render thread, which is the client thread, except for the meshing itself.
 */
public final class PlacePreviewBlocks {
	/** Coarsest grid tried before the copy is left to its outline alone. */
	private static final int MAX_SCALE = 64;
	/** Meshes copies one at a time, away from the client thread. */
	private static final ExecutorService MESHER = Executors.newSingleThreadExecutor(runnable -> {
		Thread thread = new Thread(runnable, "MCVCS place preview mesher");
		thread.setDaemon(true);
		return thread;
	});

	/**
	 * What a mesh is made of: the blocks of a copy, told apart by the snapshot they arrived in, which is the same
	 * however the copy moves or turns, laid out facing {@code orientation}.
	 */
	private record Layout(BoxSnapshot unturned, Orientation orientation) {
		static Layout of(PlacePreview preview) {
			return new Layout(preview.unturned(), preview.orientation());
		}

		boolean sameCopy(PlacePreview preview) {
			return unturned == preview.unturned();
		}

		boolean matches(PlacePreview preview) {
			return sameCopy(preview) && orientation.equals(preview.orientation());
		}

		/** The box the blocks fill laid out this way; only its size counts. */
		BuildBox box() {
			return orientation.apply(unturned.box());
		}
	}

	private static @Nullable ThumbnailMesh mesh;
	/** What {@link #mesh} was made of. */
	private static @Nullable Layout meshLayout;
	/** The scale {@link #mesh} was made at, where meshing the same copy facing another way starts. */
	private static int meshScale = 1;
	/** What is being meshed, or was last asked for; a copy facing any other way asks for a new mesh. */
	private static @Nullable Layout wanted;
	/** Bumped whenever another mesh is wanted, so one still being made for what is no longer shown is given up. */
	private static volatile int generation;

	private PlacePreviewBlocks() {
	}

	public static void register() {
		// Once the world's translucent blocks are drawn and their render pass is closed, so the mesh can open its own.
		LevelRenderEvents.END_MAIN.register(PlacePreviewBlocks::draw);
		// GPU memory can only be freed on the render thread, which is the client thread.
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			if (client.isSameThread()) {
				drop();
			} else {
				client.execute(PlacePreviewBlocks::drop);
			}
		});
	}

	/** Whether the blocks of the copy being shown are drawn from a mesh made for the way it faces now. */
	public static boolean drawn() {
		PlacePreview preview = PreviewManager.place();
		Layout layout = meshLayout;
		return preview != null && mesh != null && layout != null && layout.matches(preview);
	}

	/**
	 * Whether the blocks of the copy being shown are drawn at all: from a mesh made for the way it faces now, or, just
	 * after it was turned, from the one it had, turned.
	 */
	public static boolean visible() {
		PlacePreview preview = PreviewManager.place();
		Layout layout = meshLayout;
		return preview != null && mesh != null && layout != null && layout.sameCopy(preview);
	}

	private static void draw(LevelRenderContext context) {
		Minecraft client = Minecraft.getInstance();
		PlacePreview preview = PreviewManager.place();
		follow(client, preview);
		ThumbnailMesh shown = mesh;
		Layout layout = meshLayout;
		if (preview == null || shown == null || layout == null || shown.isEmpty() || client.level == null
			|| !preview.dimension().equals(client.level.dimension())) {
			return;
		}

		// From the camera to the copy's middle, worked out in doubles so a copy far from the world's origin does not
		// wobble. There it is drawn however it is still moving, turning or flipping, see PlacePreviewMotion; then
		// turned from the way the mesh faces to the way the copy does, while a new mesh is still being made; then back
		// to the mesh's minimum corner, a coarser mesh scaled back up to the copy's own size.
		CameraRenderState camera = context.levelState().cameraRenderState;
		PlacePreviewMotion.Pose pose = PlacePreviewMotion.pose(preview);
		Orientation still = layout.orientation().inverse().then(preview.orientation());
		BuildBox meshBox = layout.box();
		Vec3 middle = PlacePreviewKeys.aabb(preview.box()).getCenter().add(pose.offset());
		Matrix4f modelView = new Matrix4f(camera.viewRotationMatrix)
			.translate((float) (middle.x - camera.pos.x), (float) (middle.y - camera.pos.y), (float) (middle.z - camera.pos.z))
			.rotateY((float) pose.yaw())
			.scale((float) pose.stretchX(), 1.0f, (float) pose.stretchZ())
			.mul(matrix(still))
			.translate(-meshBox.sizeX() / 2.0f, -meshBox.sizeY() / 2.0f, -meshBox.sizeZ() / 2.0f)
			.scale(shown.scale());
		RenderTarget target = client.gameRenderer.mainRenderTarget();
		// Depth first, then colour where it is nearest: only the copy's front surface shows, see PlacePreviewPipelines.
		// Drawn mirrored, its faces are inside out, so none is culled; depth still picks the nearest.
		boolean mirrored = pose.mirrored() != (still.mirror() != Mirror.NONE);
		shown.drawInLevel(modelView, target.getColorTextureView(), target.getDepthTextureView(),
			mirrored ? PlacePreviewPipelines.DEPTH_NO_CULL : PlacePreviewPipelines.DEPTH,
			mirrored ? PlacePreviewPipelines.COLOR_NO_CULL : PlacePreviewPipelines.COLOR);
	}

	/** {@code orientation} about the middle of a box: mirrored first, then turned, as {@link Orientation#apply} does. */
	private static Matrix4f matrix(Orientation orientation) {
		// A quarter turn clockwise as seen from above takes X to Z and Z to -X, which is rotateY by minus a quarter.
		float angle = switch (orientation.rotation()) {
			case NONE -> 0.0f;
			case CLOCKWISE_90 -> (float) (-Math.PI / 2.0);
			case CLOCKWISE_180 -> (float) Math.PI;
			case COUNTERCLOCKWISE_90 -> (float) (Math.PI / 2.0);
		};
		return new Matrix4f().rotateY(angle).scale(
			orientation.mirror() == Mirror.FRONT_BACK ? -1.0f : 1.0f, 1.0f, orientation.mirror() == Mirror.LEFT_RIGHT ? -1.0f : 1.0f);
	}

	/**
	 * Meshes the copy being shown if no mesh is made or being made for the way it faces, and drops the mesh of one
	 * that is gone. A copy turned keeps its mesh until the new one is done; another copy drops it at once.
	 */
	private static void follow(Minecraft client, @Nullable PlacePreview preview) {
		if (preview == null) {
			if (wanted != null || mesh != null) {
				drop();
			}
			return;
		}
		if (wanted != null && wanted.matches(preview)) {
			return;
		}
		Layout layout = meshLayout;
		if (layout != null && !layout.sameCopy(preview) || wanted != null && !wanted.sameCopy(preview)) {
			drop();
			layout = null;
		}

		// Whatever is still being made is for a way the copy no longer faces.
		generation++;
		wanted = Layout.of(preview);
		if (layout != null && layout.matches(preview)) {
			// Turned back to the way the mesh it has faces.
			return;
		}

		Layout asked = wanted;
		int start = layout != null ? meshScale : 1;
		ThumbnailMesher.Context context = ThumbnailMesher.Context.of(client);
		int started = generation;
		BooleanSupplier cancelled = () -> generation != started;
		String name = preview.name();
		MESHER.execute(() -> {
			Meshed meshed;
			try {
				if (cancelled.getAsBoolean()) {
					return;
				}
				// Laid out here rather than when the copy was turned: a copy can be millions of blocks.
				BoxSnapshot laid = preview.layout();
				meshed = mesh(laid.box(), laid.blocks(), context, start, cancelled);
			} catch (CancellationException e) {
				return;
			} catch (RuntimeException e) {
				MCVCS.LOGGER.error("Failed to mesh the copy of '{}' being placed", name, e);
				return;
			}
			if (meshed == null) {
				// Too detailed at any scale: whatever mesh there is goes on being drawn, turned.
				return;
			}
			client.execute(() -> {
				if (generation != started) {
					meshed.result().free();
					return;
				}
				if (mesh != null) {
					mesh.close();
				}
				mesh = ThumbnailMesh.upload(meshed.result(), meshed.grid(), meshed.scale());
				meshLayout = asked;
				meshScale = meshed.scale();
			});
		});
	}

	/** A mesh made of the blocks of {@code grid}, each of which stands for {@code scale} blocks of the copy a side. */
	private record Meshed(ThumbnailMesher.Result result, BuildBox grid, int scale) {
	}

	/**
	 * Meshes {@code blocks}, which fill {@code extent}, as finely as {@link ThumbnailMesher#MAX_VERTICES} allows, but
	 * no finer than {@code start}; null if not even {@link #MAX_SCALE} is coarse enough.
	 *
	 * @throws CancellationException if {@code cancelled} says the mesh is no longer wanted
	 */
	private static @Nullable Meshed mesh(BuildBox extent, BlockState[] blocks, ThumbnailMesher.Context context, int start,
										 BooleanSupplier cancelled) {
		for (int scale = start; scale <= MAX_SCALE; scale *= 2) {
			if (cancelled.getAsBoolean()) {
				throw new CancellationException();
			}
			BuildBox grid = scale == 1 ? extent : PreviewGrid.grid(extent, scale);
			BlockState[] cells = scale == 1 ? blocks
				: PreviewGrid.sample(new BoxSnapshot(extent, blocks, Int2ObjectMaps.emptyMap()), extent, scale, cancelled).blocks();
			try {
				return new Meshed(ThumbnailMesher.meshSeeThrough(grid, cells, context, cancelled), grid, scale);
			} catch (ThumbnailMesher.TooDetailedException e) {
				MCVCS.LOGGER.info("The copy being placed has more than {} vertices at 1:{}, drawing it coarser", ThumbnailMesher.MAX_VERTICES, scale);
			}
		}
		MCVCS.LOGGER.warn("The copy being placed is too detailed to draw even at 1:{}; only its outline is shown", MAX_SCALE);
		return null;
	}

	/** Frees the mesh and forgets what it was made from, giving up one still being made. */
	private static void drop() {
		generation++;
		wanted = null;
		meshLayout = null;
		meshScale = 1;
		if (mesh != null) {
			mesh.close();
			mesh = null;
		}
	}
}
