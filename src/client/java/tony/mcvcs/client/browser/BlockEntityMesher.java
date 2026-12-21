package tony.mcvcs.client.browser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.model.Model;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.MCVCS;
import tony.mcvcs.client.mixin.RenderTypeAccessor;
import tony.mcvcs.client.preview.PreviewBlockEntities;

/**
 * Turns the blocks a version's block models do not show, such as signs with their text, chests, banners, beds and
 * heads, into vertices of its preview. The game draws those with a renderer of their own every frame; here each
 * renderer is run once and what it would draw is written down, in the format the preview's blocks have, so it is drawn
 * along with them by the same pipelines, see-through included.
 * <p>
 * Like the rest of a preview, everything is lit fully and shaded by the way it faces. Only models and text are taken:
 * items lying on a campfire or a shelf, beams and portals are left out, and so are the outlines of glowing text.
 * <p>
 * The renderers share their models with the ones drawing the world, so this runs on the render thread only.
 */
final class BlockEntityMesher implements SubmitNodeCollector {
	/** Block light and sky light both at 15. */
	private static final int FULL_BRIGHT = 0xF000F0;
	/**
	 * Most vertices written, enough for over ten thousand chests. It is done on the render thread, so a build with more
	 * is previewed without the rest of them rather than stalling the game.
	 */
	private static final int MAX_VERTICES = 1024 * 1024;

	/** A block to run the renderer of. */
	record Placed(BlockPos at, BlockState state, @Nullable CompoundTag data) {
	}

	/** Multiplied into every colour: white, or what makes a copy being placed see-through. */
	private final int tint;
	/** What has been drawn so far with each render type, in the order they were first used. */
	private final Map<RenderType, Vertices> drawn = new LinkedHashMap<>();
	private int vertices;

	private BlockEntityMesher(int tint) {
		this.tint = tint;
	}

	/**
	 * The vertices of {@code blocks} in layers, opaque ones first. The caller frees them.
	 *
	 * @param tint multiplied into every colour
	 */
	static List<ThumbnailMesher.Layer> mesh(List<Placed> blocks, int tint) {
		Minecraft client = Minecraft.getInstance();
		ClientLevel level = client.level;
		if (blocks.isEmpty() || level == null) {
			return List.of();
		}
		BlockEntityMesher mesher = new BlockEntityMesher(tint);
		try {
			for (Placed block : blocks) {
				if (mesher.vertices > MAX_VERTICES) {
					MCVCS.LOGGER.info("Previewing only some of {} signs, chests and the like: they have more than {} vertices", blocks.size(), MAX_VERTICES);
					break;
				}
				try {
					mesher.draw(client, level, block);
				} catch (RuntimeException e) {
					MCVCS.LOGGER.warn("Failed to preview {}", block.state(), e);
				}
			}
			return mesher.layers();
		} finally {
			mesher.drawn.values().forEach(Vertices::close);
		}
	}

	private void draw(Minecraft client, ClientLevel level, Placed block) {
		// Above the world, where it has no neighbours: a chest looks for its other half.
		BlockEntity blockEntity = PreviewBlockEntities.create(level, new BlockPos(0, level.getMaxY() + 16, 0), block.state(), block.data());
		if (blockEntity != null) {
			draw(client, blockEntity, block.at());
		}
	}

	private <E extends BlockEntity, S extends BlockEntityRenderState> void draw(Minecraft client, E blockEntity, BlockPos at) {
		BlockEntityRenderer<E, S> renderer = client.getBlockEntityRenderDispatcher().getRenderer(blockEntity);
		if (renderer == null) {
			return;
		}
		S state = renderer.createRenderState();
		renderer.extractRenderState(blockEntity, state, 0.0f, Vec3.atCenterOf(blockEntity.getBlockPos()), null);
		state.lightCoords = FULL_BRIGHT;
		PoseStack pose = new PoseStack();
		pose.translate(at.getX(), at.getY(), at.getZ());
		renderer.submit(state, pose, this, new CameraRenderState());
	}

	/** Copies out everything drawn, opaque layers first, each kind in the order it was drawn. */
	private List<ThumbnailMesher.Layer> layers() {
		List<ThumbnailMesher.Layer> layers = new ArrayList<>();
		for (boolean translucent : new boolean[] {false, true}) {
			RenderPipeline pipeline = translucent ? RenderPipelines.TRANSLUCENT_BLOCK : RenderPipelines.CUTOUT_BLOCK;
			drawn.forEach((type, vertices) -> {
				if (type.hasBlending() == translucent) {
					vertices.finish();
					ThumbnailMesher.copy(vertices.builder, "MCVCS preview block entities", pipeline, ((RenderTypeAccessor) type).mcvcs$setup(), true, translucent, layers);
				}
			});
		}
		return layers;
	}

	/** Where what is drawn with {@code renderType} goes; nowhere if the preview's pipelines could not draw it. */
	private VertexConsumer buffer(RenderType renderType) {
		Vertices existing = drawn.get(renderType);
		if (existing != null) {
			return existing;
		}
		// A font with one value per pixel, as a TrueType one, needs a shader of its own to be told from red.
		if (renderType.primitiveTopology() != PrimitiveTopology.QUADS || grayscaleText(renderType.pipeline())
			|| ThumbnailMesh.texture(((RenderTypeAccessor) renderType).mcvcs$setup()) == null) {
			return Nowhere.INSTANCE;
		}
		Vertices vertices = new Vertices();
		drawn.put(renderType, vertices);
		return vertices;
	}

	private static boolean grayscaleText(RenderPipeline pipeline) {
		return pipeline == RenderPipelines.TEXT_GRAYSCALE || pipeline == RenderPipelines.TEXT_GRAYSCALE_POLYGON_OFFSET
			|| pipeline == RenderPipelines.TEXT_GRAYSCALE_SEE_THROUGH;
	}

	@Override
	public OrderedSubmitNodeCollector order(int order) {
		return this;
	}

	@Override
	public <S> void submitModel(Model<? super S> model, S state, PoseStack poseStack, RenderType renderType, int lightCoords, int overlayCoords,
								int tintedColor, @Nullable UvMapping uvMapping, int outlineColor) {
		VertexConsumer buffer = buffer(renderType);
		model.setupAnim(state);
		model.renderToBuffer(poseStack, uvMapping == null ? buffer : uvMapping.wrap(buffer), lightCoords, overlayCoords, tintedColor);
	}

	@Override
	public <S> void submitCrumblingOverlay(Model<? super S> model, S state, PoseStack poseStack, RenderType renderType, int lightCoords, int overlayCoords,
										   int tintedColor, ModelFeatureRenderer.CrumblingOverlay crumblingOverlay) {
	}

	@Override
	public void submitText(PoseStack poseStack, float x, float y, FormattedCharSequence string, boolean dropShadow, Font.DisplayMode displayMode,
						   int lightCoords, int color, int backgroundColor, int outlineColor) {
		Matrix4f pose = new Matrix4f(poseStack.last().pose());
		Minecraft.getInstance().font.prepareText(string, x, y, color, dropShadow, false, backgroundColor).visit(new Font.GlyphVisitor() {
			@Override
			public void acceptRenderable(TextRenderable renderable) {
				renderable.render(pose, buffer(renderable.renderType(displayMode)), lightCoords, false);
			}
		});
	}

	@Override
	public void submitTextBackground(PoseStack poseStack, float x0, float y0, float x1, float y1, int color, Font.DisplayMode displayMode, int lightCoords) {
	}

	@Override
	public void submitShadow(PoseStack poseStack, float radius, List<EntityRenderState.ShadowPiece> pieces) {
	}

	@Override
	public void submitNameTag(PoseStack poseStack, @Nullable Vec3 nameTagAttachment, int offset, Component name, boolean seeThrough, int lightCoords, CameraRenderState camera) {
	}

	@Override
	public void submitFlame(PoseStack poseStack, EntityRenderState renderState, Quaternionf rotation) {
	}

	@Override
	public void submitLeash(PoseStack poseStack, EntityRenderState.LeashState leashState) {
	}

	@Override
	public void submitMovingBlock(PoseStack poseStack, MovingBlockRenderState movingBlockRenderState, int outlineColor) {
	}

	@Override
	public void submitBlockModel(PoseStack poseStack, RenderType renderType, List<BlockStateModelPart> parts, int[] tintLayers, int lightCoords,
								 int overlayCoords, int outlineColor) {
	}

	@Override
	public void submitBreakingBlockModel(PoseStack poseStack, List<BlockStateModelPart> parts, int progress, boolean isBlockTranslucent) {
	}

	@Override
	public void submitShapeOutline(PoseStack poseStack, VoxelShape shape, RenderType renderType, int color, float width, boolean afterTerrain) {
	}

	@Override
	public void submitItem(PoseStack poseStack, ItemDisplayContext displayContext, int lightCoords, int overlayCoords, int outlineColor, int[] tintLayers,
						   ItemQuads quads, ItemStackRenderState.FoilType foilType) {
	}

	@Override
	public void submitCustomGeometry(PoseStack poseStack, RenderType renderType, SubmitNodeCollector.CustomGeometryRenderer customGeometryRenderer) {
	}

	@Override
	public void submitQuadParticleGroup(QuadParticleRenderState particles) {
	}

	@Override
	public void submitGizmoPrimitives(DrawableGizmoPrimitives.Group group, CameraRenderState camera, boolean onTop) {
	}

	/**
	 * Takes the vertices of one render type and writes them as a block's: fully lit, and with the shade a block's face
	 * turned that way has in its colour, as blocks have no normals for the shader to shade by.
	 */
	private final class Vertices implements VertexConsumer, AutoCloseable {
		private final ByteBufferBuilder buffer = new ByteBufferBuilder(DefaultVertexFormat.BLOCK.getVertexSize() * 4 * 64);
		private final BufferBuilder builder = new BufferBuilder(buffer, PrimitiveTopology.QUADS, DefaultVertexFormat.BLOCK);
		/** Whether the fields below hold a vertex not written yet; what it is made of arrives call by call. */
		private boolean pending;
		private float x;
		private float y;
		private float z;
		private float u;
		private float v;
		private int color;
		private float shade;

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			finish();
			pending = true;
			this.x = x;
			this.y = y;
			this.z = z;
			u = 0.0f;
			v = 0.0f;
			color = -1;
			shade = 1.0f;
			return this;
		}

		/** Writes the last vertex, if there is one. */
		void finish() {
			if (pending) {
				pending = false;
				vertices++;
				builder.addVertex(x, y, z).setColor(ARGB.multiply(ARGB.scaleRGB(color, shade), tint)).setUv(u, v).setLight(FULL_BRIGHT);
			}
		}

		@Override
		public VertexConsumer setColor(int r, int g, int b, int a) {
			return setColor(ARGB.color(a, r, g, b));
		}

		@Override
		public VertexConsumer setColor(int color) {
			this.color = color;
			return this;
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			this.u = u;
			this.v = v;
			return this;
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			return this;
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			return this;
		}

		@Override
		public VertexConsumer setUv3(float u, float v) {
			return this;
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			// The shades of a block's faces, 0.6 east and west, 0.8 north and south, 1 up and 0.5 down, and in between.
			shade = Math.min(1.0f, x * x * 0.6f + z * z * 0.8f + y * y * (y > 0.0f ? 1.0f : 0.5f));
			return this;
		}

		@Override
		public VertexConsumer setLineWidth(float width) {
			return this;
		}

		@Override
		public void close() {
			buffer.close();
		}
	}

	/** Takes vertices and forgets them. */
	private enum Nowhere implements VertexConsumer {
		INSTANCE;

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			return this;
		}

		@Override
		public VertexConsumer setColor(int r, int g, int b, int a) {
			return this;
		}

		@Override
		public VertexConsumer setColor(int color) {
			return this;
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			return this;
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			return this;
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			return this;
		}

		@Override
		public VertexConsumer setUv3(float u, float v) {
			return this;
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			return this;
		}

		@Override
		public VertexConsumer setLineWidth(float width) {
			return this;
		}
	}
}
