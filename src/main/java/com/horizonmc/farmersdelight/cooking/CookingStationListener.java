package com.horizonmc.farmersdelight.cooking;

import com.horizonmc.farmersdelight.integration.NexoBridge;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Lightable;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Arrays;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/** Event-driven cooking pot. No repeating task is used for progress, sound, or particles. */
public final class CookingStationListener implements Listener {
    private static final int[] INPUT_SLOTS = {10, 11, 12, 13, 14, 15};
    private static final int OUTPUT_SLOT = 22;
    private static final String POT_ID = "fd_cooking_pot";

    private final Plugin plugin;
    private final NexoBridge nexo;
    private final RecipeCatalog recipes;
    private final CuttingBoardHandler cuttingBoard;
    private final Map<String, Station> stations = new HashMap<>();
    private final File dataFile;
    private final ExecutorService diskWriter;
    private boolean dataLoaded;
    private boolean saveQueued;

    public CookingStationListener(Plugin plugin, NexoBridge nexo, RecipeCatalog recipes) {
        this.plugin = plugin;
        this.nexo = nexo;
        this.recipes = recipes;
        this.cuttingBoard = new CuttingBoardHandler(plugin, nexo, recipes);
        this.dataFile = new File(plugin.getDataFolder(), "stations.yml");
        this.diskWriter = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "HorizonFarmerDelight-Save");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void handleFurniture(NexoBridge.FurnitureInteraction interaction) {
        String itemId = interaction.itemId();
        if (itemId == null) return;
        if (isPot(itemId)) {
            interaction.cancel();
            Location location = blockLocation(interaction.display());
            Station station = stationAt(location);
            if (station != null) interaction.player().openInventory(station.inventory);
        } else if (isCuttingBoard(itemId)) {
            cuttingBoard.handle(interaction);
        }
    }

    /** Called after Nexo and the recipe catalog are loaded. */
    public void loadStoredStations() {
        if (dataLoaded) return;
        dataLoaded = true;
        if (!dataFile.exists()) return;

        YamlConfiguration data = YamlConfiguration.loadConfiguration(dataFile);
        for (String key : data.getKeys(false)) {
            ConfigurationSection section = data.getConfigurationSection(key);
            if (section == null) continue;
            String worldName = section.getString("world");
            World world = worldName == null ? null : Bukkit.getWorld(worldName);
            if (world == null) continue;

            Location location = new Location(world, section.getInt("x"),
                    section.getInt("y"), section.getInt("z"));
            Station station = createStation(key, location);
            for (int slot = 0; slot < station.inventory.getSize(); slot++) {
                ItemStack saved = section.getItemStack("items." + slot);
                if (saved != null) station.inventory.setItem(slot, saved);
            }
            station.endAtMillis = section.getLong("end-at", 0L);
            station.recipeId = section.getString("recipe");
            station.containerId = section.getString("container");
            stations.put(key, station);
            if (station.endAtMillis > 0L) scheduleCompletion(station);
        }
        plugin.getLogger().info("Restored " + stations.size() + " cooking station(s).");
    }

    public void shutdown() {
        // Drain queued snapshots first, then write the final main-thread snapshot.
        // This prevents an older async write from overwriting the final state.
        diskWriter.shutdown();
        try {
            if (!diskWriter.awaitTermination(3, TimeUnit.SECONDS)) {
                diskWriter.shutdownNow();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            diskWriter.shutdownNow();
        }
        persistNow();
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof PotHolder holder)) return;
        Station station = holder.station;
        int rawSlot = event.getRawSlot();

        if (rawSlot >= top.getSize()) {
            if (!event.isShiftClick()) return;
            event.setCancelled(true);
            if (isBusy(station)) return;
            ItemStack source = event.getCurrentItem();
            if (empty(source)) return;
            ItemStack added = source.clone();
            if (moveToInputSlots(station, source)) {
                event.setCurrentItem(empty(source) ? null : source);
                playIngredientEffects(station.location, added);
                scheduleEvaluate(station);
            }
            return;
        }

        if (rawSlot == OUTPUT_SLOT) {
            event.setCancelled(true);
            if (isReady(station) && event.getWhoClicked() instanceof Player player) {
                takeOutput(player, station);
            }
            return;
        }

        if (isInputSlot(rawSlot)) {
            if (isBusy(station) || isReady(station)) {
                event.setCancelled(true);
                return;
            }
            ItemStack before = top.getItem(rawSlot);
            scheduleIngredientFeedback(station, rawSlot, before == null ? null : before.clone());
            scheduleEvaluate(station);
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof PotHolder holder)) return;
        Station station = holder.station;
        if (isBusy(station) || isReady(station)) {
            event.setCancelled(true);
            return;
        }
        for (int raw : event.getRawSlots()) {
            if (raw < top.getSize() && !isInputSlot(raw)) {
                event.setCancelled(true);
                return;
            }
        }
        scheduleEvaluate(station);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof PotHolder) queueSave();
    }

    private void decorateInventory(Inventory inventory) {
        ItemStack frame = menuItem(Material.BLACK_STAINED_GLASS_PANE, "§8 ", List.of());
        // A calm dark frame keeps the ingredient row and result slot clear.
        int[] frameSlots = {0, 1, 2, 3, 5, 6, 7, 9, 16, 17, 18, 19, 20, 21, 23, 24, 25, 26};
        for (int slot : frameSlots) inventory.setItem(slot, frame.clone());

        inventory.setItem(4, menuItem(Material.CAULDRON, "§6§lКулинарный котёл",
                List.of("§7Добавляй ингредиенты в ряд ниже.", "§7Для готовки нужен источник тепла.")));
        inventory.setItem(8, menuItem(Material.BOOK, "§e§lКак готовить",
                List.of("§7• Положи подходящие ингредиенты", "§7• Котёл начнёт готовить автоматически",
                        "§7• Забери результат справа внизу", "§8Эффекты и звуки срабатывают только по событиям")));
        inventory.setItem(22, null);
    }

    private ItemStack menuItem(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (!lore.isEmpty()) meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private Station stationAt(Location location) {
        String key = key(location);
        Station existing = stations.get(key);
        if (existing != null) return existing;
        Station created = createStation(key, location);
        stations.put(key, created);
        queueSave();
        return created;
    }

    private Station createStation(String key, Location location) {
        PotHolder holder = new PotHolder();
        Inventory inventory = Bukkit.createInventory(holder, 27, "§6✦ Кулинарный котёл");
        holder.inventory = inventory;
        decorateInventory(inventory);
        Station station = new Station(key, location, inventory);
        holder.station = station;
        return station;
    }

    private void scheduleEvaluate(Station station) {
        Bukkit.getScheduler().runTask(plugin, () -> tryStartCooking(station));
    }

    private void tryStartCooking(Station station) {
        if (isBusy(station) || isReady(station)) return;
        RecipeCatalog.CookingRecipe recipe = recipes.findCookingMatch(station.inventory);
        if (recipe == null) return;
        if (plugin.getConfig().getBoolean("settings.require-heat-source", true)
                && !hasHeatSource(station.location)) {
            for (Player viewer : viewers(station)) {
                viewer.sendMessage("§cДля готовки нужен источник тепла под котлом.");
            }
            return;
        }

        station.recipeId = recipe.id();
        station.endAtMillis = System.currentTimeMillis() + recipe.cookingTimeTicks() * 50L;
        playStartEffects(station.location);
        queueSave();
        scheduleCompletion(station);
        for (Player viewer : viewers(station)) viewer.sendMessage("§eГотовка началась! Вернись чуть позже.");
    }

    private void scheduleCompletion(Station station) {
        long remaining = Math.max(0L, station.endAtMillis - System.currentTimeMillis());
        long ticks = Math.max(1L, (remaining + 49L) / 50L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> completeCooking(station), ticks);
    }

    private void completeCooking(Station station) {
        if (station.endAtMillis <= 0L || station.endAtMillis > System.currentTimeMillis()) return;
        RecipeCatalog.CookingRecipe recipe = recipes.cookingById(station.recipeId);
        if (recipe == null) {
            station.endAtMillis = 0L;
            station.recipeId = null;
            queueSave();
            return;
        }

        if (empty(station.inventory.getItem(OUTPUT_SLOT))) {
            ItemStack output = recipes.createItem(recipe.resultId(), recipe.resultAmount());
            if (output == null) {
                // Keep all ingredients if the corresponding Nexo item is missing.
                plugin.getLogger().warning("Could not create result " + recipe.resultId()
                        + " for cooking recipe " + recipe.id() + ". Ingredients were preserved.");
                station.endAtMillis = 0L;
                station.recipeId = null;
                queueSave();
                return;
            }
            if (!recipes.consumeIngredients(recipe, station.inventory)) {
                station.endAtMillis = 0L;
                station.recipeId = null;
                queueSave();
                return;
            }
            station.inventory.setItem(OUTPUT_SLOT, output);
            station.containerId = recipe.containerId();
        }
        station.endAtMillis = 0L;
        station.recipeId = null;
        if (station.location.getWorld().isChunkLoaded(
                station.location.getBlockX() >> 4, station.location.getBlockZ() >> 4)) {
            playFinishEffects(station.location);
        }
        for (Player viewer : viewers(station)) viewer.sendMessage("§aБлюдо готово! Забери его из котла.");
        queueSave();
    }

    private void takeOutput(Player player, Station station) {
        ItemStack output = station.inventory.getItem(OUTPUT_SLOT);
        if (empty(output)) return;
        station.inventory.setItem(OUTPUT_SLOT, null);
        giveToPlayer(player, output.clone());
        if (station.containerId != null && !station.containerId.isBlank()) {
            ItemStack container = recipes.createItem(station.containerId, 1);
            if (container != null) {
                giveToPlayer(player, container);
            } else {
                plugin.getLogger().warning("Unknown return container " + station.containerId
                        + ". The meal itself was still delivered.");
            }
        }
        station.containerId = null;
        if (plugin.getConfig().getBoolean("settings.cooking-sounds", true)) {
            player.playSound(player.getLocation(), "farmersdelight:block.food.take_portion", 0.7f, 1.0f);
        }
        queueSave();
    }

    private void giveToPlayer(Player player, ItemStack item) {
        for (ItemStack leftover : player.getInventory().addItem(item).values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
    }

    private boolean moveToInputSlots(Station station, ItemStack source) {
        int initialAmount = source.getAmount();
        int remaining = initialAmount;

        for (int slot : INPUT_SLOTS) {
            ItemStack existing = station.inventory.getItem(slot);
            if (!empty(existing) && existing.isSimilar(source)
                    && existing.getAmount() < existing.getMaxStackSize()) {
                int add = Math.min(remaining, existing.getMaxStackSize() - existing.getAmount());
                existing.setAmount(existing.getAmount() + add);
                remaining -= add;
                if (remaining == 0) break;
            }
        }
        for (int slot : INPUT_SLOTS) {
            if (remaining == 0) break;
            if (empty(station.inventory.getItem(slot))) {
                int add = Math.min(remaining, source.getMaxStackSize());
                ItemStack placed = source.clone();
                placed.setAmount(add);
                station.inventory.setItem(slot, placed);
                remaining -= add;
            }
        }
        source.setAmount(remaining);
        return remaining < initialAmount;
    }

    private boolean hasHeatSource(Location location) {
        for (BlockFace face : new BlockFace[]{BlockFace.DOWN, BlockFace.NORTH,
                BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block block = location.getBlock().getRelative(face);
            Material type = block.getType();
            if (type == Material.FIRE || type == Material.SOUL_FIRE || type == Material.LAVA
                    || type == Material.MAGMA_BLOCK) return true;
            if (type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE
                    || type == Material.FURNACE || type == Material.BLAST_FURNACE
                    || type == Material.SMOKER) {
                if (block.getBlockData() instanceof Lightable lightable && lightable.isLit()) return true;
            }
        }
        // A placed Nexo stove is accepted as a heat source. This scan happens only
        // once when a matching recipe starts, never on a timer.
        for (var entity : location.getWorld().getNearbyEntities(location, 1.25, 1.25, 1.25)) {
            if (entity instanceof ItemDisplay display
                    && "fd_stove".equalsIgnoreCase(nexo.furnitureId(display))) return true;
        }
        return false;
    }

    private void scheduleIngredientFeedback(Station station, int slot, ItemStack before) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            ItemStack after = station.inventory.getItem(slot);
            if (empty(after)) return;
            boolean added = empty(before) || !before.isSimilar(after)
                    || after.getAmount() > before.getAmount();
            if (added) playIngredientEffects(station.location, after);
        });
    }

    private void playIngredientEffects(Location source, ItemStack item) {
        Location center = source.clone().add(0.5, 0.9, 0.5);
        if (plugin.getConfig().getBoolean("settings.cooking-visuals", true)) {
            center.getWorld().spawnParticle(Particle.ITEM, center, 5,
                    0.12, 0.08, 0.12, 0.03, item.clone());
            center.getWorld().spawnParticle(Particle.CRIT, center, 2,
                    0.1, 0.06, 0.1, 0.01);
        }
        if (plugin.getConfig().getBoolean("settings.cooking-sounds", true)) {
            center.getWorld().playSound(center, Sound.ENTITY_ITEM_PICKUP, 0.45f, 1.35f);
        }
    }

    private void playStartEffects(Location source) {
        Location center = source.clone().add(0.5, 0.85, 0.5);
        if (plugin.getConfig().getBoolean("settings.cooking-visuals", true)) {
            center.getWorld().spawnParticle(Particle.SMOKE, center, 8, 0.16, 0.1, 0.16, 0.005);
            center.getWorld().spawnParticle(Particle.FLAME, center, 4, 0.12, 0.05, 0.12, 0.002);
            center.getWorld().spawnParticle(Particle.BUBBLE_POP, center, 5, 0.12, 0.08, 0.12, 0.01);
        }
        if (plugin.getConfig().getBoolean("settings.cooking-sounds", true)) {
            // Original Farmer's Delight sound event. The bundled sounds.json
            // chooses one of the two short boil variants; this is played once
            // when the matched recipe actually starts.
            center.getWorld().playSound(center, "farmersdelight:block.cooking_pot.boil", 0.7f, 1.0f);
        }
    }

    private void playFinishEffects(Location source) {
        Location center = source.clone().add(0.5, 0.9, 0.5);
        if (plugin.getConfig().getBoolean("settings.cooking-visuals", true)) {
            center.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, center, 10, 0.3, 0.16, 0.3, 0.02);
            center.getWorld().spawnParticle(Particle.CRIT, center, 8, 0.2, 0.12, 0.2, 0.02);
            center.getWorld().spawnParticle(Particle.CLOUD, center, 5, 0.17, 0.1, 0.17, 0.01);
        }
        if (plugin.getConfig().getBoolean("settings.cooking-sounds", true)) {
            // Short, one-shot original boil/soup sound; no sound loop runs
            // during the cooking duration.
            center.getWorld().playSound(center, "farmersdelight:block.cooking_pot.boil_soup", 0.75f, 1.0f);
            center.getWorld().playSound(center, Sound.BLOCK_NOTE_BLOCK_BELL, 0.35f, 1.35f);
        }
    }

    private List<Player> viewers(Station station) {
        List<Player> result = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory() == station.inventory) result.add(player);
        }
        return result;
    }

    private boolean isBusy(Station station) {
        return station.endAtMillis > System.currentTimeMillis();
    }

    private boolean isReady(Station station) {
        return station.endAtMillis == 0L && !empty(station.inventory.getItem(OUTPUT_SLOT));
    }

    private boolean isPot(String id) {
        return POT_ID.equalsIgnoreCase(id) || id.endsWith(":cooking_pot");
    }

    private boolean isCuttingBoard(String id) {
        return "fd_cutting_board".equalsIgnoreCase(id) || id.endsWith(":cutting_board");
    }

    private boolean isInputSlot(int slot) {
        for (int input : INPUT_SLOTS) if (slot == input) return true;
        return false;
    }

    private Location blockLocation(ItemDisplay display) {
        Location location = display.getLocation();
        return new Location(location.getWorld(), location.getBlockX(), location.getBlockY(),
                location.getBlockZ());
    }

    private static boolean empty(ItemStack stack) {
        return stack == null || stack.getType().isAir() || stack.getAmount() <= 0;
    }

    private static String key(Location location) {
        return location.getWorld().getUID() + ":" + location.getBlockX() + ":"
                + location.getBlockY() + ":" + location.getBlockZ();
    }

    private void queueSave() {
        if (saveQueued) return;
        saveQueued = true;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            saveQueued = false;
            persistAsync();
        }, 10L);
    }

    private void persistAsync() {
        String serialized = snapshot().saveToString();
        diskWriter.execute(() -> write(serialized));
    }

    private void persistNow() {
        write(snapshot().saveToString());
    }

    private void write(String serialized) {
        try {
            Files.createDirectories(dataFile.toPath().getParent());
            Files.writeString(dataFile.toPath(), serialized, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not save cooking station data.", exception);
        }
    }

    private YamlConfiguration snapshot() {
        YamlConfiguration result = new YamlConfiguration();
        for (Station station : stations.values()) {
            String path = station.key;
            result.set(path + ".world", station.location.getWorld().getName());
            result.set(path + ".x", station.location.getBlockX());
            result.set(path + ".y", station.location.getBlockY());
            result.set(path + ".z", station.location.getBlockZ());
            result.set(path + ".end-at", station.endAtMillis);
            result.set(path + ".recipe", station.recipeId);
            result.set(path + ".container", station.containerId);
            for (int slot = 0; slot < station.inventory.getSize(); slot++) {
                ItemStack item = station.inventory.getItem(slot);
                if (!empty(item)) result.set(path + ".items." + slot, item);
            }
        }
        return result;
    }

    private static final class Station {
        private final String key;
        private final Location location;
        private final Inventory inventory;
        private long endAtMillis;
        private String recipeId;
        private String containerId;
        private Station(String key, Location location, Inventory inventory) {
            this.key = key;
            this.location = location.clone();
            this.inventory = inventory;
        }
    }

    private final class PotHolder implements InventoryHolder {
        private Inventory inventory;
        private Station station;
        @Override public Inventory getInventory() { return inventory; }
    }
}