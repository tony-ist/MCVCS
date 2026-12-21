package tony.mcvcs.client.diff;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import tony.mcvcs.MCVCS;

/**
 * The shell of the highlighted diff on the GPU (see {@link DiffHighlights}): its faces and edges packed into vertices
 * once, off the render thread, uploaded once, and then drawn every frame by setting a single transform. However many
 * blocks changed, a frame costs the CPU next to nothing; the vanilla gizmos this replaces re-sent, re-sorted and
 * re-uploaded every face every frame.
 * <p>
 * Drawn with the game's own debug fill and translucent line pipelines, as the gizmos were, only unsorted: faces of one
 * color blend the same in any order, so sorting only ever mattered where regions of different kinds overlap on screen.
 * Opacity is applied as the color modulator, so changing it needs no repacking; colors are baked into the vertices.
 * Vertices are relative to {@link Packed#origin}, so a diff far from the world's origin does not wobble.
 * <p>
 * Only touched on the render thread, but for {@link #pack}.
 */
public final class DiffMesh implements AutoCloseable {
	/** Width of the outline, in pixels. */
	private static final float LINE_WIDTH = 2.0f;
	/**
	 * Longest piece an edge is drawn in, in blocks. The line shader widens each line on screen from where its ends
	 * project, which goes wrong for a line passing behind the camera; vanilla clips gizmo lines on the CPU every frame
	 * to avoid that. Short pieces keep the glitch to the few right next to the camera instead.
	 */
	private static final int SEGMENT = 4;
	/** {@link RenderPipelines#DEBUG_FILLED_BOX}, not hidden by anything in front of it. */
	private static final RenderPipeline FILL_ON_TOP = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath(MCVCS.MOD_ID, "pipeline/changes_fill_on_top"))
		.withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
		.build();
	/**
	 * {@link RenderPipelines#LINES_TRANSLUCENT}, not hidden by anything in front of it. Blended as that one is, since the
	 * lines snippet, unlike the filled one, leaves out the color target.
	 */
	private static final RenderPipeline LINES_ON_TOP = RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath(MCVCS.MOD_ID, "pipeline/changes_lines_on_top"))
		.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
		.withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
		.build();
	/** Fog that never starts: the lines' fog is worked out from their vertices, which are not relative to the camera. */
	private static @Nullable GpuBuffer noFog;

	/**
	 * Most bytes of vertices one piece of a layer holds. A big diff is split into pieces this size, so it goes up to
	 * the GPU a few pieces a frame instead of all in one, and each piece draws with a small index buffer.
	 */
	private static final int PIECE_BYTES = 4 * 1024 * 1024;
	/** Most bytes of vertices put on the GPU in one frame, see {@link Upload}. */
	private static final long UPLOAD_BYTES_PER_FRAME = 3L * PIECE_BYTES;

	/** One piece of a layer on the GPU and how many indices draw it. */
	private record Chunk(GpuBuffer vertices, int indices) {
	}

	private final List<Chunk> fills;
	private final List<Chunk> lines;
	private final BlockPos origin;
	private final int[] colors;
	private boolean closed;

	private DiffMesh(List<Chunk> fills, List<Chunk> lines, BlockPos origin, int[] colors) {
		this.fills = fills;
		this.lines = lines;
		this.origin = origin;
		this.colors = colors;
	}

	/** One piece of a layer: vertices in memory of their own, whole primitives only, and how many indices draw them. */
	public record Piece(ByteBuffer vertices, int indices) {
	}

	/**
	 * The vertices of a shell, in pieces of at most {@link #PIECE_BYTES}, in memory of their own until an
	 * {@link Upload} or {@link #free} releases them; no pieces for a shell without faces or edges.
	 */
	public record Packed(BlockPos origin, int[] colors, List<Piece> fills, List<Piece> lines) {
		/** Releases the vertices of a mesh that will never be uploaded. */
		public void free() {
			fills.forEach(piece -> MemoryUtil.memFree(piece.vertices()));
			lines.forEach(piece -> MemoryUtil.memFree(piece.vertices()));
		}
	}

	/**
	 * Packs {@code shell} relative to {@code origin}, each kind of change in {@code colors} (RGB, by ordinal). Touches
	 * nothing of the client's, so it can run on any thread.
	 */
	public static Packed pack(DiffHighlights.Shell shell, BlockPos origin, int[] colors) {
		List<Piece> fills = new ArrayList<>();
		List<Piece> lines = new ArrayList<>();
		try {
			if (!shell.faces().isEmpty()) {
				try (ByteBufferBuilder buffer = new ByteBufferBuilder(DefaultVertexFormat.POSITION_COLOR.getVertexSize() * 4 * shell.faces().size())) {
					BufferBuilder builder = new BufferBuilder(buffer, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_COLOR);
					for (DiffHighlights.Face face : shell.faces()) {
						int color = fill(colors[face.kind().ordinal()]);
						vertex(builder, face.a(), origin).setColor(color);
						vertex(builder, face.b(), origin).setColor(color);
						vertex(builder, face.c(), origin).setColor(color);
						vertex(builder, face.d(), origin).setColor(color);
					}
					try (MeshData mesh = builder.build()) {
						if (mesh != null) {
							split(mesh, fills);
						}
					}
				}
			}
			if (!shell.edges().isEmpty()) {
				// Each vertex of a line is stored twice, see BufferBuilder.
				try (ByteBufferBuilder buffer = new ByteBufferBuilder(DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH.getVertexSize() * 4 * shell.edges().size())) {
					BufferBuilder builder = new BufferBuilder(buffer, PrimitiveTopology.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH);
					for (DiffHighlights.Edge edge : shell.edges()) {
						line(builder, edge, origin, stroke(colors[edge.kind().ordinal()]));
					}
					try (MeshData mesh = builder.build()) {
						if (mesh != null) {
							split(mesh, lines);
						}
					}
				}
			}
		} catch (RuntimeException | Error e) {
			new Packed(origin, colors, fills, lines).free();
			throw e;
		}
		return new Packed(origin, colors.clone(), List.copyOf(fills), List.copyOf(lines));
	}

	/** Starts putting {@code packed} on the GPU, see {@link Upload}. Render thread only. */
	public static Upload upload(Packed packed) {
		return new Upload(packed);
	}

	/**
	 * A packed mesh on its way to the GPU, a few pieces each frame so that no frame takes long however big the diff.
	 * Frees the memory of each piece as it goes up. Render thread only.
	 */
	public static final class Upload implements AutoCloseable {
		private final Packed packed;
		private final List<Chunk> fills = new ArrayList<>();
		private final List<Chunk> lines = new ArrayList<>();
		/** How many pieces, fills first and then lines, are up. */
		private int done;
		private boolean closed;

		private Upload(Packed packed) {
			this.packed = packed;
		}

		/** Puts the next few pieces on the GPU, and answers the mesh once every piece is up, else null. */
		public @Nullable DiffMesh step() {
			if (closed) {
				return null;
			}
			GpuDevice device = RenderSystem.getDevice();
			int total = packed.fills().size() + packed.lines().size();
			long sent = 0;
			while (done < total && sent < UPLOAD_BYTES_PER_FRAME) {
				boolean fill = done < packed.fills().size();
				Piece piece = fill ? packed.fills().get(done) : packed.lines().get(done - packed.fills().size());
				sent += piece.vertices().remaining();
				try {
					GpuBuffer vertices = device.createBuffer(() -> fill ? "MCVCS changes fill" : "MCVCS changes outline", GpuBuffer.USAGE_VERTEX, piece.vertices());
					(fill ? fills : lines).add(new Chunk(vertices, piece.indices()));
				} finally {
					MemoryUtil.memFree(piece.vertices());
					done++;
				}
			}
			if (done < total) {
				return null;
			}
			closed = true;
			return new DiffMesh(List.copyOf(fills), List.copyOf(lines), packed.origin(), packed.colors());
		}

		/** Gives the upload up, freeing what went up and what did not. */
		@Override
		public void close() {
			if (closed) {
				return;
			}
			closed = true;
			fills.forEach(chunk -> chunk.vertices().close());
			lines.forEach(chunk -> chunk.vertices().close());
			int total = packed.fills().size() + packed.lines().size();
			for (int i = done; i < total; i++) {
				Piece piece = i < packed.fills().size() ? packed.fills().get(i) : packed.lines().get(i - packed.fills().size());
				MemoryUtil.memFree(piece.vertices());
			}
		}
	}
	/** The corner the vertices are relative to. */
	public BlockPos origin() {
		return origin;
	}

	/** Whether the mesh was packed in {@code rgb}, each kind's color by ordinal. */
	public boolean colored(int[] rgb) {
		return Arrays.equals(colors, rgb);
	}

	/**
	 * Draws the mesh into {@code color} and {@code depth}, placed by {@code modelView} from the camera, through the
	 * projection the level is being drawn with, at {@code opacity} (0 to 1); in front of everything if {@code onTop},
	 * else hidden by what stands before it.
	 */
	public void draw(Matrix4fc modelView, float opacity, boolean onTop, GpuTextureView color, GpuTextureView depth) {
		if (closed) {
			return;
		}
		GpuBufferSlice transforms = RenderSystem.getDynamicUniforms()
			.writeTransform(new Matrix4f(modelView), new Vector4f(1.0f, 1.0f, 1.0f, opacity), new Vector3f(), new Matrix4f());
		for (Chunk chunk : fills) {
			drawLayer(onTop ? FILL_ON_TOP : RenderPipelines.DEBUG_FILLED_BOX, PrimitiveTopology.QUADS, chunk, transforms, false, color, depth);
		}
		for (Chunk chunk : lines) {
			drawLayer(onTop ? LINES_ON_TOP : RenderPipelines.LINES_TRANSLUCENT, PrimitiveTopology.LINES, chunk, transforms, true, color, depth);
		}
	}

	private static void drawLayer(RenderPipeline pipeline, PrimitiveTopology topology, Chunk chunk, GpuBufferSlice transforms,
								  boolean withoutFog, GpuTextureView color, GpuTextureView depth) {
		RenderSystem.AutoStorageIndexBuffer sequential = RenderSystem.getSequentialBuffer(topology);
		GpuBuffer indices = sequential.getBuffer(chunk.indices());
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
			.createRenderPass(() -> "MCVCS changes", color, Optional.empty(), depth, OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
			RenderSystem.bindDefaultUniforms(pass);
			if (withoutFog) {
				pass.setUniform("Fog", noFog());
			}
			pass.setUniform("DynamicTransforms", transforms);
			pass.setVertexBuffer(0, chunk.vertices().slice());
			pass.setIndexBuffer(indices, sequential.type());
			pass.drawIndexed(chunk.indices(), 1, 0, 0, 0);
		}
	}

	/** Fog that starts and ends infinitely far away, made the way the game makes its own. */
	private static GpuBufferSlice noFog() {
		if (noFog == null) {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				ByteBuffer buffer = stack.malloc(FogRenderer.FOG_UBO_SIZE);
				Std140Builder.intoBuffer(buffer).putVec4(new Vector4f(0.0f))
					.putFloat(Float.MAX_VALUE).putFloat(Float.MAX_VALUE).putFloat(Float.MAX_VALUE)
					.putFloat(Float.MAX_VALUE).putFloat(Float.MAX_VALUE).putFloat(Float.MAX_VALUE);
				noFog = RenderSystem.getDevice().createBuffer(() -> "MCVCS no fog", GpuBuffer.USAGE_UNIFORM, buffer.flip());
			}
		}
		return noFog.slice(0L, FogRenderer.FOG_UBO_SIZE);
	}

	/** The outline color of a kind highlighted in {@code rgb}: opaque, the opacity coming from the color modulator. */
	private static int stroke(int rgb) {
		return 0xFF000000 | rgb;
	}

	/** The fill color of a kind highlighted in {@code rgb}: {@link DiffHighlightRenderer#FILL_ALPHA} of its outline. */
	private static int fill(int rgb) {
		return Math.round(DiffHighlightRenderer.FILL_ALPHA * 255.0f) << 24 | rgb & 0xFFFFFF;
	}

	private static BufferBuilder vertex(BufferBuilder builder, Vec3 pos, BlockPos origin) {
		builder.addVertex((float) (pos.x - origin.getX()), (float) (pos.y - origin.getY()), (float) (pos.z - origin.getZ()));
		return builder;
	}

	/** {@code edge} as lines of at most {@link #SEGMENT} blocks, each with its direction as the shader wants it. */
	private static void line(BufferBuilder builder, DiffHighlights.Edge edge, BlockPos origin, int color) {
		Vec3 start = edge.start();
		Vec3 span = edge.end().subtract(start);
		double length = span.length();
		if (length == 0.0) {
			return;
		}
		// A unit direction rather than the whole span, so the shader looks only a block ahead when widening the line.
		Vec3 direction = span.scale(1.0 / length);
		int pieces = (int) Math.ceil(length / SEGMENT);
		for (int i = 0; i < pieces; i++) {
			Vec3 from = start.add(span.scale((double) i / pieces));
			Vec3 to = start.add(span.scale((double) (i + 1) / pieces));
			vertex(builder, from, origin).setColor(color).setNormal((float) direction.x, (float) direction.y, (float) direction.z).setLineWidth(LINE_WIDTH);
			vertex(builder, to, origin).setColor(color).setNormal((float) direction.x, (float) direction.y, (float) direction.z).setLineWidth(LINE_WIDTH);
		}
	}

	/**
	 * What {@code mesh} holds, copied into pieces of memory of their own of at most {@link #PIECE_BYTES}, each of whole
	 * primitives of four vertices (a quad, or a line with each end stored twice), added to {@code pieces}.
	 */
	private static void split(MeshData mesh, List<Piece> pieces) {
		ByteBuffer source = mesh.vertexBuffer();
		MeshData.DrawState state = mesh.drawState();
		int primitiveBytes = 4 * state.format().getVertexSize();
		int pieceBytes = Math.max(1, PIECE_BYTES / primitiveBytes) * primitiveBytes;
		int start = source.position();
		int end = source.limit();
		for (int from = start; from < end; from += pieceBytes) {
			int length = Math.min(pieceBytes, end - from);
			ByteBuffer piece = MemoryUtil.memAlloc(length);
			MemoryUtil.memCopy(MemoryUtil.memAddress(source, from - start), MemoryUtil.memAddress(piece), length);
			pieces.add(new Piece(piece, state.primitiveTopology().indexCount(length / state.format().getVertexSize())));
		}
	}

	@Override
	public void close() {
		if (!closed) {
			closed = true;
			fills.forEach(chunk -> chunk.vertices().close());
			lines.forEach(chunk -> chunk.vertices().close());
		}
	}
}
