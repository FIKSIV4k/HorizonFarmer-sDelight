package com.horizonmc.farmersdelight.food;

import com.horizonmc.farmersdelight.integration.NexoBridge;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Map;

/**
 * Implements the original Farmer's Delight Nourishment effect without a
 * repeating task. A persistent expiration timestamp is checked only when
 * the server emits an exhaustion event.
 */
public final class NourishmentListener implements Listener {
    private static final Map<String, Integer> DURATION_TICKS = Map.ofEntries(
            Map.entry("fd_cooked_rice", 600),
            Map.entry("fd_bone_broth", 1200),
            Map.entry("fd_bacon_and_eggs", 1200),
            Map.entry("fd_ratatouille", 1200),
            Map.entry("fd_beef_stew", 3600),
            Map.entry("fd_vegetable_soup", 3600),
            Map.entry("fd_fish_stew", 3600),
            Map.entry("fd_onion_soup", 3600),
            Map.entry("fd_chicken_soup", 3600),
            Map.entry("fd_fried_rice", 3600),
            Map.entry("fd_steak_and_potatoes", 3600),
            Map.entry("fd_pasta_with_meatballs", 3600),
            Map.entry("fd_pasta_with_mutton_chop", 3600),
            Map.entry("fd_mushroom_rice", 3600),
            Map.entry("fd_grilled_salmon", 3600),
            Map.entry("fd_pumpkin_soup", 6000),
            Map.entry("fd_baked_cod_stew", 6000),
            Map.entry("fd_noodle_soup", 6000),
            Map.entry("fd_roasted_mutton_chops", 6000),
            Map.entry("fd_vegetable_noodles", 6000),
            Map.entry("fd_squid_ink_pasta", 6000),
            Map.entry("fd_roast_chicken", 6000),
            Map.entry("fd_stuffed_pumpkin", 6000),
            Map.entry("fd_honey_glazed_ham", 6000),
            Map.entry("fd_shepherds_pie", 6000),
            Map.entry("fd_gleaming_salad", 6000)
    );

    private final Plugin plugin;
    private final NexoBridge nexo;
    private final NamespacedKey expiryKey;

    public NourishmentListener(Plugin plugin, NexoBridge nexo) {
        this.plugin = plugin;
        this.nexo = nexo;
        this.expiryKey = new NamespacedKey(plugin, "nourishment_expiry");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFoodConsumed(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        String itemId = nexo.idFromItem(event.getItem());
        Integer ticks = itemId == null ? null : DURATION_TICKS.get(itemId);

        // The original mod also grants Nourishment to these vanilla stew items.
        if (ticks == null) {
            ticks = switch (event.getItem().getType()) {
                case MUSHROOM_STEW, BEETROOT_SOUP -> 3600;
                case RABBIT_STEW -> 6000;
                default -> null;
            };
        }

        if (ticks != null) {
            long expiresAt = System.currentTimeMillis() + ticks * 50L;
            player.getPersistentDataContainer().set(expiryKey, PersistentDataType.LONG, expiresAt);
        }

        // Farmer's Delight buffs vanilla rabbit stew to 14 nutrition and 0.75
        // saturation modifier. Apply only the difference after vanilla finishes
        // consuming the item; no timer or repeating task is needed.
        if (event.getItem().getType() == Material.RABBIT_STEW) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                player.setFoodLevel(Math.min(20, player.getFoodLevel() + 4));
                player.setSaturation(Math.min(player.getFoodLevel(),
                        player.getSaturation() + 4.5f));
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExhaustion(EntityExhaustionEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Long expiresAt = player.getPersistentDataContainer().get(
                expiryKey, PersistentDataType.LONG);
        if (expiresAt == null) return;

        if (expiresAt <= System.currentTimeMillis()) {
            player.getPersistentDataContainer().remove(expiryKey);
            return;
        }

        // Match Farmer's Delight: allow exhaustion while natural regeneration
        // spends saturation to heal an injured player; otherwise block hunger loss.
        boolean naturalRegeneration = Boolean.TRUE.equals(
                player.getWorld().getGameRuleValue(GameRule.NATURAL_REGENERATION));
        boolean currentlyHealing = naturalRegeneration
                && player.getHealth() < player.getMaxHealth()
                && player.getSaturation() > 0.0f;

        if (!currentlyHealing) {
            event.setCancelled(true);
        }
    }
}