package com.catgirlclaude.stillmap.storage;

import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Represents a 32x32-chunk Anvil region coordinate ({@code r.<x>.<z>.mca}).
 */
public record RegionCoord(int x, int z) {
	private static final Pattern REGION_FILE_PATTERN = Pattern.compile("^r\\.(-?\\d+)\\.(-?\\d+)\\.mca$");

	public static long pack(int regionX, int regionZ) {
		return ChunkCoord.pack(regionX, regionZ);
	}

	public static RegionCoord fromChunk(int chunkX, int chunkZ) {
		return new RegionCoord(chunkX >> 5, chunkZ >> 5);
	}

	public static Optional<RegionCoord> parseFileName(String fileName) {
		if (fileName == null) {
			return Optional.empty();
		}
		Matcher matcher = REGION_FILE_PATTERN.matcher(fileName);
		if (!matcher.matches()) {
			return Optional.empty();
		}
		try {
			int rx = Integer.parseInt(matcher.group(1));
			int rz = Integer.parseInt(matcher.group(2));
			return Optional.of(new RegionCoord(rx, rz));
		} catch (NumberFormatException e) {
			return Optional.empty();
		}
	}

	public static Optional<RegionCoord> parsePath(Path path) {
		if (path == null || path.getFileName() == null) {
			return Optional.empty();
		}
		return parseFileName(path.getFileName().toString());
	}

	public long toLong() {
		return pack(x, z);
	}

	public String fileName() {
		return "r." + x + "." + z + ".mca";
	}

	public int minChunkX() {
		return x << 5;
	}

	public int minChunkZ() {
		return z << 5;
	}
}
