package com.horizonmc.farmersdelight.cooking;

import com.horizonmc.farmersdelight.integration.CraftEngineBridge;
import com.horizonmc.farmersdelight.integration.NexoBridge;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

/** A read-only, paginated recipe browser built from the imported original JSON files. */
public final class RecipeBook implements Listener {
    private static final int PAGE_SIZE = 36;
    private static final int FIRST_ENTRY_SLOT = 9;
    private static final int LAST_ENTRY_SLOT = 44;

    private final Plugin plugin;
    private final RecipeCatalog catalog;
    private final NexoBridge nexo;
    private final CraftEngineBridge craftEngine;
    private final NamespacedKey bookMarker;
    private final NamespacedKey recipeKey;

    public RecipeBook(Plugin plugin, RecipeCatalog catalog, NexoBridge nexo,
                      CraftEngineBridge craftEngine) {
        this.plugin = plugin;
        this.catalog = catalog;
        this.nexo = nexo;
        this.craftEngine = craftEngine;
        this.bookMarker = new NamespacedKey(plugin, "recipe_book");
        this.recipeKey = new NamespacedKey(plugin, "craftable_recipe_book");
    }

    /**
     * Registers a server-side fallback recipe when CraftEngine is not present.
     * With CraftEngine, the same recipe is registered natively in its recipes.yml.
     */
    public void registerCraftingRecipe(boolean enabled) {
        if (!enabled) return;
        Bukkit.removeRecipe(recipeKey);
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, createBookItem());
        recipe.shape("PBF");
        recipe.setIngredient('P', Material.PAPER);
        recipe.setIngredient('B', Material.BOOK);
        recipe.setIngredient('F', Material.FEATHER);
        if (!Bukkit.addRecipe(recipe)) {
            plugin.getLogger().warning("Could not register the cookbook recipe (paper + book + feather).");
        } else {
            plugin.getLogger().info("Craftable recipe book registered: paper + book + feather.");
        }
    }

    public void unregisterCraftingRecipe() {
        Bukkit.removeRecipe(recipeKey);
    }

    private ItemStack createBookItem() {
        ItemStack item = catalog.createItem("farmersdelight:recipe_book", 1);
        if (item == null) item = new ItemStack(Material.BOOK);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName("§6§lКулинарная книга");
            meta.setLore(List.of(
                    "§7Собрание рецептов Farmer's Delight.",
                    "§7Котёл • разделочная доска • верстак • печь",
                    "§eНажми ПКМ, чтобы открыть."
            ));
            meta.getPersistentDataContainer().set(bookMarker, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    private boolean isRecipeBook(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.getPersistentDataContainer().has(bookMarker, PersistentDataType.BYTE)) {
            return true;
        }

        String ceId = craftEngine.idFromItem(item);
        if ("farmersdelight:recipe_book".equalsIgnoreCase(ceId)) return true;

        String nexoId = nexo.idFromItem(item);
        return "fd_recipe_book".equalsIgnoreCase(nexoId);
    }

    @EventHandler
    public void onUseRecipeBook(PlayerInteractEvent event) {
        if (event.getHand() == null) return;
        if (!(event.getAction() == Action.RIGHT_CLICK_AIR
                || event.getAction() == Action.RIGHT_CLICK_BLOCK)) return;
        if (!isRecipeBook(event.getItem())) return;
        if (event.getHand() == EquipmentSlot.OFF_HAND
                && isRecipeBook(event.getPlayer().getInventory().getItemInMainHand())) return;

        event.setCancelled(true);
        open(event.getPlayer());
    }

    public void open(Player player) {
        openCategories(player);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof BookHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;

        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getView().getTopInventory().getSize()) return;

        if ("menu".equals(holder.category)) {
            switch (slot) {
                case 11 -> openCategory(player, "cooking", 0);
                case 13 -> openCategory(player, "cutting", 0);
                case 15 -> openCategory(player, "crafting", 0);
                case 22 -> openCategory(player, "heating", 0);
                case 26 -> player.closeInventory();
                default -> { }
            }
            return;
        }

        if (slot == 45) {
            openCategories(player);
        } else if (slot == 48 && holder.page > 0) {
            openCategory(player, holder.category, holder.page - 1);
        } else if (slot == 50) {
            int pages = pageCount(holder.category);
            if (holder.page + 1 < pages) openCategory(player, holder.category, holder.page + 1);
        } else if (slot == 53) {
            player.closeInventory();
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof BookHolder) {
            event.setCancelled(true);
        }
    }

    private void openCategories(Player player) {
        BookHolder holder = new BookHolder("menu", 0);
        Inventory inventory = Bukkit.createInventory(holder, 27, "§6§lКулинарная книга");
        holder.inventory = inventory;

        fillMenuFrame(inventory);

        inventory.setItem(10, categoryItem(Material.CAULDRON, "§6§lКотёл",
                "§7Блюда из нескольких ингредиентов", catalog.cookingCount()));
        inventory.setItem(12, categoryItem(Material.IRON_AXE, "§e§lРазделочная доска",
                "§7Нарезка продуктов ножом и инструментами", catalog.cuttingCount()));
        inventory.setItem(14, categoryItem(Material.CRAFTING_TABLE, "§a§lВерстак",
                "§7Предметы, ингредиенты и декор", catalog.recipeCards("crafting").size()));
        inventory.setItem(16, categoryItem(Material.FURNACE, "§b§lПечь и коптильня",
                "§7Жарка, копчение и плавка", catalog.recipeCards("heating").size()));
        inventory.setItem(22, menuItem(Material.WRITABLE_BOOK, "§fКак пользоваться",
                List.of("§7Выбери раздел, чтобы посмотреть рецепты.",
                        "§7В списке показаны результат и ингредиенты.",
                        "§8 ",
                        "§eПКМ по книге §7— открыть это меню.")));
        inventory.setItem(26, menuItem(Material.BARRIER, "§cЗакрыть", List.of("§7Закрыть книгу рецептов")));
        player.openInventory(inventory);
    }

    private void openCategory(Player player, String category, int page) {
        List<RecipeCatalog.RecipeCard> cards = catalog.recipeCards(category);
        int pageCount = pageCount(category);
        int safePage = Math.max(0, Math.min(page, Math.max(0, pageCount - 1)));

        BookHolder holder = new BookHolder(category, safePage);
        String title = "§6Книга рецептов §8• §f" + categoryName(category);
        Inventory inventory = Bukkit.createInventory(holder, 54, title);
        holder.inventory = inventory;

        fillRecipeFrame(inventory);
        inventory.setItem(4, menuItem(Material.BOOK, "§6§l" + categoryName(category),
                List.of("§7Рецептов в категории: §f" + cards.size(),
                        "§7Страница: §f" + (safePage + 1) + "§7/§f" + Math.max(1, pageCount))));

        int start = safePage * PAGE_SIZE;
        int end = Math.min(cards.size(), start + PAGE_SIZE);
        int slot = FIRST_ENTRY_SLOT;
        for (int i = start; i < end && slot <= LAST_ENTRY_SLOT; i++, slot++) {
            inventory.setItem(slot, recipeItem(cards.get(i)));
        }

        inventory.setItem(45, menuItem(Material.OAK_DOOR, "§eНазад",
                List.of("§7Вернуться к категориям")));
        inventory.setItem(48, menuItem(Material.ARROW, "§fПредыдущая страница",
                List.of("§7Перейти назад"), safePage == 0));
        inventory.setItem(49, menuItem(Material.PAPER, "§eСтраница " + (safePage + 1)
                        + " из " + Math.max(1, pageCount),
                List.of("§7Всего рецептов: §f" + cards.size())));
        inventory.setItem(50, menuItem(Material.ARROW, "§fСледующая страница",
                List.of("§7Перейти вперёд"), safePage + 1 >= pageCount));
        inventory.setItem(53, menuItem(Material.BARRIER, "§cЗакрыть", List.of()));
        player.openInventory(inventory);
    }

    private ItemStack recipeItem(RecipeCatalog.RecipeCard card) {
        ItemStack item = catalog.createItem(card.resultId(), card.resultAmount());
        if (item == null) item = new ItemStack(Material.BARRIER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            List<String> lore = new ArrayList<>();
            lore.add("§7Результат: §f" + catalog.localizedName(card.resultId()));
            lore.add("§7Количество: §f" + card.resultAmount());
            lore.add("§8 ");
            lore.add("§eИнгредиенты:");
            if (card.ingredients().isEmpty()) {
                lore.add("§7Не указаны");
            } else {
                for (String ingredient : card.ingredients()) {
                    lore.add("§7• §f" + ingredient);
                }
            }
            lore.add("§8 ");
            lore.add("§7Способ: §f" + categoryName(card.category()));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void fillMenuFrame(Inventory inventory) {
        ItemStack pane = menuItem(Material.BROWN_STAINED_GLASS_PANE, "§8 ", List.of());
        for (int slot = 0; slot < 9; slot++) {
            inventory.setItem(slot, pane.clone());
            inventory.setItem(18 + slot, pane.clone());
        }
    }

    private void fillRecipeFrame(Inventory inventory) {
        ItemStack pane = menuItem(Material.BROWN_STAINED_GLASS_PANE, "§8 ", List.of());
        for (int slot = 0; slot < 9; slot++) {
            inventory.setItem(slot, pane.clone());
            inventory.setItem(45 + slot, pane.clone());
        }
    }

    private ItemStack categoryItem(Material material, String name, String description, int count) {
        return menuItem(material, name, List.of(description, "§8 ", "§7Рецептов: §f" + count,
                "§eНажми, чтобы открыть"));
    }

    private ItemStack menuItem(Material material, String name, List<String> lore) {
        return menuItem(material, name, lore, false);
    }

    private ItemStack menuItem(Material material, String name, List<String> lore, boolean disabled) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (!lore.isEmpty()) meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private int pageCount(String category) {
        return Math.max(1, (catalog.recipeCards(category).size() + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    private static String categoryName(String category) {
        return switch (category) {
            case "cooking" -> "Котёл";
            case "cutting" -> "Разделочная доска";
            case "crafting" -> "Верстак";
            case "heating" -> "Печь и коптильня";
            default -> "Рецепты";
        };
    }

    private static final class BookHolder implements InventoryHolder {
        private final String category;
        private final int page;
        private Inventory inventory;

        private BookHolder(String category, int page) {
            this.category = category;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}