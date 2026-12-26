package com.horizonmc.farmersdelight.pack;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;

import java.util.Collection;

/**
 * One-shot fallback for sending a freshly rebuilt Nexo pack.
 * It sends once to players already online, or waits for the first join after
 * startup. No repeating task is used.
 */
public final class ResourcePackDispatchListener implements Listener {
    private final Plugin plugin;
    private boolean pending = true;
    private boolean scheduled;

    public ResourcePackDispatchListener(Plugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        scheduleDispatch();
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        scheduleDispatch();
    }

    private void scheduleDispatch() {
        if (!pending || scheduled) {
            return;
        }
        scheduled = true;
        Bukkit.getScheduler().runTaskLater(plugin, this::dispatchOnce, 40L);
    }

    private void dispatchOnce() {
        scheduled = false;
        if (!pending) {
            return;
        }

        Collection<? extends Player> players = Bukkit.getOnlinePlayers();
        if (players.isEmpty()) {
            return; // The first later join will schedule the one-shot send.
        }

        int sent = 0;
        for (Player player : players) {
            boolean accepted = Bukkit.dispatchCommand(
                    Bukkit.getConsoleSender(), "nexo pack " + player.getName());
            if (accepted) {
                sent++;
            } else {
                plugin.getLogger().warning("Could not dispatch the Nexo resource pack to "
                        + player.getName() + ". You can run /nexo pack " + player.getName() + " manually.");
            }
        }

        pending = false;
        HandlerList.unregisterAll(this);
        plugin.getLogger().info("Requested the rebuilt Nexo resource pack for "
                + sent + "/" + players.size() + " online player(s).");
    }
}