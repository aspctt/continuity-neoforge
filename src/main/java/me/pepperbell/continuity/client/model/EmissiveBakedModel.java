package me.pepperbell.continuity.client.model;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.pepperbell.continuity.api.client.EmissiveSpriteApi;
import me.pepperbell.continuity.client.config.ContinuityConfig;
import me.pepperbell.continuity.client.model.bakedmodel.ForwardingBakedModel;
import me.pepperbell.continuity.client.render.BlendMode;
import me.pepperbell.continuity.client.render.MaterialFinder;
import me.pepperbell.continuity.client.render.MutableQuad;
import me.pepperbell.continuity.client.render.QuadCollection;
import me.pepperbell.continuity.client.render.QuadCollector;
import me.pepperbell.continuity.client.render.RenderMaterial;
import me.pepperbell.continuity.client.util.QuadUtil;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import net.neoforged.neoforge.common.util.TriState;

/**
 * Adds a full-bright copy of any quad whose texture has an emissive counterpart.
 *
 * <p>NeoForge carries no per-quad light override, so the copies are emitted as {@code EmissiveBakedQuad} and the light
 * value is forced when they reach the renderer.
 */
public class EmissiveBakedModel extends ForwardingBakedModel {
	/**
	 * Where the block quads for one position, emissive copies included, are handed to {@link #getQuads}.
	 */
	public static final ModelProperty<QuadCollection> EMISSIVE_QUADS = new ModelProperty<>();

	protected static final RenderMaterial[] EMISSIVE_MATERIALS;
	protected static final RenderMaterial DEFAULT_EMISSIVE_MATERIAL;
	protected static final RenderMaterial CUTOUT_MIPPED_EMISSIVE_MATERIAL;

	private static final Direction[] DIRECTIONS = Direction.values();

	static {
		BlendMode[] blendModes = BlendMode.VALUES;
		EMISSIVE_MATERIALS = new RenderMaterial[blendModes.length];
		for (BlendMode blendMode : blendModes) {
			EMISSIVE_MATERIALS[blendMode.ordinal()] = MaterialFinder.find(blendMode, true, true, TriState.FALSE);
		}

		DEFAULT_EMISSIVE_MATERIAL = EMISSIVE_MATERIALS[BlendMode.DEFAULT.ordinal()];
		CUTOUT_MIPPED_EMISSIVE_MATERIAL = EMISSIVE_MATERIALS[BlendMode.CUTOUT_MIPPED.ordinal()];
	}

	public EmissiveBakedModel(BakedModel wrapped) {
		super(wrapped);
	}

	//? if <1.21.4 {
	// Made per draw rather than kept, because a model is free to hand out a new model each time it is asked.
	@Override
	protected BakedModel rewrap(BakedModel model) {
		return new EmissiveBakedModel(model);
	}
	//?}

	@Override
	public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData modelData) {
		ModelData data = super.getModelData(level, pos, state, modelData);

		if (!ContinuityConfig.INSTANCE.emissiveTextures.get()) {
			return data;
		}

		ModelObjectsContainer container = ModelObjectsContainer.get();
		if (!container.featureStates.getEmissiveTexturesState().isEnabled()) {
			return data;
		}

		EmissiveBlockQuadTransform quadTransform = container.emissiveBlockQuadTransform;
		if (quadTransform.isActive()) {
			return data;
		}

		QuadCollection processed = process(pos, state, data, container, quadTransform);
		if (processed == null) {
			return data;
		}
		return data.derive().with(EMISSIVE_QUADS, processed).build();
	}

	@Nullable
	private QuadCollection process(BlockPos pos, BlockState state, ModelData data, ModelObjectsContainer container, EmissiveBlockQuadTransform quadTransform) {
		// Seeded from the position and reseeded before every call, the same way the vanilla chunk compiler and block
		// renderer do it. Weighted and random models pick their variant from this random, so an unseeded one picked a
		// new variant on every chunk rebuild, and could even pick a different one for each face of the same block.
		RandomSource random = RandomSource.create();
		long seed = state.getSeed(pos);

		random.setSeed(seed);
		ChunkRenderTypeSet baseRenderTypes = originalModel.getRenderTypes(state, random, data);
		if (baseRenderTypes.isEmpty()) {
			return null;
		}

		QuadCollector collector = container.emissiveQuadCollector;
		MutableQuad workingQuad = container.emissiveWorkingQuad;
		collector.reset();

		quadTransform.prepare(collector, state);

		try {
			for (RenderType layer : baseRenderTypes) {
				collector.prepare(layer);

				for (int i = 0; i <= DIRECTIONS.length; i++) {
					Direction cullFace = i == DIRECTIONS.length ? null : DIRECTIONS[i];

					random.setSeed(seed);
					List<BakedQuad> quads = originalModel.getQuads(state, cullFace, random, data, layer);
					int amount = quads.size();
					for (int j = 0; j < amount; j++) {
						BakedQuad quad = quads.get(j);
						collector.acceptVanilla(quad, cullFace, layer);

						// Most quads have no emissive texture, so the sprite is checked before any vertex data is
						// copied. It is the same sprite fromVanilla would take, so nothing else changes.
						TextureAtlasSprite sprite = quad.getSprite();
						TextureAtlasSprite emissiveSprite = getEmissiveSprite(sprite);
						if (emissiveSprite == null) {
							continue;
						}

						workingQuad.fromVanilla(quad, cullFace);
						quadTransform.transform(workingQuad, layer, sprite, emissiveSprite);
					}
				}
			}
		} finally {
			quadTransform.reset();
		}

		if (!quadTransform.didEmit()) {
			collector.reset();
			return null;
		}

		return collector.build();
	}

	@Override
	public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource rand, ModelData data) {
		QuadCollection processed = data.get(EMISSIVE_QUADS);
		if (processed != null) {
			return processed.getRenderTypes();
		}
		return super.getRenderTypes(state, rand, data);
	}

	@Override
	public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand, ModelData data, @Nullable RenderType layer) {
		QuadCollection processed = data.get(EMISSIVE_QUADS);
		if (processed != null) {
			return processed.getQuads(side, layer);
		}
		return super.getQuads(state, side, rand, data, layer);
	}

	/**
	 * Item rendering has no model data to hang results on, so the emissive copies are appended here instead. Quads
	 * without an emissive texture are skipped before any vertex data is copied.
	 */
	@Override
	public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand) {
		List<BakedQuad> quads = super.getQuads(state, side, rand);

		if (state != null || quads.isEmpty() || !ContinuityConfig.INSTANCE.emissiveTextures.get()) {
			return quads;
		}

		// Most items have no emissive texture at all. Finding that out from the sprites alone, before the per-thread
		// container is looked up, keeps the common case close to free.
		int amount = quads.size();
		int firstEmissiveIndex = 0;
		while (firstEmissiveIndex < amount && getEmissiveSprite(quads.get(firstEmissiveIndex).getSprite()) == null) {
			firstEmissiveIndex++;
		}
		if (firstEmissiveIndex == amount) {
			return quads;
		}

		ModelObjectsContainer container = ModelObjectsContainer.get();
		if (!container.featureStates.getEmissiveTexturesState().isEnabled()) {
			return quads;
		}

		EmissiveItemQuadTransform quadTransform = container.emissiveItemQuadTransform;
		if (quadTransform.isActive()) {
			return quads;
		}

		MutableQuad workingQuad = container.emissiveWorkingQuad;
		// Room for the originals plus a copy of every quad from the first emissive one on, so the list never grows
		List<BakedQuad> emissiveQuads = new ObjectArrayList<>(amount + (amount - firstEmissiveIndex));
		emissiveQuads.addAll(quads);

		quadTransform.prepare();
		try {
			// The quads before the first emissive one are already known to have none, so the loop starts there
			for (int i = firstEmissiveIndex; i < amount; i++) {
				BakedQuad quad = quads.get(i);
				TextureAtlasSprite sprite = quad.getSprite();
				TextureAtlasSprite emissiveSprite = getEmissiveSprite(sprite);
				if (emissiveSprite == null) {
					continue;
				}

				workingQuad.fromVanilla(quad, side);
				emissiveQuads.add(quadTransform.transform(workingQuad, sprite, emissiveSprite));
			}
		} finally {
			quadTransform.reset();
		}

		return emissiveQuads;
	}

	// The emissive counterpart of a texture, or null when it has none or there is no texture to begin with
	@Nullable
	private static TextureAtlasSprite getEmissiveSprite(@Nullable TextureAtlasSprite sprite) {
		if (sprite == null) {
			return null;
		}
		return EmissiveSpriteApi.get().getEmissiveSprite(sprite);
	}

	/**
	 * Emits a full-bright copy of every block quad whose texture has an emissive counterpart.
	 */
	public static class EmissiveBlockQuadTransform {
		protected QuadCollector collector;
		protected BlockState state;

		protected boolean active;
		protected boolean didEmit;
		protected boolean calculateDefaultLayer;
		protected boolean isDefaultLayerSolid;

		// Looks the sprites up from the quad itself. The model checks them before copying a quad and calls the overload
		// below directly, so this one stays for anything that only has the quad.
		public void transform(MutableQuad quad, RenderType layer) {
			TextureAtlasSprite sprite = quad.sprite();
			TextureAtlasSprite emissiveSprite = getEmissiveSprite(sprite);
			if (emissiveSprite == null) {
				return;
			}

			transform(quad, layer, sprite, emissiveSprite);
		}

		public void transform(MutableQuad quad, RenderType layer, TextureAtlasSprite sprite, TextureAtlasSprite emissiveSprite) {
			// An emissive layer drawn over a solid one has to be at least cutout, or the alpha in the emissive
			// texture is ignored and the whole face lights up.
			BlendMode blendMode = BlendMode.fromLayer(layer);
			RenderMaterial emissiveMaterial;
			if (blendMode == BlendMode.DEFAULT) {
				if (calculateDefaultLayer) {
					isDefaultLayerSolid = ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.solid();
					calculateDefaultLayer = false;
				}

				if (isDefaultLayerSolid) {
					emissiveMaterial = CUTOUT_MIPPED_EMISSIVE_MATERIAL;
				} else {
					emissiveMaterial = DEFAULT_EMISSIVE_MATERIAL;
				}
			} else if (blendMode == BlendMode.SOLID) {
				emissiveMaterial = CUTOUT_MIPPED_EMISSIVE_MATERIAL;
			} else {
				emissiveMaterial = EMISSIVE_MATERIALS[blendMode.ordinal()];
			}

			quad.material(emissiveMaterial);
			QuadUtil.interpolate(quad, sprite, emissiveSprite);
			quad.sprite(emissiveSprite);

			collector.copyFrom(quad);
			collector.emit();
			didEmit = true;
		}

		public boolean isActive() {
			return active;
		}

		public boolean didEmit() {
			return didEmit;
		}

		public void prepare(QuadCollector collector, BlockState state) {
			this.collector = collector;
			this.state = state;

			active = true;
			didEmit = false;
			calculateDefaultLayer = true;
			isDefaultLayerSolid = false;
		}

		public void reset() {
			collector = null;
			state = null;

			active = false;
		}
	}

	/**
	 * The item equivalent, which hands back the finished quad rather than emitting it.
	 */
	public static class EmissiveItemQuadTransform {
		protected boolean active;

		// Looks the sprites up from the quad itself, the same way as the block version above
		@Nullable
		public BakedQuad transform(MutableQuad quad) {
			TextureAtlasSprite sprite = quad.sprite();
			TextureAtlasSprite emissiveSprite = getEmissiveSprite(sprite);
			if (emissiveSprite == null) {
				return null;
			}

			return transform(quad, sprite, emissiveSprite);
		}

		public BakedQuad transform(MutableQuad quad, TextureAtlasSprite sprite, TextureAtlasSprite emissiveSprite) {
			quad.material(DEFAULT_EMISSIVE_MATERIAL);
			QuadUtil.interpolate(quad, sprite, emissiveSprite);
			quad.sprite(emissiveSprite);
			return quad.toBakedQuad();
		}

		public boolean isActive() {
			return active;
		}

		public void prepare() {
			active = true;
		}

		public void reset() {
			active = false;
		}
	}
}
