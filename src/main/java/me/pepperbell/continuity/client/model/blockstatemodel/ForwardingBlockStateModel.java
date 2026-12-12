package me.pepperbell.continuity.client.model.blockstatemodel;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A block state model that delegates everything to the model it wraps.
 */
public abstract class ForwardingBlockStateModel implements BlockStateModel {
	protected final BlockStateModel originalModel;

	protected ForwardingBlockStateModel(BlockStateModel originalModel) {
		this.originalModel = originalModel;
	}

	// The texture a quad uses, read without copying the quad. It is the same one MutableQuad.fromVanilla would take.
	@Nullable
	protected static TextureAtlasSprite getSprite(BakedQuad quad) {
		//? if <26.1 {
		return quad.sprite();
		//?} else
		//return quad.materialInfo().sprite();
	}

	@Override
	public void collectParts(RandomSource random, List<BlockModelPart> parts) {
		originalModel.collectParts(random, parts);
	}

	@Override
	public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random, List<BlockModelPart> parts) {
		originalModel.collectParts(level, pos, state, random, parts);
	}

	@Override
	@Nullable
	public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
		return originalModel.createGeometryKey(level, pos, state, random);
	}

	//? if <26.1 {
	@Override
	public TextureAtlasSprite particleIcon() {
		return originalModel.particleIcon();
	}

	@Override
	public TextureAtlasSprite particleIcon(BlockAndTintGetter level, BlockPos pos, BlockState state) {
		return originalModel.particleIcon(level, pos, state);
	}
	//?} else {
	/*// 26.1 asks for the particle material rather than the sprite, and added the material flags that replaced
	// the per part chunk layer.
	@Override
	public Material.Baked particleMaterial() {
		return originalModel.particleMaterial();
	}

	@Override
	public Material.Baked particleMaterial(BlockAndTintGetter level, BlockPos pos, BlockState state) {
		return originalModel.particleMaterial(level, pos, state);
	}

	@Override
	public int materialFlags() {
		return originalModel.materialFlags();
	}

	@Override
	public int materialFlags(BlockAndTintGetter level, BlockPos pos, BlockState state) {
		return originalModel.materialFlags(level, pos, state);
	}
	*///?}
}
