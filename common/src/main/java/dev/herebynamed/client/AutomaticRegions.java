package dev.herebynamed.client;

import dev.herebynamed.HerebyNamed;
import dev.herebynamed.auto.*;
import dev.herebynamed.domain.*;
import dev.herebynamed.platform.PlatformHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/** Client-thread sampling only; graph walks, naming, compression and cache I/O run on AutoWork. */
public final class AutomaticRegions {
    record BiomeInfo(float temperature,Set<String> tags) { }
    private record Observation(ChunkCell cell,TerrainSample sample) { }
    private record Output(int samples,boolean unlocked,int unnamed,List<RegionEdit> proposals,Set<ChunkCell> loadedCells) {
        Output(int samples,boolean unlocked,int unnamed,List<RegionEdit> proposals) { this(samples,unlocked,unnamed,proposals,Set.of()); }
    }
    private static final String DIMENSION="minecraft:overworld";
    private static final int BATCH_OBSERVATIONS_LIMIT=2048;
    private final Minecraft client;
    private final ClientRegions regions;
    private final Path configDirectory;
    private final SurfaceSource surfaceSource;
    private final Map<String,BiomeInfo> biomeInfo=new HashMap<>();
    private final ArrayDeque<RegionEdit> proposals=new ArrayDeque<>();
    private final ArrayDeque<ChunkCell> nearby=new ArrayDeque<>();
    private final List<Observation> observations=new ArrayList<>();
    private final Set<ChunkCell> sampled=new HashSet<>();
    private CompletableFuture<AutoConfig> loadingConfig;
    private AutoConfig config;
    private WorkerState worker;
    private CompletableFuture<Output> work;
    private Supplier<ChunkCell> discovery;
    private ChunkCell scanning,lastPlayer;
    private long scanWait,scanAgain,nextWork,nextCommit,lastTick,slowUntil,nearbyAgain;
    private int epoch;
    private String mapIdentity,status="正在读取自动区域设置";
    private int sampleCount,unnamed;
    private boolean unlocked,forceAnalysis;
    private boolean savingSettings;
    private boolean pendingAllowAgain;

    public AutomaticRegions() {
        this(HerebyNamedClient.REGIONS, PlatformHelper.get().configDir().resolve("hereby-named"),
                HerebyNamedClient.surfaceSource(), Minecraft.getInstance());
    }

    AutomaticRegions(ClientRegions regions, Path configDirectory, SurfaceSource surfaceSource) {
        this(regions, configDirectory, surfaceSource, null);
    }

    private AutomaticRegions(ClientRegions regions, Path configDirectory, SurfaceSource surfaceSource, Minecraft client) {
        this.regions = regions;
        this.configDirectory = configDirectory;
        this.surfaceSource = surfaceSource;
        this.client = client;
        this.loadingConfig = AutoWork.submit(() -> AutoConfig.load(configDirectory));
    }

    private void execute(Runnable action) { if (client != null) client.execute(action); else action.run(); }

    public String status() { return status; }
    public int sampleCount() { return sampleCount; }
    public int unnamedCount() { return unnamed; }
    public boolean enabled() { return config!=null && config.enabled; }
    public Path configDirectory() { return configDirectory; }
    public AutoConfig config() { return config; }
    public boolean ready() { return config!=null && loadingConfig==null && !savingSettings; }
    public AutoConfig settingsDraft() { return config.copy(); }
    public void saveSettings(AutoConfig draft,java.util.function.Consumer<String> completed) {
        if(!ready()) { completed.accept("设置正在读取或保存，请稍后重试");return; }
        try { draft.validate(); } catch(IllegalArgumentException ex) { completed.accept(ex.getMessage());return; }
        AutoConfig saved=draft.copy();savingSettings=true;
        AutoWork.submit(() -> { saved.saveAll(configDirectory);return saved; }).whenComplete((value,error) -> execute(() -> {
            savingSettings=false;
            if(error!=null) { HerebyNamed.LOG.error("Cannot save automatic settings",error);completed.accept("保存失败，设置未应用；请查看日志");return; }
            if(worker!=null && work==null && worker.dirty && !worker.samples.isEmpty()) {
                try { SurfaceCache.save(worker.path,worker.samples); } catch(Exception ignored) {}
            }
            reset();config=value;forceAnalysis=true;status="设置已保存，等待主世界地表";completed.accept("");
        }));
    }
    public void reset() {
        if(worker!=null) worker.active=false;
        epoch++;worker=null;work=null;discovery=null;scanning=lastPlayer=null;
        mapIdentity=null;observations.clear();proposals.clear();nearby.clear();biomeInfo.clear();sampled.clear();
        sampleCount=unnamed=0;unlocked=false;nextWork=nextCommit=scanAgain=0;
    }
    public void reload() {
        reset();config=null;loadingConfig=AutoWork.submit(() -> AutoConfig.load(configDirectory));status="正在重新读取设置";
    }
    public void toggle() {
        if(!ready()) return;
        AutoConfig draft=config.copy();draft.enabled=!draft.enabled;
        saveSettings(draft,message -> {
            if(!message.isEmpty()) { status=message;regions.message(message); }
            else if(!draft.enabled) status="自动创建已关闭；已有区域保留";
        });
    }
    public void reanalyze() {
        proposals.clear();forceAnalysis=true;nextWork=0;scanAgain=0;nearbyAgain=0;lastPlayer=null;discovery=null;scanning=null;
        status="已安排重新分析；手动区域和删除保护保留";
    }
    public void allowAgain() {
        if (regions.automatic(new RegionEdit(DIMENSION, 0, RegionEdit.Action.AUTO_ALLOW_AGAIN, 1, "", "", 0, Set.of()))) {
            pendingAllowAgain = false;
            reanalyze();
        } else {
            pendingAllowAgain = true;
            reanalyze();
            status = "已排队解除删除保护，等待退出编辑后立即重建";
        }
    }
    public void tick() {
        if(client==null || client.level==null || client.player==null) { tick(null,null,null); return; }
        tick(client.level.dimension().location().toString(),
                new ChunkCell(client.player.getBlockX()>>4,client.player.getBlockZ()>>4),
                this::biome);
    }
    void tick(String currentDimension,ChunkCell player,Function<String,BiomeInfo> biomeLookup) {
        long now=System.nanoTime();
        if(lastTick!=0 && now-lastTick>100_000_000L) slowUntil=now+5_000_000_000L;
        lastTick=now;
        if(loadingConfig!=null && loadingConfig.isDone()) {
            try { config=loadingConfig.join();status="等待主世界地图"; }
            catch(RuntimeException ex) { HerebyNamed.LOG.error("Automatic configuration unavailable",ex);status="配置读取失败；修正文件后重新加载"; }
            loadingConfig=null;
        }
        if(config==null || !config.enabled || currentDimension==null || player==null || biomeLookup==null) return;
        if(!currentDimension.equals(DIMENSION)) { status="仅处理主世界地表";return; }
        if(!regions.automaticAllowed()) { status="等待区域编辑结束或共享编辑授权";return; }
        if(pendingAllowAgain) {
            if(regions.automatic(new RegionEdit(DIMENSION,0,RegionEdit.Action.AUTO_ALLOW_AGAIN,1,"","",0,Set.of()))) {
                pendingAllowAgain=false;
                forceAnalysis=true;
                nextWork=0;
            }
            return;
        }
        String identity=surfaceSource.mapIdentity(DIMENSION);
        if(identity==null) return;
        if(!Objects.equals(mapIdentity,identity)) {
            reset();mapIdentity=identity;
            Path base=regions.surfaceCachePath();
            Path path=base.resolveSibling("automatic-surface-"+UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8))+".gz");
            worker=new WorkerState(path);WorkerState state=worker;AutoConfig cfg=config;
            work=AutoWork.submit(() -> { workerLoad(state,cfg);return new Output(state.samples.size(),false,0,List.of(),Set.copyOf(state.samples.keySet())); });
        }
        if(work!=null) {
            if(!work.isDone()) { status="后台整理地表资料";return; }
            try {
                Output output=work.join();sampleCount=output.samples();unlocked=output.unlocked();unnamed=output.unnamed();
                if(!output.loadedCells().isEmpty()) sampled.addAll(output.loadedCells());
                if(proposals.isEmpty()) proposals.addAll(output.proposals());
            } catch(RuntimeException ex) { status="后台分析暂停，将稍后重试";HerebyNamed.LOG.warn("Automatic analysis failed",ex);nextWork=now+30_000_000_000L; }
            work=null;
        }
        if(!proposals.isEmpty() && now>=nextCommit && now>=slowUntil) {
            if(regions.automatic(proposals.peekFirst())) { proposals.removeFirst();nextCommit=now+3_000_000_000L; }
            return;
        }
        if(now<slowUntil && now%4!=0) { status="检测到卡顿，已降低处理速度";return; }
        if(!player.equals(lastPlayer) || now>=nearbyAgain) {
            nearby.clear();for(int dx=-3;dx<=3;dx++) for(int dz=-3;dz<=3;dz++) nearby.add(new ChunkCell(player.x()+dx,player.z()+dz));
            lastPlayer=player;nearbyAgain=now+10_000_000_000L;
        }
        long deadline=System.nanoTime()+1_000_000L;
        for(int count=0;count<128 && System.nanoTime()<deadline;count++) {
            if(observations.size()>=BATCH_OBSERVATIONS_LIMIT) break;
            ChunkCell cell;
            if(!nearby.isEmpty()) cell=nearby.removeFirst();
            else {
                cell=nextDiscoveredCell(now,deadline);
                if(cell==null) break;
            }
            SurfaceSource.Sample sample=surfaceSource.sample(DIMENSION,cell,true);
            if(sample.loading()) {
                if(cell.equals(scanning) && now-scanWait>5_000_000_000L) scanning=null;
                break;
            }
            if(cell.equals(scanning)) scanning=null;
            if(sample.biome()!=null) {
                sampled.add(cell);
                BiomeInfo info=biomeInfo.computeIfAbsent(sample.biome(),biomeLookup);
                if(info==null) continue;
                TerrainKind kind=TerrainClassifier.classify(sample.biome(),info.tags(),info.temperature(),0,config);
                if(sample.water() && kind==TerrainKind.OTHER) kind=info.temperature()<=0.15f?TerrainKind.NORTHLAND:TerrainKind.LAKE;
                observations.add(new Observation(cell,new TerrainSample(sample.biome(),kind,info.temperature(),sample.height())));
                if(observations.size()>=BATCH_OBSERVATIONS_LIMIT) break;
            }
        }
        if(now>=nextWork && (!forceAnalysis || discovery==null || observations.size()>=BATCH_OBSERVATIONS_LIMIT)) {
            List<Observation> batch=List.copyOf(observations);observations.clear();
            WorkerState state=worker;AutoConfig cfg=config;RegionBook snapshot=regions.book(DIMENSION).snapshot();
            boolean force=forceAnalysis;forceAnalysis=false;
            work=AutoWork.submit(() -> process(state,batch,snapshot,cfg,force));nextWork=now+2_000_000_000L;
        }
        if(sampleCount>=config.maximumSamples) status="地表缓存已达上限，可在配置中调整";
        else status=unlocked?"已启用 · 分批分析已探索地表":"等待连续地图跨度达到 "+config.unlockSpan+" 格";
    }
    private ChunkCell nextDiscoveredCell(long now, long deadline) {
        if(sampleCount>=config.maximumSamples || sampled.size()>=config.maximumSamples) return null;
        if(scanning!=null) return scanning;
        if(discovery==null) {
            if(now<scanAgain) return null;
            discovery=surfaceSource.discover(DIMENSION);
        }
        while(System.nanoTime()<deadline) {
            ChunkCell next=discovery.get();
            if(next==null) {
                discovery=null;
                scanAgain=now+60_000_000_000L;
                return null;
            }
            if(!sampled.contains(next)) {
                scanning=next;
                scanWait=now;
                return next;
            }
        }
        return null;
    }
    private static void workerLoad(WorkerState state,AutoConfig cfg) {
        try { state.samples.putAll(SurfaceCache.load(state.path,cfg.maximumSamples));state.dirty=true;state.analysisDirty=true; }
        catch(Exception ex) { HerebyNamed.LOG.warn("Discarding unreadable disposable surface cache",ex); }
    }
    private BiomeInfo biome(String id) {
        var registry=client.level.registryAccess().registryOrThrow(Registries.BIOME);
        var key=ResourceLocation.tryParse(id);if(key==null) return null;
        var entry=registry.getHolder(ResourceKey.create(Registries.BIOME,key));
        return entry.map(value -> new BiomeInfo(value.value().getBaseTemperature(),value.tags().map(t -> t.location().toString()).collect(java.util.stream.Collectors.toUnmodifiableSet()))).orElse(null);
    }
    private static Output process(WorkerState state,List<Observation> batch,RegionBook book,AutoConfig config,boolean force) throws Exception {
        for(Observation o:batch) if(state.samples.size()<config.maximumSamples || state.samples.containsKey(o.cell())) {
            TerrainSample old=state.samples.put(o.cell(),o.sample());if(!o.sample().equals(old)) { state.dirty=true;state.analysisDirty=true; }
        }
        if(!state.active) return new Output(state.samples.size(),false,0,List.of());
        long now=System.nanoTime();
        boolean analyzed=false;
        if((state.analysisDirty || force) && (force || now-state.lastAnalysis>=config.analysisIntervalSeconds*1_000_000_000L)) {
            state.analysis=new TerrainAnalysis().analyze(withRelief(state.samples,config),config);state.lastAnalysis=now;state.analysisDirty=false;analyzed=true;
        }
        List<RegionEdit> edits=new ArrayList<>();int unnamed=0;
        if(!config.suppressDeletedRegions && !book.state().suppressed().isEmpty()) {
            edits.add(new RegionEdit(DIMENSION,0,RegionEdit.Action.AUTO_ALLOW_AGAIN,1,"","",0,Set.of()));
            book.allowAutomaticAgain();
        }
        if(state.dirty && now-state.lastSave>30_000_000_000L) { SurfaceCache.save(state.path,state.samples);state.lastSave=now;state.dirty=false; }
        if(!analyzed && state.lastBook==book.state()) return new Output(state.samples.size(),state.analysis!=null && state.analysis.unlocked(),state.unnamed,List.of());
        state.lastBook=book.state();
        if(analyzed) {
            Set<ChunkCell> manualCells=new HashSet<>();
            for(RegionBook.Region r:book.regions()) if(r.layer()==1 && r.automatic()==null) manualCells.addAll(r.cells());
            for(RegionBook.Region r:book.regions()) {
                if(r.layer()==1 && r.automatic()!=null) {
                    Set<ChunkCell> available=new HashSet<>(r.cells());
                    available.removeAll(manualCells);
                    String classification=r.automatic().classification();
                    String kindName=classification.contains(":")?classification.substring(0,classification.indexOf(':')):classification;
                    TerrainKind kind;
                    try { kind=TerrainKind.valueOf(kindName); } catch(Exception ex) { kind=null; }
                    int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=minX,maxZ=maxX;
                    for(ChunkCell c:available) { minX=Math.min(minX,c.x());maxX=Math.max(maxX,c.x());minZ=Math.min(minZ,c.z());maxZ=Math.max(maxZ,c.z()); }
                    int span=available.isEmpty()?0:(int)Math.min(Integer.MAX_VALUE,16L*Math.max((long)maxX-minX+1,(long)maxZ-minZ+1));
                    if(kind==null || !TerrainAnalysis.qualifiesCandidate(kind,available,span,state.samples,config)) {
                        edits.add(new RegionEdit(DIMENSION,0,RegionEdit.Action.AUTO_PRUNE,1,r.id(),"",0,Set.of()));
                        book.deleteRegion(r.id(),false);
                        if(edits.size()>=16) break;
                    }
                }
            }
        }
        if(state.analysis!=null && state.analysis.unlocked()) for(var candidate:state.analysis.candidates()) {
            if(!state.active || edits.size()>=16) break;
            Set<ChunkCell> available=new HashSet<>(candidate.cells());
            available.removeAll(book.state().suppressed());
            for(RegionBook.Region r:book.regions()) if(r.layer()==1 && r.automatic()==null) available.removeAll(r.cells());
            if(available.isEmpty()) continue;
            for(Set<ChunkCell> component:RegionBook.components(available)) {
                if(edits.size()>=16) break;
                int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=minX,maxZ=maxX;
                for(ChunkCell c:component) { minX=Math.min(minX,c.x());maxX=Math.max(maxX,c.x());minZ=Math.min(minZ,c.z());maxZ=Math.max(maxZ,c.z()); }
                int span=(int)Math.min(Integer.MAX_VALUE,16L*Math.max((long)maxX-minX+1,(long)maxZ-minZ+1));
                if(!TerrainAnalysis.qualifiesCandidate(candidate.kind(),component,span,state.samples,config)) continue;

                var subCandidate=new TerrainAnalysis.Candidate(candidate.kind(),component,candidate.temperature(),span,candidate.wastelandDominant());
                Optional<String> name=AutoNames.choose(subCandidate,book,config);
                if(name.isEmpty()) { unnamed++;continue; }
                int color=book.regions().stream().filter(r -> r.layer()==1 && r.automatic()!=null && TerrainKind.matches(r.automatic().classification(),candidate.kind()) && !Collections.disjoint(r.cells(),component))
                        .sorted(Comparator.comparingLong(r -> r.automatic().order()))
                        .map(RegionBook.Region::color).findFirst().orElseGet(() -> candidate.kind().variedColor(name.get().hashCode()));
                if(book.automate(AutoNames.key(subCandidate),name.get(),color,component)) {
                    edits.add(new RegionEdit(DIMENSION,0,RegionEdit.Action.AUTO_APPLY,1,AutoNames.key(subCandidate),name.get(),color,component));
                }
            }
        }
        state.unnamed=unnamed;
        return new Output(state.samples.size(),state.analysis!=null && state.analysis.unlocked(),unnamed,List.copyOf(edits));
    }
    /** 仅当群系允许归属山地（或未显式覆盖的陡坡原野）时才按高差提升为山地，避免孤立浮空岛/陡坎切碎森林与北地。 */
    private static Map<ChunkCell,TerrainSample> withRelief(Map<ChunkCell,TerrainSample> samples,AutoConfig config) {
        Map<ChunkCell,TerrainSample> result=new HashMap<>(samples);
        for(var e:samples.entrySet()) {
            TerrainSample s=e.getValue();
            if(s.kind().water() || s.kind()==TerrainKind.DESERT || s.kind()==TerrainKind.MOUNTAIN || s.height()==TerrainSample.UNKNOWN_HEIGHT) continue;
            List<TerrainKind> explicit=TerrainClassifier.explicitPriorities(s.biome(),config);
            if(explicit!=null) {
                if(!explicit.contains(TerrainKind.MOUNTAIN)) continue;
            } else if(s.kind()!=TerrainKind.PLAIN && s.kind()!=TerrainKind.OTHER) {
                continue;
            }
            int relief=0;
            for(int[] d:new int[][]{{-2,0},{2,0},{0,-2},{0,2}}) {
                TerrainSample n=samples.get(new ChunkCell(e.getKey().x()+d[0],e.getKey().z()+d[1]));
                if(n!=null && !n.kind().water() && n.height()!=TerrainSample.UNKNOWN_HEIGHT) relief=Math.max(relief,Math.abs(s.height()-n.height()));
            }
            if(relief>=48 || (s.kind()==TerrainKind.PLAIN && relief>=32)) result.put(e.getKey(),new TerrainSample(s.biome(),TerrainKind.MOUNTAIN,s.temperature(),s.height()));
        }
        return result;
    }
    private static final class WorkerState {
        final Path path;final Map<ChunkCell,TerrainSample> samples=new HashMap<>();
        volatile boolean active=true;
        boolean dirty,analysisDirty;long lastAnalysis,lastSave;TerrainAnalysis.Result analysis;RegionBook.State lastBook;int unnamed;
        WorkerState(Path path) { this.path=path; }
    }
}
