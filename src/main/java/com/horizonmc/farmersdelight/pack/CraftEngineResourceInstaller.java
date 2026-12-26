package com.horizonmc.farmersdelight.pack;

import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs the generated CraftEngine resource folder without replacing files
 * that already exist in a server's CraftEngine resource directory.
 */
public final class CraftEngineResourceInstaller {
    private final Plugin plugin;

    public CraftEngineResourceInstaller(Plugin plugin) {
        this.plugin = plugin;
    }

    /**
     * @return true when at least one resource file was installed
     */
    public boolean install() {
        if (plugin.getServer().getPluginManager().getPlugin("CraftEngine") == null) {
            return false;
        }

        Path pluginsFolder = plugin.getDataFolder().toPath().getParent();
        if (pluginsFolder == null) {
            plugin.getLogger().warning("Could not resolve the plugins directory for CraftEngine resources.");
            return false;
        }

        Path targetRoot = pluginsFolder.resolve("CraftEngine").resolve("resources").normalize();
        int copied = 0;
        try (InputStream resource = plugin.getResource("fd/craftengine-pack.zip")) {
            if (resource == null) {
                plugin.getLogger().severe("CraftEngine resource archive fd/craftengine-pack.zip is missing from the plugin JAR.");
                return false;
            }

            Files.createDirectories(targetRoot);
            try (ZipInputStream zip = new ZipInputStream(resource)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;

                    Path destination = targetRoot.resolve(entry.getName()).normalize();
                    if (!destination.startsWith(targetRoot)) {
                        throw new IOException("Rejected unsafe CraftEngine resource path: " + entry.getName());
                    }

                    if (Files.exists(destination)) {
                        continue;
                    }

                    Path parent = destination.getParent();
                    if (parent != null) Files.createDirectories(parent);
                    Path temporary = Files.createTempFile(parent, "horizon-fd-", ".tmp");
                    boolean moved = false;
                    try {
                        Files.copy(zip, temporary, StandardCopyOption.REPLACE_EXISTING);
                        try {
                            Files.move(temporary, destination);
                        } catch (IOException moveFailure) {
                            if (!Files.exists(destination)) throw moveFailure;
                        }
                        moved = true;
                        if (Files.exists(destination)) copied++;
                    } finally {
                        if (!moved) Files.deleteIfExists(temporary);
                    }
                }
            }

            if (copied > 0) {
                plugin.getLogger().info("Installed " + copied + " CraftEngine resource files into "
                        + targetRoot + ". Existing files were left untouched.");
            }
            return copied > 0;
        } catch (IOException exception) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE,
                    "Could not install CraftEngine resources. Check " + targetRoot + " and merge files manually.",
                    exception);
            return false;
        }
    }
}
