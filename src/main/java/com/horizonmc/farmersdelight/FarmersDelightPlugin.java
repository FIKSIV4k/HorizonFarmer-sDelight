package com.horizonmc.farmersdelight;

import com.horizonmc.farmersdelight.cooking.RecipeCatalog;
import com.horizonmc.farmersdelight.cooking.CookingStationListener;
import com.horizonmc.farmersdelight.integration.NexoBridge;
import com.horizonmc.farmersdelight.pack.ResourcePackInstaller;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

public final class FarmersDelightPlugin extends JavaPlugin {
    private NexoBridge nexo;
    private RecipeCatalog recipes;
    private boolean itemsReady;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        if (Bukkit.getPluginManager().getPlugin("Nexo") == null) {
            getLogger().severe("Nexo is a required dependency. Disabling HorizonFarmer'sDelight.");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        nexo = new NexoBridge(this);
        recipes = new RecipeCatalog(this, nexo);

        ResourcePackInstaller installer = new ResourcePackInstaller(this);
        boolean packChanged = getConfig().getBoolean("settings.install-original-pack", true)
                && installer.install();
        if (packChanged && getConfig().getBoolean("settings.auto-reload-nexo", true)) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                boolean dispatched = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "nexo reload");
                if (dispatched) {
                    getLogger().info("Nexo reload requested once because the Farmer's Delight pack changed.");
                } else {
                    getLogger().warning("Could not run 'nexo reload'. Run it manually after startup.");
                }
            }, 40L);
        }

        nexo.registerItemsLoadedListener(() -> {
            itemsReady = true;
            recipes.load();
            getLogger().info("Nexo items are ready. Loaded " + recipes.cookingCount()
                    + " cooking recipes and " + recipes.cuttingCount() + " cutting recipes.");
        });

        nexo.registerFurnitureListener(interaction -> {
            if (!itemsReady) {
                interaction.player().sendMessage("§eNexo ещё загружает предметы. Попробуй через секунду.");
                return;
            }
            if (getServer().isPrimaryThread()) {
                getServer().getPluginManager().callEvent(new org.bukkit.event.player.PlayerAnimationEvent(interaction.player()));
            }
            new CookingStationListener(this, nexo, recipes).handleFurniture(interaction);
        });

        getLogger().info("Horizon Farmer's Delight enabled. Nexo integration is active; no repeating particle or sound tasks are registered.");
    }

    @Override
    public void onDisable() {
        if (nexo != null) {
            nexo.unregisterListeners();
        }
    }

    public NexoBridge nexo() {
        return nexo;
    }

    public RecipeCatalog recipes() {
        return recipes;
    }

    public boolean itemsReady() {
        return itemsReady;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sender.sendMessage("§6Farmer's Delight §7| §f/fd give <item-id> [amount]");
            return true;
        }

        if (args[0].equalsIgnoreCase("give")) {
            if (!sender.hasPermission("farmersdelight.admin")) {
                sender.sendMessage("§cНедостаточно прав.");
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage("§cИспользование: /fd give <item-id> [amount]");
                return true;
            }
            if (!itemsReady) {
                sender.sendMessage("§eNexo ещё загружает предметы. Попробуй через секунду.");
                return true;
            }

            String itemId = args[1].toLowerCase(Locale.ROOT);
            if (!itemId.startsWith("fd_")) {
                itemId = "fd_" + itemId;
            }
            int amount = 1;
            if (args.length >= 3) {
                try {
                    amount = Math.max(1, Math.min(64, Integer.parseInt(args[2])));
                } catch (NumberFormatException exception) {
                    sender.sendMessage("§cКоличество должно быть числом от 1 до 64.");
                    return true;
                }
            }

            if (!(sender instanceof Player player)) {
                sender.sendMessage("§cЭту команду нужно выполнить от имени игрока.");
                return true;
            }
            var item = nexo.createItem(itemId);
            if (item == null) {
                sender.sendMessage("§cПредмет Nexo не найден: " + itemId);
                return true;
            }
            item.setAmount(amount);
            player.getInventory().addItem(item).values()
                    .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
            sender.sendMessage("§aПредмет выдан: §f" + itemId);
            return true;
        }
        return true;
    }
}