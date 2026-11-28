package com.catgirlclaude.stillmap.capture;

import com.catgirlclaude.stillmap.storage.AnvilRegionMerger;
import com.mojang.serialization.Codec;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;

/**
 * Serializes a client-loaded {@link LevelChunk} into Minecraft 26.1 Anvil NBT format compatible
 * with both vanilla singleplayer world loading and Bobby's {@code .bobby} cache format.
 */
public final class ClientChunkSerializer {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/Serializer");

	private static final Codec<PalettedContainer<BlockState>> BLOCK_STATE_CODEC = PalettedContainer.codecRW(
			BlockState.CODEC,
			Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY),
			Blocks.AIR.defaultBlockState()
	);

	private ClientChunkSerializer() {
	}

	/**
	 * Returns true if the chunk contains no non-air blocks and no block entities.
	 * Skipping pure-air void chunks keeps sparse maps (such as Hypixel SkyBlock islands) compact.
	 */
	public static boolean isCompletelyEmpty(LevelChunk chunk) {
		if (!chunk.getBlockEntitiesPos().isEmpty()) {
			return false;
		}
		for (LevelChunkSection section : chunk.getSections()) {
			if (section != null && !section.hasOnlyAir()) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Serializes a client {@link LevelChunk} into an Anvil-compatible {@link CompoundTag}.
	 */
	public static CompoundTag serializeToNbt(LevelChunk chunk, LevelLightEngine lightEngine) {
		RegistryAccess registryAccess = chunk.getLevel().registryAccess();
		Registry<Biome> biomeRegistry = registryAccess.lookupOrThrow(Registries.BIOME);
		Holder<Biome> defaultBiome = biomeRegistry.get(Biomes.PLAINS.identifier())
				.orElseGet(() -> biomeRegistry.listElements().findFirst().orElseThrow());

		Codec<PalettedContainerRO<Holder<Biome>>> biomeCodec = PalettedContainer.codecRO(
				biomeRegistry.holderByNameCodec(),
				Strategy.createForBiomes(biomeRegistry.asHolderIdMap()),
				defaultBiome
		);

		ChunkPos pos = chunk.getPos();
		CompoundTag root = new CompoundTag();
		root.putInt("DataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
		root.putInt("xPos", pos.x());
		root.putInt("yPos", chunk.getMinSectionY());
		root.putInt("zPos", pos.z());
		root.putLong("LastUpdate", chunk.getLevel().getGameTime());
		root.putLong("InhabitedTime", 0L);
		root.putString("Status", ChunkStatus.FULL.getName());
		root.putBoolean("isLightOn", true);

		LevelChunkSection[] sections = chunk.getSections();
		ListTag sectionsTag = new ListTag();

		int minLightY = lightEngine.getMinLightSection();
		int maxLightY = lightEngine.getMaxLightSection();
		for (int sectionY = minLightY; sectionY < maxLightY; sectionY++) {
			boolean empty = true;
			CompoundTag sectionTag = new CompoundTag();
			sectionTag.putByte("Y", (byte) sectionY);

			int sectionIndex = chunk.getSectionIndexFromSectionY(sectionY);
			LevelChunkSection section = (sectionIndex >= 0 && sectionIndex < sections.length)
					? sections[sectionIndex]
					: null;
			if (section != null) {
				sectionTag.put("block_states", BLOCK_STATE_CODEC.encodeStart(NbtOps.INSTANCE, section.getStates()).getOrThrow());
				sectionTag.put("biomes", biomeCodec.encodeStart(NbtOps.INSTANCE, section.getBiomes()).getOrThrow());
				empty = false;
			}

			DataLayer blockLight = lightEngine.getLayerListener(LightLayer.BLOCK)
					.getDataLayerData(SectionPos.of(pos, sectionY));
			if (blockLight != null && !blockLight.isEmpty()) {
				sectionTag.putByteArray("BlockLight", blockLight.getData());
				empty = false;
			}

			DataLayer skyLight = lightEngine.getLayerListener(LightLayer.SKY)
					.getDataLayerData(SectionPos.of(pos, sectionY));
			if (skyLight != null && !skyLight.isEmpty()) {
				sectionTag.putByteArray("SkyLight", skyLight.getData());
				empty = false;
			}

			if (!empty) {
				sectionsTag.add(sectionTag);
			}
		}
		root.put("sections", sectionsTag);

		ListTag blockEntitiesTag = new ListTag();
		for (BlockPos bePos : chunk.getBlockEntitiesPos()) {
			try {
				CompoundTag beTag = chunk.getBlockEntityNbtForSaving(bePos, registryAccess);
				if (beTag != null) {
					blockEntitiesTag.add(beTag);
				}
			} catch (Exception e) {
				LOGGER.warn("Skipped block entity at {} while serializing chunk ({}, {}): {}",
						bePos, pos.x(), pos.z(), e.getMessage());
			}
		}
		root.put("block_entities", blockEntitiesTag);

		CompoundTag heightmapsTag = new CompoundTag();
		for (Map.Entry<Heightmap.Types, Heightmap> entry : chunk.getHeightmaps()) {
			if (ChunkStatus.FULL.heightmapsAfter().contains(entry.getKey())) {
				heightmapsTag.put(entry.getKey().getSerializationKey(), new LongArrayTag(entry.getValue().getRawData()));
			}
		}
		root.put("Heightmaps", heightmapsTag);

		return root;
	}

	/**
	 * Serializes a {@link CompoundTag} into a Zlib-compressed Anvil {@link AnvilRegionMerger.RawChunkPayload}.
	 */
	public static AnvilRegionMerger.RawChunkPayload encodePayload(CompoundTag chunkTag, int timestampSeconds)
			throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream(4096);
		try (DataOutputStream dos = new DataOutputStream(baos)) {
			NbtIo.write(chunkTag, dos);
		}
		return AnvilRegionMerger.RawChunkPayload.compressZlib(baos.toByteArray(), timestampSeconds);
	}
}
