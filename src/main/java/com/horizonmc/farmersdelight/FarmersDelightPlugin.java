package com.horizonmc.farmersdelight;

import com.horizonmc.farmersdelight.cooking.CookingStationListener;
import com.horizonmc.farmersdelight.cooking.RecipeCatalog;
import com.horizonmc.farmersdelight.cooking.OriginalRecipeRegistrar;
import com.horizonmc.farmersdelight.cooking.RecipeBook;
import com.horizonmc.farmersdelight.integration.NexoBridge;
import com.horizonmc.farmersdelight.food.NourishmentListener;
import com.horizonmc.farmersdelight.pack.ResourcePackInstaller;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

public final class FarmersDelightPlugin extends JavaPlugin {
    private NexoBridge nexo;
    private RecipeCatalog recipes;
    private CookingStationListener cookingStations;
    private OriginalRecipeRegistrar originalRecipes;
    private RecipeBook recipeBook;
    private volatile boolean itemsReady;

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
        cookingStations = new CookingStationListener(this, nexo, recipes);
        Bukkit.getPluginManager().registerEvents(cookingStations, this);
        Bukkit.getPluginManager().registerEvents(new NourishmentListener(this, nexo), this);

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
            if (recipes.isLoaded()) {
                originalRecipes = new OriginalRecipeRegistrar(this, recipes);
                originalRecipes.registerAll();
                recipeBook = new RecipeBook(this, recipes);
                Bukkit.getPluginManager().registerEvents(recipeBook, this);
                cookingStations.loadStoredStations();
            }
            getLogger().info("Nexo items are ready. Loaded " + recipes.cookingCount()
                    + " cooking recipes and " + recipes.cuttingCount() + " cutting recipes.");
        }, packChanged);

        nexo.registerFurnitureListener(interaction -> {
            if (!itemsReady) {
                interaction.player().sendMessage("§eNexo ещё загружает предметы. Попробуй через секунду.");
                return;
            }
            cookingStations.handleFurniture(interaction);
        });

        getLogger().info("Horizon Farmer's Delight enabled. Nexo is required; cooking effects are event-driven.");
    }

    @Override
    public void onDisable() {
        if (originalRecipes != null) {
            originalRecipes.unregisterAll();
        }
        if (cookingStations != null) {
            cookingStations.shutdown();
        }
        if (nexo != null) {
            nexo.unregisterListeners();
        }
    }

    public NexoBridge nexo() { return nexo; }
    public RecipeCatalog recipes() { return recipes; }
    public boolean itemsReady() { return itemsReady; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage("§6Farmer's Delight §7| §f/fd book §7• §f/fd give <item-id> [amount]");
            return true;
        }

        if (args[0].equalsIgnoreCase("book") || args[0].equalsIgnoreCase("recipes")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("§cКулинарную книгу может открыть только игрок.");
                return true;
            }
            if (!itemsReady || recipeBook == null) {
                sender.sendMessage("§eNexo ещё загружает предметы. Попробуй через секунду.");
                return true;
            }
            recipeBook.open(player);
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
            if (!(sender instanceof Player player)) {
                sender.sendMessage("§cЭту команду нужно выполнить от имени игрока.");
                return true;
            }

            String itemId = args[1].toLowerCase(Locale.ROOT);
            if (itemId.startsWith("farmersdelight:")) {
                itemId = "fd_" + itemId.substring("farmersdelight:".length());
            } else if (!itemId.startsWith("fd_")) {
                itemId = "fd_" + itemId;
            }

            int amount = 1;
            if (args.length >= 3) {
                try {
                    amount = Math.max(1, Math.min(256, Integer.parseInt(args[2])));
                } catch (NumberFormatException exception) {
                    sender.sendMessage("§cКоличество должно быть числом от 1 до 256.");
                    return true;
                }
            }

            ItemStack prototype = nexo.createItem(itemId);
            if (prototype == null) {
                sender.sendMessage("§cПредмет Nexo не найден: " + itemId);
                return true;
            }
            int maxStack = Math.max(1, prototype.getMaxStackSize());
            while (amount > 0) {
                ItemStack stack = prototype.clone();
                int give = Math.min(amount, maxStack);
                stack.setAmount(give);
                for (ItemStack leftover : player.getInventory().addItem(stack).values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), leftover);
                }
                amount -= give;
            }
            sender.sendMessage("§aПредмет выдан: §f" + itemId);
            return true;
        }
        return true;
    }
}