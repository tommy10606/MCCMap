package org.dynmap;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.dynmap.common.DynmapCommandSender;
import org.dynmap.common.DynmapPlayer;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class MaxRenderCommandTest {
    private final MapManager manager = mock(MapManager.class);
    private final DynmapCommandSender sender = mock(DynmapCommandSender.class);
    private final DynmapCore core = new DynmapCore();

    private DynmapWorld world(String name, boolean loaded, boolean enabled, boolean readOnly) {
        var world = mock(DynmapWorld.class, withSettings().useConstructor(name, 320, 63, -64)
            .defaultAnswer(CALLS_REAL_METHODS));
        doReturn(loaded).when(world).isLoaded();
        doReturn(enabled).when(world).isEnabled();
        var map = mock(MapType.class);
        when(map.getName()).thenReturn("flat");
        when(map.getPrefix()).thenReturn("flat");
        when(map.isReadOnly()).thenReturn(readOnly);
        world.maps.add(map);
        return world;
    }

    private void run(DynmapCommandSender caller, String... args) {
        core.mapManager = manager;
        core.processCommand(caller, "mccmap", "mccmap", args);
    }

    @Test void confirmationIsSingleUseAndBoundToCallerAndEligibleWorlds() {
        var worlds = List.of(world("world",true,true,false),
            world("unloaded",false,true,false), world("disabled",true,false,false),
            world("readonly",true,true,true), world("busy",true,true,false),
            world("mining",true,true,false));
        when(manager.getWorlds()).thenReturn(worlds);
        when(manager.isRenderJobActive("busy")).thenReturn(true);
        run(sender,"maxrender","confirm");
        run(sender,"maxrender");
        run(mock(DynmapCommandSender.class),"maxrender","confirm");
        run(sender,"maxrender","confirm?");
        run(sender,"maxrender","confirm");
        run(sender,"maxrender");
        verify(manager,never()).queueMaxRender(anyString(),any());
        run(sender,"maxrender","confirm");
        run(sender,"maxrender","confirm");
        verify(manager).queueMaxRender("mining",sender);
        verify(manager).queueMaxRender("world",sender);
        verify(manager,times(2)).queueMaxRender(anyString(),any());
    }

    @Test void senderInputClearsOnlyThatSendersPendingPreview() {
        var world = world("world", true, true, false);
        when(manager.getWorlds()).thenReturn(List.of(world));
        var id = java.util.UUID.randomUUID();
        when(sender.confirmationIdentity()).thenReturn(id);
        var other = mock(DynmapCommandSender.class);
        run(sender, "maxrender");
        run(other, "maxrender");
        core.abortMaxRenderConfirmation(id);
        run(sender, "maxrender", "confirm");
        run(other, "maxrender", "confirm");
        verify(manager).queueMaxRender("world", other);
        run(sender, "maxrender");
        run(sender, "help");
        run(sender, "maxrender", "confirm");
        verify(manager, never()).queueMaxRender("world", sender);
    }

    @Test void cancellationExpiryAndChangedSelectionPreventLaunch() {
        var world = world("world",true,true,false);
        when(manager.getWorlds()).thenReturn(List.of(world));
        run(sender,"maxrender");
        run(sender,"maxrender","cancel");
        run(sender,"maxrender","confirm");
        var command = new MaxRenderCommand();
        command.execute(manager,sender,new String[]{"maxrender"},0);
        command.execute(manager,sender,new String[]{"maxrender","confirm"},TimeUnit.SECONDS.toNanos(60));
        run(sender,"maxrender");
        when(world.maps.get(0).getPrefix()).thenReturn("changed");
        run(sender,"maxrender","confirm");
        verify(manager,never()).queueMaxRender(anyString(),any());
    }

    @Test void queuedWorldWaitsForEarlierWorldAndRetainsQueueFlagInCheckpoint() throws Exception {
        var real = mock(MapManager.class, CALLS_REAL_METHODS);
        var active = MapManager.class.getDeclaredField("active_renders");
        active.setAccessible(true);
        var jobs = new java.util.HashMap<String,Object>();
        active.set(real, jobs);
        var type = Class.forName("org.dynmap.MapManager$FullWorldRenderState");
        var restore = type.getDeclaredConstructor(MapManager.class, ConfigurationNode.class);
        restore.setAccessible(true);
        for (String name : List.of("mining", "world")) {
            var world = world(name, true, true, false);
            doReturn(world).when(real).getWorld(name);
            var checkpoint = new ConfigurationNode();
            checkpoint.put("world", name);
            checkpoint.put("max-render", true);
            checkpoint.put("rendertype", "Full render");
            jobs.put(name, restore.newInstance(real, checkpoint));
        }
        Object second = jobs.get("world");
        var waiting = second.getClass().getDeclaredMethod("waitingForMaxRender");
        waiting.setAccessible(true);
        assertEquals(true, waiting.invoke(second));
        var save = second.getClass().getDeclaredMethod("saveState");
        save.setAccessible(true);
        assertEquals(true, ((java.util.Map<?,?>) save.invoke(second)).get("max-render"));
        jobs.remove("mining");
        assertEquals(false, waiting.invoke(second));
    }

    @Test void requiresFullRenderPrivilege() {
        var player = mock(DynmapPlayer.class);
        run(player,"maxrender");
        run(player,"maxrender","confirm");
        verifyNoInteractions(manager);
    }
}
