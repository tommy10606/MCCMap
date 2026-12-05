package org.dynmap;

import org.dynmap.common.DynmapCommandSender;
import org.dynmap.common.DynmapPlayer;
import org.dynmap.common.DynmapServerInterface;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class RenderCommandHelpTest {
    private final DynmapCore core = new DynmapCore();
    private final DynmapCommandSender console = mock(DynmapCommandSender.class);
    private final MapManager manager = mock(MapManager.class);

    @BeforeEach void setup() {
        core.mapManager = manager;
        var server = mock(DynmapServerInterface.class);
        when(server.getOnlinePlayers()).thenReturn(new DynmapPlayer[0]);
        core.setServer(server);
    }

    private void run(String root, String... args) {
        core.processCommand(console, root, root, args);
    }

    @Test void pauseAndResumeControlAllThreeWorkersAndSharePermission() {
        run("mccmap", "pause");
        verify(manager).setPauseFullRadiusRenders(true);
        verify(manager).setPauseUpdateRenders(true);
        verify(manager).setPauseZoomOut(true);
        run("mccmap", "resume");
        verify(manager).setPauseFullRadiusRenders(false);
        verify(manager).setPauseUpdateRenders(false);
        verify(manager).setPauseZoomOut(false);
        clearInvocations(manager);
        core.processCommand(mock(DynmapPlayer.class), "mccmap", "mccmap", new String[]{"resume"});
        verifyNoInteractions(manager);
    }

    @Test void statusTypoAndHelpLeaveManualPauseInPlace() {
        run("mccmap", "pause");
        clearInvocations(manager);
        run("mccmap", "pause", "status");
        run("mccmap", "pause", "flul");
        run("mccmap", "resume", "extra");
        run("mccmap", "pause?");
        run("mccmap", "resume", "?");
        verify(manager, never()).setPauseFullRadiusRenders(anyBoolean());
        verify(manager, never()).setPauseUpdateRenders(anyBoolean());
        verify(manager, never()).setPauseZoomOut(anyBoolean());
    }

    @Test void partialCommandsExplainMissingArgumentsAndOfferSyntax() {
        run("mccmap", "purgemap", "world");
        verify(console).sendMessage(startsWith("/mccmap purgemap <world> <map>"));
        run("mccmap", "radiusrender", "world", "0", "0");
        run("mccmapconfig", "worldset", "world");
        verify(console).sendMessage(startsWith("Available settings (field:value): enabled"));
        run("mccmapexport", "set", "x0", "4", "z0");
        verify(console, times(4)).sendMessage(startsWith("More arguments needed."));
        verifyNoInteractions(manager);
    }

    @Test void trailingHelpWorksBeforeDestructiveHandlersAndAcrossRoots() {
        run("mccmap", "purgeworld", "world?");
        run("mccmapconfig", "mapdelete", "world:flat", "?");
        run("mccmarker", "delete", "id:test", "?");
        run("mccmapexport", "purge?");
        for (String name : new String[]{"mccmap", "mccmapconfig", "mccmarker", "mccmapexport"})
            core.processCommand(console, name, name + "?", new String[0]);
        verify(console, times(4)).sendMessage(startsWith(" Valid subcommands:"));
        verify(console).sendMessage(startsWith("/mccmapexport purge <name>"));
        verifyNoInteractions(manager);
    }
}
