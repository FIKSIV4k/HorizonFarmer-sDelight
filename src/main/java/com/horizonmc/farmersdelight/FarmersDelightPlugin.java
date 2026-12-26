package com.horizonmc.farmersdelight;

import com.horizonmc.farmersdelight.cooking.CookingStationListener;
import com.horizonmc.farmersdelight.cooking.OriginalRecipeRegistrar;
import com.horizonmc.farmersdelight.cooking.RecipeBook;
import com.horizonmc.farmersdelight.cooking.RecipeCatalog;
import com.horizonmc.farmersdelight.food.NourishmentListener;
import com.horizonmc.farmersdelight.integration.CraftEngineBridge;
import com.horizonmc.farmersdelight.integration.NexoBridge;
import com.horizonmc.farmersdelight.pack.CraftEngineResourceInstaller;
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
    private CraftEngineBridge craftEngine;
    private RecipeCatalog recipes;
    private CookingStationListener cookingStations;
    private OriginalRecipeRegistrar originalRecipes;
    private RecipeBook recipeBook;
    private volatile boolean itemsReady;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        // CraftEngine is the primary custom-item and crafting provider. Nexo
        // remains a compatibility fallback for existing installations.
        nexo = new NexoBridge(this);
        craftEngine = new CraftEngineBridge(this);
        recipes = new RecipeCatalog(this, nexo, craftEngine);
        cookingStations = new CookingStationListener(this, nexo, recipes);
        Bukkit.getPluginManager().registerEvents(cookingStations, this);
        Bukkit.getPluginManager().registerEvents(new NourishmentListener(this, nexo), this);

        if (craftEngine.isAvailable()) {
            enableCraftEngine();
            return;
        }

        if (!nexo.isAvailable()) {
            initializeRecipeData();
            getLogger().warning("Horizon Farmer's Delight started in LIMITED MODE. "
                    + "Install CraftEngine 26.7+ for Minecraft 26.2 to enable custom Farmer's Delight items, "
                    + "models and native custom-item recipes. Nexo remains supported as a legacy fallback.");
            return;
        }

        enableNexoFallback();
    }

    private void enableCraftEngine() {
        boolean packChanged = getConfig().getBoolean("settings.install-craftengine-pack", true)
                && new CraftEngineResourceInstaller(this).install();
        boolean autoReload = getConfig().getBoolean("settings.auto-reload-craftengine", true);

        craftEngine.registerItemsReadyListener(() -> {
            if (initializeRecipeData()) {
                getLogger().info("CraftEngine items are ready. Loaded " + recipes.cookingCount()
                        + " cooking recipes and " + recipes.cuttingCount()
                        + " cutting recipes; " + recipes.cardCount()
                        + " cookbook entries are available.");
            }
        }, packChanged);

        if (packChanged && autoReload) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                boolean dispatched = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "ce reload all");
                if (dispatched) {
                    getLogger().info("CraftEngine reload requested once because the Farmer's Delight resources changed.");
                } else {
                    getLogger().warning("Could not run 'ce reload all'. Run it manually to load Farmer's Delight items and recipes.");
                }
            }, 40L);
        } else if (packChanged) {
            getLogger().warning("Farmer's Delight CraftEngine resources were installed. Run '/ce reload all' to load them.");
        }

        getLogger().info("CraftEngine integration is active. Native CraftEngine recipes replace Bukkit ExactChoice recipes.");
        getLogger().warning("CraftEngine mode currently provides custom items and standard recipes. "
                + "Cooking-pot and cutting-board interactions have not yet been migrated to CraftEngine furniture/block behaviors; "
                + "the existing station interaction is available only in Nexo compatibility mode.");
    }

    private void enableNexoFallback() {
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
                        + " cookbook entries: " + recipes.cardCount() + ".");
                if (packChanged && getConfig().getBoolean("settings.force-pack-send-after-import", true)) {
                    new ResourcePackDispatchListener(this).start();
                }
            }
        }, packChanged);

        registerNexoFurnitureListener();
        getLogger().info("Horizon Farmer's Delight enabled in Nexo compatibility mode.");
    }

    private void registerNexoFurnitureListener() {
        if (!nexo.isAvailable()) return;
        nexo.registerFurnitureListener(interaction -> {
            if (!itemsReady) {
                interaction.player().sendMessage("§eПредметы Farmer's Delight ещё загружаются. Попробуй через секунду.");
                return;
            }
            cookingStations.handleFurniture(interaction);
        });
    }

    /**
     * Load recipe data after the selected custom-item provider has finished
     * loading. CraftEngine handles native crafting and furnace recipes itself;
     * Bukkit ExactChoice is used only by the Nexo/vanilla fallback.
     */
    private boolean initializeRecipeData() {
        if (itemsReady) return true;

        recipes.load();
        if (!recipes.isLoaded()) {
            getLogger().severe("Recipe data could not be loaded. The cookbook and imported recipes are unavailable.");
            return false;
        }

        int registered = 0;
        if (!craftEngine.isAvailable()) {
            originalRecipes = new OriginalRecipeRegistrar(this, recipes);
            registered = originalRecipes.registerAll();
        }

        recipeBook = new RecipeBook(this, recipes, nexo, craftEngine);
        Bukkit.getPluginManager().registerEvents(recipeBook, this);
        recipeBook.registerCraftingRecipe(!craftEngine.isAvailable());
        cookingStations.loadStoredStations();
        itemsReady = true;

        getLogger().info("Loaded recipe catalog: " + recipes.cookingCount() + " cooking, "
                + recipes.cuttingCount() + " cutting, " + recipes.cardCount()
                + " cookbook entries.");
        if (craftEngine.isAvailable()) {
            getLogger().info("Crafting and furnace recipes are registered natively by CraftEngine.");
        } else {
            getLogger().info("Registered " + registered + " Bukkit-compatible fallback recipes; "
                    + "a craftable recipe book is available.");
        }
        return true;
    }

    @Override
    public void onDisable() {
        if (originalRecipes != null) originalRecipes.unregisterAll();
        if (recipeBook != null) recipeBook.unregisterCraftingRecipe();
        if (cookingStations != null) cookingStations.shutdown();
        if (nexo != null) nexo.unregisterListeners();
        if (craftEngine != null) craftEngine.unregisterListeners();
    }

    public NexoBridge nexo() { return nexo; }
    public CraftEngineBridge craftEngine() { return craftEngine; }
    public RecipeCatalog recipes() { return recipes; }
    public boolean itemsReady() { return itemsReady; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            sender.sendMessage("§6Farmer's Delight §7| §f/fd book §7• §f/fd status §7• §f/fd give <item-id> [amount]");
            sender.sendMessage("§7Кулинарную книгу можно изготовить из бумаги, книги и пера.");
            return true;
        }

        if (args[0].equalsIgnoreCase("status")) {
            if (craftEngine != null && craftEngine.isAvailable()) {
                sender.sendMessage("§6Farmer's Delight §7— §aCraftEngine подключён.");
                sender.sendMessage("§7Предметы: §f" + (itemsReady ? "загружены" : "ожидание CraftEngine")
                        + " §7| Котёл: §f" + (recipes == null ? 0 : recipes.cookingCount())
                        + " §7| Доска: §f" + (recipes == null ? 0 : recipes.cuttingCount())
                        + " §7| Книга: §f" + (recipes == null ? 0 : recipes.cardCount()));
                sender.sendMessage("§eВажно: блоки котла и разделочной доски пока не переведены на CraftEngine.");
            } else if (nexo == null || !nexo.isAvailable()) {
                sender.sendMessage("§6Farmer's Delight §7— §eограниченный режим");
                sender.sendMessage("§7CraftEngine и Nexo не найдены. Доступны только рецепты из ванильных предметов.");
                sender.sendMessage("§7Рекомендуется CraftEngine 26.7+ для Minecraft 26.2.");
            } else if (!itemsReady) {
                sender.sendMessage("§6Farmer's Delight §7— §eожидание загрузки предметов Nexo.");
            } else {
                sender.sendMessage("§6Farmer's Delight §7— §aNexo подключён (режим совместимости).");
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
            if (!itemsReady || recipes == null) {
                sender.sendMessage("§eПредметы ещё загружаются. Проверь /fd status.");
                return true;
            }
            if (!(sender instanceof Player player)) {
                sender.sendMessage("§cЭту команду нужно выполнить от имени игрока.");
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage("§cИспользование: /fd give <item-id> [amount]");
                return true;
            }

            String itemId = args[1].toLowerCase(Locale.ROOT);
            if (itemId.startsWith("fd_")) {
                itemId = "farmersdelight:" + itemId.substring(3);
            } else if (!itemId.contains(":")) {
                itemId = "farmersdelight:" + itemId;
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

            ItemStack prototype = recipes.createItem(itemId, 1);
            if (prototype == null) {
                sender.sendMessage("§cПредмет не найден в CraftEngine/Nexo: " + itemId);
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
