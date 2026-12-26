package com.horizonmc.farmersdelight.integration;

import org.bukkit.Bukkit;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventExecutor;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class NexoBridge {
    private static final String ITEMS_API = "com.nexomc.nexo.api.NexoItems";
    private static final String ITEMS_LOADED_EVENT = "com.nexomc.nexo.api.events.NexoItemsLoadedEvent";
    private static final String FURNITURE_INTERACT_EVENT =
            "com.nexomc.nexo.api.events.furniture.NexoFurnitureInteractEvent";

    private final Plugin plugin;
    private final Listener listener = new Listener() {};
    private Method createItem;
    private Method idFromItem;
    private boolean registered;

    public NexoBridge(Plugin plugin) {
        this.plugin = plugin;
        try {
            Class<?> api = Class.forName(ITEMS_API);
            createItem = api.getMethod("createItem", String.class);
            idFromItem = api.getMethod("idFromItem", ItemStack.class);
        } catch (ReflectiveOperationException exception) {
            plugin.getLogger().log(Level.SEVERE,
                    "Nexo API is missing or incompatible. Expected NexoItems.createItem/idFromItem.", exception);
        }
    }

    public void registerItemsLoadedListener(Runnable callback) {
        register(ITEMS_LOADED_EVENT, event ->
                Bukkit.getScheduler().runTask(plugin, callback));
        if (areItemsAlreadyLoaded()) {
            Bukkit.getScheduler().runTask(plugin, callback);
        }
    }

    public void registerFurnitureListener(Consumer<FurnitureInteraction> callback) {
        register(FURNITURE_INTERACT_EVENT, event -> {
            try {
                Class<?> type = event.getClass();
                Player player = (Player) type.getMethod("getPlayer").invoke(event);
                ItemDisplay display = (ItemDisplay) type.getMethod("getBaseEntity").invoke(event);
                ItemStack hand = (ItemStack) type.getMethod("getItemInHand").invoke(event);
                Runnable cancel = () -> {
                    try {
                        type.getMethod("setCancelled", boolean.class).invoke(event, true);
                    } catch (ReflectiveOperationException exception) {
                        plugin.getLogger().log(Level.FINE, "Could not cancel Nexo furniture interaction.", exception);
                    }
                };
                callback.accept(new FurnitureInteraction(player, display, hand, cancel));
            } catch (ReflectiveOperationException | ClassCastException exception) {
                plugin.getLogger().log(Level.WARNING, "Could not read Nexo furniture interaction.", exception);
            }
        });
    }

    public ItemStack createItem(String id) {
        if (createItem == null || id == null) {
            return null;
        }
        try {
            Object value = createItem.invoke(null, id);
            return value instanceof ItemStack item ? item : null;
        } catch (ReflectiveOperationException exception) {
            plugin.getLogger().log(Level.FINE, "Nexo could not create item " + id, exception);
            return null;
        }
    }

    public String idFromItem(ItemStack item) {
        if (idFromItem == null || item == null || item.getType().isAir()) {
            return null;
        }
        try {
            Object value = idFromItem.invoke(null, item);
            return value instanceof String id ? id : null;
        } catch (ReflectiveOperationException exception) {
            plugin.getLogger().log(Level.FINE, "Nexo could not identify an ItemStack.", exception);
            return null;
        }
    }

    public void unregisterListeners() {
        PluginManager manager = Bukkit.getPluginManager();
        manager.unregisterEvents(listener);
        registered = false;
    }

    private boolean areItemsAlreadyLoaded() {
        try {
            Class<?> api = Class.forName(ITEMS_API);
            Method itemNames = api.getMethod("itemNames");
            Object value = itemNames.invoke(null);
            return value instanceof Set<?> set && !set.isEmpty();
        } catch (ReflectiveOperationException exception) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private void register(String eventClassName, Consumer<Event> callback) {
        if (registered && eventClassName.equals(FURNITURE_INTERACT_EVENT)) {
            return;
        }
        try {
            Class<?> raw = Class.forName(eventClassName);
            if (!Event.class.isAssignableFrom(raw)) {
                throw new IllegalStateException(eventClassName + " is not a Bukkit Event");
            }
            Class<? extends Event> eventType = (Class<? extends Event>) raw;
            EventExecutor executor = (ignored, event) -> callback.accept(event);
            Bukkit.getPluginManager().registerEvent(eventType, listener, EventPriority.HIGHEST,
                    executor, plugin, true);
            if (eventClassName.equals(FURNITURE_INTERACT_EVENT)) {
                registered = true;
            }
        } catch (ReflectiveOperationException | IllegalArgumentException exception) {
            plugin.getLogger().log(Level.SEVERE,
                    "Failed to register Nexo event " + eventClassName + ". Check the installed Nexo API.", exception);
        }
    }

    public record FurnitureInteraction(Player player, ItemDisplay display, ItemStack itemInHand, Runnable cancel) {}
}