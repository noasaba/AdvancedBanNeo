package me.leoko.advancedban.bukkit.integration;

import me.leoko.advancedban.Universal;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.function.Predicate;

/** Connects the optional LunaChat speech event to the Paper mute check. */
public final class LunaChatMuteListener implements Listener {
    private static final String EVENT = "com.github.ucchyocean.lc3.bukkit.event.LunaChatBukkitPlayerSpeechEvent";

    public static void register(Plugin owner) {
        Plugin lunaChat = owner.getServer().getPluginManager().getPlugin("LunaChat");
        if (lunaChat == null || !lunaChat.isEnabled()) {
            return;
        }
        try {
            Class<? extends Event> event = Class.forName(EVENT, false, lunaChat.getClass().getClassLoader())
                    .asSubclass(Event.class);
            Method getPlayer = event.getMethod("getPlayer");
            if (getPlayer.getReturnType() != Player.class || !Cancellable.class.isAssignableFrom(event)) {
                throw new IllegalArgumentException("Invalid LunaChat speech event");
            }
            owner.getServer().getPluginManager().registerEvent(event, new LunaChatMuteListener(), EventPriority.HIGHEST,
                    executor(getPlayer, player -> Universal.get().getMethods().callChat(player)), owner, true);
            owner.getLogger().info("LunaChat mute enforcement enabled for player speech.");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            owner.getLogger().warning("LunaChat speech event unavailable. Update LunaChat and AdvancedBan Neo together.");
        }
    }

    static EventExecutor executor(Method getPlayer, Predicate<Player> deny) {
        return (listener, event) -> {
            try {
                Player player = (Player) getPlayer.invoke(event);
                if (deny.test(player)) {
                    ((Cancellable) event).setCancelled(true);
                }
            } catch (ReflectiveOperationException failure) {
                throw new org.bukkit.event.EventException(failure);
            }
        };
    }
}
