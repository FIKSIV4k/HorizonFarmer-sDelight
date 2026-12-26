package com.horizonmc.farmersdelight.integration;

import org.bukkit.Bukkit;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.event.HandlerList;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;

/** Reflection boundary around Nexo's public 1.x API for patched server builds. */
public final class NexoBridge {
    private static final String ITEMS_API = "com.nexomc.nexo.api.NexoItems";
    private static final String FURNITURE_API = "com.nexomc.nexo.api.NexoFurniture";
    private static final String ITEMS_LOADED_EVENT = "com.nexomc.nexo.api.events.NexoItemsLoadedEvent";
    private static final String FURNITURE_INTERACT_EVENT =
            "com.nexomc.nexo.api.events.furniture.NexoFurnitureInteractEvent";

    private final Plugin plugin;
    private final Listener listener = new Listener() {};
    private final Set<String> registeredEvents = new HashSet<>();
    private final AtomicBoolean itemsReadyCallbackFired = new AtomicBoolean(false);
    private boolean apiReady;
    private Method createItem;
    private Method idFromItem;
    private Method itemNames;
    private Method furnitureMechanic;

    public NexoBridge(Plugin plugin) {
        this.plugin = plugin;
        if (Bukkit.getPluginManager().getPlugin("Nexo") == null) {
            plugin.getLogger().warning("Nexo is not installed. Starting in limited mode: custom Farmer's Delight items, models and furniture are unavailable.");
            return;
        }
        try {
            Class<?> items = Class.forName(ITEMS_API);
            createItem = items.getMethod("createItem", String.class);
            idFromItem = items.getMethod("idFromItem", ItemStack.class);
            itemNames = items.getMethod("itemNames");
            Class<?> furniture = Class.forName(FURNITURE_API);
            for (Method method : furniture.getMethods()) {
                if (method.getName().equals("furnitureMechanic")
                        && method.getParameterCount() == 1
                        && method.getParameterTypes()[0].isAssignableFrom(ItemDisplay.class)) {
                    furnitureMechanic = method;
                    break;
                }
            }
            apiReady = createItem != null && idFromItem != null;
            if (!apiReady) {
                plugin.getLogger().warning("Nexo is installed, but its item API is incompatible. Custom items will be unavailable.");
            }
        } catch (ReflectiveOperationException exception) {
            apiReady = false;
            plugin.getLogger().log(Level.WARNING,
                    "Nexo API is missing or incompatible. Starting in limited mode without custom items/furniture.",
                    exception);
        }
    }

    public boolean isAvailable() {
        return apiReady;
    }

    public void registerItemsLoadedListener(Runnable callback) {
        registerItemsLoadedListener(callback, false);
    }

    /**
     * @param waitForReloadEvent true after installing/updating our external pack
     *                           and item YAML; in that case, never treat Nexo's
     *                           old pre-install registry as ready.
     */
    public void registerItemsLoadedListener(Runnable callback, boolean waitForReloadEvent) {
        if (!apiReady) return;
        Runnable once = () -> {
            if (itemsReadyCallbackFired.compareAndSet(false, true)) {
                callback.run();
            }
        };
        register(ITEMS_LOADED_EVENT, event ->
                Bukkit.getScheduler().runTask(plugin, once));

        // Nexo may have loaded before this dependent plugin started. This is
        // safe only when our Nexo item config was already installed previously.
        if (!waitForReloadEvent && areItemsAlreadyLoaded()) {
            Bukkit.getScheduler().runTask(plugin, once);
        }
    }

    public void registerFurnitureListener(Consumer<FurnitureInteraction> callback) {
        if (!apiReady) return;
        register(FURNITURE_INTERACT_EVENT, event -> {
            try {
                Class<?> eventType = event.getClass();
                Player player = (Player) eventType.getMethod("getPlayer").invoke(event);
                ItemDisplay display = (ItemDisplay) eventType.getMethod("getBaseEntity").invoke(event);
                ItemStack hand = (ItemStack) eventType.getMethod("getItemInHand").invoke(event);
                Object mechanic = eventType.getMethod("getMechanic").invoke(event);
                String itemId = (String) mechanic.getClass().getMethod("getItemID").invoke(mechanic);
                Runnable cancel = () -> {
                    try {
                        eventType.getMethod("setCancelled", boolean.class).invoke(event, true);
                    } catch (ReflectiveOperationException exception) {
                        plugin.getLogger().log(Level.FINE, "Could not cancel Nexo furniture interaction.", exception);
                    }
                };
                callback.accept(new FurnitureInteraction(player, display, hand, itemId, cancel));
            } catch (ReflectiveOperationException | ClassCastException exception) {
                plugin.getLogger().log(Level.WARNING,
                        "Could not read the Nexo furniture interaction event. Check Nexo compatibility.", exception);
            }
        });
    }

    public ItemStack createItem(String id) {
        if (!apiReady || createItem == null || id == null) return null;
        try {
            Object value = createItem.invoke(null, id);
            return value instanceof ItemStack item ? item : null;
        } catch (ReflectiveOperationException exception) {
            plugin.getLogger().log(Level.FINE, "Nexo could not create item " + id, exception);
            return null;
        }
    }

    public String idFromItem(ItemStack item) {
        if (!apiReady || idFromItem == null || item == null || item.getType().isAir()) return null;
        try {
            Object value = idFromItem.invoke(null, item);
            return value instanceof String id ? id : null;
        } catch (ReflectiveOperationException exception) {
            plugin.getLogger().log(Level.FINE, "Nexo could not identify an ItemStack.", exception);
            return null;
        }
    }

    public String furnitureId(ItemDisplay display) {
        if (!apiReady || furnitureMechanic == null || display == null) return null;
        try {
            Object mechanic = furnitureMechanic.invoke(null, display);
            return mechanic == null ? null
                    : (String) mechanic.getClass().getMethod("getItemID").invoke(mechanic);
        } catch (ReflectiveOperationException exception) {
            plugin.getLogger().log(Level.FINE, "Could not identify Nexo furniture.", exception);
            return null;
        }
    }

    public boolean isItemsReady() {
        return areItemsAlreadyLoaded();
    }

    public void unregisterListeners() {
        HandlerList.unregisterAll(listener);
        registeredEvents.clear();
    }

    private boolean areItemsAlreadyLoaded() {
        if (!apiReady || itemNames == null) return false;
        try {
            Object value = itemNames.invoke(null);
            return value instanceof Set<?> set && !set.isEmpty();
        } catch (ReflectiveOperationException exception) {
            plugin.getLogger().log(Level.FINE, "Could not query Nexo item registry.", exception);
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private void register(String eventClassName, Consumer<Event> callback) {
        if (!registeredEvents.add(eventClassName)) return;
        try {
            Class<?> raw = Class.forName(eventClassName);
            if (!Event.class.isAssignableFrom(raw)) {
                throw new IllegalStateException(eventClassName + " is not a Bukkit Event");
            }
            Class<? extends Event> eventType = (Class<? extends Event>) raw;
            EventExecutor executor = (ignored, event) -> callback.accept(event);
            Bukkit.getPluginManager().registerEvent(eventType, listener, EventPriority.HIGHEST,
                    executor, plugin, true);
        } catch (ReflectiveOperationException | IllegalArgumentException exception) {
            registeredEvents.remove(eventClassName);
            plugin.getLogger().log(Level.SEVERE,
                    "Failed to register Nexo event " + eventClassName + ". Check the installed Nexo API.",
                    exception);
        }
    }

    public record FurnitureInteraction(Player player, ItemDisplay display, ItemStack itemInHand,
                                       String itemId, Runnable cancelAction) {
        public void cancel() { cancelAction.run(); }
    }
}