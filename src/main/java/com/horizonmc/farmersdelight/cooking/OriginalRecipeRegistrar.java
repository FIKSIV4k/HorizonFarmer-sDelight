package com.horizonmc.farmersdelight.cooking;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.SmokingRecipe;
import org.bukkit.inventory.BlastingRecipe;
import org.bukkit.inventory.CampfireRecipe;
import org.bukkit.plugin.Plugin;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

/**
 * Registers original vanilla-compatible Farmer's Delight recipes with the
 * Bukkit recipe manager. Nexo-backed ingredients use exact ItemStack choices.
 */
public final class OriginalRecipeRegistrar {
    private final Plugin plugin;
    private final RecipeCatalog catalog;
    private final Set<NamespacedKey> registeredKeys = new HashSet<>();

    public OriginalRecipeRegistrar(Plugin plugin, RecipeCatalog catalog) {
        this.plugin = plugin;
        this.catalog = catalog;
    }

    public int registerAll() {
        unregisterAll();
        int registered = 0;
        int skipped = 0;

        try (InputStream input = plugin.getResource("fd/recipes/index.json")) {
            if (input == null) {
                plugin.getLogger().warning("Recipe index missing; original crafting recipes were not registered.");
                return 0;
            }

            JsonArray index = JsonParser.parseReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonArray();
            for (JsonElement element : index) {
                if (!element.isJsonObject()) continue;
                JsonObject entry = element.getAsJsonObject();
                String type = string(entry, "type", "");
                if (!isServerRecipe(type)) continue;

                String resource = string(entry, "file", "");
                JsonObject data = readRecipe(resource);
                if (data == null) {
                    skipped++;
                    continue;
                }

                Recipe recipe = switch (type) {
                    case "minecraft:crafting_shaped" -> shaped(resource, data);
                    case "minecraft:crafting_shapeless" -> shapeless(resource, data);
                    case "minecraft:smelting" -> furnace(resource, data);
                    case "minecraft:smoking" -> smoking(resource, data);
                    case "minecraft:blasting" -> blasting(resource, data);
                    case "minecraft:campfire_cooking" -> campfire(resource, data);
                    default -> null;
                };

                if (recipe == null) {
                    skipped++;
                    continue;
                }

                NamespacedKey key = recipe.getKey();
                if (Bukkit.addRecipe(recipe)) {
                    registeredKeys.add(key);
                    registered++;
                } else {
                    skipped++;
                }
            }
        } catch (Exception exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not register original Farmer's Delight recipes.", exception);
        }

        plugin.getLogger().info("Original recipes registered: " + registered
                + "; skipped due to unsupported ingredients or recipe data: " + skipped + ".");
        return registered;
    }

    public void unregisterAll() {
        for (NamespacedKey key : registeredKeys) {
            Bukkit.removeRecipe(key);
        }
        registeredKeys.clear();
    }

    private Recipe shaped(String resource, JsonObject root) {
        ItemStack result = resultItem(root);
        JsonArray patternJson = array(root, "pattern");
        JsonObject keyMap = object(root, "key");
        if (result == null || patternJson.isEmpty() || keyMap == null) return null;

        String[] pattern = new String[patternJson.size()];
        for (int i = 0; i < patternJson.size(); i++) {
            pattern[i] = patternJson.get(i).getAsString();
        }

        ShapedRecipe recipe = new ShapedRecipe(key(resource), result);
        try {
            recipe.shape(pattern);
            Set<Character> needed = new HashSet<>();
            for (String line : pattern) {
                for (char symbol : line.toCharArray()) {
                    if (symbol != ' ') needed.add(symbol);
                }
            }
            for (char symbol : needed) {
                JsonElement ingredient = keyMap.get(String.valueOf(symbol));
                RecipeChoice choice = choice(ingredient);
                if (choice == null) return null;
                recipe.setIngredient(symbol, choice);
            }
            return recipe;
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().log(Level.FINE, "Invalid shaped recipe " + resource, exception);
            return null;
        }
    }

    private Recipe shapeless(String resource, JsonObject root) {
        ItemStack result = resultItem(root);
        JsonArray ingredients = array(root, "ingredients");
        if (result == null || ingredients.isEmpty() || ingredients.size() > 9) return null;

        ShapelessRecipe recipe = new ShapelessRecipe(key(resource), result);
        for (JsonElement ingredient : ingredients) {
            RecipeChoice choice = choice(ingredient);
            if (choice == null) return null;
            recipe.addIngredient(choice);
        }
        return recipe;
    }

    private Recipe furnace(String resource, JsonObject root) {
        return heatRecipe(resource, root, HeatType.FURNACE);
    }

    private Recipe smoking(String resource, JsonObject root) {
        return heatRecipe(resource, root, HeatType.SMOKER);
    }

    private Recipe blasting(String resource, JsonObject root) {
        return heatRecipe(resource, root, HeatType.BLASTING);
    }

    private Recipe campfire(String resource, JsonObject root) {
        return heatRecipe(resource, root, HeatType.CAMPFIRE);
    }

    private Recipe heatRecipe(String resource, JsonObject root, HeatType type) {
        ItemStack result = resultItem(root);
        RecipeChoice ingredient = choice(root.get("ingredient"));
        if (result == null || ingredient == null) return null;

        float experience = decimal(root, "experience", 0.0f);
        int cookingTime = Math.max(1, number(root, "cookingtime",
                type == HeatType.CAMPFIRE ? 600 : 200));
        NamespacedKey key = key(resource);

        return switch (type) {
            case FURNACE -> new FurnaceRecipe(key, result, ingredient, experience, cookingTime);
            case SMOKER -> new SmokingRecipe(key, result, ingredient, experience, cookingTime);
            case BLASTING -> new BlastingRecipe(key, result, ingredient, experience, cookingTime);
            case CAMPFIRE -> new CampfireRecipe(key, result, ingredient, experience, cookingTime);
        };
    }

    private RecipeChoice choice(JsonElement ingredient) {
        List<RecipeCatalog.Matcher> alternatives = new ArrayList<>();
        flatten(ingredient, alternatives);
        if (alternatives.isEmpty()) return null;

        List<ItemStack> choices = new ArrayList<>();
        for (RecipeCatalog.Matcher matcher : alternatives) {
            if (matcher.tag()) {
                for (ItemStack item : catalog.expandTag(matcher.value())) addUnique(choices, item);
            } else {
                ItemStack item = catalog.createItem(matcher.value(), 1);
                if (item != null) addUnique(choices, item);
            }
        }

        return choices.isEmpty() ? null : new RecipeChoice.ExactChoice(choices);
    }

    private static void flatten(JsonElement element, List<RecipeCatalog.Matcher> output) {
        if (element == null || element.isJsonNull()) return;
        if (element.isJsonArray()) {
            for (JsonElement nested : element.getAsJsonArray()) flatten(nested, output);
            return;
        }
        if (!element.isJsonObject()) return;

        JsonObject object = element.getAsJsonObject();
        if (object.has("item")) {
            output.add(new RecipeCatalog.Matcher(object.get("item").getAsString(), false));
        } else if (object.has("tag")) {
            output.add(new RecipeCatalog.Matcher(object.get("tag").getAsString(), true));
        }
    }

    private ItemStack resultItem(JsonObject root) {
        JsonElement element = root.get("result");
        if (element == null || element.isJsonNull()) return null;

        String itemId;
        int amount = 1;
        if (element.isJsonPrimitive()) {
            itemId = element.getAsString();
        } else if (element.isJsonObject()) {
            JsonObject result = element.getAsJsonObject();
            if (!result.has("item")) return null;
            itemId = result.get("item").getAsString();
            amount = Math.max(1, number(result, "count", 1));
        } else {
            return null;
        }
        return catalog.createItem(itemId, amount);
    }

    private JsonObject readRecipe(String resource) {
        if (resource.isBlank() || resource.contains("..")) return null;
        try (InputStream input = plugin.getResource(resource)) {
            if (input == null) return null;
            JsonElement parsed = JsonParser.parseReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8));
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (Exception exception) {
            plugin.getLogger().log(Level.WARNING, "Could not read recipe " + resource, exception);
            return null;
        }
    }

    private static boolean isServerRecipe(String type) {
        return type.equals("minecraft:crafting_shaped")
                || type.equals("minecraft:crafting_shapeless")
                || type.equals("minecraft:smelting")
                || type.equals("minecraft:smoking")
                || type.equals("minecraft:blasting")
                || type.equals("minecraft:campfire_cooking");
    }

    private NamespacedKey key(String resource) {
        String name = resource;
        String prefix = "fd/recipes/";
        if (name.startsWith(prefix)) name = name.substring(prefix.length());
        if (name.endsWith(".json")) name = name.substring(0, name.length() - 5);
        name = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9/._-]", "_");
        return new NamespacedKey(plugin, "original/" + name);
    }

    private static JsonArray array(JsonObject root, String key) {
        return root.has(key) && root.get(key).isJsonArray() ? root.getAsJsonArray(key) : new JsonArray();
    }

    private static JsonObject object(JsonObject root, String key) {
        return root.has(key) && root.get(key).isJsonObject() ? root.getAsJsonObject(key) : null;
    }

    private static String string(JsonObject root, String key, String fallback) {
        return root.has(key) && !root.get(key).isJsonNull() ? root.get(key).getAsString() : fallback;
    }

    private static int number(JsonObject root, String key, int fallback) {
        try {
            return root.has(key) ? root.get(key).getAsInt() : fallback;
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static float decimal(JsonObject root, String key, float fallback) {
        try {
            return root.has(key) ? root.get(key).getAsFloat() : fallback;
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static void addUnique(List<ItemStack> target, ItemStack candidate) {
        for (ItemStack existing : target) {
            if (existing.isSimilar(candidate)) return;
        }
        target.add(candidate.clone());
    }

    private enum HeatType {
        FURNACE, SMOKER, BLASTING, CAMPFIRE
    }
}