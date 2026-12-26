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
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class ResourcePackInstaller {
    private static final String PACK_RESOURCE = "fd/fd-pack.zip";
    private static final String ITEMS_RESOURCE = "fd/fd-nexo-items.yml";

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
            String hash = sha256(packBytes) + ":" + sha256(itemsBytes);
            Path marker = plugin.getDataFolder().toPath().resolve("installed-pack.sha256");
            if (Files.exists(marker) && Files.readString(marker).trim().equals(hash)) {
                return false;
            }

            Path nexoFolder = nexo.getDataFolder().toPath();
            Path externalPack = nexoFolder.resolve("pack/external_packs/HorizonFarmersDelight");
            Files.createDirectories(externalPack);
            extractZip(packBytes, externalPack);

            Path itemConfig = nexoFolder.resolve("items/HorizonFarmersDelight/fd_items.yml");
            Files.createDirectories(itemConfig.getParent());
            Files.write(itemConfig, itemsBytes);

            Files.createDirectories(marker.getParent());
            Files.writeString(marker, hash);
            plugin.getLogger().info("Installed original Farmer's Delight assets and "
                    + "generated Nexo items into " + nexoFolder + ".");
            return true;
        } catch (IOException | NoSuchAlgorithmException exception) {
            plugin.getLogger().severe("Could not install Farmer's Delight pack: " + exception.getMessage());
            return false;
        }
    }

    private static void extractZip(byte[] bytes, Path destination) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                Path target = destination.resolve(entry.getName()).normalize();
                if (!target.startsWith(destination.normalize())) {
                    throw new IOException("Unsafe zip entry: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(zip, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                zip.closeEntry();
            }
        }
    }

    private static String sha256(byte[] input) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
    }
}