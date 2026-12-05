package org.dynmap;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.file.*;
import java.util.*;
import org.dynmap.storage.filetree.FileTreeMapStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
class MapStorageMaintenanceTest {
    @TempDir Path root;
    @Test void caveCleanupCursorAndCountersSurviveRestartAndRespectLowTpsPauses()throws Exception {
        var core=new DynmapCore();core.configuration=new ConfigurationNode();core.setDataFolder(root.toFile());
        core.configuration.put("storage-maintenance",new LinkedHashMap<>(Map.of("startup-delay-seconds",0,"convert-to-webp",false,"no-players-duty-percent",100)));
        var web=DynmapCore.class.getDeclaredField("webpath");web.setAccessible(true);web.set(core,"web");
        var tiles=DynmapCore.class.getDeclaredField("tilesDirectory");tiles.setAccessible(true);tiles.set(core,Files.createDirectories(root.resolve("tiles")).toFile());
        var manager=mock(MapManager.class);var world=mock(DynmapWorld.class,withSettings().useConstructor("world",256,64).defaultAnswer(CALLS_REAL_METHODS));when(world.isLoaded()).thenReturn(true);
        var storage=new FileTreeMapStorage();assertTrue(storage.init(core));when(world.getMapStorage()).thenReturn(storage);when(manager.getWorlds()).thenReturn(List.of(world));
        for(int x=0;x<200;x++){var path=root.resolve("tiles/world/ct/"+(x>>5)+"_0/"+x+"_0.png");Files.createDirectories(path.getParent());Files.writeString(path,"cave");}
        try(var first=new MapStorageMaintenance(core,manager,false)){first.tick();}
        try(var resumed=new MapStorageMaintenance(core,manager,false)) {
            when(manager.legacyCleanupPauseReason()).thenReturn("low TPS");resumed.tick();assertTrue(resumed.describe().contains("low TPS"));
            when(manager.legacyCleanupPauseReason()).thenReturn(null);
            for(int i=0;i<100&&!resumed.describe().contains("removed=200");i++)resumed.tick();
            assertTrue(resumed.describe().contains("removed=200"),resumed.describe());
            for(int i=0;i<10;i++)resumed.tick();
        }
        assertFalse(Files.exists(root.resolve("tiles/world/ct")));
        try(var resumed=new MapStorageMaintenance(core,manager,false)){assertTrue(resumed.describe().contains("removed=200"));}
    }
}
