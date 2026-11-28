package com.catgirlclaude.stillmap.capture;

import com.catgirlclaude.stillmap.bobby.BobbyCacheEntry;
import com.catgirlclaude.stillmap.bobby.BobbyCacheScanner;
import com.catgirlclaude.stillmap.bobby.CaptureMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Optional;

/**
 * Provides safe rename and delete management for Stillmap-captured worlds inside {@code .bobby}.
 * Original third-party Bobby caches are protected from accidental mutation or deletion.
 */
public final class CapturedWorldManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("Stillmap/CaptureManager");

	private CapturedWorldManager() {
	}

	/**
	 * Renames a Stillmap-captured world directory and updates its {@code stillmap_capture.json} metadata.
	 */
	public static Path renameCapturedWorld(Path bobbyRootDir, BobbyCacheEntry entry, String newWorldName)
			throws IOException {
		validateManagedCapture(bobbyRootDir, entry);
		if (newWorldName == null || newWorldName.isBlank()) {
			throw new IOException("New world name cannot be empty.");
		}

		String trimmed = newWorldName.trim();
		String newFolderName = BobbyCacheScanner.sanitizeFolderName(trimmed);
		Path normalizedRoot = bobbyRootDir.toAbsolutePath().normalize();
		Path currentDir = entry.entryRootDir().toAbsolutePath().normalize();
		Path targetDir = normalizedRoot.resolve(newFolderName).normalize();

		if (!targetDir.startsWith(normalizedRoot) || targetDir.equals(normalizedRoot)) {
			throw new IOException("Invalid target folder name: " + newWorldName);
		}

		if (!currentDir.equals(targetDir)) {
			if (Files.exists(targetDir)) {
				throw new IOException("A world folder named '" + newFolderName + "' already exists.");
			}
			Files.move(currentDir, targetDir);
		}

		Optional<CaptureMetadata> maybeMeta = CaptureMetadata.read(targetDir);
		CaptureMetadata meta = maybeMeta.orElseGet(CaptureMetadata::new);
		meta.worldName = trimmed;
		CaptureMetadata.write(targetDir, meta);

		LOGGER.info("Renamed captured world '{}' -> '{}' ({})", entry.displayName(), trimmed, targetDir);
		return targetDir;
	}

	/**
	 * Permanently deletes a Stillmap-captured world folder inside {@code bobbyRootDir}.
	 * Refuses to delete non-capture Bobby caches or paths outside {@code bobbyRootDir}.
	 */
	public static void deleteCapturedWorld(Path bobbyRootDir, BobbyCacheEntry entry) throws IOException {
		validateManagedCapture(bobbyRootDir, entry);
		Path targetDir = entry.entryRootDir().toAbsolutePath().normalize();
		deleteDirectoryRecursively(targetDir);
		LOGGER.info("Deleted captured world '{}' at {}", entry.displayName(), targetDir);
	}

	private static void validateManagedCapture(Path bobbyRootDir, BobbyCacheEntry entry) throws IOException {
		if (entry == null) {
			throw new IOException("No world selected.");
		}
		if (!entry.stillmapCapture()) {
			throw new IOException("Original Bobby caches are protected and cannot be modified or deleted by Stillmap.");
		}
		Path normalizedRoot = bobbyRootDir.toAbsolutePath().normalize();
		Path entryRoot = entry.entryRootDir().toAbsolutePath().normalize();
		if (!entryRoot.startsWith(normalizedRoot) || entryRoot.equals(normalizedRoot)) {
			throw new IOException("Refused operation on path outside Bobby directory: " + entryRoot);
		}
	}

	public static void deleteDirectoryRecursively(Path root) throws IOException {
		if (!Files.exists(root)) {
			return;
		}
		Files.walkFileTree(root, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
				Files.deleteIfExists(file);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
				if (exc != null) {
					throw exc;
				}
				Files.deleteIfExists(dir);
				return FileVisitResult.CONTINUE;
			}
		});
	}
}
