package com.horizonmc.farmersdelight.integration;

import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Optional CraftEngine bridge.
 *
 * Only CraftEngine's documented Bukkit API is reflected here. This keeps the
 * plugin loadable when CraftEngine is absent and avoids binding to internal
 * CraftEngine classes that may change between releases.
 */
public final class CraftEngineBridge {
    private static final String API_CLASS =
            "net.momirealms.craftengine.bukkit.api.CraftEngineItems";
    private static final String RELOAD_EVENT =
            "net.momirealms.craftengine.bukkit.api.event.CraftEngineReloadEvent";

    private final Plugin plugin;
    private final Listener listener = new Listener() {};
    private final AtomicBoolean readyCallbackFired = new AtomicBoolean(false);
    private boolean available;
    private Method byId;
    private Method getCustomItemId;
    private Method loadedItems;

    public CraftEngineBridge(Plugin plugin) {
        this.plugin = plugin;
        if (Bukkit.getPluginManager().getPlugin("CraftEngine") == null
                || !Bukkit.getPluginManager().isPluginEnabled("CraftEngine")) {
            plugin.getLogger().info("CraftEngine not found; the plugin will use its fallback item provider.");
            return;
        }

        try {
            Class<?> api = Class.forName(API_CLASS);
            byId = api.getMethod("byId", String.class);
            getCustomItemId = api.getMethod("getCustomItemId", ItemStack.class);
            loadedItems = api.getMethod("loadedItems");
            available = true;
            plugin.getLogger().info("CraftEngine API detected. Custom items and standard recipes will use CraftEngine.");
        } catch (ReflectiveOperationException | LinkageError exception) {
            available = false;
            plugin.getLogger().log(Level.WARNING,
                    "CraftEngine is installed but its public item API is unavailable. Using fallback integration.",
                    exception);
        }
    }

    public boolean isAvailable() {
        return available;
    }

    public ItemStack createItem(String id) {
        if (!available || id == null || id.isBlank()) return null;
        String normalized = id.contains(":") ? id : "farmersdelight:" + id;
        try {
            Object definition = byId.invoke(null, normalized);
            if (definition == null) return null;
            Object built = definition.getClass().getMethod("buildBukkitItem").invoke(definition);
            return built instanceof ItemStack stack ? stack : null;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            plugin.getLogger().log(Level.FINE, "CraftEngine item is not available yet: " + normalized, exception);
            return null;
        }
    }

    public String idFromItem(ItemStack item) {
        if (!available || item == null || item.getType().isAir()) return null;
        try {
            Object id = getCustomItemId.invoke(null, item);
            return id == null ? null : id.toString();
        } catch (ReflectiveOperationException | RuntimeException exception) {
            plugin.getLogger().log(Level.FINE, "Could not read CraftEngine item identity.", exception);
            return null;
        }
    }

    public boolean areItemsReady() {
        if (!available) return false;
        try {
            Object result = loadedItems.invoke(null);
            return result instanceof Map<?, ?> map && !map.isEmpty();
        } catch (ReflectiveOperationException | RuntimeException exception) {
            return false;
        }
    }

    /**
     * Wait for CraftEngine's completed reload event before touching its
     * custom-item registry. This is required on a clean first installation.
     */
    public void registerItemsReadyListener(Runnable callback, boolean waitForReloadEvent) {
        if (!available) return;

        Runnable once = () -> {
            if (plugin.isEnabled() && readyCallbackFired.compareAndSet(false, true)) {
                callback.run();
            }
        };

        try {
            Class<?> raw = Class.forName(RELOAD_EVENT);
            if (!Event.class.isAssignableFrom(raw)) {
                throw new IllegalStateException(RELOAD_EVENT + " is not a Bukkit event");
            }
            @SuppressWarnings("unchecked")
            Class<? extends Event> eventType = (Class<? extends Event>) raw;
            EventExecutor executor = (ignored, event) ->
                    Bukkit.getScheduler().runTask(plugin, once);
            Bukkit.getPluginManager().registerEvent(
                    eventType, listener, EventPriority.MONITOR, executor, plugin, true);
        } catch (ReflectiveOperationException | IllegalArgumentException exception) {
            plugin.getLogger().log(Level.SEVERE,
                    "Could not register CraftEngineReloadEvent. CraftEngine custom items cannot be initialized safely.",
                    exception);
            return;
        }

        if (!waitForReloadEvent && areItemsReady()) {
            Bukkit.getScheduler().runTask(plugin, once);
        }
    }

    public void unregisterListeners() {
        HandlerList.unregisterAll(listener);
    }
}
