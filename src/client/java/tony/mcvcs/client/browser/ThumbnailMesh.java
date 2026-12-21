package tony.mcvcs.client.browser;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.build.BuildBox;

/**
 * A version's preview on the GPU: the vertices {@link ThumbnailMesher} made, uploaded once and drawn every frame with
 * whatever turn the overlay gives it. Drawing only sets a new transform, so a build of any size costs the CPU nothing
 * per frame; its vertices never leave the GPU.
 * <p>
 * Lives until the client leaves the server, see {@link BuildBrowser}; only ever touched from the render thread.
 */
public final class ThumbnailMesh implements AutoCloseable {
	/** {@code setup} says which texture it is drawn with; null for the block atlas. */
	private record Layer(RenderPipeline pipeline, @Nullable RenderSetup setup, boolean textured, boolean translucent, GpuBuffer vertices, int indexCount) {
	}

	private final List<Layer> layers;
	/** Width, height and depth of the grid the mesh was built from, in its own blocks; its vertices run from the origin to here. */
	private final Vector3f size;
	/** How many of the version's blocks each block of the mesh stands for along each side, see {@link tony.mcvcs.build.PreviewGrid}. */
	private final int scale;
	private boolean closed;

	private ThumbnailMesh(List<Layer> layers, Vector3f size, int scale) {
		this.layers = layers;
		this.size = size;
		this.scale = scale;
	}

	/**
	 * Puts {@code result}, meshed from {@code grid} at {@code scale}, on the GPU and frees the memory it was built in.
	 * Its block entities are drawn into layers of their own first: opaque ones with the blocks' and translucent ones, such
	 * as the text of signs, before the blocks', so it shows through glass in front of it.
	 */
	public static ThumbnailMesh upload(ThumbnailMesher.Result result, BuildBox grid, int scale) {
		GpuDevice device = RenderSystem.getDevice();
		List<Layer> layers = new ArrayList<>();
		ThumbnailMesher.Result entities = new ThumbnailMesher.Result(BlockEntityMesher.mesh(result.blockEntities(), result.tint()), List.of(), -1);
		try {
			for (boolean translucent : new boolean[] {false, true}) {
				for (ThumbnailMesher.Result from : translucent ? List.of(entities, result) : List.of(result, entities)) {
					for (ThumbnailMesher.Layer layer : from.layers()) {
						if (layer.translucent() == translucent) {
							GpuBuffer vertices = device.createBuffer(layer::label, GpuBuffer.USAGE_VERTEX, layer.vertices());
							layers.add(new Layer(layer.pipeline(), layer.setup(), layer.textured(), translucent, vertices, layer.indexCount()));
						}
					}
				}
			}
		} finally {
			result.free();
			entities.free();
		}
		return new ThumbnailMesh(List.copyOf(layers), new Vector3f(grid.sizeX(), grid.sizeY(), grid.sizeZ()), scale);
	}

	/** Whether there is anything to draw: false for a version of nothing but air or blocks without a model. */
	public boolean isEmpty() {
		return layers.isEmpty();
	}

	/**
	 * The size of the mesh along x, y and z in its own blocks, which are {@link #scale()} of the version's blocks a
	 * side; the version's own size when it was previewed whole.
	 */
	public Vector3f size() {
		return new Vector3f(size);
	}

	/** How many of the version's blocks each block of the mesh stands for along each side; 1 for all but big builds. */
	public int scale() {
		return scale;
	}

	/**
	 * Draws the version into {@code color} and {@code depth} through {@code projection}, placed by {@code modelView}.
	 * Solid geometry goes first and translucent last, which is all the ordering a small preview needs.
	 */
	void draw(Matrix4fc modelView, GpuBufferSlice projection, GpuTextureView color, @Nullable GpuTextureView depth) {
		drawWith(modelView, projection, color, depth, null, true);
	}

	/**
	 * Draws the mesh into the world, placed by {@code modelView} from the camera, through the projection the game is
	 * drawing the level with right now and into {@code color} and {@code depth}, so it is hidden behind terrain like
	 * any block. The mesh is drawn first with {@code depthPass}, leaving out its translucent layers so glass and the like
	 * never hide what is behind them, then whole with {@code colorPass}, in place of its layers' own pipelines; both must
	 * take the vertex format of the mesh's block layers.
	 */
	public void drawInLevel(Matrix4fc modelView, GpuTextureView color, @Nullable GpuTextureView depth,
							RenderPipeline depthPass, RenderPipeline colorPass) {
		drawWith(modelView, null, color, depth, depthPass, false);
		drawWith(modelView, null, color, depth, colorPass, true);
	}

	/**
	 * Draws the mesh, its translucent layers only if {@code withTranslucent}; a null {@code projection} keeps the one
	 * {@link RenderSystem#bindDefaultUniforms} binds, and a null {@code pipeline} draws each layer with its own.
	 */
	// The block atlas is looked up by the same deprecated id the game's own moving blocks are drawn with.
	@SuppressWarnings("deprecation")
	private void drawWith(Matrix4fc modelView, @Nullable GpuBufferSlice projection, GpuTextureView color, @Nullable GpuTextureView depth,
						  @Nullable RenderPipeline pipeline, boolean withTranslucent) {
		if (closed || layers.isEmpty()) {
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		GpuBufferSlice transforms = RenderSystem.getDynamicUniforms()
			.writeTransform(new Matrix4f(modelView), new Vector4f(1.0f, 1.0f, 1.0f, 1.0f), new Vector3f(), new Matrix4f());
		GpuTextureView atlas = minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
		// The sampler the game draws moving blocks with: mipmapped when minified, crisp pixels when magnified.
		GpuSampler atlasSampler = RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.NEAREST, true);
		GpuSampler lightmapSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		RenderSystem.AutoStorageIndexBuffer quadIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);

		for (Layer layer : layers) {
			if (layer.translucent() && !withTranslucent) {
				continue;
			}
			GpuBuffer indices = quadIndices.getBuffer(layer.indexCount());
			try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "MCVCS build preview", color, Optional.empty(), depth, OptionalDouble.empty())) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline == null ? layer.pipeline() : pipeline));
				RenderSystem.bindDefaultUniforms(pass);
				if (projection != null) {
					pass.setUniform("Projection", projection);
				}
				pass.setUniform("DynamicTransforms", transforms);
				if (layer.textured()) {
					// Looked up every time, as the game does: reloading resources replaces the texture.
					PreparedRenderType.Texture texture = layer.setup() == null ? null : texture(layer.setup());
					if (texture == null) {
						pass.setUniform("Sampler0", atlas, atlasSampler);
					} else {
						pass.setUniform("Sampler0", texture.textureView(), texture.sampler());
					}
					pass.setUniform("Sampler2", minecraft.gameRenderer.lightmap(), lightmapSampler);
				}
				pass.setVertexBuffer(0, layer.vertices().slice());
				pass.setIndexBuffer(indices, quadIndices.type());
				pass.drawIndexed(layer.indexCount(), 1, 0, 0, 0);
			}
		}
	}

	/** The texture, and how it is sampled, that {@code setup} draws with, or null if it has none. */
	static PreparedRenderType.@Nullable Texture texture(RenderSetup setup) {
		Minecraft minecraft = Minecraft.getInstance();
		for (PreparedRenderType.Texture texture : setup.prepareTextures(minecraft.getTextureManager(), RenderSystem.getSamplerCache(),
			minecraft.gameRenderer.overlayTexture().getTextureView(), minecraft.gameRenderer.lightmap())) {
			if (texture.name().equals("Sampler0")) {
				return texture;
			}
		}
		return null;
	}

	@Override
	public void close() {
		if (!closed) {
			closed = true;
			layers.forEach(layer -> layer.vertices().close());
		}
	}
}
