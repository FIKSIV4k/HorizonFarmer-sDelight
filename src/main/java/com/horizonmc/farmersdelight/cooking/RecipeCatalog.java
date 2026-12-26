package com.horizonmc.farmersdelight.cooking;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.horizonmc.farmersdelight.integration.NexoBridge;
import com.horizonmc.farmersdelight.integration.CraftEngineBridge;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

public final class RecipeCatalog {
    private static final int[] POT_SLOTS = {10, 11, 12, 13, 14, 15};
    private final Plugin plugin;
    private final NexoBridge nexo;
    private final CraftEngineBridge craftEngine;
    private final List<CookingRecipe> cookingRecipes = new ArrayList<>();
    private final List<CuttingRecipe> cuttingRecipes = new ArrayList<>();
    private final List<RecipeCard> recipeCards = new ArrayList<>();
    private final Map<String, String> russianTranslations = new HashMap<>();
    private boolean loaded;

    public RecipeCatalog(Plugin plugin, NexoBridge nexo, CraftEngineBridge craftEngine) {
        this.plugin = plugin;
        this.nexo = nexo;
        this.craftEngine = craftEngine;
    }

    public void load() {
        cookingRecipes.clear();
        cuttingRecipes.clear();
        recipeCards.clear();
        russianTranslations.clear();
        loadRussianTranslations();
        try (InputStream input = plugin.getResource("fd/recipes/index.json")) {
            if (input == null) {
                plugin.getLogger().warning("Recipe index not found. Run tools/import_original_assets.py before packaging.");
                loaded = false;
                return;
            }
            JsonArray index = JsonParser.parseReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonArray();
            for (JsonElement element : index) {
                if (!element.isJsonObject()) continue;
                JsonObject entry = element.getAsJsonObject();
                String type = string(entry, "type", "");
                String file = string(entry, "file", "");
                JsonObject data = readObject(file);
                if (data == null) continue;
                RecipeCard card = parseBookCard(type, file, data);
                if (card != null) recipeCards.add(card);
                if ("farmersdelight:cooking".equals(type)) {
                    CookingRecipe parsed = parseCooking(string(entry, "file", ""), data);
                    if (parsed != null) cookingRecipes.add(parsed);
                } else if ("farmersdelight:cutting".equals(type)) {
                    CuttingRecipe parsed = parseCutting(string(entry, "file", ""), data);
                    if (parsed != null) cuttingRecipes.add(parsed);
                }
            }
            cookingRecipes.sort((a, b) -> Integer.compare(b.ingredients().size(), a.ingredients().size()));
            loaded = true;
            plugin.getLogger().info("Recipe catalog loaded: " + cookingRecipes.size()
                    + " cooking recipes, " + cuttingRecipes.size() + " cutting recipes.");
        } catch (Exception exception) {
            loaded = false;
            plugin.getLogger().log(Level.SEVERE, "Could not load original Farmer's Delight recipes.", exception);
        }
    }

    public CookingRecipe findCookingMatch(Inventory inventory) {
        if (!loaded) return null;
        for (CookingRecipe recipe : cookingRecipes) {
            if (matchesSlots(recipe.ingredients(), inventory)) return recipe;
        }
        return null;
    }

    public CookingRecipe cookingById(String id) {
        if (id == null) return null;
        for (CookingRecipe recipe : cookingRecipes) if (recipe.id().equals(id)) return recipe;
        return null;
    }

    public CuttingRecipe findCuttingMatch(ItemStack input, ItemStack tool) {
        if (!loaded || empty(input) || empty(tool)) return null;
        for (CuttingRecipe recipe : cuttingRecipes) {
            if (matches(recipe.input(), input) && toolMatches(recipe.toolRules(), tool)) return recipe;
        }
        return null;
    }

    public boolean consumeIngredients(CookingRecipe recipe, Inventory inventory) {
        int[] consumed = allocateIngredients(recipe.ingredients(), inventory);
        if (consumed == null) {
            plugin.getLogger().warning("Cooking ingredients changed before completion for recipe " + recipe.id());
            return false;
        }
        for (int i = 0; i < POT_SLOTS.length; i++) {
            if (consumed[i] == 0) continue;
            int slot = POT_SLOTS[i];
            ItemStack stack = inventory.getItem(slot);
            int remaining = stack.getAmount() - consumed[i];
            if (remaining <= 0) inventory.setItem(slot, null);
            else {
                stack.setAmount(remaining);
                inventory.setItem(slot, stack);
            }
        }
        return true;
    }

    public ItemStack createItem(String namespacedId, int amount) {
        if (namespacedId == null || namespacedId.isBlank()) return null;
        String id = namespacedId.toLowerCase(Locale.ROOT);
        ItemStack result;
        if (id.startsWith("farmersdelight:")) {
            result = craftEngine.createItem(id);
            if (result == null) {
                result = nexo.createItem("fd_" + id.substring("farmersdelight:".length()));
            }
        } else if (id.startsWith("minecraft:")) {
            Material material = Material.matchMaterial(id.substring("minecraft:".length()).toUpperCase(Locale.ROOT));
            result = material == null ? null : new ItemStack(material);
        } else {
            result = craftEngine.createItem(id);
        }
        if (result != null) result.setAmount(Math.max(1, Math.min(result.getMaxStackSize(), amount)));
        return result;
    }

    /**
     * Expands the subset of common vanilla/Forge tags used by the original
     * Farmer's Delight recipes into concrete server-side choices.
     */
    public List<ItemStack> expandTag(String tag) {
        List<ItemStack> items = new ArrayList<>();
        if (tag == null) return items;
        switch (tag.toLowerCase(Locale.ROOT)) {
            case "forge:crops/cabbage" -> addNexo(items, "fd_cabbage", "fd_cabbage_leaf");
            case "forge:crops/tomato" -> addNexo(items, "fd_tomato");
            case "forge:crops/onion" -> addNexo(items, "fd_onion");
            case "forge:crops/rice" -> addNexo(items, "fd_rice", "fd_rice_panicle");
            case "forge:crops/carrot" -> addMaterial(items, Material.CARROT);
            case "forge:crops/potato" -> addMaterial(items, Material.POTATO);
            case "forge:crops/beetroot" -> addMaterial(items, Material.BEETROOT);
            case "forge:crops/wheat" -> addMaterial(items, Material.WHEAT);
            case "forge:eggs" -> addMaterial(items, Material.EGG);
            case "forge:cooked_eggs" -> addNexo(items, "fd_fried_egg");
            case "forge:raw_beef" -> addMaterial(items, Material.BEEF);
            case "forge:raw_pork" -> addMaterial(items, Material.PORKCHOP);
            case "forge:raw_chicken" -> addMaterial(items, Material.CHICKEN);
            case "forge:raw_mutton" -> addMaterial(items, Material.MUTTON);
            case "forge:raw_meat" -> addMaterial(items, Material.BEEF, Material.PORKCHOP,
                    Material.CHICKEN, Material.MUTTON, Material.RABBIT);
            case "forge:cooked_beef" -> addMaterial(items, Material.COOKED_BEEF);
            case "forge:cooked_pork" -> addMaterial(items, Material.COOKED_PORKCHOP);
            case "forge:cooked_chicken" -> addMaterial(items, Material.COOKED_CHICKEN);
            case "forge:cooked_mutton" -> addMaterial(items, Material.COOKED_MUTTON);
            case "forge:cooked_bacon" -> addNexo(items, "fd_cooked_bacon");
            case "forge:cooked_fishes" -> addMaterial(items, Material.COOKED_COD, Material.COOKED_SALMON);
            case "forge:cooked_fishes/salmon" -> addMaterial(items, Material.COOKED_SALMON);
            case "forge:cooked_fishes/cod" -> addMaterial(items, Material.COOKED_COD);
            case "forge:raw_fishes" -> addMaterial(items, Material.COD, Material.SALMON,
                    Material.TROPICAL_FISH, Material.PUFFERFISH);
            case "forge:raw_fishes/cod" -> addMaterial(items, Material.COD);
            case "forge:raw_fishes/salmon" -> addMaterial(items, Material.SALMON);
            case "forge:milk" -> {
                addMaterial(items, Material.MILK_BUCKET);
                addNexo(items, "fd_milk_bottle");
            }
            case "forge:bread" -> addMaterial(items, Material.BREAD);
            case "forge:bones" -> addMaterial(items, Material.BONE);
            case "forge:berries" -> addMaterial(items, Material.SWEET_BERRIES, Material.GLOW_BERRIES);
            case "forge:mushrooms" -> addMaterial(items, Material.BROWN_MUSHROOM, Material.RED_MUSHROOM);
            case "forge:pasta" -> addNexo(items, "fd_raw_pasta");
            case "forge:dough" -> addNexo(items, "fd_wheat_dough");
            case "forge:vegetables" -> {
                addMaterial(items, Material.CARROT, Material.POTATO, Material.BEETROOT);
                addNexo(items, "fd_cabbage", "fd_cabbage_leaf", "fd_tomato", "fd_onion");
            }
            case "forge:salad_ingredients" -> {
                addMaterial(items, Material.CARROT, Material.POTATO, Material.BEETROOT,
                        Material.SWEET_BERRIES, Material.GLOW_BERRIES);
                addNexo(items, "fd_cabbage", "fd_cabbage_leaf", "fd_tomato", "fd_onion");
            }
            case "forge:ingots/iron" -> addMaterial(items, Material.IRON_INGOT);
            case "forge:buckets/water" -> addMaterial(items, Material.WATER_BUCKET);
            case "forge:tools/knives", "farmersdelight:tools/knives" ->
                    addNexo(items, "fd_flint_knife", "fd_iron_knife", "fd_golden_knife",
                            "fd_diamond_knife", "fd_netherite_knife");
            case "farmersdelight:canvas_signs" -> addNexo(items,
                    "fd_canvas_sign", "fd_black_canvas_sign", "fd_blue_canvas_sign",
                    "fd_brown_canvas_sign", "fd_cyan_canvas_sign", "fd_gray_canvas_sign",
                    "fd_green_canvas_sign", "fd_light_blue_canvas_sign", "fd_light_gray_canvas_sign",
                    "fd_lime_canvas_sign", "fd_magenta_canvas_sign", "fd_orange_canvas_sign",
                    "fd_pink_canvas_sign", "fd_purple_canvas_sign", "fd_red_canvas_sign",
                    "fd_white_canvas_sign", "fd_yellow_canvas_sign");
            case "farmersdelight:hanging_canvas_signs" -> addNexo(items,
                    "fd_hanging_canvas_sign", "fd_black_hanging_canvas_sign",
                    "fd_blue_hanging_canvas_sign", "fd_brown_hanging_canvas_sign",
                    "fd_cyan_hanging_canvas_sign", "fd_gray_hanging_canvas_sign",
                    "fd_green_hanging_canvas_sign", "fd_light_blue_hanging_canvas_sign",
                    "fd_light_gray_hanging_canvas_sign", "fd_lime_hanging_canvas_sign",
                    "fd_magenta_hanging_canvas_sign", "fd_orange_hanging_canvas_sign",
                    "fd_pink_hanging_canvas_sign", "fd_purple_hanging_canvas_sign",
                    "fd_red_hanging_canvas_sign", "fd_white_hanging_canvas_sign",
                    "fd_yellow_hanging_canvas_sign");
            case "minecraft:planks" -> addMaterialsBySuffix(items, "_PLANKS");
            case "minecraft:logs" -> addMaterialsBySuffix(items, "_LOG", "_WOOD", "_STEM", "_HYPHAE");
            case "minecraft:axes" -> addMaterialsBySuffix(items, "_AXE");
            case "minecraft:hoes" -> addMaterialsBySuffix(items, "_HOE");
            case "minecraft:pickaxes" -> addMaterialsBySuffix(items, "_PICKAXE");
            case "minecraft:shovels" -> addMaterialsBySuffix(items, "_SHOVEL");
            case "minecraft:shears", "forge:shears" -> addMaterial(items, Material.SHEARS);
            case "minecraft:stone_tool_materials" -> addMaterial(items, Material.COBBLESTONE,
                    Material.COBBLED_DEEPSLATE, Material.BLACKSTONE);
            default -> {
                if (tag.startsWith("forge:dyes/")) {
                    String color = tag.substring("forge:dyes/".length()).toUpperCase(Locale.ROOT);
                    Material dye = Material.matchMaterial(color + "_DYE");
                    if (dye != null) addMaterial(items, dye);
                }
            }
        }
        return items;
    }

    private void addNexo(List<ItemStack> target, String... ids) {
        for (String id : ids) {
            String shortId = id.startsWith("fd_") ? id.substring(3) : id;
            ItemStack item = craftEngine.createItem("farmersdelight:" + shortId);
            if (item == null) item = nexo.createItem(id);
            if (item != null) addUnique(target, item);
        }
    }

    private static void addMaterial(List<ItemStack> target, Material... materials) {
        for (Material material : materials) {
            if (material != null && material.isItem()) addUnique(target, new ItemStack(material));
        }
    }

    private static void addMaterialsBySuffix(List<ItemStack> target, String... suffixes) {
        for (Material material : Material.values()) {
            if (!material.isItem()) continue;
            for (String suffix : suffixes) {
                if (material.name().endsWith(suffix)) {
                    addUnique(target, new ItemStack(material));
                    break;
                }
            }
        }
    }

    private static void addUnique(List<ItemStack> target, ItemStack candidate) {
        for (ItemStack existing : target) {
            if (existing.isSimilar(candidate)) return;
        }
        target.add(candidate);
    }

    public int cookingCount() { return cookingRecipes.size(); }
    public int cuttingCount() { return cuttingRecipes.size(); }
    public int cardCount() { return recipeCards.size(); }
    public boolean isLoaded() { return loaded; }

    public List<RecipeCard> recipeCards(String category) {
        return recipeCards.stream()
                .filter(card -> category == null || category.equals(card.category()))
                .toList();
    }

    private RecipeCard parseBookCard(String type, String file, JsonObject root) {
        String category = switch (type) {
            case "farmersdelight:cooking" -> "cooking";
            case "farmersdelight:cutting" -> "cutting";
            case "minecraft:crafting_shaped", "minecraft:crafting_shapeless" -> "crafting";
            case "minecraft:smelting", "minecraft:smoking", "minecraft:blasting",
                    "minecraft:campfire_cooking" -> "heating";
            default -> null;
        };
        if (category == null) return null;

        String output = resultId(root.get("result"));
        if (output == null) return null;
        int count = 1;
        if (root.get("result") != null && root.get("result").isJsonObject()) {
            count = Math.max(1, number(root.getAsJsonObject("result"), "count", 1));
        }

        List<String> ingredients = new ArrayList<>();
        if (root.has("ingredients") && root.get("ingredients").isJsonArray()) {
            for (JsonElement element : root.getAsJsonArray("ingredients")) {
                List<Matcher> matchers = new ArrayList<>();
                flatten(element, matchers);
                String label = matchers.stream()
                        .map(this::localizedMatcherName).distinct()
                        .reduce((a, b) -> a + " / " + b).orElse("Неизвестный ингредиент");
                ingredients.add(label);
            }
        } else if (root.has("key") && root.get("key").isJsonObject()) {
            JsonObject key = root.getAsJsonObject("key");
            for (String symbol : key.keySet()) {
                List<Matcher> matchers = new ArrayList<>();
                flatten(key.get(symbol), matchers);
                String label = matchers.stream()
                        .map(this::localizedMatcherName).distinct()
                        .reduce((a, b) -> a + " / " + b).orElse("Неизвестный ингредиент");
                ingredients.add(label);
            }
        } else if (root.has("ingredient")) {
            List<Matcher> matchers = new ArrayList<>();
            flatten(root.get("ingredient"), matchers);
            for (Matcher matcher : matchers) ingredients.add(localizedMatcherName(matcher));
        }

        String id = file.endsWith(".json") ? file.substring(0, file.length() - 5) : file;
        return new RecipeCard(id, category, output, count, ingredients);
    }

    private void loadRussianTranslations() {
        try (InputStream input = plugin.getResource("fd/ru_ru.json")) {
            if (input == null) {
                plugin.getLogger().warning("Russian Farmer's Delight language file is missing.");
                return;
            }
            JsonElement parsed = JsonParser.parseReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) return;
            for (Map.Entry<String, JsonElement> entry : parsed.getAsJsonObject().entrySet()) {
                if (entry.getValue().isJsonPrimitive()) {
                    russianTranslations.put(entry.getKey(), entry.getValue().getAsString());
                }
            }
        } catch (Exception exception) {
            plugin.getLogger().log(Level.WARNING, "Could not load Russian Farmer's Delight translations.", exception);
        }
    }

    /** Returns an actual Russian display name for a recipe ingredient/result. */
    public String localizedName(String namespacedId) {
        if (namespacedId == null || namespacedId.isBlank()) return "Неизвестный предмет";
        String id = namespacedId.toLowerCase(Locale.ROOT);
        int separator = id.indexOf(':');
        String namespace = separator >= 0 ? id.substring(0, separator) : "minecraft";
        String path = separator >= 0 ? id.substring(separator + 1) : id;

        if (namespace.equals("farmersdelight")) {
            String translated = russianTranslations.get("item.farmersdelight." + path);
            if (translated == null) translated = russianTranslations.get("block.farmersdelight." + path);
            if (translated != null && !translated.isBlank()) return translated;
            return "Предмет Farmer's Delight";
        }
        if (namespace.equals("minecraft")) {
            return vanillaRussianName(path);
        }
        if (namespace.equals("create") && path.equals("wheat_flour")) return "Пшеничная мука";
        if (namespace.equals("silentgear") && path.equals("netherwood_log")) return "Бревно незердерева";
        if (namespace.equals("silentgear") && path.equals("stripped_netherwood_log")) return "Обтёсанное бревно незердерева";
        return "Предмет: " + path.replace('_', ' ').replace('/', ' ');
    }

    private String localizedMatcherName(Matcher matcher) {
        if (!matcher.tag()) return localizedName(matcher.value());
        return switch (matcher.value().toLowerCase(Locale.ROOT)) {
            case "forge:berries" -> "Ягоды";
            case "forge:bones" -> "Кости";
            case "forge:bread" -> "Хлеб";
            case "forge:buckets/water" -> "Ведро воды";
            case "forge:cooked_bacon" -> "Жареный бекон";
            case "forge:cooked_beef" -> "Жареная говядина";
            case "forge:cooked_chicken" -> "Жареная курица";
            case "forge:cooked_eggs" -> "Яичница";
            case "forge:cooked_fishes" -> "Приготовленная рыба";
            case "forge:cooked_fishes/salmon" -> "Жареный лосось";
            case "forge:cooked_fishes/cod" -> "Жареная треска";
            case "forge:cooked_mutton" -> "Жареная баранина";
            case "forge:cooked_pork" -> "Жареная свинина";
            case "forge:crops/beetroot" -> "Свёкла";
            case "forge:crops/cabbage" -> "Капуста";
            case "forge:crops/carrot" -> "Морковь";
            case "forge:crops/onion" -> "Лук";
            case "forge:crops/potato" -> "Картофель";
            case "forge:crops/rice" -> "Рис";
            case "forge:crops/tomato" -> "Томат";
            case "forge:crops/wheat" -> "Пшеница";
            case "forge:dough" -> "Тесто";
            case "forge:eggs" -> "Яйца";
            case "forge:ingots/iron" -> "Железный слиток";
            case "forge:milk" -> "Молоко";
            case "forge:mushrooms" -> "Грибы";
            case "forge:pasta" -> "Паста";
            case "forge:raw_beef" -> "Сырая говядина";
            case "forge:raw_chicken" -> "Сырая курица";
            case "forge:raw_fishes" -> "Сырая рыба";
            case "forge:raw_fishes/cod" -> "Сырая треска";
            case "forge:raw_fishes/salmon" -> "Сырой лосось";
            case "forge:raw_meat" -> "Сырое мясо";
            case "forge:raw_mutton" -> "Сырая баранина";
            case "forge:raw_pork" -> "Сырая свинина";
            case "forge:salad_ingredients" -> "Ингредиенты для салата";
            case "forge:vegetables" -> "Овощи";
            case "forge:tools/knives" -> "Нож";
            case "forge:shears" -> "Ножницы";
            case "farmersdelight:canvas_signs" -> "Холщовая табличка";
            case "farmersdelight:hanging_canvas_signs" -> "Подвесная холщовая табличка";
            case "minecraft:axes" -> "Топор";
            case "minecraft:hoes" -> "Мотыга";
            case "minecraft:logs" -> "Брёвна";
            case "minecraft:pickaxes" -> "Кирка";
            case "minecraft:planks" -> "Доски";
            case "minecraft:shears" -> "Ножницы";
            case "minecraft:shovels" -> "Лопата";
            default -> {
                String value = matcher.value().toLowerCase(Locale.ROOT);
                if (value.startsWith("forge:dyes/")) {
                    yield dyeRussianName(value.substring("forge:dyes/".length())) + " краситель";
                }
                yield "Ингредиент";
            }
        };
    }

    private static String dyeRussianName(String color) {
        return switch (color) {
            case "black" -> "Чёрный";
            case "blue" -> "Синий";
            case "brown" -> "Коричневый";
            case "cyan" -> "Бирюзовый";
            case "gray" -> "Серый";
            case "green" -> "Зелёный";
            case "light_blue" -> "Голубой";
            case "light_gray" -> "Светло-серый";
            case "lime" -> "Лаймовый";
            case "magenta" -> "Пурпурный";
            case "orange" -> "Оранжевый";
            case "pink" -> "Розовый";
            case "purple" -> "Фиолетовый";
            case "red" -> "Красный";
            case "white" -> "Белый";
            case "yellow" -> "Жёлтый";
            default -> "Цветной";
        };
    }

    private static String vanillaRussianName(String id) {
        String exact = switch (id) {
            case "acacia_log", "acacia_wood" -> "Акациевая древесина";
            case "allium" -> "Лук-батун";
            case "amethyst_block" -> "Аметистовый блок";
            case "amethyst_shard" -> "Осколок аметиста";
            case "apple" -> "Яблоко";
            case "azure_bluet" -> "Хьюстон";
            case "baked_potato" -> "Печёный картофель";
            case "beef" -> "Сырая говядина";
            case "beetroot" -> "Свёкла";
            case "beetroot_seeds" -> "Семена свёклы";
            case "beetroot_soup" -> "Свекольный суп";
            case "black_dye" -> "Чёрный краситель";
            case "blue_dye" -> "Синий краситель";
            case "blue_orchid" -> "Синяя орхидея";
            case "bone" -> "Кость";
            case "bone_meal" -> "Костная мука";
            case "book" -> "Книга";
            case "bowl" -> "Миска";
            case "bread" -> "Хлеб";
            case "brick" -> "Кирпич";
            case "bricks" -> "Кирпичи";
            case "brown_mushroom" -> "Коричневый гриб";
            case "bucket" -> "Ведро";
            case "cake" -> "Торт";
            case "campfire" -> "Костёр";
            case "carrot" -> "Морковь";
            case "chain" -> "Цепь";
            case "chest" -> "Сундук";
            case "chest_minecart" -> "Вагонетка с сундуком";
            case "chicken" -> "Сырая курица";
            case "clay" -> "Глина";
            case "clay_ball" -> "Комок глины";
            case "cobbled_deepslate" -> "Булыжный глубинный сланец";
            case "cobblestone" -> "Булыжник";
            case "cocoa_beans" -> "Какао-бобы";
            case "cod" -> "Сырая треска";
            case "cooked_beef" -> "Стейк";
            case "cooked_chicken" -> "Жареная курица";
            case "cooked_cod" -> "Жареная треска";
            case "cooked_mutton" -> "Жареная баранина";
            case "cooked_porkchop" -> "Жареная свинина";
            case "cooked_rabbit" -> "Жареный кролик";
            case "cooked_salmon" -> "Жареный лосось";
            case "crimson_fungus" -> "Багровый гриб";
            case "dandelion" -> "Одуванчик";
            case "diamond" -> "Алмаз";
            case "dirt" -> "Земля";
            case "dried_kelp" -> "Сушёная ламинария";
            case "egg" -> "Яйцо";
            case "flint" -> "Кремень";
            case "glass_bottle" -> "Бутылочка";
            case "glow_berries" -> "Светящиеся ягоды";
            case "glow_lichen" -> "Светящийся лишайник";
            case "gold_ingot" -> "Золотой слиток";
            case "golden_carrot" -> "Золотая морковь";
            case "gravel" -> "Гравий";
            case "green_dye" -> "Зелёный краситель";
            case "hanging_roots" -> "Свисающие корни";
            case "hay_block" -> "Сноп сена";
            case "honey_bottle" -> "Бутылочка мёда";
            case "hopper" -> "Воронка";
            case "ink_sac" -> "Чернильный мешок";
            case "iron_nugget" -> "Железный самородок";
            case "lead" -> "Поводок";
            case "leather" -> "Кожа";
            case "leather_boots" -> "Кожаные ботинки";
            case "leather_chestplate" -> "Кожаная куртка";
            case "leather_helmet" -> "Кожаный шлем";
            case "leather_horse_armor" -> "Кожаная конская броня";
            case "leather_leggings" -> "Кожаные штаны";
            case "lily_of_the_valley" -> "Ландыш";
            case "melon" -> "Арбуз";
            case "melon_slice" -> "Ломтик арбуза";
            case "milk_bucket" -> "Ведро молока";
            case "minecart" -> "Вагонетка";
            case "mud" -> "Грязь";
            case "mushroom_stew" -> "Грибной суп";
            case "mutton" -> "Сырая баранина";
            case "nether_brick" -> "Адский кирпич";
            case "nether_bricks" -> "Адские кирпичи";
            case "netherite_ingot" -> "Незеритовый слиток";
            case "netherite_upgrade_smithing_template" -> "Кузнечный шаблон незеритового улучшения";
            case "orange_dye" -> "Оранжевый краситель";
            case "oxeye_daisy" -> "Ромашка";
            case "packed_mud" -> "Утрамбованная грязь";
            case "painting" -> "Картина";
            case "paper" -> "Бумага";
            case "porkchop" -> "Сырая свинина";
            case "potato" -> "Картофель";
            case "pumpkin" -> "Тыква";
            case "pumpkin_pie" -> "Тыквенный пирог";
            case "pumpkin_seeds" -> "Семена тыквы";
            case "quartz" -> "Кварц";
            case "quartz_block" -> "Кварцевый блок";
            case "rabbit" -> "Сырой кролик";
            case "rabbit_stew" -> "Рагу из кролика";
            case "red_dye" -> "Красный краситель";
            case "red_mushroom" -> "Красный гриб";
            case "rotten_flesh" -> "Гнилая плоть";
            case "saddle" -> "Седло";
            case "salmon" -> "Сырой лосось";
            case "scaffolding" -> "Подмостки";
            case "sugar" -> "Сахар";
            case "sweet_berries" -> "Сладкие ягоды";
            case "tnt" -> "Динамит";
            case "tnt_minecart" -> "Вагонетка с динамитом";
            case "torchflower" -> "Факельник";
            case "white_dye" -> "Белый краситель";
            case "wither_rose" -> "Роза визера";
            case "wooden_shovel" -> "Деревянная лопата";
            case "yellow_dye" -> "Жёлтый краситель";
            default -> null;
        };
        if (exact != null) return exact;

        String value = id;
        boolean stripped = value.startsWith("stripped_");
        if (stripped) value = value.substring("stripped_".length());

        String[] woodTypes = {"dark_oak", "mangrove", "cherry", "acacia", "birch", "spruce",
                "jungle", "crimson", "warped", "oak", "bamboo"};
        for (String wood : woodTypes) {
            if (!value.startsWith(wood + "_")) continue;
            String adjective = switch (wood) {
                case "dark_oak" -> "из тёмного дуба";
                case "mangrove" -> "мангровые";
                case "cherry" -> "вишнёвые";
                case "acacia" -> "акациевые";
                case "birch" -> "берёзовые";
                case "spruce" -> "еловые";
                case "jungle" -> "из тропического дерева";
                case "crimson" -> "багровые";
                case "warped" -> "искажённые";
                case "bamboo" -> "бамбуковые";
                default -> "дубовые";
            };
            String suffix = value.substring(wood.length() + 1);
            if (stripped) adjective = "обтёсанные " + adjective;
            String noun = switch (suffix) {
                case "log", "stem" -> "брёвна";
                case "wood", "hyphae", "block" -> "древесина";
                case "planks" -> "доски";
                case "slab" -> "плита";
                case "stairs" -> "ступени";
                case "door" -> "дверь";
                case "trapdoor" -> "люк";
                case "button" -> "кнопка";
                case "pressure_plate" -> "нажимная плита";
                case "fence" -> "забор";
                case "fence_gate" -> "калитка";
                case "sign" -> "табличка";
                case "hanging_sign" -> "подвесная табличка";
                case "boat", "raft" -> "лодка";
                case "chest_boat", "chest_raft" -> "лодка с сундуком";
                default -> null;
            };
            if (noun != null) return adjective.substring(0, 1).toUpperCase(Locale.ROOT)
                    + adjective.substring(1) + " " + noun;
        }
        return "Предмет";
    }

    public record RecipeCard(String id, String category, String resultId,
                             int resultAmount, List<String> ingredients) {}

    private boolean matchesSlots(List<Ingredient> ingredients, Inventory inventory) {
        return allocateIngredients(ingredients, inventory) != null;
    }

    /**
     * Finds an exact assignment with backtracking. This matters when an early
     * ingredient can match both an item and a tag, while a later ingredient can
     * match only one of those choices.
     */
    private int[] allocateIngredients(List<Ingredient> ingredients, Inventory inventory) {
        int total = 0;
        for (int slot : POT_SLOTS) {
            ItemStack stack = inventory.getItem(slot);
            if (!empty(stack)) total += stack.getAmount();
        }
        if (total != ingredients.size()) return null;

        int[] used = new int[POT_SLOTS.length];
        return allocateIngredientAt(ingredients, inventory, 0, used) ? used : null;
    }

    private boolean allocateIngredientAt(List<Ingredient> ingredients, Inventory inventory,
                                         int ingredientIndex, int[] used) {
        if (ingredientIndex >= ingredients.size()) return true;
        Ingredient ingredient = ingredients.get(ingredientIndex);

        for (int slotIndex = 0; slotIndex < POT_SLOTS.length; slotIndex++) {
            ItemStack stack = inventory.getItem(POT_SLOTS[slotIndex]);
            if (empty(stack) || used[slotIndex] >= stack.getAmount()
                    || !matches(ingredient, stack)) continue;

            used[slotIndex]++;
            if (allocateIngredientAt(ingredients, inventory, ingredientIndex + 1, used)) return true;
            used[slotIndex]--;
        }
        return false;
    }

    private boolean matches(Ingredient ingredient, ItemStack stack) {
        if (empty(stack)) return false;
        for (Matcher matcher : ingredient.alternatives()) {
            if (matcher.tag() ? tagMatches(matcher.value(), stack) : itemMatches(matcher.value(), stack)) {
                return true;
            }
        }
        return false;
    }

    private boolean itemMatches(String itemId, ItemStack stack) {
        String nexoId = nexo.idFromItem(stack);
        if (itemId.startsWith("farmersdelight:")) {
            return ("fd_" + itemId.substring("farmersdelight:".length())).equalsIgnoreCase(nexoId);
        }
        if (itemId.startsWith("minecraft:")) {
            Material expected = Material.matchMaterial(itemId.substring(10).toUpperCase(Locale.ROOT));
            return expected != null && stack.getType() == expected;
        }
        return itemId.equalsIgnoreCase(nexoId);
    }

    private boolean tagMatches(String tag, ItemStack stack) {
        String id = tag.toLowerCase(Locale.ROOT);
        String nexoId = nexo.idFromItem(stack);
        Material type = stack.getType();
        return switch (id) {
            case "forge:crops/cabbage" -> isNexo(nexoId, "fd_cabbage", "fd_cabbage_leaf");
            case "forge:crops/tomato" -> isNexo(nexoId, "fd_tomato");
            case "forge:crops/onion" -> isNexo(nexoId, "fd_onion");
            case "forge:crops/rice" -> isNexo(nexoId, "fd_rice", "fd_rice_panicle");
            case "forge:crops/potato" -> type == Material.POTATO;
            case "forge:crops/carrot" -> type == Material.CARROT;
            case "forge:crops/beetroot" -> type == Material.BEETROOT;
            case "forge:crops/wheat" -> type == Material.WHEAT || type == Material.WHEAT_SEEDS;
            case "forge:raw_fishes/cod" -> type == Material.COD;
            case "forge:raw_fishes/salmon" -> type == Material.SALMON;
            case "forge:raw_fishes" -> Set.of(Material.COD, Material.SALMON,
                    Material.TROPICAL_FISH, Material.PUFFERFISH).contains(type);
            case "forge:raw_meat" -> Set.of(Material.BEEF, Material.PORKCHOP, Material.CHICKEN,
                    Material.MUTTON, Material.RABBIT).contains(type);
            case "forge:raw_beef" -> type == Material.BEEF;
            case "forge:raw_pork" -> type == Material.PORKCHOP;
            case "forge:raw_chicken" -> type == Material.CHICKEN;
            case "forge:raw_mutton" -> type == Material.MUTTON;
            case "forge:cooked_beef" -> type == Material.COOKED_BEEF;
            case "forge:cooked_pork" -> type == Material.COOKED_PORKCHOP;
            case "forge:cooked_chicken" -> type == Material.COOKED_CHICKEN;
            case "forge:cooked_mutton" -> type == Material.COOKED_MUTTON;
            case "forge:cooked_bacon" -> isNexo(nexoId, "fd_cooked_bacon");
            case "forge:cooked_fishes" -> type == Material.COOKED_COD || type == Material.COOKED_SALMON;
            case "forge:cooked_fishes/salmon" -> type == Material.COOKED_SALMON;
            case "forge:cooked_fishes/cod" -> type == Material.COOKED_COD;
            case "forge:cooked_eggs" -> isNexo(nexoId, "fd_fried_egg");
            case "forge:eggs" -> type == Material.EGG || type == Material.TURTLE_EGG;
            case "forge:bones" -> type == Material.BONE;
            case "forge:milk" -> type == Material.MILK_BUCKET || isNexo(nexoId, "fd_milk_bottle");
            case "forge:bread" -> type == Material.BREAD;
            case "forge:berries" -> type == Material.SWEET_BERRIES || type == Material.GLOW_BERRIES;
            case "forge:mushrooms" -> type == Material.BROWN_MUSHROOM || type == Material.RED_MUSHROOM;
            case "forge:ingots/iron" -> type == Material.IRON_INGOT;
            case "forge:buckets/water" -> type == Material.WATER_BUCKET;
            case "forge:dyes/black" -> type == Material.BLACK_DYE;
            case "forge:dyes/blue" -> type == Material.BLUE_DYE;
            case "forge:dyes/brown" -> type == Material.BROWN_DYE;
            case "forge:dyes/cyan" -> type == Material.CYAN_DYE;
            case "forge:dyes/gray" -> type == Material.GRAY_DYE;
            case "forge:dyes/green" -> type == Material.GREEN_DYE;
            case "forge:dyes/light_blue" -> type == Material.LIGHT_BLUE_DYE;
            case "forge:dyes/light_gray" -> type == Material.LIGHT_GRAY_DYE;
            case "forge:dyes/lime" -> type == Material.LIME_DYE;
            case "forge:dyes/magenta" -> type == Material.MAGENTA_DYE;
            case "forge:dyes/orange" -> type == Material.ORANGE_DYE;
            case "forge:dyes/pink" -> type == Material.PINK_DYE;
            case "forge:dyes/purple" -> type == Material.PURPLE_DYE;
            case "forge:dyes/red" -> type == Material.RED_DYE;
            case "forge:dyes/white" -> type == Material.WHITE_DYE;
            case "forge:dyes/yellow" -> type == Material.YELLOW_DYE;
            case "farmersdelight:canvas_signs" -> nexoId != null && nexoId.endsWith("_canvas_sign")
                    && !nexoId.endsWith("_hanging_canvas_sign");
            case "farmersdelight:hanging_canvas_signs" -> nexoId != null && nexoId.endsWith("_hanging_canvas_sign");
            case "minecraft:planks" -> type.name().endsWith("_PLANKS");
            case "minecraft:logs" -> isLogMaterial(type);
            case "minecraft:axes" -> type.name().endsWith("_AXE");
            case "minecraft:hoes" -> type.name().endsWith("_HOE");
            case "minecraft:pickaxes" -> type.name().endsWith("_PICKAXE");
            case "minecraft:shovels" -> type.name().endsWith("_SHOVEL");
            case "minecraft:shears" -> type == Material.SHEARS;
            case "forge:vegetables" -> vegetable(type, nexoId);
            case "forge:salad_ingredients" -> vegetable(type, nexoId)
                    || type == Material.SWEET_BERRIES || type == Material.GLOW_BERRIES;
            case "forge:pasta" -> isNexo(nexoId, "fd_raw_pasta");
            case "forge:dough" -> isNexo(nexoId, "fd_wheat_dough");
            default -> {
                if (id.startsWith("minecraft:")) {
                    yield itemMatches(id, stack);
                }
                List<ItemStack> expanded = expandTag(id);
                yield expanded.stream().anyMatch(candidate -> candidate.isSimilar(stack));
            }
        };
    }

    private static boolean isLogMaterial(Material type) {
        String name = type.name();
        return name.endsWith("_LOG") || name.endsWith("_WOOD")
                || name.endsWith("_STEM") || name.endsWith("_HYPHAE");
    }

    private boolean vegetable(Material type, String nexoId) {
        return Set.of(Material.CARROT, Material.POTATO, Material.BEETROOT).contains(type)
                || isNexo(nexoId, "fd_tomato", "fd_onion", "fd_cabbage", "fd_cabbage_leaf");
    }

    private static boolean isNexo(String actual, String... ids) {
        if (actual == null) return false;
        for (String id : ids) if (id.equalsIgnoreCase(actual)) return true;
        return false;
    }

    private boolean toolMatches(List<String> toolRules, ItemStack tool) {
        if (toolRules.isEmpty()) return true;
        String id = nexo.idFromItem(tool);
        String material = tool.getType().name();
        for (String rule : toolRules) {
            String value = rule.toLowerCase(Locale.ROOT);
            if ((value.equals("forge:tools/knives") || value.equals("farmersdelight:tools/knives"))
                    && id != null && id.endsWith("_knife")) return true;
            if ((value.equals("forge:shears") || value.equals("minecraft:shears"))
                    && tool.getType() == Material.SHEARS) return true;
            if (value.equals("action:knife_dig") && id != null && id.endsWith("_knife")) return true;
            if ((value.equals("action:axe_strip") || value.equals("action:axe_dig"))
                    && material.endsWith("_AXE")) return true;
            if (value.equals("action:hoe_dig") && material.endsWith("_HOE")) return true;
            if (value.equals("action:pickaxe_dig") && material.endsWith("_PICKAXE")) return true;
            if (value.equals("action:shovel_dig") && material.endsWith("_SHOVEL")) return true;
            if (value.equals("action:shears_dig") && tool.getType() == Material.SHEARS) return true;
            if (value.equals("minecraft:axes") && material.endsWith("_AXE")) return true;
            if (value.equals("minecraft:hoes") && material.endsWith("_HOE")) return true;
            if (value.equals("minecraft:pickaxes") && material.endsWith("_PICKAXE")) return true;
            if (value.equals("minecraft:shovels") && material.endsWith("_SHOVEL")) return true;
            if (value.equals("minecraft:swords") && material.endsWith("_SWORD")) return true;
        }
        return false;
    }

    private CookingRecipe parseCooking(String file, JsonObject root) {
        List<Ingredient> ingredients = new ArrayList<>();
        for (JsonElement element : array(root, "ingredients")) {
            Ingredient ingredient = parseIngredient(element);
            if (ingredient != null) ingredients.add(ingredient);
        }
        String resultId = resultId(root.get("result"));
        if (ingredients.isEmpty() || resultId == null) return null;
        JsonObject container = root.has("container") && root.get("container").isJsonObject()
                ? root.getAsJsonObject("container") : null;
        String containerId = container == null ? null : string(container, "item", null);
        int amount = 1;
        if (root.get("result").isJsonObject()) {
            JsonObject result = root.getAsJsonObject("result");
            amount = result.has("count") ? Math.max(1, result.get("count").getAsInt()) : 1;
        }
        return new CookingRecipe(file, ingredients, resultId, amount,
                Math.max(1, number(root, "cookingtime", 200)), containerId);
    }

    private CuttingRecipe parseCutting(String file, JsonObject root) {
        JsonArray inputArray = array(root, "ingredients");
        if (inputArray.isEmpty()) return null;
        Ingredient input = parseIngredient(inputArray.get(0));
        List<ItemResult> outputs = new ArrayList<>();
        for (JsonElement element : array(root, "result")) {
            String id = resultId(element);
            if (id != null) {
                int count = element.isJsonObject() && element.getAsJsonObject().has("count")
                        ? Math.max(1, element.getAsJsonObject().get("count").getAsInt()) : 1;
                outputs.add(new ItemResult(id, count));
            }
        }
        List<String> tools = new ArrayList<>();
        for (JsonElement element : array(root, "tool")) {
            if (!element.isJsonObject()) continue;
            JsonObject object = element.getAsJsonObject();
            if (object.has("tag")) tools.add(object.get("tag").getAsString());
            else if (object.has("item")) tools.add(object.get("item").getAsString());
            else if (object.has("action")) tools.add("action:" + object.get("action").getAsString());
        }
        String sound = string(root, "sound", null);
        return input == null || outputs.isEmpty() ? null
                : new CuttingRecipe(file, input, outputs, tools, sound);
    }

    private Ingredient parseIngredient(JsonElement element) {
        List<Matcher> alternatives = new ArrayList<>();
        flatten(element, alternatives);
        return alternatives.isEmpty() ? null : new Ingredient(alternatives);
    }

    private void flatten(JsonElement element, List<Matcher> output) {
        if (element == null || element.isJsonNull()) return;
        if (element.isJsonArray()) {
            for (JsonElement nested : element.getAsJsonArray()) flatten(nested, output);
        } else if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            if (object.has("item")) output.add(new Matcher(object.get("item").getAsString(), false));
            else if (object.has("tag")) output.add(new Matcher(object.get("tag").getAsString(), true));
        }
    }

    private JsonObject readObject(String resource) {
        try (InputStream input = plugin.getResource(resource)) {
            if (input == null) return null;
            JsonElement parsed = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8));
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (Exception exception) {
            plugin.getLogger().log(Level.WARNING, "Could not read recipe " + resource, exception);
            return null;
        }
    }

    private static JsonArray array(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonArray() ? object.getAsJsonArray(key) : new JsonArray();
    }
    private static String resultId(JsonElement result) {
        if (result == null || result.isJsonNull()) return null;
        if (result.isJsonPrimitive()) return result.getAsString();
        if (result.isJsonObject() && result.getAsJsonObject().has("item"))
            return result.getAsJsonObject().get("item").getAsString();
        return null;
    }
    private static String string(JsonObject object, String key, String fallback) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : fallback;
    }
    private static int number(JsonObject object, String key, int fallback) {
        try { return object.has(key) ? object.get(key).getAsInt() : fallback; }
        catch (RuntimeException ignored) { return fallback; }
    }
    private static boolean empty(ItemStack stack) {
        return stack == null || stack.getType().isAir() || stack.getAmount() <= 0;
    }

    public record Matcher(String value, boolean tag) {}
    public record Ingredient(List<Matcher> alternatives) {}
    public record ItemResult(String itemId, int amount) {}
    public record CookingRecipe(String id, List<Ingredient> ingredients, String resultId,
                                int resultAmount, int cookingTimeTicks, String containerId) {}
    public record CuttingRecipe(String id, Ingredient input, List<ItemResult> results,
                                List<String> toolRules, String sound) {}
}