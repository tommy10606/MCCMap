package org.dynmap.storage.filetree;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.dynmap.*;
import org.dynmap.storage.*;
import org.dynmap.utils.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class StorageMaintenanceTest {
    @TempDir Path root;
    DynmapCore core;FileTreeMapStorage storage;DynmapWorld world;MapType map;Path tiles;
    @BeforeEach void setup() throws Exception {
        core=new DynmapCore();core.configuration=new ConfigurationNode();core.setDataFolder(root.toFile());
        tiles=Files.createDirectories(root.resolve("tiles"));var field=DynmapCore.class.getDeclaredField("tilesDirectory");field.setAccessible(true);field.set(core,tiles.toFile());
        storage=new FileTreeMapStorage();assertTrue(storage.init(core));
        world=mock(DynmapWorld.class,withSettings().useConstructor("world",320,63,-64).defaultAnswer(CALLS_REAL_METHODS));
        doNothing().when(world).enqueueZoomOutUpdate(any());
        map=mock(MapType.class);when(map.getName()).thenReturn("flat");when(map.getPrefix()).thenReturn("flat_r0123456789abcdef");
        when(map.getImageFormat()).thenReturn(MapType.ImageFormat.FORMAT_PNG);when(map.getVariants()).thenReturn(new MapType.ImageVariant[]{MapType.ImageVariant.STANDARD});
        world.maps.add(map);
    }
    byte[] png(int color)throws Exception {
        var image=new BufferedImage(128,128,BufferedImage.TYPE_INT_ARGB);image.setRGB(31,79,color);
        var bytes=new ByteArrayOutputStream();var writer=ImageIO.getImageWritersByFormatName("png").next();
        try(var output=new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(output);var params=writer.getDefaultWriteParam();params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);params.setCompressionQuality(1);
            writer.write(null,new IIOImage(image,null,null),params);output.flush();
        }finally{writer.dispose();}
        return bytes.toByteArray();
    }
    @Test void conversionPreservesCoordinatesHashAgeAndZoomScanAcrossRestartAndNewRendersReplaceTheCompressedFile()throws Exception {
        var tile=storage.getTile(world,map,-3,7,0,MapType.ImageVariant.STANDARD);
        var input=new BufferOutputStream();var png=png(0x7f123456);input.write(png);
        assertTrue(tile.write(12345,input,1234567));String uri=tile.getURI();
        var pngPath=tiles.resolve("world/"+map.getPrefix()+"/-1_0/-3_7.png");var scope=new FileTreeMapStorage.MaintenanceRoot(map.getPrefix(),false);
        var result=storage.maintainFile(world,scope,pngPath,true);assertEquals(1,result.converted());assertTrue(result.bytes()>0);
        assertFalse(Files.exists(pngPath));assertTrue(Files.exists(Path.of(pngPath+".webp")));
        assertTrue(tile.exists());assertTrue(tile.matchesHashCode(12345));assertEquals(1234567,tile.getLastModified());assertEquals(uri,tile.getURI());
        assertEquals(MapType.ImageEncoding.WEBP,tile.read().format);
        assertEquals(0x7f123456,ImageIOManager.imageIODecode(tile.read()).getRGB(31,79));
        storage=new FileTreeMapStorage();assertTrue(storage.init(core));
        var found=new ArrayList<MapStorageTile>();var cursor=new TileScanCursor();
        while(!storage.scanTiles(world,map,cursor,1,found::add))cursor=new TileScanCursor(cursor.save());
        assertEquals(1,found.size());assertEquals(-3,found.get(0).x);assertEquals(7,found.get(0).y);
        tile=storage.getTile(world,uri);assertNotNull(tile);assertTrue(tile.exists());
        core.configuration.put("tile-storage-format","webp-lossless");
        assertTrue(tile.write(54321,input,7654321));assertFalse(Files.exists(pngPath));assertTrue(Files.exists(Path.of(pngPath+".webp")));
        assertEquals(MapType.ImageEncoding.WEBP,tile.read().format);assertTrue(tile.matchesHashCode(54321));assertEquals(7654321,tile.getLastModified());
    }
    @Test void unknownDestinationOrReadLocksRetainOriginalAndCorruptInputNeverGetsRemoved()throws Exception {
        var folder=Files.createDirectories(tiles.resolve("world/"+map.getPrefix()+"/0_0"));var path=folder.resolve("0_0.png");Files.write(path,png(0xff987654));
        Files.writeString(Path.of(path+".webp"),"unrelated");var scope=new FileTreeMapStorage.MaintenanceRoot(map.getPrefix(),false);
        assertEquals(0,storage.maintainFile(world,scope,path,true).converted());assertTrue(Files.exists(path));
        Files.delete(Path.of(path+".webp"));var tile=storage.getTile(world,map,0,0,0,MapType.ImageVariant.STANDARD);
        assertTrue(tile.getReadLock(1));try{assertEquals(0,storage.maintainFile(world,scope,path,true).converted());}finally{tile.releaseReadLock();}
        Files.writeString(path,"invalid png");assertThrows(IOException.class,()->storage.maintainFile(world,scope,path,true));assertEquals("invalid png",Files.readString(path));
    }
    @Test void disabledSurfaceRemovesOldLayoutsButPreservesFlatAndSharedPreviews() throws Exception {
        doReturn(List.of("t","ct")).when(world).getDisabledViewPrefixes();
        var shared = "t_r1111111111111111";
        when(map.getTilePreviewSources()).thenReturn(List.of(new MapType.TilePreviewSource(shared,0,MapType.ImageEncoding.PNG)));
        for (var prefix : List.of("t", "t_r2222222222222222_day", "ct", shared, map.getPrefix(), "other")) {
            var bucket = Files.createDirectories(tiles.resolve("world").resolve(prefix).resolve("-1_0"));
            var file = Files.writeString(bucket.resolve("z_-2_0.png.webp"),"tile");
            boolean retired = Set.of("t","t_r2222222222222222_day","ct").contains(prefix);
            var scope = new FileTreeMapStorage.MaintenanceRoot(prefix,true);
            assertEquals(retired, storage.maintenanceRoots(world).contains(scope));
            assertEquals(retired ? 1 : 0, storage.maintainFile(world,scope,file,false).deleted());
            assertEquals(!retired, Files.exists(file));
        }
    }

    @Test void caveCleanupRemovesOnlyRecognizedTilesAndKeepsAssetsLinksAndActivePreviewLayouts()throws Exception {
        var folder=Files.createDirectories(tiles.resolve("world/ct_r1111111111111111/0_0"));var cave=folder.resolve("0_0.png");Files.writeString(cave,"old cave");
        var scope=new FileTreeMapStorage.MaintenanceRoot("ct_r1111111111111111",true);
        assertTrue(storage.maintenanceRoots(world).contains(scope));assertEquals(1,storage.maintainFile(world,scope,cave,false).deleted());
        assertFalse(Files.exists(folder));assertTrue(storage.pruneMaintenanceDirectory(world,scope,folder.getParent()));
        folder=Files.createDirectories(tiles.resolve("world/ct/0_0"));cave=folder.resolve("0_0.png");Files.writeString(cave,"preview");
        when(map.getTilePreviewSources()).thenReturn(List.of(new MapType.TilePreviewSource("ct",0,MapType.ImageEncoding.PNG)));
        assertEquals(0,storage.maintainFile(world,new FileTreeMapStorage.MaintenanceRoot("ct",true),cave,false).deleted());assertTrue(Files.exists(cave));
        var unknown=folder.resolve("notes.txt");Files.writeString(unknown,"keep");assertEquals(0,storage.maintainFile(world,new FileTreeMapStorage.MaintenanceRoot("ct",true),unknown,false).deleted());
        var outside=Files.writeString(root.resolve("outside.png"),"keep");var linked=folder.resolve("1_0.png");Files.createSymbolicLink(linked,outside);
        assertEquals(0,storage.maintainFile(world,new FileTreeMapStorage.MaintenanceRoot("ct",true),linked,false).deleted());assertEquals("keep",Files.readString(outside));
    }
    @Test void oldGeneratedTemporaryFilesAndEmptyBucketsAreRemovedButFreshAndUnknownFilesRemain()throws Exception {
        var folder=Files.createDirectories(tiles.resolve("world/"+map.getPrefix()+"/0_0"));var scope=new FileTreeMapStorage.MaintenanceRoot(map.getPrefix(),false);
        var old=Files.writeString(folder.resolve("0_0.png.new"),"abandoned");Files.setLastModifiedTime(old,FileTime.fromMillis(1));
        var fresh=Files.writeString(folder.resolve("1_0.png.new"),"writing");
        assertEquals(1,storage.maintainFile(world,scope,old,false).deleted());assertEquals(0,storage.maintainFile(world,scope,fresh,false).deleted());
        assertTrue(Files.exists(fresh));Files.delete(fresh);assertTrue(storage.pruneMaintenanceDirectory(world,scope,folder));
        var unknown=Files.createDirectories(tiles.resolve("world/"+map.getPrefix()+"/custom"));assertFalse(storage.pruneMaintenanceDirectory(world,scope,unknown));
    }
    @Test void convertedNativeAndLegacyZoomLayersStillLineUpAtTheirOriginalPixels()throws Exception {
        var standard=MapType.ImageVariant.STANDARD;
        var oldTile=storage.getTile(world,map,0,0,1,standard);var bytes=new BufferOutputStream();bytes.write(png(0xffff0000));assertTrue(oldTile.write(1,bytes,1000));
        var oldPath=tiles.resolve("world/"+map.getPrefix()+"/0_0/z_0_0.png");
        assertEquals(1,storage.maintainFile(world,new FileTreeMapStorage.MaintenanceRoot(map.getPrefix(),false),oldPath,true).converted());
        var newer=mock(MapType.class);when(newer.getName()).thenReturn("surface");when(newer.getPrefix()).thenReturn("surface_new");
        when(newer.getImageFormat()).thenReturn(MapType.ImageFormat.FORMAT_PNG);when(newer.getVariants()).thenReturn(new MapType.ImageVariant[]{standard});
        String oldPrefix=map.getPrefix();
        when(newer.getTilePreviewSources()).thenReturn(List.of(new MapType.TilePreviewSource(oldPrefix,0,MapType.ImageEncoding.PNG)));world.maps.add(newer);
        core.configuration.put("tile-storage-format","webp-lossless");
        var image=new BufferedImage(128,128,BufferedImage.TYPE_INT_ARGB);image.setRGB(10,20,0xff0000ff);var encoded=new ByteArrayOutputStream();ImageIO.write(image,"png",encoded);
        var nativeTile=storage.getTile(world,newer,0,0,1,standard);bytes=new BufferOutputStream();bytes.write(encoded.toByteArray());assertTrue(nativeTile.write(2,bytes,2000));
        var tileRead=nativeTile.readForDisplay();assertEquals(MapType.ImageEncoding.WEBP,tileRead.format);
        var display=ImageIOManager.imageIODecode(tileRead);
        assertEquals(0xffff0000,display.getRGB(31,79));assertEquals(0xff0000ff,display.getRGB(10,20));
        assertEquals("surface_new/0_0/z_0_0.png",nativeTile.getURI());
    }

    @Test void jpegPreviewsBecomeWebpWithoutLosingTheOriginalDecodedPixelsOrChangingTheGrid()throws Exception {
        var folder=Files.createDirectories(tiles.resolve("world/"+map.getPrefix()+"/0_0"));var path=folder.resolve("2_3.jpg");
        var image=new BufferedImage(128,128,BufferedImage.TYPE_INT_RGB);image.setRGB(31,79,0xffabcdef);ImageIO.write(image,"jpg",path.toFile());
        var original=ImageIO.read(path.toFile());when(map.isReadOnly()).thenReturn(true);
        var rootScope=new FileTreeMapStorage.MaintenanceRoot(map.getPrefix(),false);
        assertTrue(storage.maintenanceConversionRoot(world,rootScope));
        assertEquals(1,storage.maintainFile(world,rootScope,path,true).converted());
        assertFalse(Files.exists(path));var decoded=WebpCodec.decode(Files.readAllBytes(Path.of(path+".webp")),null);
        for(int y=0;y<128;y++)for(int x=0;x<128;x++)assertEquals(original.getRGB(x,y),decoded.getRGB(x,y));
        var layer=LegacyTilePreview.render(2,3,0,0,source->{try{return Files.readAllBytes(Path.of(path+".webp"));}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}});
        assertEquals(original.getRGB(31,79),layer.getRGB(31,79));
    }
    @Test void cleanupRemovesOnlyUnusedKnownHashFilesAndNeverTraversesAnotherDirectory()throws Exception {
        var folder=Files.createDirectories(tiles.resolve("world"));var hashes=new FileTreeMapStorage.MaintenanceRoot("",true,true);
        var cave=Files.writeString(folder.resolve("ct_r1111111111111111_0_0.hash"),"unused");
        var active=Files.writeString(folder.resolve(map.getPrefix()+"_0_0.hash"),"active");
        var unknown=Files.writeString(folder.resolve("unknown_0_0.hash"),"unknown");
        assertEquals(1,storage.maintainFile(world,hashes,cave,false).deleted());
        assertEquals(0,storage.maintainFile(world,hashes,active,false).deleted());assertEquals(0,storage.maintainFile(world,hashes,unknown,false).deleted());
        when(map.getTilePreviewSources()).thenReturn(List.of(new MapType.TilePreviewSource("old_flat",0,MapType.ImageEncoding.PNG)));
        var legacy=Files.writeString(folder.resolve("old_flat_-2_3.hash"),"unused");assertEquals(1,storage.maintainFile(world,hashes,legacy,false).deleted());
        var nested=Files.createDirectories(folder.resolve("nested")).resolve("ct_0_0.hash");Files.writeString(nested,"keep");
        var cursor=new ScanCursor();Path found;while((found=cursor.next(folder,false,false))!=null){assertNotEquals(nested,found);cursor.acknowledge();cursor=new ScanCursor(cursor.save());}
        assertTrue(Files.exists(nested));assertTrue(Files.exists(active));assertTrue(Files.exists(unknown));
    }

    @Test void publicLegacyUrlsServeTheSameWebpFormatAsFreshAndConvertedTiles()throws Exception {
        core.configuration.put("tile-storage-format","webp-lossless");
        var tile=storage.getTile(world,map,0,0,0,MapType.ImageVariant.STANDARD);var bytes=new BufferOutputStream();bytes.write(png(0x7fabcdef));
        assertTrue(tile.write(998,bytes,1234));
        core.mapManager=mock(MapManager.class);when(core.mapManager.getWorld("world")).thenReturn(world);doReturn(storage).when(world).getMapStorage();
        var handler=new org.dynmap.servlet.MapStorageResourceHandler();handler.setCore(core);
        var request=mock(javax.servlet.http.HttpServletRequest.class);when(request.getPathInfo()).thenReturn("/world/"+tile.getURI());
        when(request.getHeader("If-None-Match")).thenReturn("\"998\"");
        var response=mock(javax.servlet.http.HttpServletResponse.class);var body=new ByteArrayOutputStream();
        when(response.getOutputStream()).thenReturn(new javax.servlet.ServletOutputStream(){public void write(int b){body.write(b);}public boolean isReady(){return true;}public void setWriteListener(javax.servlet.WriteListener listener){}});
        handler.handle("/world/"+tile.getURI(),mock(org.eclipse.jetty.ee8.nested.Request.class),request,response);
        verify(response).setContentType("image/webp");
        var etag=org.mockito.ArgumentCaptor.forClass(String.class);verify(response).setHeader(eq("ETag"),etag.capture());
        assertTrue(etag.getValue().contains("-webp-"));assertNotEquals("\"998\"",etag.getValue());
        assertEquals('R',body.toByteArray()[0]);assertEquals('W',body.toByteArray()[8]);
        assertEquals(0x7fabcdef,WebpCodec.decode(body.toByteArray(),null).getRGB(31,79));
    }

}
