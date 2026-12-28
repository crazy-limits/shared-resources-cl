package com.crazylimits.shared_resources.config;

import com.crazylimits.shared_resources.SharedResources;
import com.crazylimits.shared_resources.api.ResourceDirectory;
import com.crazylimits.shared_resources.api.ResourceDirectoryBuilder;
import com.crazylimits.shared_resources.util.directory.EmptyGameDirectoryProvider;
import com.crazylimits.shared_resources.util.directory.RootedGameDirectoryProvider;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SharedResourcesConfigTest {
    @TempDir
    Path dir;

    private final Identifier saves = SharedResources.id("saves");
    private final Identifier screenshots = SharedResources.id("screenshots");

    @Test
    void roundTripsThroughJson() {
        File file = dir.resolve("config/shared-resources.json").toFile();
        SharedResourcesConfig config = new SharedResourcesConfig();
        config.setGlobalDirectory(Paths.get("/games/global"));
        config.setEnabled(saves, true);
        config.setEnabled(screenshots, false);

        config.saveConfigFile(file);
        SharedResourcesConfig loaded = SharedResourcesConfig.loadConfigFile(file);

        RootedGameDirectoryProvider global = assertInstanceOf(RootedGameDirectoryProvider.class, loaded.getGlobalDirectory());
        assertEquals(Paths.get("/games/global"), global.getRoot());
        assertTrue(loaded.isEnabled(saves));
        assertFalse(loaded.isEnabled(screenshots));
        assertEquals(config.getEnabled(), loaded.getEnabled());
    }

    @Test
    void noGlobalDirectorySurvivesSaving() {
        File file = dir.resolve("shared-resources.json").toFile();
        SharedResourcesConfig config = new SharedResourcesConfig();
        config.setGlobalDirectory(null);
        config.setEnabled(saves, true);

        config.saveConfigFile(file);
        SharedResourcesConfig loaded = SharedResourcesConfig.loadConfigFile(file);

        assertInstanceOf(EmptyGameDirectoryProvider.class, loaded.getGlobalDirectory());
        assertFalse(loaded.isEnabled(saves), "Nothing is shared without a global directory");
    }

    @Test
    void missingOrEmptyFileGivesDefaults() throws Exception {
        SharedResourcesConfig missing = SharedResourcesConfig.loadConfigFile(dir.resolve("missing.json").toFile());
        Path empty = Files.writeString(dir.resolve("empty.json"), "", StandardCharsets.UTF_8);
        SharedResourcesConfig blank = SharedResourcesConfig.loadConfigFile(empty.toFile());

        for (SharedResourcesConfig config : new SharedResourcesConfig[]{missing, blank}) {
            assertInstanceOf(RootedGameDirectoryProvider.class, config.getGlobalDirectory());
            assertTrue(config.getEnabled().isEmpty());
        }
    }

    private SharedResourcesConfig sharedConfig() {
        SharedResourcesConfig config = new SharedResourcesConfig();
        config.setGlobalDirectory(Paths.get("/games/global"));
        config.setEnabled(saves, true);
        return config;
    }

    private void assertShared(SharedResourcesConfig config) {
        assertEquals(Paths.get("/games/global"),
                assertInstanceOf(RootedGameDirectoryProvider.class, config.getGlobalDirectory()).getRoot());
        assertTrue(config.isEnabled(saves));
    }

    @Test
    void unreadableConfigIsRestoredFromTheBackup() throws Exception {
        // Emptied or cut off by a crash, hand-edited badly, or overwritten with zeroes by a power loss
        String[] damaged = {"", "{ \"globalDirectory\": { \"ro", "not json", "[]", "{ \"enabled\": null }", "\0\0\0\0"};
        for (String content : damaged) {
            Path file = dir.resolve("shared-resources.json");
            sharedConfig().saveConfigFile(file.toFile());
            Files.writeString(file, content, StandardCharsets.UTF_8);

            assertShared(SharedResourcesConfig.loadConfigFile(file.toFile()));
            assertEquals(content, Files.readString(dir.resolve("shared-resources.json.broken")), "The damaged file should be kept");
        }
    }

    @Test
    void unreadableConfigWithoutBackupGivesDefaultsAndIsKept() throws Exception {
        Path file = Files.writeString(dir.resolve("shared-resources.json"), "{ \"globalDirectory\": oops", StandardCharsets.UTF_8);

        SharedResourcesConfig config = SharedResourcesConfig.loadConfigFile(file.toFile());
        config.saveConfigFile(file.toFile());

        assertTrue(config.getEnabled().isEmpty());
        assertEquals("{ \"globalDirectory\": oops", Files.readString(dir.resolve("shared-resources.json.broken")));
    }

    @Test
    void deletingTheConfigResetsIt() throws Exception {
        Path file = dir.resolve("shared-resources.json");
        sharedConfig().saveConfigFile(file.toFile());
        Files.delete(file);

        assertTrue(SharedResourcesConfig.loadConfigFile(file.toFile()).getEnabled().isEmpty());
    }

    @Test
    void savingReplacesTheFileAndLeavesNoTemporaryFiles() throws Exception {
        Path file = dir.resolve("shared-resources.json");
        new SharedResourcesConfig().saveConfigFile(file.toFile());
        sharedConfig().saveConfigFile(file.toFile());

        assertShared(SharedResourcesConfig.loadConfigFile(file.toFile()));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(Set.of("shared-resources.json", "shared-resources.json.bak"),
                    files.map(f -> f.getFileName().toString()).collect(Collectors.toSet()));
        }
    }

    @Test
    void failedSaveKeepsThePreviousConfig() throws Exception {
        Path folder = Files.createDirectory(dir.resolve("config"));
        Path file = folder.resolve("shared-resources.json");
        sharedConfig().saveConfigFile(file.toFile());

        // Windows and root ignore this, then the save just works
        assumeTrue(folder.toFile().setWritable(false) && !Files.isWritable(folder));
        try {
            new SharedResourcesConfig().saveConfigFile(file.toFile());
        } finally {
            folder.toFile().setWritable(true);
        }
        assertShared(SharedResourcesConfig.loadConfigFile(file.toFile()));
    }

    @Test
    void savingWritesThroughSymlinks() throws Exception {
        Path target = Files.writeString(dir.resolve("real.json"), "{}", StandardCharsets.UTF_8);
        Path link = dir.resolve("shared-resources.json");
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "Symlinks aren't available");
        }

        sharedConfig().saveConfigFile(link.toFile());

        assertTrue(Files.isSymbolicLink(link));
        assertShared(SharedResourcesConfig.loadConfigFile(target.toFile()));
    }

    @Test
    void readsTheSavedFormat() throws Exception {
        Path file = Files.writeString(dir.resolve("shared-resources.json"), """
                {
                  "globalDirectory": { "root": "global_resources" },
                  "enabled": { "shared-resources:saves": true, "shared-resources:options": false }
                }
                """, StandardCharsets.UTF_8);

        SharedResourcesConfig config = SharedResourcesConfig.loadConfigFile(file.toFile());

        assertEquals(Paths.get("global_resources"), ((RootedGameDirectoryProvider) config.getGlobalDirectory()).getRoot());
        assertTrue(config.isEnabled(saves));
        assertFalse(config.isEnabled(SharedResources.id("options")));
    }

    @Test
    void resourcesResolveUnderTheGlobalDirectory() {
        SharedResourcesConfig config = new SharedResourcesConfig();
        ResourceDirectory directory = new ResourceDirectoryBuilder("screenshots").build();

        config.setGlobalDirectory(Paths.get("/games/global"));
        assertEquals(Paths.get("/games/global/screenshots"), config.getDirectory(directory));

        config.setGlobalDirectory(null);
        assertNull(config.getDirectory(directory));
    }
}
