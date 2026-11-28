package com.catgirlclaude.stillmap.bobby;

import com.catgirlclaude.stillmap.storage.RegionCoord;
import com.catgirlclaude.stillmap.storage.RegionHeaderInspector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Inspects Bobby's real {@code .bobby} cache folder layout (as implemented in {@code Johni0702/bobby}):
 * <pre>
 * .bobby/
 *   &lt;serverName&gt;/
 *     [stillmap_capture.json]              (present for Stillmap on-demand captures)
 *     &lt;seedHash&gt;/
 *       &lt;dimensionNamespace&gt;/              (e.g. minecraft)
 *         &lt;dimensionPath&gt;/                 (e.g. overworld, the_nether, the_end)
 *           r.&lt;rx&gt;.&lt;rz&gt;.mca                (standard Bobby layout &amp; dynamicMultiWorld id=0)
 *           [last_access]
 *           [worlds.meta]                  (when Bobby dynamicMultiWorld is enabled)
 *           [&lt;numericWorldId&gt;/r.*.*.mca]   (Bobby dynamicMultiWorld subworlds 1, 2, ...)
 * </pre>
 * Also tolerates manually dropped region folders ({@code .bobby/<name>/region/*.mca} or
 * {@code .bobby/<name>/*.mca}) and handles missing, empty, or partially corrupted caches without crashing.
 */
public final class BobbyCacheScanner {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/BobbyScanner");

	private BobbyCacheScanner() {
	}

	public record ScanResult(List<BobbyCacheEntry> entries, boolean directoryMissing, List<String> warnings) {
	}

	public static ScanResult scan(Path bobbyRootDir) {
		List<BobbyCacheEntry> entries = new ArrayList<>();
		List<String> warnings = new ArrayList<>();

		if (bobbyRootDir == null || !Files.exists(bobbyRootDir)) {
			return new ScanResult(entries, true, warnings);
		}
		if (!Files.isDirectory(bobbyRootDir)) {
			warnings.add("Configured Bobby path is not a directory: " + bobbyRootDir);
			return new ScanResult(entries, false, warnings);
		}

		List<Path> serverDirs;
		try (Stream<Path> stream = Files.list(bobbyRootDir)) {
			serverDirs = stream.filter(Files::isDirectory).toList();
		} catch (IOException e) {
			LOGGER.warn("Failed to list Bobby cache directory {}: {}", bobbyRootDir, e.getMessage());
			warnings.add("Failed to read Bobby folder: " + e.getMessage());
			return new ScanResult(entries, false, warnings);
		}

		for (Path serverDir : serverDirs) {
			try {
				scanServerDirectory(serverDir, entries, warnings);
			} catch (Exception e) {
				LOGGER.warn("Skipping unreadable Bobby cache folder {}: {}", serverDir, e.getMessage());
				warnings.add("Skipped unreadable folder " + serverDir.getFileName() + ": " + e.getMessage());
			}
		}

		// Sort newest first, then alphabetically
		entries.sort(Comparator
				.comparingLong(BobbyCacheEntry::lastModifiedMillis).reversed()
				.thenComparing(BobbyCacheEntry::displayName, String.CASE_INSENSITIVE_ORDER));

		return new ScanResult(entries, false, warnings);
	}

	private static void scanServerDirectory(Path serverDir, List<BobbyCacheEntry> entries, List<String> warnings)
			throws IOException {
		String rawServerName = serverDir.getFileName().toString();
		String decodedServerName = decodeFolderName(rawServerName);
		Optional<CaptureMetadata> captureMeta = CaptureMetadata.read(serverDir);
		boolean isCapture = captureMeta.isPresent();
		String preferredName = captureMeta
				.map(m -> m.worldName != null && !m.worldName.isBlank() ? m.worldName : decodedServerName)
				.orElse(decodedServerName);

		boolean foundStandardLayout = false;
		List<Path> children;
		try (Stream<Path> stream = Files.list(serverDir)) {
			children = stream.filter(Files::isDirectory).toList();
		}

		for (Path seedDir : children) {
			String seedFolderName = seedDir.getFileName().toString();
			if ("region".equals(seedFolderName)) {
				continue;
			}
			// Check for <seedHash>/<namespace>/<dimPath>
			Map<String, Path> primaryDimDirs = new LinkedHashMap<>();
			Map<Integer, Map<String, Path>> dynamicSubworlds = new TreeMap<>();

			collectSeedDimensions(seedDir, primaryDimDirs, dynamicSubworlds);
			if (!primaryDimDirs.isEmpty() || !dynamicSubworlds.isEmpty()) {
				foundStandardLayout = true;
				if (!primaryDimDirs.isEmpty()) {
					BobbyCacheEntry entry = buildEntry(
							rawServerName + "/" + seedFolderName,
							preferredName,
							rawServerName,
							seedFolderName,
							serverDir,
							primaryDimDirs,
							isCapture,
							null,
							captureMeta.orElse(null),
							warnings
					);
					if (entry != null) {
						entries.add(entry);
					}
				}
				for (Map.Entry<Integer, Map<String, Path>> sub : dynamicSubworlds.entrySet()) {
					int subId = sub.getKey();
					BobbyCacheEntry subEntry = buildEntry(
							rawServerName + "/" + seedFolderName + "#" + subId,
							preferredName + " [Bobby World #" + subId + "]",
							rawServerName,
							seedFolderName,
							serverDir,
							sub.getValue(),
							isCapture,
							subId,
							captureMeta.orElse(null),
							warnings
					);
					if (subEntry != null) {
						entries.add(subEntry);
					}
				}
			}
		}

		// Fallback 1: .bobby/<name>/region/r.*.*.mca
		if (!foundStandardLayout) {
			Path regionSubdir = serverDir.resolve("region");
			if (Files.isDirectory(regionSubdir) && containsRegionFiles(regionSubdir)) {
				BobbyCacheEntry entry = buildEntry(
						rawServerName + "/region",
						preferredName,
						rawServerName,
						"0",
						serverDir,
						Map.of("minecraft:overworld", regionSubdir),
						isCapture,
						null,
						captureMeta.orElse(null),
						warnings
				);
				if (entry != null) {
					entries.add(entry);
				}
				return;
			}

			// Fallback 2: .bobby/<name>/r.*.*.mca directly
			if (containsRegionFiles(serverDir)) {
				BobbyCacheEntry entry = buildEntry(
						rawServerName,
						preferredName,
						rawServerName,
						"0",
						serverDir,
						Map.of("minecraft:overworld", serverDir),
						isCapture,
						null,
						captureMeta.orElse(null),
						warnings
				);
				if (entry != null) {
					entries.add(entry);
				}
			}
		}
	}

	private static void collectSeedDimensions(
			Path seedDir,
			Map<String, Path> primaryDimDirs,
			Map<Integer, Map<String, Path>> dynamicSubworlds
	) throws IOException {
		List<Path> namespaceDirs;
		try (Stream<Path> stream = Files.list(seedDir)) {
			namespaceDirs = stream.filter(Files::isDirectory).toList();
		}

		for (Path nsDir : namespaceDirs) {
			String namespace = nsDir.getFileName().toString();
			List<Path> dimDirs;
			try (Stream<Path> stream = Files.list(nsDir)) {
				dimDirs = stream.filter(Files::isDirectory).toList();
			}

			for (Path dimDir : dimDirs) {
				String dimPath = dimDir.getFileName().toString();
				String dimId = namespace + ":" + dimPath;

				if (containsRegionFiles(dimDir)) {
					primaryDimDirs.put(dimId, dimDir);
				}

				// Inspect Bobby dynamicMultiWorld numeric subdirectories (1/, 2/, ...)
				try (Stream<Path> subStream = Files.list(dimDir)) {
					for (Path maybeSub : (Iterable<Path>) subStream::iterator) {
						if (!Files.isDirectory(maybeSub)) {
							continue;
						}
						Integer subId = parsePositiveInt(maybeSub.getFileName().toString());
						if (subId != null && containsRegionFiles(maybeSub)) {
							dynamicSubworlds
									.computeIfAbsent(subId, ignored -> new LinkedHashMap<>())
									.put(dimId, maybeSub);
						}
					}
				} catch (IOException ignored) {
				}
			}
		}
	}

	private static BobbyCacheEntry buildEntry(
			String id,
			String displayName,
			String serverFolderName,
			String seedHash,
			Path entryRootDir,
			Map<String, Path> dimensionDirs,
			boolean isCapture,
			Integer bobbySubworldId,
			CaptureMetadata captureMeta,
			List<String> warnings
	) {
		int totalRegions = 0;
		int totalChunks = 0;
		long totalBytes = 0L;
		long latestModified = 0L;
		Map<String, Path> nonEmptyDimensions = new LinkedHashMap<>();

		for (Map.Entry<String, Path> dimEntry : dimensionDirs.entrySet()) {
			RegionHeaderInspector.DirectoryScanSummary summary = RegionHeaderInspector.scanDirectory(dimEntry.getValue());
			if (summary.corruptedRegionCount() > 0) {
				warnings.add(displayName + " (" + dimEntry.getKey() + "): "
						+ summary.corruptedRegionCount() + " corrupted/truncated .mca file(s) ignored");
			}
			if (summary.regionFileCount() > 0) {
				nonEmptyDimensions.put(dimEntry.getKey(), dimEntry.getValue());
				totalRegions += summary.regionFileCount();
				totalChunks += summary.packedChunks().size();
				totalBytes += summary.totalBytes();
				if (summary.lastModifiedMillis() > latestModified) {
					latestModified = summary.lastModifiedMillis();
				}
			}
		}

		if (nonEmptyDimensions.isEmpty()) {
			return null;
		}

		return new BobbyCacheEntry(
				id,
				displayName,
				serverFolderName,
				seedHash,
				entryRootDir,
				nonEmptyDimensions,
				totalRegions,
				totalChunks,
				totalBytes,
				latestModified,
				isCapture,
				bobbySubworldId,
				captureMeta
		);
	}

	private static boolean containsRegionFiles(Path dir) {
		try (Stream<Path> stream = Files.list(dir)) {
			return stream
					.filter(Files::isRegularFile)
					.anyMatch(p -> RegionCoord.parsePath(p).isPresent());
		} catch (IOException e) {
			return false;
		}
	}

	private static Integer parsePositiveInt(String name) {
		try {
			int value = Integer.parseInt(name);
			return value > 0 ? value : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}

	public static String decodeFolderName(String raw) {
		if (raw == null || !raw.contains("%")) {
			return raw == null ? "" : raw;
		}
		try {
			return URLDecoder.decode(raw, StandardCharsets.UTF_8);
		} catch (IllegalArgumentException e) {
			return raw;
		}
	}

	/**
	 * Produces a filesystem-safe folder name while keeping readable characters intact.
	 */
	public static String sanitizeFolderName(String name) {
		if (name == null || name.isBlank()) {
			return "stillmap_world";
		}
		String trimmed = name.trim();
		StringBuilder sb = new StringBuilder(trimmed.length());
		for (int i = 0; i < trimmed.length(); i++) {
			char c = trimmed.charAt(i);
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
					|| c == '.' || c == '-' || c == '_' || c == ' ') {
				sb.append(c);
			} else {
				sb.append('_');
			}
		}
		String cleaned = sb.toString().replaceAll("\\s+", " ").trim();
		while (cleaned.startsWith(".")) {
			cleaned = cleaned.substring(1).trim();
		}
		while (cleaned.endsWith(".")) {
			cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
		}
		return cleaned.isEmpty() ? "stillmap_world" : cleaned;
	}
}
