package org.dynmap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.lang.reflect.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class CaveMapSettingsTest {
    @Test void removesCaveViewsFromExistingWorldsWithoutChangingSurvivingSettings() {
        var flat = new LinkedHashMap<String,Object>(Map.of("name","flat","shader","stdtexture","perspective","iso_S_90_medres","prefix","flat"));
        var surface = new LinkedHashMap<String,Object>(Map.of("name","surface","shader","stdtexture","perspective","iso_SE_30_hires","prefix","t"));
        var world = new ConfigurationNode(); world.put("maps",List.of(flat,surface,Map.of("name","cave","shader","cave","prefix","ct"),Map.of("name","underground","shader","lit-cave","prefix","underground")));
        assertTrue(CaveMapSettings.remove(world));
        assertEquals(List.of(flat,surface), world.getMapList("maps"));
        assertEquals(List.of("cave","underground"),world.getStrings("retired-cave-map-names",List.of()));
        assertFalse(CaveMapSettings.remove(world));
    }

    private DynmapWorld world() {
        var world = mock(DynmapWorld.class,withSettings().useConstructor("world",320,63,-64).defaultAnswer(CALLS_REAL_METHODS));
        for (String name:List.of("flat","surface")) {
            var map=mock(MapType.class);when(map.getName()).thenReturn(name);when(map.getPrefix()).thenReturn(name+"_r0123456789abcdef");world.maps.add(map);
        }
        world.retiredCaveMapNames=List.of("cave");
        return world;
    }

    @Test void checkpointCompatibilityAllowsOnlyRecordedCaveRemoval() {
        var world=world();
        String saved="[cave:ct_r9876543210abcdef, flat:flat_r0123456789abcdef, surface:surface_r0123456789abcdef]:-64:320";
        assertTrue(ProgressCheckpoint.compatibleLayout(world,saved));
        assertFalse(ProgressCheckpoint.compatibleLayout(world,saved.replace("flat_r0123456789abcdef","flat_r1111111111111111")));
        assertFalse(ProgressCheckpoint.compatibleLayout(world,saved.replace(":-64:320",":0:256")));
        assertFalse(ProgressCheckpoint.compatibleLayout(world,saved.replace("cave:ct_r9876543210abcdef","another:other")));
        assertTrue(ProgressCheckpoint.compatibleLayout(world,ProgressCheckpoint.layout(world)));
    }

    @Test void activeSurfaceCheckpointKeepsItsCountersAndQueueWhileRetiredCaveStageIsSkipped() throws Exception {
        var previous=MapManager.mapman;
        try {
        var world=world();var manager=mock(MapManager.class,CALLS_REAL_METHODS);
        MapManager.mapman=manager;
        manager.hdmapman=mock(org.dynmap.hdmap.HDMapManager.class,withSettings().useConstructor());
        var perspective=mock(org.dynmap.hdmap.HDPerspective.class);when(perspective.getName()).thenReturn("surface-perspective");
        manager.hdmapman.perspectives.put("surface-perspective",perspective);
        doReturn(world).when(manager).getWorld("world");
        var saved=new ConfigurationNode(); saved.put("world","world"); saved.put("mapindex",2);saved.put("map","surface");
        saved.put("count",12345);saved.put("rendertype","Full render");saved.put("renderedmaps",List.of("flat","cave","surface"));
        saved.put("full-render-order",new FullRenderOrder().save());
        saved.put("queue",List.of(new org.dynmap.hdmap.HDMapTile(world,perspective,-123,456,0,0).saveTile()));
        var type=Arrays.stream(MapManager.class.getDeclaredClasses()).filter(c->c.getSimpleName().equals("FullWorldRenderState")).findFirst().orElseThrow();
        var restore=type.getDeclaredConstructor(MapManager.class,ConfigurationNode.class);restore.setAccessible(true);
        var save=type.getDeclaredMethod("saveState");save.setAccessible(true);
        var job=restore.newInstance(manager,saved);
        var result=new ConfigurationNode((Map<String,Object>)save.invoke(job));
        assertEquals(1,result.getInteger("mapindex",-1));assertEquals(12345,result.getInteger("count",0));
        assertEquals(1,result.getNodes("queue").size());
        assertEquals("-123,456,surface-perspective,0,0",result.getNodes("queue").get(0).getString("data"));
        assertEquals(Set.of("flat","surface"),new HashSet<>(result.getStrings("renderedmaps",List.of())));
        saved.put("map","cave");saved.put("mapindex",1);
        result=new ConfigurationNode((Map<String,Object>)save.invoke(restore.newInstance(manager,saved)));
        assertEquals(-1,result.getInteger("mapindex",99));assertEquals(0,result.getInteger("count",-1));
        assertTrue(result.getNodes("queue").isEmpty());
        assertEquals(Set.of("flat","surface"),new HashSet<>(result.getStrings("renderedmaps",List.of())));
        saved.put("mapname","cave");
        assertThrows(InvocationTargetException.class,()->restore.newInstance(manager,saved));
        } finally {MapManager.mapman=previous;}
    }
}
