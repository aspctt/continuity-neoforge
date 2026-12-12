package me.pepperbell.continuity.client.model.blockstatemodel;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jetbrains.annotations.Nullable;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.pepperbell.continuity.api.client.QuadProcessor;
import me.pepperbell.continuity.client.config.ContinuityConfig;
import me.pepperbell.continuity.client.model.ModelObjectsContainer;
import me.pepperbell.continuity.client.model.QuadProcessors;
import me.pepperbell.continuity.client.render.MutableQuad;
import me.pepperbell.continuity.client.render.QuadCollection;
import me.pepperbell.continuity.client.render.QuadCollector;
import me.pepperbell.continuity.impl.client.ProcessingContextImpl;
//? if <26.1
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.common.util.TriState;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Applies connected textures to a block model, from 1.21.5 onwards.
 *
 * <p>This is the same processing the older {@code CtmBakedModel} performs, expressed against the model API that
 * replaced baked models. NeoForge hands the level and position straight to {@code collectParts}, so the results no
 * longer have to be routed through model data: the parts this returns are what the chunk builder draws.
 *
 * <p>A part carries one render type, so overlays that ask for a different layer come back as additional parts
 * rather than as extra render types on a single one.
 */
public class CtmBlockStateModel extends ForwardingBlockStateModel {
	public static final int PASSES = 4;

	private static final Direction[] DIRECTIONS = Direction.values();

	protected final BlockState defaultState;
	protected volatile Function<TextureAtlasSprite, QuadProcessors.Slice> defaultSliceFunc;

	public CtmBlockStateModel(BlockStateModel wrapped, BlockState defaultState) {
		super(wrapped);
		this.defaultState = defaultState;
	}

	@Override
	public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random, List<BlockModelPart> parts) {
		// Some mods draw an item through its block's model and ask for the parts with no block, level or position
		// behind them, as EvilCraft does for its Dark Tank. With no block in a world there is nothing to connect to, so
		// the parts are passed through unchanged instead of failing on the missing state.
		if (state == null || level == null || pos == null) {
			super.collectParts(level, pos, state, random, parts);
			return;
		}

		if (!ContinuityConfig.INSTANCE.connectedTextures.get()) {
			super.collectParts(level, pos, state, random, parts);
			return;
		}

		ModelObjectsContainer container = ModelObjectsContainer.get();
		if (!container.featureStates.getConnectedTexturesState().isEnabled()) {
			super.collectParts(level, pos, state, random, parts);
			return;
		}

		CtmQuadTransform quadTransform = container.ctmQuadTransform;
		if (quadTransform.isActive()) {
			super.collectParts(level, pos, state, random, parts);
			return;
		}

		List<BlockModelPart> sourceParts = new ObjectArrayList<>();
		super.collectParts(level, pos, state, random, sourceParts);
		if (sourceParts.isEmpty()) {
			return;
		}

		// See CtmBakedModel for why only the first constant of the enum is queried here.
		BlockState appearanceState = state.getAppearance(level, pos, Direction.DOWN, state, pos);

		QuadCollection processed = process(level, pos, state, appearanceState, random, sourceParts, container, quadTransform);
		if (processed == null) {
			parts.addAll(sourceParts);
			return;
		}

		TriState ambientOcclusion = sourceParts.get(0).ambientOcclusion();
		//? if <26.1 {
		TextureAtlasSprite particleIcon = sourceParts.get(0).particleIcon();
		for (Map.Entry<RenderType, List<BakedQuad>[]> entry : processed.byLayer().entrySet()) {
			parts.add(new ProcessedModelPart(entry.getValue(), entry.getKey(), ambientOcclusion, particleIcon));
		}
		//?} else {
		/*// One part covers every layer from 26.1, because each quad names its own.
		parts.add(new ProcessedModelPart(processed.allQuads(), ambientOcclusion, sourceParts.get(0).particleMaterial()));
		*///?}
	}

	@Nullable
	private QuadCollection process(BlockAndTintGetter level, BlockPos pos, BlockState state, BlockState appearanceState, RandomSource random, List<BlockModelPart> sourceParts, ModelObjectsContainer container, CtmQuadTransform quadTransform) {
		Function<TextureAtlasSprite, QuadProcessors.Slice> sliceFunc = getSliceFunc(appearanceState);

		// Most blocks in a section are buried or use no connected texture, so they are done here, before anything
		// is copied.
		int processedFaces = findProcessedFaces(level, pos, state, sourceParts, sliceFunc);
		if (processedFaces == 0) {
			return null;
		}

		long seed = state.getSeed(pos);
		Supplier<RandomSource> randomSupplier = () -> {
			random.setSeed(seed);
			return random;
		};

		QuadCollector collector = container.ctmQuadCollector;
		MutableQuad workingQuad = container.workingQuad;
		collector.reset();

		quadTransform.prepare(level, appearanceState, state, pos, randomSupplier, sliceFunc);

		boolean processedAnything = false;
		try {
			int partCount = sourceParts.size();
			for (int p = 0; p < partCount; p++) {
				BlockModelPart part = sourceParts.get(p);
				//? if <26.1
				collector.prepare(part.getRenderType(state));

				for (int i = 0; i <= DIRECTIONS.length; i++) {
					Direction cullFace = i == DIRECTIONS.length ? null : DIRECTIONS[i];
					boolean isProcessed = (processedFaces & 1 << i) != 0;

					List<BakedQuad> quads = part.getQuads(cullFace);
					int amount = quads.size();
					for (int j = 0; j < amount; j++) {
						BakedQuad quad = quads.get(j);

						if (isProcessed) {
							workingQuad.fromVanilla(quad, cullFace);

							if (!quadTransform.transform(workingQuad)) {
								processedAnything = true;
								continue;
							}

							if (workingQuad.isDirty()) {
								//? if <26.1 {
								collector.acceptVanilla(workingQuad.toBakedQuad(), workingQuad.cullFace(), part.getRenderType(state));
								//?} else {
								/*BakedQuad bakedQuad = workingQuad.toBakedQuad();
								collector.acceptVanilla(bakedQuad, workingQuad.cullFace(), bakedQuad.materialInfo().layer());
								*///?}
								processedAnything = true;
								continue;
							}
						}

						// Faces that were not processed are handed on as they are, hidden ones included. The renderer
						// has the last word on what it culls, so nothing can go missing if the two ever disagree.
						//? if <26.1 {
						collector.acceptVanilla(quad, cullFace, part.getRenderType(state));
						//?} else
						//collector.acceptVanilla(quad, cullFace, quad.materialInfo().layer());
					}
				}
			}

			//? if <26.1 {
			collector.prepare(ItemBlockRenderTypes.getChunkRenderType(state));
			// Overlay quads carry the layer of whatever they were copied from, so there is nothing to prepare.
			//?} else
			//collector.prepare(RenderType.solid());
			quadTransform.processingContext.outputTo(collector);
			processedAnything |= quadTransform.processingContext.producedQuads();
		} finally {
			quadTransform.reset();
		}

		if (!processedAnything) {
			collector.reset();
			return null;
		}

		return collector.build();
	}

	/**
	 * Finds the faces that are worth running the processors on.
	 *
	 * <p>NeoForge does not tell a model which faces the renderer is about to cull, so the check is made here as well.
	 * Without it the processors ran on every buried face, which made sections several times slower to build. Sodium
	 * builds terrain before it gets to low priority changes, such as an opened trapdoor or a moved dynamic light, so
	 * those stayed on screen as they were until the whole backlog was through.
	 *
	 * @return one bit for each face in {@link #DIRECTIONS}, followed by one for the quads that have no cull face
	 */
	private static int findProcessedFaces(BlockAndTintGetter level, BlockPos pos, BlockState state, List<BlockModelPart> sourceParts, Function<TextureAtlasSprite, QuadProcessors.Slice> sliceFunc) {
		boolean useManualCulling = ContinuityConfig.INSTANCE.useManualCulling.get();
		BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();

		int processedFaces = 0;
		for (int i = 0; i <= DIRECTIONS.length; i++) {
			Direction cullFace = i == DIRECTIONS.length ? null : DIRECTIONS[i];
			if (!hasProcessors(sourceParts, cullFace, sliceFunc)) {
				continue;
			}

			if (useManualCulling && cullFace != null) {
				neighborPos.setWithOffset(pos, cullFace);
				if (!Block.shouldRenderFace(level, pos, state, level.getBlockState(neighborPos), cullFace)) {
					continue;
				}
			}

			processedFaces |= 1 << i;
		}
		return processedFaces;
	}

	// Whether any quad on the face uses a texture that a processor applies to. Later passes only run when a processor
	// in the first one asks for them, so the first pass is all there is to check.
	private static boolean hasProcessors(List<BlockModelPart> sourceParts, @Nullable Direction cullFace, Function<TextureAtlasSprite, QuadProcessors.Slice> sliceFunc) {
		int partCount = sourceParts.size();
		for (int p = 0; p < partCount; p++) {
			List<BakedQuad> quads = sourceParts.get(p).getQuads(cullFace);
			int amount = quads.size();
			for (int j = 0; j < amount; j++) {
				TextureAtlasSprite sprite = getSprite(quads.get(j));
				if (sprite != null && sliceFunc.apply(sprite).processors().length > 0) {
					return true;
				}
			}
		}
		return false;
	}

	protected Function<TextureAtlasSprite, QuadProcessors.Slice> getSliceFunc(BlockState state) {
		if (state == defaultState) {
			Function<TextureAtlasSprite, QuadProcessors.Slice> sliceFunc = defaultSliceFunc;
			if (sliceFunc == null) {
				synchronized (this) {
					sliceFunc = defaultSliceFunc;
					if (sliceFunc == null) {
						sliceFunc = QuadProcessors.getCache(state);
						defaultSliceFunc = sliceFunc;
					}
				}
			}
			return sliceFunc;
		}
		return QuadProcessors.getCache(state);
	}

	/**
	 * Runs the processor chain over one quad at a time.
	 */
	public static class CtmQuadTransform {
		public final ProcessingContextImpl processingContext = new ProcessingContextImpl();

		protected BlockAndTintGetter blockView;
		protected BlockState appearanceState;
		protected BlockState state;
		protected BlockPos pos;
		protected Supplier<RandomSource> randomSupplier;
		protected Function<TextureAtlasSprite, QuadProcessors.Slice> sliceFunc;

		protected boolean active;

		public boolean transform(MutableQuad quad) {
			for (int pass = 0; pass < PASSES; pass++) {
				Boolean result = transformOnce(quad, pass);
				if (result != null) {
					return result;
				}
			}

			return true;
		}

		@Nullable
		protected Boolean transformOnce(MutableQuad quad, int pass) {
			TextureAtlasSprite sprite = quad.sprite();
			if (sprite == null) {
				return true;
			}

			QuadProcessors.Slice slice = sliceFunc.apply(sprite);
			QuadProcessor[] processors = pass == 0 ? slice.processors() : slice.multipassProcessors();
			for (QuadProcessor processor : processors) {
				QuadProcessor.ProcessingResult result = processor.processQuad(quad, sprite, blockView, appearanceState, state, pos, randomSupplier, pass, processingContext);
				if (result == QuadProcessor.ProcessingResult.NEXT_PROCESSOR) {
					continue;
				}
				if (result == QuadProcessor.ProcessingResult.NEXT_PASS) {
					return null;
				}
				if (result == QuadProcessor.ProcessingResult.STOP) {
					return true;
				}
				if (result == QuadProcessor.ProcessingResult.DISCARD) {
					return false;
				}
			}
			return true;
		}

		public boolean isActive() {
			return active;
		}

		public void prepare(BlockAndTintGetter blockView, BlockState appearanceState, BlockState state, BlockPos pos, Supplier<RandomSource> randomSupplier, Function<TextureAtlasSprite, QuadProcessors.Slice> sliceFunc) {
			this.blockView = blockView;
			this.appearanceState = appearanceState;
			this.state = state;
			this.pos = pos;
			this.randomSupplier = randomSupplier;
			this.sliceFunc = sliceFunc;

			active = true;

			processingContext.prepare();
		}

		public void reset() {
			blockView = null;
			appearanceState = null;
			state = null;
			pos = null;
			randomSupplier = null;
			sliceFunc = null;

			active = false;

			processingContext.reset();
		}
	}
}
