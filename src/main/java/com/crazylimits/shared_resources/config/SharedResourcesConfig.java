package com.crazylimits.shared_resources.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.resources.Identifier;
import com.crazylimits.shared_resources.api.GameResource;
import com.crazylimits.shared_resources.api.GameResourceHelper;
import com.crazylimits.shared_resources.api.GameResourceRegistry;
import com.crazylimits.shared_resources.SharedResources;
import com.crazylimits.shared_resources.platform.Platform;
import com.crazylimits.shared_resources.config.serialization.GameDirectoryProviderAdapter;
import com.crazylimits.shared_resources.config.serialization.IdAdapter;
import com.crazylimits.shared_resources.registry.GameResources;
import com.crazylimits.shared_resources.util.directory.EmptyGameDirectoryProvider;
import com.crazylimits.shared_resources.util.directory.GameDirectoryProvider;
import com.crazylimits.shared_resources.util.directory.RootedGameDirectoryProvider;
import com.crazylimits.shared_resources.util.GameResourceConfig;
import org.jetbrains.annotations.Nullable;

import java.awt.*;
import java.io.*;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;

@SuppressWarnings("unused")
public class SharedResourcesConfig implements GameResourceConfig {
    private static final Gson GSON = new GsonBuilder()
            .registerTypeAdapter(Identifier.class, new IdAdapter())
            .registerTypeAdapter(GameDirectoryProvider.class, new GameDirectoryProviderAdapter())
            .setPrettyPrinting() // Makes the json use new lines instead of being a "one-liner"
            .disableHtmlEscaping() // We'll be able to use custom chars without them being saved differently
            .create();

    public static SharedResourcesConfig CONFIG;
    private static boolean loaded = false;

    /**
     * The config file, always in the default config location instead of our modified one.
     */
    public static File getConfigFile() {
        return Platform.getGameDir()
                .resolve(GameResources.CONFIG.getDefaultPath()
                        .resolve(SharedResources.MODID + ".json")).toFile();
    }

    /**
     * Loads the config and wakes up the API, if that hasn't happened yet.
     */
    public static synchronized void touch() {
        // Loading registers resources, which may ask for paths again, so mark as loaded first
        if (loaded) return;
        loaded = true;

        File configFile = getConfigFile();
        boolean isNew = !configFile.exists();

        CONFIG = loadConfigFile(configFile);

        SharedResources.initApi();

        // If this is a new config, we're not headless and not on Mac, we'll open the first time setup screen.
        if (isNew && !GraphicsEnvironment.isHeadless() && !System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac")) {
            try {
                FirstStartupWindow.open(CONFIG);
            } catch (Exception e) {
                SharedResources.LOGGER.error("Error opening first startup window, skipping.", e);
            }
        }

        CONFIG.save();
    }

    /**
     * Whether the config screen can be shown, which requires Cloth Config.
     */
    public static boolean hasScreen() {
        return Platform.isModLoaded("cloth-config") || Platform.isModLoaded("cloth_config") || Platform.isModLoaded("cloth-config2");
    }

    public void initEnabledResources() {
        for (GameResource dir : GameResourceRegistry.REGISTRY) {
            Identifier id = dir.getId();

            if (!enabled.containsKey(id)) {
                setEnabled(id, dir.isDefaultEnabled());
            }
        }
    }

    // Actual saved data
    private GameDirectoryProvider globalDirectory = new RootedGameDirectoryProvider(Paths.get("."));
    private final HashMap<Identifier, Boolean> enabled = new HashMap<>();


    // Getters, setters and utils
    public GameDirectoryProvider getGlobalDirectory() {
        return globalDirectory;
    }

    public void setGlobalDirectory(@Nullable Path path) {
        if (path == null) {
            globalDirectory = new EmptyGameDirectoryProvider();
        } else {
            globalDirectory = new RootedGameDirectoryProvider(path);
        }

        for (GameResource resource : GameResourceRegistry.REGISTRY) {
            Path dirPath = GameResourceHelper.getPathOrDefaultFor(resource);
            resource.getUpdateCallback().onUpdate(dirPath);
        }
    }


    public boolean isEnabled(Identifier id) {
        if (globalDirectory instanceof EmptyGameDirectoryProvider) return false;

        return enabled.getOrDefault(id, false);
    }

    public void setEnabled(Identifier id, boolean enabled) {
        this.enabled.put(id, enabled);
    }

    @Override
    public boolean isEnabled(GameResource directory) {
        return isEnabled(directory.getId());
    }

    public HashMap<Identifier, Boolean> getEnabled() {
        return enabled;
    }

    @Override
    public @Nullable Path getDirectory(GameResource resource) {
        return getGlobalDirectory().getDirectory(resource);
    }

    public void setEnabled(GameResource directory, boolean enabled) {
        setEnabled(directory.getId(), enabled);
    }



    public void save() {
        saveConfigFile(getConfigFile());
    }

    /**
     * Loads the config file. An empty or malformed one is kept as `.broken`, and the backup of the last saved
     * config is used instead: falling back to the defaults would point the game away from the shared files.
     *
     * @param file file to load the config file from.
     * @return SharedResourcesConfig object
     */
    static SharedResourcesConfig loadConfigFile(File file) {
        // Without a file there's nothing to recover, deleting the config is how it gets reset
        if (!file.exists()) return new SharedResourcesConfig();

        SharedResourcesConfig config = parseConfigFile(file);
        if (config != null) return config;

        File broken = new File(file.getPath() + ".broken");
        try {
            Files.copy(file.toPath(), broken.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            SharedResources.LOGGER.error("Couldn't keep a copy of the unreadable config {}", file, e);
        }

        File backup = getBackupFile(file);
        config = backup.exists() ? parseConfigFile(backup) : null;
        if (config != null) {
            SharedResources.LOGGER.warn("Config {} is unreadable, restored it from {}. The unreadable file was kept as {}", file, backup, broken);
            return config;
        }
        SharedResources.LOGGER.error("Config {} is unreadable and has no usable backup, using the defaults. The unreadable file was kept as {}", file, broken);
        return new SharedResourcesConfig();
    }

    static File getBackupFile(File file) {
        return new File(file.getPath() + ".bak");
    }

    /**
     * Reads a config file, or returns null if it's empty or malformed.
     */
    @Nullable
    private static SharedResourcesConfig parseConfigFile(File file) {
        try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            // Null for an empty file
            SharedResourcesConfig config = GSON.fromJson(reader, SharedResourcesConfig.class);
            if (config == null || config.globalDirectory == null || config.enabled == null) return null;
            // Ids that don't parse
            config.enabled.remove(null);
            return config;
        } catch (CharacterCodingException | RuntimeException e) {
            SharedResources.LOGGER.error("Malformed config {}", file, e);
            return null;
        } catch (IOException e) {
            throw new RuntimeException("Problem occurred when trying to load config: ", e);
        }
    }

    /**
     * Saves the config to the given file, along with a backup. The file is replaced in one step, so a crash
     * or full disk while saving leaves the previous config in place.
     *
     * @param file file to save config to
     */
    void saveConfigFile(File file) {
        Path temp = null;
        try {
            byte[] json = GSON.toJson(this).getBytes(StandardCharsets.UTF_8);
            Files.createDirectories(file.getAbsoluteFile().getParentFile().toPath());
            // Write through a symlink instead of replacing it
            Path target = file.exists() ? file.toPath().toRealPath() : file.toPath().toAbsolutePath();

            temp = Files.createTempFile(target.getParent(), SharedResources.MODID, ".tmp");
            Files.write(temp, json);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.write(getBackupFile(file).toPath(), json);
        } catch (IOException e) {
            SharedResources.LOGGER.error("Couldn't save the config to {}", file, e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                }
            }
        }
    }
}
