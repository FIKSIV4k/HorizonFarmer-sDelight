package com.horizonmc.farmersdelight.cooking;

import com.horizonmc.farmersdelight.integration.NexoBridge;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.Map;

public final class CuttingBoardHandler {
    private final Plugin plugin;
    private final NexoBridge nexo;
    private final RecipeCatalog recipes;

    public CuttingBoardHandler(Plugin plugin, NexoBridge nexo, RecipeCatalog recipes) {
        this.plugin = plugin;
        this.nexo = nexo;
        this.recipes = recipes;
    }

    public void handle(NexoBridge.FurnitureInteraction interaction) {
        Player player = interaction.player();
        ItemStack main = player.getInventory().getItemInMainHand();
        ItemStack off = player.getInventory().getItemInOffHand();

        ItemStack tool;
        ItemStack ingredient;
        boolean ingredientInOffHand;
        if (isTool(main)) {
            tool = main;
            ingredient = off;
            ingredientInOffHand = true;
        } else if (isTool(off)) {
            tool = off;
            ingredient = main;
            ingredientInOffHand = false;
        } else {
            return;
        }

        RecipeCatalog.CuttingRecipe recipe = recipes.findCuttingMatch(ingredient, tool);
        if (recipe == null) return;

        interaction.cancel();
        Location location = interaction.display().getLocation().add(0.0, 0.75, 0.0);
        if (ingredient.getAmount() > 1) ingredient.setAmount(ingredient.getAmount() - 1);
        else if (ingredientInOffHand) player.getInventory().setItemInOffHand(null);
        else player.getInventory().setItemInMainHand(null);

        for (RecipeCatalog.ItemResult result : recipe.results()) {
            ItemStack output = recipes.createItem(result.itemId(), result.amount());
            if (output == null) {
                plugin.getLogger().warning("Missing Nexo/result item for cutting recipe "
                        + recipe.id() + ": " + result.itemId());
                continue;
            }
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(output);
            overflow.values().forEach(item ->
                    player.getWorld().dropItemNaturally(player.getLocation(), item));
        }

        damageTool(player, tool, tool == off);
        if (plugin.getConfig().getBoolean("settings.cutting-visuals", true)) {
            location.getWorld().spawnParticle(Particle.CRIT, location, 12, 0.18, 0.1, 0.18, 0.08);
            location.getWorld().spawnParticle(Particle.SWEEP_ATTACK, location, 1, 0, 0, 0, 0);
            location.getWorld().spawnParticle(Particle.BLOCK, location, 5, 0.16, 0.08, 0.16,
                    Material.OAK_PLANKS.createBlockData());
        }
        if (plugin.getConfig().getBoolean("settings.cutting-sounds", true)) {
            String sound = recipe.sound();
            if (sound == null || sound.isBlank()) {
                // Original Farmer's Delight sound event: resolves to the bundled
                // knife1/knife2 variants in the installed Nexo resource pack.
                sound = "farmersdelight:block.cutting_board.knife_cut";
            }
            location.getWorld().playSound(location, sound, 0.75f, 1.0f);
        }
    }

    private boolean isTool(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        String id = nexo.idFromItem(item);
        if (id != null && id.endsWith("_knife")) return true;
        String type = item.getType().name();
        return item.getType() == Material.SHEARS || type.endsWith("_AXE")
                || type.endsWith("_HOE") || type.endsWith("_PICKAXE")
                || type.endsWith("_SHOVEL");
    }

    private void damageTool(Player player, ItemStack tool, boolean toolInOffHand) {
        if (tool.getType().getMaxDurability() <= 0) return;
        ItemMeta meta = tool.getItemMeta();
        if (!(meta instanceof Damageable damageable) || meta.isUnbreakable()) return;
        int nextDamage = damageable.getDamage() + 1;
        if (nextDamage >= tool.getType().getMaxDurability()) {
            if (toolInOffHand) player.getInventory().setItemInOffHand(null);
            else player.getInventory().setItemInMainHand(null);
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.6f, 1.0f);
            return;
        }
        damageable.setDamage(nextDamage);
        tool.setItemMeta(meta);
    }
}