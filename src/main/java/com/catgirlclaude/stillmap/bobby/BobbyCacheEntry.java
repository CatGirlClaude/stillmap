package com.catgirlclaude.stillmap.bobby;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Represents a single discoverable world inside the {@code .bobby} cache directory,
 * either cached automatically by the Bobby mod or saved on demand by Stillmap.
 */
public record BobbyCacheEntry(
		String id,
		String displayName,
		String serverFolderName,
		String seedHash,
		Path entryRootDir,
		Map<String, Path> dimensionRegionDirs,
		int regionFileCount,
		int savedChunkCount,
		long sizeOnDiskBytes,
		long lastModifiedMillis,
		boolean stillmapCapture,
		Integer bobbySubworldId,
		CaptureMetadata captureMetadata
) {
	public BobbyCacheEntry {
		dimensionRegionDirs = Collections.unmodifiableMap(new LinkedHashMap<>(dimensionRegionDirs));
	}

	public Optional<CaptureMetadata> getCaptureMetadata() {
		return Optional.ofNullable(captureMetadata);
	}

	public int sourceCount() {
		return captureMetadata != null && captureMetadata.sources != null
				? captureMetadata.sources.size()
				: 0;
	}

	public String formattedSize() {
		if (sizeOnDiskBytes < 1024L) {
			return sizeOnDiskBytes + " B";
		}
		double kb = sizeOnDiskBytes / 1024.0;
		if (kb < 1024.0) {
			return String.format("%.1f KB", kb);
		}
		double mb = kb / 1024.0;
		if (mb < 1024.0) {
			return String.format("%.2f MB", mb);
		}
		return String.format("%.2f GB", mb / 1024.0);
	}
}
