package com.catgirlclaude.stillmap.storage;

/**
 * Lightweight, Minecraft-independent chunk coordinate value object.
 * Uses the same bit-packing layout as Minecraft's {@code ChunkPos.asLong / ChunkPos.pack}.
 */
public record ChunkCoord(int x, int z) {
	public static long pack(int x, int z) {
		return ((long) x & 0xFFFFFFFFL) | (((long) z & 0xFFFFFFFFL) << 32);
	}

	public static int unpackX(long packed) {
		return (int) (packed & 0xFFFFFFFFL);
	}

	public static int unpackZ(long packed) {
		return (int) (packed >>> 32);
	}

	public static ChunkCoord fromLong(long packed) {
		return new ChunkCoord(unpackX(packed), unpackZ(packed));
	}

	public long toLong() {
		return pack(x, z);
	}

	public int regionX() {
		return x >> 5;
	}

	public int regionZ() {
		return z >> 5;
	}

	public int localX() {
		return x & 31;
	}

	public int localZ() {
		return z & 31;
	}

	public RegionCoord region() {
		return new RegionCoord(regionX(), regionZ());
	}

	public int blockCenterX() {
		return (x << 4) + 8;
	}

	public int blockCenterZ() {
		return (z << 4) + 8;
	}
}
