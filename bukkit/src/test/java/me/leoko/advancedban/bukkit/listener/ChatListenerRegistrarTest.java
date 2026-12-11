package me.leoko.advancedban.bukkit.listener;

import org.bukkit.event.Listener;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ChatListenerRegistrarTest {
    private static final String PAPER_EVENT = "io.papermc.paper.event.player.AsyncChatEvent";

    @Test
    void legacyBukkitLoaderRegistersOnlyLegacyListener() {
        List<Listener> registered = new ArrayList<>();
        ClassLoader noPaper = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (PAPER_EVENT.equals(name)) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }
        };

        ChatListenerRegistrar.register(manager(registered), plugin(), noPaper);

        assertEquals(1, registered.size());
        assertInstanceOf(ChatListener.class, registered.get(0));
    }

    @Test
    void modernPaperLoaderRegistersModernAndLegacyListeners() {
        List<Listener> registered = new ArrayList<>();

        ChatListenerRegistrar.register(manager(registered), plugin(), getClass().getClassLoader());

        assertEquals(2, registered.size());
        assertTrue(registered.stream().anyMatch(PaperChatListener.class::isInstance));
        assertTrue(registered.stream().anyMatch(ChatListener.class::isInstance));
    }

    @Test
    void legacyMuteGateRunsBeforeChatDispatchersAndSkipsPriorCancellations() throws Exception {
        EventHandler handler = ChatListener.class.getMethod("onChat", AsyncPlayerChatEvent.class)
                .getAnnotation(EventHandler.class);
        assertEquals(EventPriority.LOWEST, handler.priority());
        assertTrue(handler.ignoreCancelled());
    }

    @Test
    void incompleteModernPaperInstallationFailsLoudlyInsteadOfSilentlyLosingMuteEnforcement() {
        List<Listener> registered = new ArrayList<>();
        ClassLoader missingListener = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if ("me.leoko.advancedban.bukkit.listener.PaperChatListener".equals(name)) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }
        };

        assertThrows(IllegalStateException.class,
                () -> ChatListenerRegistrar.register(manager(registered), plugin(), missingListener));
    }

    private static PluginManager manager(List<Listener> registered) {
        return (PluginManager) Proxy.newProxyInstance(PluginManager.class.getClassLoader(),
                new Class<?>[]{PluginManager.class}, (proxy, method, args) -> {
                    if ("registerEvents".equals(method.getName())) {
                        registered.add((Listener) args[0]);
                    }
                    return null;
                });
    }

    private static Plugin plugin() {
        return (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> null);
    }
}
