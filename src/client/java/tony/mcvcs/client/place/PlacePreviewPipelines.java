package tony.mcvcs.client.place;

import java.util.Optional;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import tony.mcvcs.MCVCS;

/**
 * The two passes the copy a {@code /vcs place} is showing is drawn in, so that only its nearest surface shows, faded
 * over the world, rather than every face of it blended over the others.
 * <p>
 * {@link #DEPTH} draws the copy into the depth buffer alone, which leaves there how far the nearest face of the copy is
 * at every pixel. {@link #COLOR} then draws it again, blended, wherever a face is no further than that: the nearest
 * face passes and every face behind it fails. However big the copy, it looks like one faded solid thing, the same from
 * every side, and the order its faces are drawn in no longer matters. Faces that are see-through in the world, such as
 * stained and tinted glass, are left out of {@link #DEPTH}, so what is behind them shows through them as it would.
 * <p>
 * Both are built from the same snippet as the game's own {@link RenderPipelines#TRANSLUCENT_BLOCK}, with only the depth
 * and colour settings changed, so the shaders, vertex format and texture cut-out are exactly those of the faces they
 * are drawn after. Depth is reversed, nearer being greater, as everywhere in the game.
 */
public final class PlacePreviewPipelines {
	/** {@link RenderPipelines#TRANSLUCENT_BLOCK}'s cut-out, so the same texels are dropped in both passes. */
	private static final float ALPHA_CUTOUT = 0.1f;
	/** No colour written, only depth. */
	private static final ColorTargetState NO_COLOR = new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_NONE);

	/** The copy's depth alone, nearest face winning; no colour is written. */
	public static final RenderPipeline DEPTH = pipeline("pipeline/place_preview_depth", NO_COLOR, true, true);
	/** The copy's colour, blended, only where a face is the one {@link #DEPTH} left nearest; depth is left as it is. */
	public static final RenderPipeline COLOR = pipeline("pipeline/place_preview_color", new ColorTargetState(BlendFunction.TRANSLUCENT), false, true);
	/**
	 * {@link #DEPTH} and {@link #COLOR} with no face culled, for the copy drawn mirrored while it flips over: mirroring
	 * turns its faces inside out, so culling would leave only its back ones. The depth pass still shows only the nearest.
	 */
	public static final RenderPipeline DEPTH_NO_CULL = pipeline("pipeline/place_preview_depth_no_cull", NO_COLOR, true, false);
	public static final RenderPipeline COLOR_NO_CULL = pipeline("pipeline/place_preview_color_no_cull", new ColorTargetState(BlendFunction.TRANSLUCENT), false, false);

	private PlacePreviewPipelines() {
	}

	/**
	 * A block pipeline under the location {@code path} of this mod, drawing into {@code color}, keeping what is no
	 * further than the depth there and writing its own depth if {@code writeDepth}, culling back faces if {@code cull}.
	 */
	private static RenderPipeline pipeline(String path, ColorTargetState color, boolean writeDepth, boolean cull) {
		return RenderPipeline.builder(RenderPipelines.BLOCK_SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath(MCVCS.MOD_ID, path))
			.withShaderDefine("ALPHA_CUTOUT", ALPHA_CUTOUT)
			.withColorTargetState(color)
			.withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, writeDepth))
			.withCull(cull)
			.build();
	}
}
