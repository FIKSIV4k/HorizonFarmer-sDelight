package com.horizonmc.farmersdelight.pack;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * Installs Farmer's Delight as a standalone Nexo external-pack ZIP and a
 * dedicated top-level Nexo item configuration.
 */
public final class ResourcePackInstaller {
    private static final String PACK_RESOURCE = "fd/fd-pack.zip";
    private static final String ITEMS_RESOURCE = "fd/fd-nexo-items.yml";
    private static final String INSTALLER_REVISION = "nexo-external-zip-v2";

    private final Plugin plugin;

    public ResourcePackInstaller(Plugin plugin) {
        this.plugin = plugin;
    }

    /**
     * @return true only when the bundled pack/config changed and Nexo should be reloaded.
     */
    public boolean install() {
        Plugin nexo = Bukkit.getPluginManager().getPlugin("Nexo");
        if (nexo == null) {
            plugin.getLogger().severe("Nexo is not installed; cannot install Farmer's Delight models.");
            return false;
        }

        try (InputStream packInput = plugin.getResource(PACK_RESOURCE);
             InputStream itemsInput = plugin.getResource(ITEMS_RESOURCE)) {
            if (packInput == null || itemsInput == null) {
                plugin.getLogger().warning("Original assets are not bundled in this build. Run tools/import_original_assets.py before packaging.");
                return false;
            }

            byte[] packBytes = packInput.readAllBytes();
            byte[] itemsBytes = itemsInput.readAllBytes();
            String hash = INSTALLER_REVISION + ":" + sha256(packBytes) + ":" + sha256(itemsBytes);
            Path marker = plugin.getDataFolder().toPath().resolve("installed-pack.sha256");
            if (Files.exists(marker) && Files.readString(marker).trim().equals(hash)) {
                return false;
            }

            Path nexoFolder = nexo.getDataFolder().toPath();
            Path externalPacks = nexoFolder.resolve("pack/external_packs");
            Files.createDirectories(externalPacks);

            // Nexo explicitly supports full .zip packs in external_packs.
            // Replace the previous extracted-directory install to ensure the
            // resource pack scanner discovers the pack as one complete unit.
            Path oldDirectoryPack = externalPacks.resolve("HorizonFarmersDelight");
            deleteRecursively(oldDirectoryPack);
            Path externalPackZip = externalPacks.resolve("HorizonFarmersDelight.zip");
            Files.write(externalPackZip, packBytes);

            // Keep the generated item config as a single file directly under
            // Nexo/items so it is picked up by the normal item-config scanner.
            Path oldNestedItems = nexoFolder.resolve("items/HorizonFarmersDelight");
            deleteRecursively(oldNestedItems);
            Path itemConfig = nexoFolder.resolve("items/fd_farmers_delight.yml");
            Files.createDirectories(itemConfig.getParent());
            Files.write(itemConfig, itemsBytes);

            Files.createDirectories(marker.getParent());
            Files.writeString(marker, hash);

            plugin.getLogger().info("Installed Farmer's Delight external pack: "
                    + externalPackZip.toAbsolutePath());
            plugin.getLogger().info("Installed " + countItems(itemsBytes)
                    + " generated Nexo item definitions: " + itemConfig.toAbsolutePath());
            plugin.getLogger().info("The imported pack contains its own assets/farmersdelight namespace.");
            return true;
        } catch (IOException | NoSuchAlgorithmException exception) {
            plugin.getLogger().severe("Could not install Farmer's Delight pack: " + exception.getMessage());
            return false;
        }
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(path)) {
            for (Path entry : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }

    private static int countItems(byte[] yamlBytes) {
        String yaml = new String(yamlBytes, java.nio.charset.StandardCharsets.UTF_8);
        int count = 0;
        for (String line : yaml.split("\\R")) {
            if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0))
                    && !line.startsWith("#") && line.endsWith(":")) {
                count++;
            }
        }
        return count;
    }

    private static String sha256(byte[] input) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
    }
}