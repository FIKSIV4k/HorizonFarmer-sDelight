package com.horizonmc.farmersdelight;

import com.horizonmc.farmersdelight.cooking.CookingStationListener;
import com.horizonmc.farmersdelight.cooking.OriginalRecipeRegistrar;
import com.horizonmc.farmersdelight.cooking.RecipeBook;
import com.horizonmc.farmersdelight.cooking.RecipeCatalog;
import com.horizonmc.farmersdelight.food.NourishmentListener;
import com.horizonmc.farmersdelight.integration.NexoBridge;
import com.horizonmc.farmersdelight.pack.ResourcePackInstaller;
import com.horizonmc.farmersdelight.pack.ResourcePackDispatchListener;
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

        // Nexo is optional at the classloader level. Without it, the plugin
        // still starts and exposes vanilla-compatible recipes/the recipe book.
        // Custom Farmer's Delight items, models and furniture require Nexo.
        nexo = new NexoBridge(this);
        recipes = new RecipeCatalog(this, nexo);
        cookingStations = new CookingStationListener(this, nexo, recipes);
        Bukkit.getPluginManager().registerEvents(cookingStations, this);
        Bukkit.getPluginManager().registerEvents(new NourishmentListener(this, nexo), this);

        if (!nexo.isAvailable()) {
            initializeRecipeData();
            getLogger().warning("Horizon Farmer's Delight started in LIMITED MODE. "
                    + "Install a compatible Nexo 1.26.x build and restart to enable custom items, "
                    + "resource-pack models, furniture and the cooking stations.");
            return;
        }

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
            if (initializeRecipeData()) {
                getLogger().info("Nexo items are ready. Loaded " + recipes.cookingCount()
                        + " cooking recipes and " + recipes.cuttingCount()
                        + " cutting recipes; cookbook entries: " + recipes.cardCount() + ".");
                if (packChanged && getConfig().getBoolean("settings.force-pack-send-after-import", true)) {
                    new ResourcePackDispatchListener(this).start();
                }
            }
        }, packChanged);

        nexo.registerFurnitureListener(interaction -> {
            if (!itemsReady) {
                interaction.player().sendMessage("§eNexo ещё загружает предметы. Попробуй через секунду.");
                return;
            }
            cookingStations.handleFurniture(interaction);
        });

        getLogger().info("Horizon Farmer's Delight enabled. Nexo integration is active; "
                + "visuals and sounds are event-driven.");
    }

    /**
     * Load recipe data exactly once after Nexo is ready, or immediately in
     * limited mode where only recipes using vanilla items can be registered.
     */
    private boolean initializeRecipeData() {
        if (itemsReady) {
            return true;
        }

        recipes.load();
        if (!recipes.isLoaded()) {
            getLogger().severe("Recipe data could not be loaded. The plugin remains enabled, "
                    + "but the cookbook and imported recipes are unavailable.");
            return false;
        }

        originalRecipes = new OriginalRecipeRegistrar(this, recipes);
        int registered = originalRecipes.registerAll();

        recipeBook = new RecipeBook(this, recipes);
        Bukkit.getPluginManager().registerEvents(recipeBook, this);
        cookingStations.loadStoredStations();
        itemsReady = true;

        getLogger().info("Loaded recipe catalog: " + recipes.cookingCount() + " cooking, "
                + recipes.cuttingCount() + " cutting, " + recipes.cardCount()
                + " cookbook entries; registered " + registered + " vanilla-compatible recipes.");
        return true;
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
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            sender.sendMessage("§6Farmer's Delight §7| §f/fd book §7• §f/fd status §7• §f/fd give <item-id> [amount]");
            return true;
        }

        if (args[0].equalsIgnoreCase("status")) {
            if (nexo == null || !nexo.isAvailable()) {
                sender.sendMessage("§6Farmer's Delight §7— §eограниченный режим");
                sender.sendMessage("§7Nexo не найден или его API несовместим.");
                sender.sendMessage("§7Кулинарная книга и ванильные рецепты доступны; кастомные предметы и мебель требуют Nexo.");
            } else if (!itemsReady) {
                sender.sendMessage("§6Farmer's Delight §7— §eожидание загрузки предметов Nexo.");
            } else {
                sender.sendMessage("§6Farmer's Delight §7— §aNexo подключён.");
                sender.sendMessage("§7Котёл: §f" + recipes.cookingCount()
                        + " §7| Доска: §f" + recipes.cuttingCount()
                        + " §7| Книга: §f" + recipes.cardCount());
            }
            return true;
        }

        if (args[0].equalsIgnoreCase("book") || args[0].equalsIgnoreCase("recipes")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("§cКулинарную книгу может открыть только игрок.");
                return true;
            }
            if (!itemsReady || recipeBook == null) {
                sender.sendMessage("§eКулинарная книга ещё загружается. Проверь /fd status.");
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
            if (!nexo.isAvailable()) {
                sender.sendMessage("§cДля выдачи кастомных предметов Farmer's Delight нужен Nexo 1.26.x.");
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

        sender.sendMessage("§cНеизвестная подкоманда. Используй /fd help.");
        return true;
    }
}