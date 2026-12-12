package me.pepperbell.continuity.client.model;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.jetbrains.annotations.Nullable;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.pepperbell.continuity.api.client.CachingPredicates;
import me.pepperbell.continuity.api.client.EmissiveSpriteApi;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
//? if <1.21.5 {
import net.minecraft.client.resources.model.BakedModel;
//?} else
//import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.extensions.IBlockExtension;

/**
 * Decides whether a model that another mod supplies is worth wrapping.
 *
 * <p>Wrapping puts one of our models where the mod's own model used to be, so anything that looks the model up again
 * gets ours back. Some mods do exactly that from their own renderers and cast the result to their own model class,
 * which then throws, or test for it and quietly draw nothing. A model the game or NeoForge bakes is never looked up
 * that way, so those are still wrapped whether or not a pack targets them, as upstream does. A model of any other
 * class is only wrapped when a loaded pack has something for the textures it draws, which keeps those mods working
 * unless a pack actually targets them.
 *
 * <p>The textures are read off the model without a level, which is the best that can be done while baking. A block
 * that can take on the appearance of another draws textures that cannot be known then, so its model is wrapped as
 * before, unless it draws that other block in a way our models would hide, see {@link #drawsAnotherBlock}.
 */
public final class ForeignModelFilter {
	private static final ClassValue<Boolean> TAKES_APPEARANCE = new ClassValue<>() {
		@Override
		protected Boolean computeValue(Class<?> type) {
			return overridesGetAppearance(type);
		}
	};
	private static final ClassValue<Boolean> DRAWS_THROUGH_FABRIC = new ClassValue<>() {
		@Override
		protected Boolean computeValue(Class<?> type) {
			return overridesFabricEmitter(type);
		}
	};
	@Nullable
	private static final Method DEFAULT_GET_APPEARANCE = findDefaultGetAppearance();
	@Nullable
	private static final Method DEFAULT_FABRIC_EMITTER = findDefaultFabricEmitter();

	private final CachingPredicates[] spritePredicates;
	private final CachingPredicates[] otherPredicates;
	// Concurrent, because models baked on demand are filtered on whichever thread asks for them. Sprites compare by
	// identity, so this keys on the sprite itself just as an identity map would.
	private final Map<TextureAtlasSprite, CachingPredicates[]> predicatesBySprite = new ConcurrentHashMap<>();

	public ForeignModelFilter(List<QuadProcessors.ProcessorHolder> processorHolders) {
		List<CachingPredicates> spritePredicates = new ObjectArrayList<>();
		List<CachingPredicates> otherPredicates = new ObjectArrayList<>();
		for (QuadProcessors.ProcessorHolder holder : processorHolders) {
			CachingPredicates predicates = holder.predicates();
			if (predicates.affectsSprites()) {
				spritePredicates.add(predicates);
			} else {
				otherPredicates.add(predicates);
			}
		}
		this.spritePredicates = spritePredicates.toArray(CachingPredicates[]::new);
		this.otherPredicates = otherPredicates.toArray(CachingPredicates[]::new);
	}

	public static boolean isForeign(Object model) {
		String name = model.getClass().getName();
		return !name.startsWith("net.minecraft.") && !name.startsWith("net.neoforged.");
	}

	public static boolean takesAppearance(Block block) {
		return TAKES_APPEARANCE.get(block.getClass());
	}

	/**
	 * Whether a model draws the block its own block stands in for, and does so through Fabric's renderer API.
	 *
	 * <p>Some mods bring that API to NeoForge. It adds a method to every model that draws the block directly, and only
	 * falls back to the model's quads when nothing overrides it. Our models do not pass that call on, so a wrapped one
	 * draws the quads alone. Snow! Real Magic! draws the stairs or slab under its snow from that method and has only the
	 * snow in its quads, so those blocks turned invisible. Such a model is never wrapped, whatever a pack targets.
	 *
	 * <p>Other models drawn this way still have their whole block in their quads, so they are treated like any other.
	 */
	public static boolean drawsAnotherBlock(Object model, Block block) {
		return isForeign(model) && takesAppearance(block) && DRAWS_THROUGH_FABRIC.get(model.getClass());
	}

	/**
	 * Matches the lookup {@link QuadProcessors} makes for each quad at render time, so a model is wrapped exactly when
	 * at least one of its quads would be handed a processor.
	 */
	public boolean hasConnectedTextures(BlockState state, Set<TextureAtlasSprite> sprites) {
		for (CachingPredicates predicates : otherPredicates) {
			if (affectsState(predicates, state)) {
				return true;
			}
		}
		for (TextureAtlasSprite sprite : sprites) {
			// Many states draw the same few textures, so the predicates are only ever scanned once per texture.
			for (CachingPredicates predicates : predicatesBySprite.computeIfAbsent(sprite, this::findSpritePredicates)) {
				if (affectsState(predicates, state)) {
					return true;
				}
			}
		}
		return false;
	}

	public static boolean hasEmissive(Set<TextureAtlasSprite> sprites) {
		EmissiveSpriteApi api = EmissiveSpriteApi.get();
		for (TextureAtlasSprite sprite : sprites) {
			if (api.getEmissiveSprite(sprite) != null) {
				return true;
			}
		}
		return false;
	}

	private CachingPredicates[] findSpritePredicates(TextureAtlasSprite sprite) {
		List<CachingPredicates> list = new ObjectArrayList<>();
		for (CachingPredicates predicates : spritePredicates) {
			if (predicates.affectsSprite(sprite)) {
				list.add(predicates);
			}
		}
		return list.toArray(CachingPredicates[]::new);
	}

	private static boolean affectsState(CachingPredicates predicates, BlockState state) {
		return !predicates.affectsBlockStates() || predicates.affectsBlockState(state);
	}

	// The level parameter changed type in 26.1, so the signature is taken from NeoForge's own declaration rather than
	// spelled out here.
	@Nullable
	private static Method findDefaultGetAppearance() {
		for (Method method : IBlockExtension.class.getDeclaredMethods()) {
			if (method.getName().equals("getAppearance") && method.getParameterCount() == 6) {
				return method;
			}
		}
		return null;
	}

	// Only there when a mod brings Fabric's renderer API along, so it is looked for by name instead of compiled against.
	@Nullable
	private static Method findDefaultFabricEmitter() {
		//? if <1.21.5 {
		Class<?> modelType = BakedModel.class;
		String name = "emitBlockQuads";
		//?} else {
		/*Class<?> modelType = BlockStateModel.class;
		String name = "emitQuads";
		*///?}
		for (Method method : modelType.getMethods()) {
			if (method.getName().equals(name)) {
				return method;
			}
		}
		return null;
	}

	private static boolean overridesFabricEmitter(Class<?> type) {
		if (DEFAULT_FABRIC_EMITTER == null) {
			return false;
		}
		try {
			return type.getMethod(DEFAULT_FABRIC_EMITTER.getName(), DEFAULT_FABRIC_EMITTER.getParameterTypes()).getDeclaringClass() != DEFAULT_FABRIC_EMITTER.getDeclaringClass();
		} catch (NoSuchMethodException | LinkageError e) {
			// The same lookup as below, which can fail on a class from a mod that is not installed. The model is wrapped
			// as it always was.
			return false;
		}
	}

	private static boolean overridesGetAppearance(Class<?> type) {
		if (DEFAULT_GET_APPEARANCE == null) {
			return true;
		}
		try {
			return type.getMethod(DEFAULT_GET_APPEARANCE.getName(), DEFAULT_GET_APPEARANCE.getParameterTypes()).getDeclaringClass() != IBlockExtension.class;
		} catch (NoSuchMethodException | LinkageError e) {
			// Looking up one method loads the types of every public method on the class, so a block that names a
			// class from a mod that is not installed throws here. It is wrapped as it always was.
			return true;
		}
	}
}
