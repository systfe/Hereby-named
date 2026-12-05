package dev.herebynamed.auto;

import dev.herebynamed.domain.ChunkCell;
import java.util.*;

/** Pure analysis of recorded surface data using Biome Patch Graph; call from the single background worker. */
public final class TerrainAnalysis {
    private static final int MAX_RIVER_BRIDGE_CHUNKS = 8;

    public record Candidate(TerrainKind kind, Set<ChunkCell> cells, float temperature, int span, boolean wastelandDominant) {
        public Candidate(TerrainKind kind, Set<ChunkCell> cells, float temperature, int span) {
            this(kind, cells, temperature, span, false);
        }
        public Candidate { cells = Set.copyOf(cells); }
    }
    public record Result(boolean unlocked, List<Candidate> candidates) { }

    public static final class BiomePatch {
        public final int id;
        public final String biome;
        public TerrainKind kind;
        public final Set<ChunkCell> cells = new HashSet<>();
        public double totalTemperature;
        public int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;

        public BiomePatch(int id, String biome, TerrainKind kind) {
            this.id = id;
            this.biome = biome;
            this.kind = kind;
        }

        public void addCell(ChunkCell c, float temperature) {
            cells.add(c);
            totalTemperature += temperature;
            minX = Math.min(minX, c.x());
            maxX = Math.max(maxX, c.x());
            minZ = Math.min(minZ, c.z());
            maxZ = Math.max(maxZ, c.z());
        }

        public float avgTemperature() {
            return cells.isEmpty() ? 0.7f : (float)(totalTemperature / cells.size());
        }

        public int climate() {
            float temp = avgTemperature();
            return temp <= 0.15f ? -1 : temp >= 1.2f ? 1 : 0;
        }

        public int span() {
            return (int)Math.min(Integer.MAX_VALUE, 16L * Math.max((long)maxX - minX + 1, (long)maxZ - minZ + 1));
        }

        public void absorb(BiomePatch other) {
            cells.addAll(other.cells);
            totalTemperature += other.totalTemperature;
            minX = Math.min(minX, other.minX);
            maxX = Math.max(maxX, other.maxX);
            minZ = Math.min(minZ, other.minZ);
            maxZ = Math.max(maxZ, other.maxZ);
        }
    }

    public Result analyze(Map<ChunkCell, TerrainSample> input, AutoConfig config) {
        if (!unlocked(input, config.unlockSpan)) return new Result(false, List.of());
        Map<ChunkCell, List<TerrainKind>> priorities = new HashMap<>(input.size());
        Set<ChunkCell> forbidden = new HashSet<>();
        int maxRank = 1;
        for (var entry : input.entrySet()) {
            List<TerrainKind> list = resolvePriorities(entry.getValue(), config);
            priorities.put(entry.getKey(), list);
            if (list.isEmpty()) forbidden.add(entry.getKey());
            else if (list.size() > maxRank) maxRank = list.size();
        }
        Map<ChunkCell, TerrainSample> samples = classifiedFromPriorities(input, priorities);

        Map<ChunkCell, BiomePatch> cellToPatch = new HashMap<>(samples.size());
        List<BiomePatch> patches = clusterPatches(samples, cellToPatch);
        absorbTinyPatches(patches, cellToPatch, forbidden);

        List<Candidate> candidates = new ArrayList<>();
        analyzeWaterPatches(patches, cellToPatch, samples, candidates, config);
        Set<ChunkCell> claimedWater = new HashSet<>();
        for (Candidate c : candidates) claimedWater.addAll(c.cells());

        analyzeLandPatches(patches, cellToPatch, samples, claimedWater, forbidden, candidates, config);

        // 逐优先级回退：最高优先级未成区的区块按次优先级继续参与合并与跨度判定
        if (maxRank > 1) {
            Set<ChunkCell> claimed = new HashSet<>();
            for (Candidate c : candidates) claimed.addAll(c.cells());
            analyzeFallbackPriorities(input, samples, priorities, claimed, forbidden, candidates, config, maxRank);
        }

        List<Candidate> finalCandidates = new ArrayList<>(fillEnclosedRecordedHoles(candidates, samples, config));
        finalCandidates = fillInterRegionGaps(finalCandidates, samples, priorities, forbidden);
        if (!forbidden.isEmpty()) {
            List<Candidate> cleaned = new ArrayList<>(finalCandidates.size());
            for (Candidate c : finalCandidates) {
                if (Collections.disjoint(c.cells(), forbidden)) {
                    cleaned.add(c);
                } else {
                    Set<ChunkCell> kept = new HashSet<>(c.cells());
                    kept.removeAll(forbidden);
                    if (!kept.isEmpty()) {
                        Candidate updated = candidate(c.kind(), kept, samples);
                        if (qualifiesCandidate(updated, samples, config)) cleaned.add(updated);
                    }
                }
            }
            finalCandidates = cleaned;
        }
        finalCandidates.sort(Comparator.comparing(c -> c.cells().stream().min(Comparator.comparingInt(ChunkCell::x).thenComparingInt(ChunkCell::z)).orElseThrow(),
                Comparator.comparingInt(ChunkCell::x).thenComparingInt(ChunkCell::z)));
        return new Result(true, finalCandidates);
    }

    private static List<TerrainKind> resolvePriorities(TerrainSample sample, AutoConfig config) {
        List<TerrainKind> explicit = TerrainClassifier.explicitPriorities(sample.biome(), config);
        if (explicit != null) return explicit;
        List<TerrainKind> inferred = TerrainClassifier.classifyPriorities(sample.biome(), Set.of(), sample.temperature(), 0, config);
        TerrainKind recorded = sample.kind();
        if (recorded == null || recorded == TerrainKind.OTHER) return inferred;
        if (sample.temperature() <= 0.15f && recorded != TerrainKind.MOUNTAIN) {
            String path = sample.biome().substring(sample.biome().indexOf(':') + 1);
            boolean oldColdLake = recorded == TerrainKind.FROZEN_OCEAN && path.contains("lake");
            if (recorded != TerrainKind.FROZEN_OCEAN || oldColdLake) {
                if (inferred.contains(TerrainKind.FOREST) || recorded == TerrainKind.FOREST) {
                    return List.of(TerrainKind.NORTHLAND, TerrainKind.FOREST);
                }
                return inferred.isEmpty() ? List.of(TerrainKind.NORTHLAND) : inferred;
            }
        }
        if (inferred.contains(recorded)) return inferred;
        List<TerrainKind> merged = new ArrayList<>(inferred.size() + 1);
        merged.add(recorded);
        merged.addAll(inferred);
        return List.copyOf(merged);
    }

    private static Map<ChunkCell, TerrainSample> classifiedFromPriorities(
            Map<ChunkCell, TerrainSample> input, Map<ChunkCell, List<TerrainKind>> priorities) {
        Map<ChunkCell, TerrainSample> result = new HashMap<>(input.size());
        for (var entry : input.entrySet()) {
            TerrainSample sample = entry.getValue();
            List<TerrainKind> list = priorities.get(entry.getKey());
            TerrainKind primary = (list == null || list.isEmpty()) ? TerrainKind.OTHER : list.get(0);
            result.put(entry.getKey(), primary == sample.kind()
                    ? sample
                    : new TerrainSample(sample.biome(), primary, sample.temperature(), sample.height()));
        }
        return result;
    }

    private static void analyzeFallbackPriorities(
            Map<ChunkCell, TerrainSample> input,
            Map<ChunkCell, TerrainSample> primarySamples,
            Map<ChunkCell, List<TerrainKind>> priorities,
            Set<ChunkCell> claimed,
            Set<ChunkCell> forbidden,
            List<Candidate> out,
            AutoConfig config,
            int maxRank) {
        for (int rank = 1; rank < maxRank; rank++) {
            Set<TerrainKind> fallbackKinds = new LinkedHashSet<>();
            for (var entry : priorities.entrySet()) {
                if (claimed.contains(entry.getKey())) continue;
                List<TerrainKind> list = entry.getValue();
                if (rank < list.size()) {
                    TerrainKind k = list.get(rank);
                    if (!k.water() && k != TerrainKind.OTHER) fallbackKinds.add(k);
                }
            }
            if (fallbackKinds.isEmpty()) continue;

            // 记录本轮开始前已被已有候选认领的区块归属，避免被其他类别抢占
            Map<ChunkCell, TerrainKind> preExistingKind = new HashMap<>(claimed.size());
            for (Candidate existing : out) {
                for (ChunkCell cell : existing.cells()) {
                    preExistingKind.put(cell, existing.kind());
                }
            }

            List<Candidate> roundCandidates = new ArrayList<>();
            for (TerrainKind targetKind : fallbackKinds) {
                // 允许次优先级回退区块与同类已有候选共同参与合并、跨河桥接与 W×W 切颈，
                // 避免未达主门槛的过渡带被隔绝在已有同类区域之外。
                Map<ChunkCell, TerrainSample> view = new HashMap<>();
                Set<ChunkCell> claimedByOtherKinds = new HashSet<>();
                for (Candidate existing : out) {
                    if (existing.kind() == targetKind) {
                        for (ChunkCell cell : existing.cells()) {
                            TerrainSample s = input.get(cell);
                            if (s != null) {
                                view.put(cell, new TerrainSample(s.biome(), targetKind, s.temperature(), s.height()));
                            }
                        }
                    } else {
                        claimedByOtherKinds.addAll(existing.cells());
                    }
                }
                for (var entry : input.entrySet()) {
                    ChunkCell cell = entry.getKey();
                    if (claimed.contains(cell)) continue;
                    TerrainSample s = entry.getValue();
                    List<TerrainKind> list = priorities.get(cell);
                    int idx = list.indexOf(targetKind);
                    if (idx >= 0 && idx <= rank) {
                        view.put(cell, new TerrainSample(s.biome(), targetKind, s.temperature(), s.height()));
                    } else if (!list.isEmpty() && (list.get(0) == TerrainKind.RIVER || TerrainClassifier.isRiverBiome(s.biome()))) {
                        view.put(cell, new TerrainSample(s.biome(), TerrainKind.RIVER, s.temperature(), s.height()));
                    }
                }
                if (view.isEmpty()) continue;
                Map<ChunkCell, BiomePatch> c2p = new HashMap<>(view.size());
                List<BiomePatch> ps = clusterPatches(view, c2p);
                List<Candidate> targetOut = new ArrayList<>();
                analyzeLandPatches(ps, c2p, view, claimedByOtherKinds, forbidden, targetOut, config);
                for (Candidate cand : targetOut) {
                    if (cand.kind() == targetKind) roundCandidates.add(cand);
                }
            }
            if (roundCandidates.isEmpty()) continue;

            // 若同一区块在本轮同时满足两个次优先级候选：已有同类候选优先保留原归属，否则按区块自身优先级靠前者归属
            Map<ChunkCell, Candidate> owner = new HashMap<>();
            for (Candidate cand : roundCandidates) {
                for (ChunkCell cell : cand.cells()) {
                    TerrainKind fixedKind = preExistingKind.get(cell);
                    if (fixedKind != null && fixedKind != cand.kind()) continue;
                    Candidate prev = owner.get(cell);
                    if (prev == null) {
                        owner.put(cell, cand);
                    } else if (fixedKind == null) {
                        List<TerrainKind> list = priorities.get(cell);
                        int newIdx = list.indexOf(cand.kind());
                        int oldIdx = list.indexOf(prev.kind());
                        if (newIdx >= 0 && (oldIdx < 0 || newIdx < oldIdx)) {
                            owner.put(cell, cand);
                        }
                    }
                }
            }
            Map<Candidate, Set<ChunkCell>> keptByCand = new LinkedHashMap<>();
            Set<TerrainKind> updatedKinds = new HashSet<>();
            for (var e : owner.entrySet()) {
                keptByCand.computeIfAbsent(e.getValue(), k -> new HashSet<>()).add(e.getKey());
                updatedKinds.add(e.getValue().kind());
            }
            out.removeIf(c -> updatedKinds.contains(c.kind()));
            for (var e : keptByCand.entrySet()) {
                TerrainKind kind = e.getKey().kind();
                Set<ChunkCell> cells = e.getValue();
                List<Candidate> split = new ArrayList<>();
                addConnectedCandidates(split, kind, cells, primarySamples, config);
                out.addAll(split);
            }
            claimed.clear();
            for (Candidate c : out) claimed.addAll(c.cells());
        }
    }

    private static List<BiomePatch> clusterPatches(Map<ChunkCell, TerrainSample> samples, Map<ChunkCell, BiomePatch> cellToPatch) {
        Set<ChunkCell> remaining = new HashSet<>(samples.keySet());
        List<BiomePatch> patches = new ArrayList<>();
        int patchId = 0;
        for (ChunkCell start : samples.keySet()) {
            if (!remaining.remove(start)) continue;
            TerrainSample seed = samples.get(start);
            String biome = seed.biome();
            BiomePatch patch = new BiomePatch(patchId++, biome, seed.kind());
            ArrayDeque<ChunkCell> queue = new ArrayDeque<>();
            queue.add(start);
            patch.addCell(start, seed.temperature());
            cellToPatch.put(start, patch);

            while (!queue.isEmpty()) {
                ChunkCell cur = queue.removeFirst();
                for (ChunkCell n : neighbors(cur)) {
                    if (remaining.contains(n)) {
                        TerrainSample next = samples.get(n);
                        if (next.biome().equals(biome) && next.kind() == seed.kind()) {
                            remaining.remove(n);
                            patch.addCell(n, next.temperature());
                            cellToPatch.put(n, patch);
                            queue.add(n);
                        }
                    }
                }
            }
            patches.add(patch);
        }
        return patches;
    }

    private static void absorbTinyPatches(List<BiomePatch> patches, Map<ChunkCell, BiomePatch> cellToPatch, Set<ChunkCell> forbidden) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (BiomePatch patch : new ArrayList<>(patches)) {
                if (patch.cells.isEmpty() || patch.cells.size() > 3) continue;
                if (!forbidden.isEmpty() && !Collections.disjoint(patch.cells, forbidden)) continue;
                BiomePatch host = null;
                boolean singleHost = true;
                for (ChunkCell c : patch.cells) {
                    for (ChunkCell n : neighbors(c)) {
                        if (patch.cells.contains(n)) continue;
                        BiomePatch neighborPatch = cellToPatch.get(n);
                        if (neighborPatch == null) {
                            singleHost = false;
                            break;
                        }
                        if (host == null) {
                            host = neighborPatch;
                        } else if (host != neighborPatch) {
                            singleHost = false;
                            break;
                        }
                    }
                    if (!singleHost) break;
                }
                if (singleHost && host != null && host != patch) {
                    for (ChunkCell c : patch.cells) {
                        cellToPatch.put(c, host);
                    }
                    host.absorb(patch);
                    patch.cells.clear();
                    patches.remove(patch);
                    changed = true;
                    break;
                }
            }
        }
    }

    private static void analyzeLandPatches(List<BiomePatch> patches, Map<ChunkCell, BiomePatch> cellToPatch,
                                          Map<ChunkCell, TerrainSample> samples, Set<ChunkCell> claimedWater,
                                          Set<ChunkCell> forbidden, List<Candidate> out, AutoConfig config) {
        List<BiomePatch> landPatches = new ArrayList<>();
        Map<Integer, Set<Integer>> adj = new HashMap<>();
        Map<Integer, BiomePatch> patchById = new HashMap<>();

        for (BiomePatch patch : patches) {
            if (patch.cells.isEmpty() || patch.kind.water() || patch.kind == TerrainKind.OTHER) continue;
            landPatches.add(patch);
            patchById.put(patch.id, patch);
            adj.put(patch.id, new HashSet<>());
        }

        // Direct edge adjacency between land patches of same kind and compatible climate
        for (BiomePatch p1 : landPatches) {
            for (ChunkCell c : p1.cells) {
                for (ChunkCell n : neighbors(c)) {
                    BiomePatch p2 = cellToPatch.get(n);
                    if (p2 != null && p2 != p1 && p2.kind == p1.kind && p1.climate() * p2.climate() != -1 && patchById.containsKey(p2.id)) {
                        adj.get(p1.id).add(p2.id);
                        adj.get(p2.id).add(p1.id);
                    }
                }
            }
        }

        // 跨河桥接与河道吸收：凡未被独立湖泊/海洋占用的非禁用河流群系区块（含第一优先级设为 LAKE 的河流），
        // 均可作为陆地跨河连通桥梁，并允许单一板块夹着内河时吸收该河道（后续仍受附属 < 1/3 面积约束）。
        Map<Integer, Set<ChunkCell>> bridgedRiverCells = new HashMap<>();
        Set<ChunkCell> riverCells = new HashSet<>();
        for (var entry : samples.entrySet()) {
            ChunkCell cell = entry.getKey();
            if (claimedWater.contains(cell) || forbidden.contains(cell)) continue;
            TerrainSample s = entry.getValue();
            if (s.kind() == TerrainKind.RIVER || TerrainClassifier.isRiverBiome(s.biome())) {
                riverCells.add(cell);
            }
        }

        if (!riverCells.isEmpty()) {
            for (BiomePatch landPatch : landPatches) {
                Set<ChunkCell> boundary = new HashSet<>();
                for (ChunkCell c : landPatch.cells) {
                    for (ChunkCell n : neighbors(c)) {
                        if (!landPatch.cells.contains(n) && riverCells.contains(n)) {
                            boundary.add(c);
                            break;
                        }
                    }
                }

                for (ChunkCell edgeCell : boundary) {
                    for (int[] dir : new int[][]{{1,0}, {-1,0}, {0,1}, {0,-1}}) {
                        List<ChunkCell> steps = new ArrayList<>();
                        for (int dist = 1; dist <= MAX_RIVER_BRIDGE_CHUNKS; dist++) {
                            ChunkCell step = new ChunkCell(edgeCell.x() + dir[0] * dist, edgeCell.z() + dir[1] * dist);
                            if (riverCells.contains(step)) {
                                steps.add(step);
                            } else {
                                BiomePatch opp = cellToPatch.get(step);
                                if (opp != null && opp.kind == landPatch.kind
                                        && landPatch.climate() * opp.climate() != -1 && patchById.containsKey(opp.id)) {
                                    if (opp != landPatch) {
                                        adj.get(landPatch.id).add(opp.id);
                                        adj.get(opp.id).add(landPatch.id);
                                    }
                                    if (!steps.isEmpty()) {
                                        bridgedRiverCells.computeIfAbsent(landPatch.id, k -> new HashSet<>()).addAll(steps);
                                        if (opp != landPatch) {
                                            bridgedRiverCells.computeIfAbsent(opp.id, k -> new HashSet<>()).addAll(steps);
                                        }
                                    }
                                }
                                break;
                            }
                        }
                    }
                }
            }
        }

        // Group connected components
        Set<Integer> visited = new HashSet<>();
        landPatches.sort(Comparator.<BiomePatch>comparingInt(p -> -Math.abs(p.climate())).thenComparingInt(p -> p.id));
        for (BiomePatch seed : landPatches) {
            if (visited.contains(seed.id)) continue;
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            queue.add(seed.id);
            visited.add(seed.id);
            Set<ChunkCell> componentCells = new HashSet<>();
            int climate = seed.climate();

            while (!queue.isEmpty()) {
                int curId = queue.removeFirst();
                BiomePatch curPatch = patchById.get(curId);
                componentCells.addAll(curPatch.cells);
                Set<ChunkCell> rivers = bridgedRiverCells.get(curId);
                if (rivers != null) componentCells.addAll(rivers);

                for (int nextId : adj.getOrDefault(curId, Set.of())) {
                    if (visited.add(nextId)) {
                        BiomePatch nextPatch = patchById.get(nextId);
                        if (climate == 0) climate = nextPatch.climate();
                        queue.add(nextId);
                    }
                }
            }

            addConnectedCandidates(out, seed.kind, componentCells, samples, config);
        }
    }

    private static void analyzeWaterPatches(List<BiomePatch> patches, Map<ChunkCell, BiomePatch> cellToPatch,
                                           Map<ChunkCell, TerrainSample> samples, List<Candidate> out, AutoConfig config) {
        Set<ChunkCell> waterCells = new HashSet<>();
        for (BiomePatch p : patches) {
            if (p.kind.water() && p.kind != TerrainKind.RIVER) waterCells.addAll(p.cells);
        }

        for (ChunkCell start : new ArrayList<>(waterCells)) {
            if (!waterCells.contains(start)) continue;
            Set<ChunkCell> body = flood(waterCells, start);
            Candidate whole = candidate(TerrainKind.OCEAN, body, samples);
            boolean closed = enclosed(body, samples);
            if (closed) {
                // 对封闭湖泊同样执行颈部切开，裁掉沿狭窄河道向外延伸的尾端，仅保留宽阔湖体；
                // 被裁掉的窄河道不进入 claimedWater，自动交由后续陆地跨河逻辑吸收。
                boolean anyLake = false;
                for (Set<ChunkCell> sub : splitNecks(body, TerrainKind.LAKE, samples, config.neckCutWidth)) {
                    Candidate lake = candidate(TerrainKind.LAKE, sub, samples);
                    if (config.qualifies(TerrainKind.LAKE, lake.span())) {
                        out.add(lake);
                        anyLake = true;
                    }
                }
                if (anyLake) continue;
            }
            Set<ChunkCell> ice = new HashSet<>();
            for (ChunkCell c : body) if (samples.get(c).kind() == TerrainKind.FROZEN_OCEAN) ice.add(c);
            Set<ChunkCell> oceanBody = new HashSet<>(body);
            for (ChunkCell frozenStart : new ArrayList<>(ice)) {
                if (!ice.contains(frozenStart)) continue;
                Set<ChunkCell> part = flood(ice, frozenStart);
                if (part.size() * 3L >= body.size() && config.qualifies(TerrainKind.FROZEN_OCEAN, candidate(TerrainKind.FROZEN_OCEAN, part, samples).span())) {
                    for (Set<ChunkCell> sub : splitNecks(part, TerrainKind.FROZEN_OCEAN, samples, config.neckCutWidth)) addIfQualified(out, TerrainKind.FROZEN_OCEAN, sub, samples, config);
                    oceanBody.removeAll(part);
                }
            }
            addConnectedCandidates(out, TerrainKind.OCEAN, oceanBody, samples, config);
        }
    }

    private static Set<ChunkCell> flood(Set<ChunkCell> remaining, ChunkCell start) {
        Set<ChunkCell> cells = new HashSet<>();
        ArrayDeque<ChunkCell> pending = new ArrayDeque<>();
        remaining.remove(start);
        pending.add(start);
        cells.add(start);
        while (!pending.isEmpty()) {
            for (ChunkCell n : neighbors(pending.removeFirst())) {
                if (remaining.remove(n)) {
                    cells.add(n);
                    pending.add(n);
                }
            }
        }
        return cells;
    }

    private static Candidate candidate(TerrainKind kind, Set<ChunkCell> cells, Map<ChunkCell, TerrainSample> samples) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = minX, maxZ = maxX;
        double temperature = 0;
        int wastelandCount = 0;
        for (ChunkCell c : cells) {
            minX = Math.min(minX, c.x());
            maxX = Math.max(maxX, c.x());
            minZ = Math.min(minZ, c.z());
            maxZ = Math.max(maxZ, c.z());
            TerrainSample s = samples.get(c);
            temperature += s.temperature();
            if (kind == TerrainKind.DESERT && TerrainClassifier.isWastelandBiome(s.biome())) {
                wastelandCount++;
            }
        }
        int span = (int) Math.min(Integer.MAX_VALUE, 16L * Math.max((long) maxX - minX + 1, (long) maxZ - minZ + 1));
        boolean wastelandDominant = kind == TerrainKind.DESERT && wastelandCount * 2 > cells.size();
        return new Candidate(kind, cells, (float) (temperature / cells.size()), span, wastelandDominant);
    }

    private static final int MOUNTAIN_PROMINENT_MIN_RELIEF = 70;
    private static final int MOUNTAIN_PROMINENT_MIN_CHUNKS = 64;
    private static final int SEA_LEVEL_FALLBACK = 63;

    public static boolean qualifiesCandidate(TerrainKind kind, Set<ChunkCell> cells, int span,
                                             Map<ChunkCell, TerrainSample> samples, AutoConfig config) {
        if (kind == null || cells == null || cells.isEmpty()) return false;
        if (config.qualifies(kind, span)) return true;
        // 双轨山地判定：跨度未达山脉门槛时，若具备足够底面积（>= 64 区块）与最小跨度，
        // 且峰顶相对山脚外缘海拔 20% 分位的突起落差 >= 70 格（无外缘时按海平面 63），仍独立成山。
        if (kind == TerrainKind.MOUNTAIN && span >= config.minimumSpan && cells.size() >= MOUNTAIN_PROMINENT_MIN_CHUNKS) {
            int maxHeight = Integer.MIN_VALUE;
            for (ChunkCell cell : cells) {
                TerrainSample s = samples.get(cell);
                if (s != null && s.height() != TerrainSample.UNKNOWN_HEIGHT && s.height() > maxHeight) {
                    maxHeight = s.height();
                }
            }
            if (maxHeight == Integer.MIN_VALUE) return false;
            Set<ChunkCell> ringSeen = new HashSet<>();
            List<Integer> ringHeights = new ArrayList<>();
            for (ChunkCell cell : cells) {
                for (ChunkCell n : neighbors(cell)) {
                    if (cells.contains(n) || !ringSeen.add(n)) continue;
                    TerrainSample ns = samples.get(n);
                    if (ns != null && ns.height() != TerrainSample.UNKNOWN_HEIGHT) {
                        // 临水山脚以水面海拔（至少海平面 63）计入，避免临湖/临海山峰因跳过水域而只剩高坡邻接点
                        ringHeights.add(ns.kind().water() ? Math.max(SEA_LEVEL_FALLBACK, ns.height()) : ns.height());
                    }
                }
            }
            int baseHeight = SEA_LEVEL_FALLBACK;
            if (!ringHeights.isEmpty()) {
                // 取外缘陆地海拔的 20% 分位作为山脚基准：既过滤单格峡谷/溶洞极低值，也不被一侧高鞍部/草甸拉高
                Collections.sort(ringHeights);
                baseHeight = ringHeights.get(ringHeights.size() / 5);
            }
            if (maxHeight - baseHeight >= MOUNTAIN_PROMINENT_MIN_RELIEF) return true;
        }
        return false;
    }

    private static boolean qualifiesCandidate(Candidate c, Map<ChunkCell, TerrainSample> samples, AutoConfig config) {
        return qualifiesCandidate(c.kind(), c.cells(), c.span(), samples, config);
    }

    private static void addIfQualified(List<Candidate> out, TerrainKind kind, Set<ChunkCell> cells, Map<ChunkCell, TerrainSample> samples, AutoConfig config) {
        Set<ChunkCell> subsidiaryCells = new HashSet<>();
        for (ChunkCell c : cells) {
            TerrainSample s = samples.get(c);
            if (s != null && TerrainClassifier.isSubsidiaryFor(s.biome(), kind)) subsidiaryCells.add(c);
        }
        if (!subsidiaryCells.isEmpty() && subsidiaryCells.size() * 3L >= cells.size()) {
            // 石岸/沙滩/浮空岛（及非湖泊区域的河流）不得单独成区；仅当占比严格小于区域面积 1/3 时允许被吸收，超额时剥离并重新切颈
            Set<ChunkCell> mainCells = new HashSet<>(cells);
            mainCells.removeAll(subsidiaryCells);
            if (mainCells.isEmpty()) return;
            Set<ChunkCell> remaining = new HashSet<>(mainCells);
            while (!remaining.isEmpty()) {
                Set<ChunkCell> part = flood(remaining, remaining.iterator().next());
                for (Set<ChunkCell> sub : splitNecks(part, kind, samples, config.neckCutWidth)) {
                    Candidate c = candidate(kind, sub, samples);
                    if (qualifiesCandidate(c, samples, config)) out.add(c);
                }
            }
            return;
        }
        Candidate c = candidate(kind, cells, samples);
        if (qualifiesCandidate(c, samples, config)) out.add(c);
    }

    private static void addConnectedCandidates(List<Candidate> out, TerrainKind kind, Set<ChunkCell> cells,
                                               Map<ChunkCell, TerrainSample> samples, AutoConfig config) {
        Set<ChunkCell> unseen = new HashSet<>(cells);
        while (!unseen.isEmpty()) {
            ChunkCell start = unseen.iterator().next();
            unseen.remove(start);
            Set<ChunkCell> component = new HashSet<>();
            ArrayDeque<ChunkCell> pending = new ArrayDeque<>();
            component.add(start);
            pending.add(start);
            while (!pending.isEmpty()) {
                for (ChunkCell neighbor : neighbors(pending.removeFirst())) {
                    if (unseen.remove(neighbor)) {
                        component.add(neighbor);
                        pending.addLast(neighbor);
                    }
                }
            }
            for (Set<ChunkCell> sub : splitNecks(component, kind, samples, config.neckCutWidth)) addIfQualified(out, kind, sub, samples, config);
        }
    }

    private static List<Set<ChunkCell>> splitNecks(Set<ChunkCell> cells, TerrainKind kind,
                                                   Map<ChunkCell, TerrainSample> samples, int cutWidth) {
        int width = Math.max(2, cutWidth);
        if (cells.size() < width * width) return List.of(cells);
        // 位于区域外缘的附属区块（贴着外部边界的河道/沙滩/石岸）不参与撑宽走廊，而完全被区域夹在内部的河道仍保留连通
        Set<ChunkCell> boundarySubsidiary = new HashSet<>();
        for (ChunkCell c : cells) {
            TerrainSample cs = samples.get(c);
            if (cs == null || !TerrainClassifier.isSubsidiaryFor(cs.biome(), kind)) continue;
            for (ChunkCell n : neighbors(c)) {
                if (!cells.contains(n)) {
                    boundarySubsidiary.add(c);
                    break;
                }
            }
        }
        Set<ChunkCell> eligible = boundarySubsidiary.isEmpty() ? cells : new HashSet<>(cells);
        if (!boundarySubsidiary.isEmpty()) eligible.removeAll(boundarySubsidiary);

        // W×W 形态学开运算（两步可分离腐蚀+膨胀）：仅保留至少被一个完整 W×W 实心方块覆盖的区块。
        // 既不会缩小厚主体，又能彻底切断宽度 < W 的狭长走廊并裁掉宽度 < W 的细长尾端。
        Map<Integer, List<Integer>> rowsByZ = new HashMap<>();
        for (ChunkCell c : eligible) {
            rowsByZ.computeIfAbsent(c.z(), k -> new ArrayList<>()).add(c.x());
        }
        Map<Integer, List<Integer>> horizWideByX = new HashMap<>();
        for (var entry : rowsByZ.entrySet()) {
            int z = entry.getKey();
            List<Integer> xs = entry.getValue();
            if (xs.size() < width) continue;
            Collections.sort(xs);
            int run = 1;
            for (int i = 1; i < xs.size(); i++) {
                if (xs.get(i) == xs.get(i - 1) + 1) run++;
                else run = 1;
                if (run >= width) {
                    int x0 = xs.get(i) - width + 1;
                    horizWideByX.computeIfAbsent(x0, k -> new ArrayList<>()).add(z);
                }
            }
        }
        if (horizWideByX.isEmpty()) return List.of(cells);

        Map<Integer, List<Integer>> vertDilatedByZ = new HashMap<>();
        for (var entry : horizWideByX.entrySet()) {
            int x0 = entry.getKey();
            List<Integer> zs = entry.getValue();
            if (zs.size() < width) continue;
            Collections.sort(zs);
            int run = 1;
            for (int i = 1; i < zs.size(); i++) {
                if (zs.get(i) == zs.get(i - 1) + 1) run++;
                else run = 1;
                if (run == width) {
                    int zEnd = zs.get(i);
                    for (int z = zEnd - width + 1; z <= zEnd; z++) {
                        vertDilatedByZ.computeIfAbsent(z, k -> new ArrayList<>()).add(x0);
                    }
                } else if (run > width) {
                    vertDilatedByZ.computeIfAbsent(zs.get(i), k -> new ArrayList<>()).add(x0);
                }
            }
        }
        if (vertDilatedByZ.isEmpty()) return List.of(cells);

        Set<ChunkCell> thickCells = new HashSet<>(eligible.size());
        for (var entry : vertDilatedByZ.entrySet()) {
            int z = entry.getKey();
            List<Integer> x0s = entry.getValue();
            Collections.sort(x0s);
            boolean hasLast = false;
            int lastAdded = 0;
            for (int x0 : x0s) {
                int start = hasLast ? Math.max(x0, lastAdded + 1) : x0;
                int end = x0 + width - 1;
                for (int x = start; x <= end; x++) {
                    thickCells.add(new ChunkCell(x, z));
                }
                if (!hasLast || end > lastAdded) {
                    lastAdded = end;
                    hasLast = true;
                }
            }
        }
        if (thickCells.isEmpty()) return List.of(cells);

        List<Set<ChunkCell>> result = new ArrayList<>();
        Map<ChunkCell, Integer> thickOwner = new HashMap<>(thickCells.size());
        Set<ChunkCell> unseen = new HashSet<>(thickCells);
        while (!unseen.isEmpty()) {
            int compId = result.size();
            Set<ChunkCell> comp = flood(unseen, unseen.iterator().next());
            for (ChunkCell c : comp) thickOwner.put(c, compId);
            result.add(comp);
        }
        // 外缘 1 格附属区块（例如紧贴厚主体边界的沙滩/石岸）若只邻接唯一一个厚主体，则随该主体保留，避免把海岸线削秃；
        // 若同时贴近两个厚主体则丢弃，确保不会重新粘连已被切开的走廊。
        if (!boundarySubsidiary.isEmpty()) {
            for (ChunkCell c : boundarySubsidiary) {
                int ownerId = -1;
                boolean conflict = false;
                for (ChunkCell n : neighbors8(c)) {
                    Integer id = thickOwner.get(n);
                    if (id == null) continue;
                    if (ownerId == -1) ownerId = id;
                    else if (ownerId != id) { conflict = true; break; }
                }
                if (!conflict && ownerId >= 0) {
                    result.get(ownerId).add(c);
                }
            }
        }
        return result;
    }

    private static List<Candidate> fillEnclosedRecordedHoles(
            List<Candidate> candidates,
            Map<ChunkCell, TerrainSample> samples,
            AutoConfig config) {
        Set<ChunkCell> claimed = new HashSet<>();
        for (Candidate candidate : candidates) claimed.addAll(candidate.cells());
        List<Candidate> result = new ArrayList<>(candidates.size());
        List<Candidate> promotedHoles = new ArrayList<>();
        boolean useAnnulus = "ANNULUS_RATIO".equalsIgnoreCase(config.holePreservationFormula);

        for (Candidate host : candidates) {
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = minX, maxZ = maxX;
            for (ChunkCell cell : host.cells()) {
                minX = Math.min(minX, cell.x());
                maxX = Math.max(maxX, cell.x());
                minZ = Math.min(minZ, cell.z());
                maxZ = Math.max(maxZ, cell.z());
            }
            long width = (long)maxX - minX + 1, height = (long)maxZ - minZ + 1;
            if (width * height > 1_000_000L) { result.add(host); continue; }

            int bMinX = minX - 1, bMaxX = maxX + 1;
            int bMinZ = minZ - 1, bMaxZ = maxZ + 1;

            Set<ChunkCell> exterior = new HashSet<>();
            ArrayDeque<ChunkCell> extQueue = new ArrayDeque<>();
            for (int x = bMinX; x <= bMaxX; x++) {
                ChunkCell c1 = new ChunkCell(x, bMinZ), c2 = new ChunkCell(x, bMaxZ);
                if (exterior.add(c1)) extQueue.add(c1);
                if (exterior.add(c2)) extQueue.add(c2);
            }
            for (int z = bMinZ + 1; z < bMaxZ; z++) {
                ChunkCell c1 = new ChunkCell(bMinX, z), c2 = new ChunkCell(bMaxX, z);
                if (exterior.add(c1)) extQueue.add(c1);
                if (exterior.add(c2)) extQueue.add(c2);
            }

            while (!extQueue.isEmpty()) {
                ChunkCell cur = extQueue.removeFirst();
                for (ChunkCell n : neighbors8(cur)) {
                    if (n.x() < bMinX || n.x() > bMaxX || n.z() < bMinZ || n.z() > bMaxZ) continue;
                    if (!host.cells().contains(n) && exterior.add(n)) {
                        extQueue.add(n);
                    }
                }
            }

            Set<ChunkCell> visited = new HashSet<>();
            List<Set<ChunkCell>> enclosedHoles = new ArrayList<>();

            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    ChunkCell cell = new ChunkCell(x, z);
                    if (host.cells().contains(cell) || exterior.contains(cell) || claimed.contains(cell) || visited.contains(cell)) {
                        continue;
                    }

                    Set<ChunkCell> holeComp = new HashSet<>();
                    ArrayDeque<ChunkCell> hQueue = new ArrayDeque<>();
                    hQueue.add(cell);
                    visited.add(cell);
                    boolean containsUnknown = false;

                    while (!hQueue.isEmpty()) {
                        ChunkCell cur = hQueue.removeFirst();
                        holeComp.add(cur);
                        if (!samples.containsKey(cur)) containsUnknown = true;
                        for (ChunkCell n : neighbors8(cur)) {
                            if (n.x() < minX || n.x() > maxX || n.z() < minZ || n.z() > maxZ) continue;
                            if (host.cells().contains(n) || exterior.contains(n) || claimed.contains(n)) continue;
                            if (visited.add(n)) {
                                hQueue.add(n);
                            }
                        }
                    }

                    if (!containsUnknown) {
                        enclosedHoles.add(holeComp);
                    }
                }
            }

            if (enclosedHoles.isEmpty()) {
                result.add(host);
                continue;
            }

            Set<ChunkCell> cellsToSwallow = new HashSet<>();
            long hostArea = host.cells().size();
            long maxSwallowBudget = hostArea / 3L;
            long currentSwallowed = 0;

            enclosedHoles.sort(Comparator.comparingInt(Set::size));

            for (Set<ChunkCell> hole : enclosedHoles) {
                long holeArea = hole.size();

                boolean shouldPreserve = useAnnulus ? (holeArea * 3L >= hostArea) : (holeArea * 2L >= hostArea);

                if (shouldPreserve) {
                    Candidate promoted = tryPromoteHole(hole, samples, config);
                    if (promoted != null) {
                        promotedHoles.add(promoted);
                        claimed.addAll(promoted.cells());
                    }
                } else {
                    cellsToSwallow.addAll(hole);
                    currentSwallowed += holeArea;
                }
            }

            if (cellsToSwallow.isEmpty()) {
                result.add(host);
            } else {
                Set<ChunkCell> filled = new HashSet<>(host.cells());
                filled.addAll(cellsToSwallow);
                double temperature = 0;
                for (ChunkCell cell : filled) {
                    TerrainSample s = samples.get(cell);
                    if (s != null) temperature += s.temperature();
                }
                result.add(new Candidate(host.kind(), filled, (float)(temperature / filled.size()), host.span()));
            }
        }

        result.addAll(promotedHoles);
        return List.copyOf(result);
    }

    private static final int MAX_INTER_REGION_GAP_CHUNKS = 24;

    /**
     * 填补被多个相邻区域完全夹死的小型空隙（例如切颈开运算在两区域锯齿交界处削出的 1～24 区块缝隙）：
     * 仅处理 100% 被已有区域包围、不接触未探索区与禁用群系的封闭小缝隙，按群系优先级与贴边数归并到对应邻区，
     * 不影响外缘细长尾端裁切，也不合并已被切开的同类区域。
     */
    private static List<Candidate> fillInterRegionGaps(
            List<Candidate> candidates,
            Map<ChunkCell, TerrainSample> samples,
            Map<ChunkCell, List<TerrainKind>> priorities,
            Set<ChunkCell> forbidden) {
        if (candidates.size() < 2) return candidates;
        Map<ChunkCell, Integer> cellOwner = new HashMap<>();
        List<Set<ChunkCell>> expanded = new ArrayList<>(candidates.size());
        boolean[] modified = new boolean[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            Set<ChunkCell> set = new HashSet<>(candidates.get(i).cells());
            expanded.add(set);
            for (ChunkCell c : set) cellOwner.put(c, i);
        }

        Set<ChunkCell> visited = new HashSet<>();
        for (int i = 0; i < candidates.size(); i++) {
            for (ChunkCell claimed : candidates.get(i).cells()) {
                for (ChunkCell seed : neighbors(claimed)) {
                    if (cellOwner.containsKey(seed) || !visited.add(seed)) continue;
                    if (!samples.containsKey(seed) || forbidden.contains(seed)) continue;

                    List<ChunkCell> pocket = new ArrayList<>();
                    ArrayDeque<ChunkCell> queue = new ArrayDeque<>();
                    Set<Integer> touching = new HashSet<>();
                    boolean enclosed = true;
                    queue.add(seed);
                    while (!queue.isEmpty()) {
                        ChunkCell cur = queue.removeFirst();
                        pocket.add(cur);
                        if (pocket.size() > MAX_INTER_REGION_GAP_CHUNKS) {
                            enclosed = false;
                            break;
                        }
                        for (ChunkCell n : neighbors(cur)) {
                            Integer owner = cellOwner.get(n);
                            if (owner != null) {
                                touching.add(owner);
                                continue;
                            }
                            if (!samples.containsKey(n) || forbidden.contains(n)) {
                                enclosed = false;
                                continue;
                            }
                            if (visited.add(n)) {
                                queue.add(n);
                            }
                        }
                    }
                    if (!enclosed || touching.size() < 2) continue;

                    // 逐层从贴近已有区域的边界向内分配，保证每个补入区块都与目标区域 4-连通
                    Set<ChunkCell> remaining = new LinkedHashSet<>(pocket);
                    while (!remaining.isEmpty()) {
                        boolean progressed = false;
                        Iterator<ChunkCell> it = remaining.iterator();
                        while (it.hasNext()) {
                            ChunkCell cell = it.next();
                            Map<Integer, Integer> borderCounts = new HashMap<>();
                            for (ChunkCell n : neighbors(cell)) {
                                Integer owner = cellOwner.get(n);
                                if (owner != null) borderCounts.merge(owner, 1, Integer::sum);
                            }
                            if (borderCounts.isEmpty()) continue;
                            List<TerrainKind> cellPrio = priorities.getOrDefault(cell, List.of());
                            int bestOwner = -1;
                            int bestScore = Integer.MIN_VALUE;
                            for (var entry : borderCounts.entrySet()) {
                                int ownerIdx = entry.getKey();
                                int prioIdx = cellPrio.indexOf(candidates.get(ownerIdx).kind());
                                int prioBonus = prioIdx >= 0 ? (1000 - prioIdx * 100) : 0;
                                int score = prioBonus + entry.getValue();
                                if (score > bestScore) {
                                    bestScore = score;
                                    bestOwner = ownerIdx;
                                }
                            }
                            if (bestOwner >= 0) {
                                expanded.get(bestOwner).add(cell);
                                cellOwner.put(cell, bestOwner);
                                modified[bestOwner] = true;
                                it.remove();
                                progressed = true;
                            }
                        }
                        if (!progressed) break;
                    }
                }
            }
        }

        List<Candidate> result = new ArrayList<>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            Candidate orig = candidates.get(i);
            result.add(modified[i] ? candidate(orig.kind(), expanded.get(i), samples) : orig);
        }
        return result;
    }

    private static Candidate tryPromoteHole(
            Set<ChunkCell> hole,
            Map<ChunkCell, TerrainSample> samples,
            AutoConfig config) {
        if (hole.isEmpty()) return null;

        Map<TerrainKind, Integer> kindCounts = new HashMap<>();
        for (ChunkCell c : hole) {
            TerrainSample s = samples.get(c);
            if (s != null) {
                kindCounts.merge(s.kind(), 1, Integer::sum);
            }
        }

        TerrainKind dominant = kindCounts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(TerrainKind.OTHER);

        if (dominant == TerrainKind.OTHER || dominant == TerrainKind.RIVER) {
            return null;
        }

        if (dominant.water() && dominant != TerrainKind.LAKE) {
            return null;
        }

        Candidate c = candidate(dominant, hole, samples);
        if (config.qualifies(dominant, c.span())) {
            return c;
        }
        return null;
    }

    static List<ChunkCell> neighbors8(ChunkCell c) {
        return List.of(
                new ChunkCell(c.x() - 1, c.z()),     new ChunkCell(c.x() + 1, c.z()),
                new ChunkCell(c.x(), c.z() - 1),     new ChunkCell(c.x(), c.z() + 1),
                new ChunkCell(c.x() - 1, c.z() - 1), new ChunkCell(c.x() + 1, c.z() - 1),
                new ChunkCell(c.x() - 1, c.z() + 1), new ChunkCell(c.x() + 1, c.z() + 1)
        );
    }

    private static boolean enclosed(Set<ChunkCell> cells, Map<ChunkCell, TerrainSample> samples) {
        for (ChunkCell c : cells) for (ChunkCell n : neighbors(c)) if (!cells.contains(n)) {
            TerrainSample s = samples.get(n);
            if (s == null || s.kind().water() || s.kind() == TerrainKind.OTHER) return false;
        }
        return true;
    }

    private static boolean unlocked(Map<ChunkCell, TerrainSample> samples, int threshold) {
        Set<ChunkCell> remaining = new HashSet<>(samples.keySet());
        for (ChunkCell start : samples.keySet()) {
            if (!remaining.remove(start)) continue;
            ArrayDeque<ChunkCell> pending = new ArrayDeque<>();
            pending.add(start);
            int minX = start.x(), maxX = minX, minZ = start.z(), maxZ = minZ;
            while (!pending.isEmpty()) {
                ChunkCell c = pending.removeFirst();
                minX = Math.min(minX, c.x());
                maxX = Math.max(maxX, c.x());
                minZ = Math.min(minZ, c.z());
                maxZ = Math.max(maxZ, c.z());
                for (ChunkCell n : neighbors(c)) if (remaining.remove(n)) pending.add(n);
            }
            if (16L * Math.max((long)maxX - minX + 1, (long)maxZ - minZ + 1) >= threshold) return true;
        }
        return false;
    }

    static List<ChunkCell> neighbors(ChunkCell c) {
        return List.of(new ChunkCell(c.x() - 1, c.z()), new ChunkCell(c.x() + 1, c.z()),
                new ChunkCell(c.x(), c.z() - 1), new ChunkCell(c.x(), c.z() + 1));
    }
}
