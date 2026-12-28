package com.crazylimits.shared_resources.api;

import com.crazylimits.shared_resources.SharedResources;
import com.crazylimits.shared_resources.config.SharedResourcesConfig;
import com.crazylimits.shared_resources.platform.Platform;
import com.crazylimits.shared_resources.util.GameResourceConfig;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class GameResourceHelper {
    private static GameResourceConfig config;
    /**
     * Whether each path could be used when it was first asked for. Kept for the whole session, since switching
     * between the shared and the local file halfway would save the contents of one over the other.
     */
    private static final Map<Path, Boolean> usable = new ConcurrentHashMap<>();

    /**
     * Returns the current custom path for this resource, or null if it is either disabled or not set,
     * or if its folder can't be created (like on a drive that isn't connected).
     * @param resource The resource to get the path for.
     */
    @Nullable
    public static Path getPathFor(@Nullable GameResource resource) {
        // (Neo)Forge has no preLaunch entrypoint, so the config is loaded on first use instead
        if (config == null) SharedResourcesConfig.touch();
        if (config == null || resource == null || !config.isEnabled(resource)) return null;

        Path path = config.getDirectory(resource);

        // Ensure the path exists.
        if (path != null) {
            resource.ensureExists(path);
            if (!usable.computeIfAbsent(path, p -> checkUsable(resource, p))) return null;
        }

        return path;
    }

    /**
     * Returns the current custom path for this resource, or the registered default path if it is either disabled or not set.
     * Only use this for resources that completely overwrite their default location.
     */
    public static Path getPathOrDefaultFor(GameResource resource) {
        return getPathOrDefaultFor(resource, Platform.getGameDir().resolve(resource.getDefaultPath()));
    }

    /**
     * Returns the current custom path for this resource, or the specified default path if it is either disabled or not set.
     * Only use this for resources that completely overwrite their default location.
     */
    public static Path getPathOrDefaultFor(GameResource resource, Path defaultPath) {
        Path path = getPathFor(resource);
        return path != null ? path : defaultPath;
    }

    private static boolean checkUsable(GameResource resource, Path path) {
        Path folder = null;
        if (resource instanceof ResourceDirectory) folder = path;
        if (resource instanceof ResourceFile) folder = path.toAbsolutePath().getParent();
        if (folder == null || Files.isDirectory(folder)) return true;

        SharedResources.LOGGER.error("Shared folder {} doesn't exist and can't be created, is its drive connected? "
                + "Using the local {} until the game restarts.", folder, resource.getDefaultPath());
        return false;
    }

    /**
     * Sets the source of statuses and paths for resources.
     * Available to let the main mod interact with this API.
     * <b>Unless you really know what you're doing, don't use.</b>
     */
    public static void setConfigSource(GameResourceConfig config) {
        GameResourceHelper.config = config;
        usable.clear();
    }
}
