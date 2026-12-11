package org.dynmap;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.dynmap.storage.filetree.FileTreeMapStorage;
import org.dynmap.utils.ScanCursor;
import org.dynmap.utils.WebpCodec;

/** One low-duty worker for generated tile compression and recognized retired files/folders. */
final class MapStorageMaintenance implements AutoCloseable {
    private record Scope(DynmapWorld world,FileTreeMapStorage storage,FileTreeMapStorage.MaintenanceRoot root) {
        String key(){return world.getName()+":"+root.prefix()+":"+root.retired()+":"+root.hashes();}
    }
    private final DynmapCore core;
    private final MapManager manager;
    private final ProgressCheckpoint checkpoint;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(task->{var t=new Thread(task,"MCCMap storage maintenance");t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY);return t;});
    private ScanCursor cursor=new ScanCursor();
    private int scope;
    private List<Scope> cachedScopes=List.of();
    private long scopeRefreshAt;
    private final long startupAt;
    private String layout="";
    private volatile String state="starting",codecStatus="bundled (not checked yet)";
    private volatile long nextRun,nextSave,examined,converted,deleted,reclaimed,folders,failed;
    private volatile boolean closed;
    private boolean warned,codecWarned;
    MapStorageMaintenance(DynmapCore core,MapManager manager){this(core,manager,true);}
    MapStorageMaintenance(DynmapCore core,MapManager manager,boolean schedule) {
        this.core=core;this.manager=manager;checkpoint=ProgressCheckpoint.optional(core,"map-storage-maintenance");
        nextRun=System.currentTimeMillis()+Math.max(0,core.configuration.getInteger("storage-maintenance/startup-delay-seconds",60))*1000L;
        startupAt = nextRun;
        if(checkpoint!=null)try {
            var n=checkpoint.read();if(n!=null) {
                layout=n.getString("layout","");scope=n.getInteger("scope",0);if(scope<0||scope>100000)throw new IOException("Invalid maintenance scope");
                var saved=n.getNode("cursor");if(saved!=null)cursor=new ScanCursor(saved);
                examined=counter(n,"examined");converted=counter(n,"converted");deleted=counter(n,"deleted");reclaimed=Long.parseLong(n.getString("reclaimed","0"));folders=counter(n,"folders");failed=counter(n,"failed");
                nextRun=Math.max(nextRun,counter(n,"next-run"));
            }
        }catch(IOException|RuntimeException invalid){layout="";scope=0;cursor=new ScanCursor();Log.warning("Storage maintenance checkpoint invalid; restarting its safe scan");}
        if(schedule)worker.scheduleWithFixedDelay(this::tick,1,10,TimeUnit.MILLISECONDS);
    }
    private static long counter(ConfigurationNode node,String key){return Math.max(0,Long.parseLong(node.getString(key,"0")));}
    private List<Scope> scopes()throws IOException {
        var result=new ArrayList<Scope>();
        for(var world:manager.getWorlds())if(world.isLoaded()&&world.getMapStorage() instanceof FileTreeMapStorage storage)
            for(var root:storage.maintenanceRoots(world))if(!root.retired()||core.configuration.getBoolean("storage-maintenance/cleanup-disabled-views",core.configuration.getBoolean("storage-maintenance/cleanup-caves",true)))result.add(new Scope(world,storage,root));
        result.sort(Comparator.comparing((Scope s)->s.root.retired()).reversed().thenComparing(Scope::key));return result;
    }
    // Drain any in-flight batch before a world is reconfigured and discard its cached scopes.
    synchronized void viewsChanged() {
        scopeRefreshAt = 0;
        nextRun = startupAt;
    }

    synchronized void tick() {
        if(closed)return;
        if(!core.configuration.getBoolean("storage-maintenance/enabled",true)){passActive=false;state="disabled";return;}
        if(System.currentTimeMillis()<nextRun)return;
        String pause=manager.legacyCleanupPauseReason();if(pause!=null){passActive=false;state="paused: "+pause;return;}
        long started=System.nanoTime();boolean encoded=false,worked=false;
        try {
            if(System.currentTimeMillis()>=scopeRefreshAt){cachedScopes=scopes();scopeRefreshAt=System.currentTimeMillis()+60000;}
            var scopes=cachedScopes;String current=scopes.stream().map(Scope::key).reduce("",(a,b)->a+"\n"+b);
            if(!current.equals(layout)){layout=current;scope=0;cursor=new ScanCursor();}
            if(scope>=scopes.size()) {
                scope=0;cursor=new ScanCursor();nextRun=System.currentTimeMillis()+TimeUnit.HOURS.toMillis(Math.max(1,core.configuration.getInteger("storage-maintenance/scan-interval-hours",24)));
                passActive=false;state="idle; pass complete";scopeRefreshAt=0;save();var usage=core.getStorageUsage();if(usage!=null)usage.requestScan();return;
            }
            var selected=scopes.get(scope);
            if(!selected.world.isLoaded()||!manager.getWorlds().contains(selected.world)){scopeRefreshAt=0;return;}
            boolean compress=core.configuration.getString("tile-storage-format","configured").equals("webp-lossless")&&core.configuration.getBoolean("storage-maintenance/convert-to-webp",true)&&selected.storage.maintenanceConversionRoot(selected.world,selected.root);
            if(compress)codecStatus=WebpCodec.available()?"bundled":"unavailable";
            if(compress&&!WebpCodec.available()) {compress=false;if(!codecWarned){codecWarned=true;Log.warning("Bundled WebP codec unavailable on this platform; PNG files retained, disabled view cleanup remains enabled");}}
            if(compress&&core.getStorageUsage()!=null&&core.getStorageUsage().pauseReason()!=null){passActive=false;state="conversion waiting for storage headroom";nextRun=System.currentTimeMillis()+60000;return;}
            passActive=true;
            state=(selected.root.hashes()?"removing unused tile hashes: ":selected.root.retired()?"removing disabled view tiles: ":"checking/compressing: ")+selected.world.getName()+":"+selected.root.prefix();
            var base=selected.storage.maintenancePath(selected.world,selected.root);
            for(int work=0;work<64&&System.nanoTime()-started<TimeUnit.MILLISECONDS.toNanos(25);work++) {
                var path=cursor.next(base,!selected.root.hashes(),!selected.root.hashes());
                if(path==null){if(selected.storage.pruneMaintenanceDirectory(selected.world,selected.root,base))folders++;scope++;cursor=new ScanCursor();break;}
                try {
                    worked=true;examined++;
                    if(Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)) {if(selected.storage.pruneMaintenanceDirectory(selected.world,selected.root,path))folders++;}
                    else {
                        encoded=compress&&(path.getFileName().toString().endsWith(".png")||path.getFileName().toString().endsWith(".jpg"));
                        var result=selected.storage.maintainFile(selected.world,selected.root,path,compress);
                        if(result.retry())break;
                        converted+=result.converted();deleted+=result.deleted();reclaimed+=result.bytes();folders+=result.folders();
                    }
                }catch(WebpCodec.BusyException busy){break;}
                catch(java.nio.file.NoSuchFileException removed){}
                catch(IOException|RuntimeException invalid){failed++;if(!warned){warned=true;Log.warning("Storage maintenance retained a file after a validation or I/O failure; counters are available in stats");}}
                cursor.acknowledge();if(encoded)break;
            }
            if(System.currentTimeMillis()>=nextSave)save();
        }catch(java.io.InterruptedIOException stopped){Thread.currentThread().interrupt();}
        catch(IOException|RuntimeException failure){failed++;passActive=false;state="waiting after I/O error";nextRun=System.currentTimeMillis()+60000;if(!warned){warned=true;Log.warning("Storage maintenance paused after an I/O error; original tiles retained");}}
        finally {
            if(worked){int duty=Math.max(1,Math.min(100,core.configuration.getInteger(manager.storageMaintenancePlayers()>0?"storage-maintenance/players-online-duty-percent":"storage-maintenance/no-players-duty-percent",manager.storageMaintenancePlayers()>0?5:25)));
                nextRun=Math.max(nextRun,System.currentTimeMillis()+TimeUnit.NANOSECONDS.toMillis((System.nanoTime()-started)*(100-duty)/duty));}
        }
    }
    private void save() {
        if(checkpoint==null)return;
        try {
            var n=new ConfigurationNode();n.put("layout",layout);n.put("scope",scope);n.put("cursor",cursor.save());n.put("next-run",nextRun);
            n.put("examined",examined);n.put("converted",converted);n.put("deleted",deleted);n.put("reclaimed",reclaimed);n.put("folders",folders);n.put("failed",failed);checkpoint.write(n);
            nextSave=System.currentTimeMillis()+checkpoint.intervalMillis();
        }catch(IOException failure){nextSave=System.currentTimeMillis()+60000;if(!warned){warned=true;Log.warning("Storage maintenance checkpoint could not be saved; recent work may safely replay");}}
    }
    private volatile boolean passActive;
    boolean hasWork() { return passActive; }
    String describe(){return "Storage maintenance: "+state+"; WebP="+codecStatus+"; converted="+converted+", removed="+deleted+", empty folders="+folders+", net reclaimed="+(reclaimed<0?"-":"")+StorageUsageMonitor.bytes(Math.abs(reclaimed))+", retained/errors="+failed;}
    @Override public void close(){closed=true;worker.shutdownNow();try{worker.awaitTermination(20,TimeUnit.SECONDS);}catch(InterruptedException stopped){Thread.currentThread().interrupt();}synchronized(this){save();}}
}
