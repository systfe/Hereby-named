package dev.herebynamed.domain;

import dev.herebynamed.auto.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TerrainCompatibilityTest {
    @TempDir Path directory;
    @Test void modTagsAndUntaggedFlowerNamesWorkAndPlayerOverridesWin() {
        AutoConfig config=new AutoConfig();
        assertEquals(TerrainKind.FLOWER,TerrainClassifier.classify("mysticsbiomes:lavender_meadow",Set.of(),0.7f,0,config));
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("test:wooded_place",Set.of("c:is_mountain/slope","minecraft:is_forest"),0.7f,0,config));
        assertEquals(TerrainKind.FROZEN_OCEAN,TerrainClassifier.classify("test:blue_water",Set.of("minecraft:is_ocean"),0,0,config));
        assertEquals(TerrainKind.OTHER,TerrainClassifier.classify("test:unknown",Set.of(),0.7f,0,config));
        config.biomeRules=List.of(new AutoConfig.BiomeRule("test:unknown",TerrainKind.FOREST));
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("test:unknown",Set.of(),0.7f,0,config));
    }

    @Test void popularModdedBiomesClassifyIntoAppropriateSurfaceKindsAndExcludeCaves() {
        AutoConfig config=new AutoConfig();
        // Caves / underground remain OTHER
        assertEquals(TerrainKind.OTHER,TerrainClassifier.classify("terralith:amethyst_caves",Set.of(),0.8f,0,config));
        assertEquals(TerrainKind.OTHER,TerrainClassifier.classify("galosphere:crystal_canyons",Set.of(),0.5f,0,config));
        assertEquals(TerrainKind.OTHER,TerrainClassifier.classify("yungscavebiomes:frosted_caves",Set.of(),0.5f,0,config));
        assertEquals(TerrainKind.OTHER,TerrainClassifier.classify("minecraft:dripstone_caves",Set.of(),0.8f,0,config));
        assertEquals(TerrainKind.OTHER,TerrainClassifier.classify("biomesoplenty:glowing_grotto",Set.of(),0.5f,0,config));

        // Mountains / Cliffs / Spires / Slopes / Volcanoes
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("terralith:white_cliffs",Set.of(),0.4f,0,config));
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("terralith:bryce_canyon",Set.of(),2.0f,0,config));
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("terralith:stony_spires",Set.of(),0.7f,0,config));
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("biomesoplenty:jade_cliffs",Set.of(),0.8f,0,config));
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("biomesoplenty:volcano",Set.of(),0.95f,0,config));
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("regions_unexplored:pine_slopes",Set.of(),0.4f,0,config));
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("natures_spirit:white_cliffs",Set.of(),0.95f,0,config));

        // Forests / Glades / Orchards / Gardens / Shields
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("minecraft:pale_garden",Set.of(),0.7f,0,config));
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("biomesoplenty:aspen_glade",Set.of(),0.4f,0,config));
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("biomeswevegone:enchanted_tangle",Set.of(),0.8f,0,config));
        assertEquals(List.of(TerrainKind.PLAIN,TerrainKind.FOREST,TerrainKind.FLOWER),
                TerrainClassifier.classifyPriorities("terralith:shield",Set.of(),0.4f,0,config));
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("plaincraft_erdtree_sanctuary:erdtree_sanctuary",Set.of(),0.65f,0,config));

        // Plains / Valleys / Basins / Swamps / Wetlands / Beaches
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("minecraft:swamp",Set.of(),0.8f,0,config));
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("biomesoplenty:bayou",Set.of(),0.95f,0,config));
        assertEquals(TerrainKind.PLAIN,TerrainClassifier.classify("biomesoplenty:field",Set.of("c:is_forest"),0.7f,0,config));
        assertEquals(TerrainKind.PLAIN,TerrainClassifier.classify("biomeswevegone:cypress_swamplands",Set.of(),0.8f,0,config));
        assertEquals(TerrainKind.PLAIN,TerrainClassifier.classify("terralith:lush_valley",Set.of(),0.4f,0,config));
        assertEquals(TerrainKind.PLAIN,TerrainClassifier.classify("biomesoplenty:origin_valley",Set.of(),0.6f,0,config));
        assertEquals(TerrainKind.PLAIN,TerrainClassifier.classify("regions_unexplored:ancient_delta",Set.of(),1.1f,0,config));
        assertEquals(TerrainKind.PLAIN,TerrainClassifier.classify("terralith:gravel_beach",Set.of(),0.8f,0,config));

        // Deserts / Dunes / Sands / Oasis
        assertEquals(TerrainKind.DESERT,TerrainClassifier.classify("terralith:sandstone_valley",Set.of(),2.0f,0,config));
        assertEquals(TerrainKind.DESERT,TerrainClassifier.classify("terralith:ancient_sands",Set.of(),2.0f,0,config));
        assertEquals(TerrainKind.DESERT,TerrainClassifier.classify("terralith:red_oasis",Set.of(),2.0f,0,config));
        assertEquals(TerrainKind.DESERT,TerrainClassifier.classify("biomesoplenty:dryland",Set.of(),0.85f,0,config));
        assertEquals(TerrainKind.DESERT,TerrainClassifier.classify("mysticsbiomes:lush_oasis",Set.of(),1.7f,0,config));

        // Water / Lakes / Lagoons / Reefs
        assertEquals(TerrainKind.LAKE,TerrainClassifier.classify("mysticsbiomes:lagoon",Set.of(),1.3f,0,config));
        assertEquals(TerrainKind.LAKE,TerrainClassifier.classify("biomesoplenty:hot_springs",Set.of(),0.17f,0,config));
        assertEquals(TerrainKind.OCEAN,TerrainClassifier.classify("regions_unexplored:rocky_reef",Set.of(),0.8f,0,config));
        assertEquals(TerrainKind.OCEAN,TerrainClassifier.classify("regions_unexplored:hyacinth_deeps",Set.of(),0.5f,0,config));
    }
    @Test void disposableSurfaceCachePreservesNegativeCoordinatesAndHonorsMemoryLimit() throws Exception {
        Map<ChunkCell,TerrainSample> samples=new LinkedHashMap<>();
        samples.put(new ChunkCell(-12,36),new TerrainSample("test:forest",TerrainKind.FOREST,0.7f,2400));
        samples.put(new ChunkCell(3,-9),new TerrainSample("test:cold",TerrainKind.FROZEN_OCEAN,0,TerrainSample.UNKNOWN_HEIGHT));
        Path path=directory.resolve("surface.gz");SurfaceCache.save(path,samples);
        assertEquals(samples,SurfaceCache.load(path,10));assertEquals(1,SurfaceCache.load(path,1).size());
    }

    @Test void northlandTakesColdNonMountainNonOceanBiomesAfterExplicitRules() {
        AutoConfig config=new AutoConfig();
        assertEquals(TerrainKind.NORTHLAND,TerrainClassifier.classify("test:pine_forest",Set.of("c:is_forest"),0,0,config));
        assertEquals(TerrainKind.NORTHLAND,TerrainClassifier.classify("test:frozen_lake",Set.of(),0,0,config));
        assertEquals(TerrainKind.NORTHLAND,TerrainClassifier.classify("test:river",Set.of("minecraft:is_river"),0,0,config));
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("test:mountain",Set.of(),0,0,config));
        assertEquals(TerrainKind.FROZEN_OCEAN,TerrainClassifier.classify("test:frozen_ocean",Set.of("minecraft:is_ocean"),0,0,config));
        config.biomeRules=List.of(new AutoConfig.BiomeRule("test:pine_forest",TerrainKind.FOREST));
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("test:pine_forest",Set.of(),0,0,config));
    }

    @Test void coldForestAndPlainSamplesAnalyzeAsOneNorthlandCandidate() {
        AutoConfig config=new AutoConfig();config.unlockSpan=256;
        config.thresholds.northland=new AutoConfig.Threshold(256,0);
        Map<ChunkCell,TerrainSample> samples=new HashMap<>();
        for(int x=0;x<20;x++) samples.put(new ChunkCell(x,0),new TerrainSample("test:cold_"+(x/4),
                x<10?TerrainKind.FOREST:TerrainKind.PLAIN,0,70));
        var result=new TerrainAnalysis().analyze(samples,config);
        assertEquals(1,result.candidates().size());assertEquals(TerrainKind.NORTHLAND,result.candidates().get(0).kind());
        assertEquals(20,result.candidates().get(0).cells().size());
    }

    @Test void anExplicitColdBiomeRuleKeepsItsRequestedCategoryInsteadOfNorthland() {
        AutoConfig config=new AutoConfig();config.unlockSpan=256;
        config.biomeRules=List.of(new AutoConfig.BiomeRule("test:cold_woods",TerrainKind.FOREST));
        config.thresholds.forest=new AutoConfig.Threshold(256,0);
        Map<ChunkCell,TerrainSample> samples=new HashMap<>();
        for(int x=0;x<20;x++) samples.put(new ChunkCell(x,0),new TerrainSample("test:cold_woods",TerrainKind.NORTHLAND,0,70));
        var result=new TerrainAnalysis().analyze(samples,config);
        assertEquals(List.of(TerrainKind.FOREST),result.candidates().stream().map(TerrainAnalysis.Candidate::kind).toList());
    }
    @Test void denseAndScatteredMapsStayBoundedAndKeepNaturalBoundaries() {
        Map<ChunkCell,TerrainSample> map=new HashMap<>();
        for(int x=0;x<256;x++) for(int z=0;z<256;z++) map.put(new ChunkCell(x,z),new TerrainSample("test:forest",TerrainKind.FOREST,0.7f,80));
        long start=System.nanoTime();var result=new TerrainAnalysis().analyze(map,new AutoConfig());
        System.out.println("65536-chunk analysis ms="+(System.nanoTime()-start)/1_000_000.0);
        assertEquals(1,result.candidates().size());assertEquals(65536,result.candidates().get(0).cells().size());
        map.clear();for(int x=0;x<20_000;x++) map.put(new ChunkCell(x*3,x*3),new TerrainSample("test:forest",TerrainKind.FOREST,0.7f,80));
        assertTimeout(java.time.Duration.ofSeconds(10),() -> assertFalse(new TerrainAnalysis().analyze(map,new AutoConfig()).unlocked()));
    }

    @Test void tinyPatchIsAbsorbedIntoEnclosingHostPatch() {
        AutoConfig config=new AutoConfig();config.unlockSpan=256;
        config.thresholds.forest=new AutoConfig.Threshold(256,0);
        Map<ChunkCell,TerrainSample> samples=new HashMap<>();
        // 20x20 grid of forest, with a 1-chunk swamp right in the center (10,10)
        for(int x=0;x<20;x++) for(int z=0;z<20;z++) {
            if(x==10 && z==10) {
                samples.put(new ChunkCell(x,z),new TerrainSample("minecraft:swamp",TerrainKind.PLAIN,0.7f,64));
            } else {
                samples.put(new ChunkCell(x,z),new TerrainSample("minecraft:forest",TerrainKind.FOREST,0.7f,64));
            }
        }
        var result=new TerrainAnalysis().analyze(samples,config);
        assertEquals(1,result.candidates().size());
        assertEquals(TerrainKind.FOREST,result.candidates().get(0).kind());
        // Center swamp chunk was absorbed into the forest candidate!
        assertTrue(result.candidates().get(0).cells().contains(new ChunkCell(10,10)));
    }

    @Test void biomeOverridesTakePrecedenceOverRulesAndDefaults() {
        AutoConfig config=new AutoConfig();
        config.biomeOverrides.put("minecraft:plains","MOUNTAIN");
        assertEquals(TerrainKind.MOUNTAIN,TerrainClassifier.classify("minecraft:plains",Set.of(),0.8f,0,config));
    }

    @Test void defaultOverridesMatchCuratedWorldDefaults() throws Exception {
        java.nio.file.Files.writeString(directory.resolve("automatic.json"),
                "{\"biomeOverrides\":{\"custom:example\":\"FOREST\"}}");
        AutoConfig loaded=AutoConfig.load(directory);
        assertEquals(TerrainKind.DESERT,TerrainClassifier.classify("biomesoplenty:wasteland",Set.of(),0.8f,0,loaded));
        assertEquals(List.of(TerrainKind.PLAIN,TerrainKind.MOUNTAIN,TerrainKind.DESERT,TerrainKind.FOREST,TerrainKind.FLOWER,TerrainKind.NORTHLAND),
                TerrainClassifier.classifyPriorities("minecraft:stony_shore",Set.of(),0.2f,0,loaded));
        assertEquals(TerrainKind.PLAIN,TerrainClassifier.classify("biomesoplenty:field",Set.of("c:is_forest"),0.7f,0,loaded));
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("biomesoplenty:bayou",Set.of(),0.95f,0,loaded));
        assertEquals(TerrainKind.FOREST,TerrainClassifier.classify("custom:example",Set.of(),0.7f,0,loaded));
    }

    @Test void defaultMultiPriorityBiomesMatchConfiguredOrdering() {
        AutoConfig config=new AutoConfig();
        assertEquals(List.of(TerrainKind.NORTHLAND,TerrainKind.FOREST),
                TerrainClassifier.classifyPriorities("biomesoplenty:snowy_fir_clearing",Set.of(),-0.25f,0,config));
        assertEquals(List.of(TerrainKind.NORTHLAND,TerrainKind.FOREST),
                TerrainClassifier.classifyPriorities("biomesoplenty:auroral_garden",Set.of(),-0.25f,0,config));
        assertEquals(List.of(TerrainKind.PLAIN),
                TerrainClassifier.classifyPriorities("minecraft:savanna",Set.of("minecraft:is_savanna"),2.0f,0,config));
        assertEquals(List.of(TerrainKind.PLAIN,TerrainKind.MOUNTAIN),
                TerrainClassifier.classifyPriorities("minecraft:savanna_plateau",Set.of(),2.0f,0,config));
        assertEquals(List.of(TerrainKind.PLAIN,TerrainKind.FLOWER),
                TerrainClassifier.classifyPriorities("biomesoplenty:lush_savanna",Set.of(),2.0f,0,config));
        assertEquals(List.of(TerrainKind.DESERT,TerrainKind.PLAIN),
                TerrainClassifier.classifyPriorities("biomesoplenty:wasteland",Set.of(),0.8f,0,config));
        assertEquals(List.of(TerrainKind.PLAIN,TerrainKind.FOREST),
                TerrainClassifier.classifyPriorities("biomesoplenty:shrubland",Set.of(),0.7f,0,config));
        assertEquals(List.of(TerrainKind.FLOWER,TerrainKind.PLAIN),
                TerrainClassifier.classifyPriorities("minecraft:flower_forest",Set.of("minecraft:is_flower_forest"),0.7f,0,config));
        assertEquals(List.of(TerrainKind.PLAIN,TerrainKind.MOUNTAIN),
                TerrainClassifier.classifyPriorities("terralith:highlands",Set.of(),0.5f,0,config));
        assertEquals(List.of(TerrainKind.FOREST,TerrainKind.PLAIN),
                TerrainClassifier.classifyPriorities("biomesoplenty:orchard",Set.of(),0.7f,0,config));
    }

    @Test void waterfallPriorityFallsBackToSecondaryKindAndRespectsUnselectedExclusion() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=64;
        config.thresholds.northland=new AutoConfig.Threshold(1500,0);
        config.thresholds.forest=new AutoConfig.Threshold(1000,0);
        // Explicitly disallow absorption for custom:excluded
        config.biomeOverrides.put("custom:excluded","");

        // 70x20 chunks = 1120 blocks span (< 1500 northland threshold, >= 1000 forest threshold)
        Map<ChunkCell,TerrainSample> samples=new HashMap<>();
        for(int x=0;x<70;x++) for(int z=0;z<20;z++) {
            if(x==35 && z==10) {
                samples.put(new ChunkCell(x,z),new TerrainSample("custom:excluded",TerrainKind.OTHER,0.7f,64));
            } else {
                samples.put(new ChunkCell(x,z),new TerrainSample("biomesoplenty:snowy_fir_clearing",TerrainKind.NORTHLAND,-0.25f,70));
            }
        }
        var result=new TerrainAnalysis().analyze(samples,config);
        assertEquals(1,result.candidates().size());
        assertEquals(TerrainKind.FOREST,result.candidates().get(0).kind(),
                "Cold fir forest below northland threshold must fall back to secondary FOREST priority");
        assertFalse(result.candidates().get(0).cells().contains(new ChunkCell(35,10)),
                "Biome with empty priority list must not be absorbed by any auto region");

        // When northland threshold IS met (1000), primary NORTHLAND wins over secondary FOREST
        config.thresholds.northland=new AutoConfig.Threshold(1000,0);
        var primaryResult=new TerrainAnalysis().analyze(samples,config);
        assertEquals(1,primaryResult.candidates().size());
        assertEquals(TerrainKind.NORTHLAND,primaryResult.candidates().get(0).kind());
    }

    @Test void shoreBiomesCannotStandAloneAndOnlyAbsorbBelowOneThirdArea() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=64;
        config.thresholds.plain=new AutoConfig.Threshold(320,0);

        // 1) Pure stony_shore of span 480 (> 320): must NOT create a standalone region
        Map<ChunkCell,TerrainSample> pureShore=new HashMap<>();
        for(int x=0;x<30;x++) for(int z=0;z<10;z++)
            pureShore.put(new ChunkCell(x,z),new TerrainSample("minecraft:stony_shore",TerrainKind.PLAIN,0.2f,64));
        assertTrue(new TerrainAnalysis().analyze(pureShore,config).candidates().isEmpty(),
                "Standalone stony_shore must never create a region");

        // 2) Plains (24x10=240) + stony_shore (6x10=60 => 60/300 = 20% < 1/3): shore IS absorbed
        Map<ChunkCell,TerrainSample> smallShore=new HashMap<>();
        for(int x=0;x<30;x++) for(int z=0;z<10;z++) {
            String biome=x<24?"minecraft:plains":"minecraft:stony_shore";
            smallShore.put(new ChunkCell(x,z),new TerrainSample(biome,TerrainKind.PLAIN,0.7f,64));
        }
        var absorbed=new TerrainAnalysis().analyze(smallShore,config).candidates();
        assertEquals(1,absorbed.size());
        assertEquals(300,absorbed.get(0).cells().size(), "Shore < 1/3 area should be absorbed");

        // 3) Plains (15x10=150) + stony_shore (15x10=150 => 50% >= 1/3): shore must NOT be absorbed (and plains span 240 < 320)
        Map<ChunkCell,TerrainSample> largeShore=new HashMap<>();
        for(int x=0;x<30;x++) for(int z=0;z<10;z++) {
            String biome=x<15?"minecraft:plains":"minecraft:stony_shore";
            largeShore.put(new ChunkCell(x,z),new TerrainSample(biome,TerrainKind.PLAIN,0.7f,64));
        }
        assertTrue(new TerrainAnalysis().analyze(largeShore,config).candidates().isEmpty(),
                "Shore >= 1/3 area must not be absorbed or inflate plains span");
    }

    @Test void desertSuffixUsesWastelandWhenBadlandsOrWastelandDominates() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=64;
        config.thresholds.desert=new AutoConfig.Threshold(320,0);
        config.names=List.of(new AutoConfig.Name("卡兰迪",List.of(),List.of()));

        Map<ChunkCell,TerrainSample> badlandsSamples=new HashMap<>();
        for(int x=0;x<25;x++) for(int z=0;z<10;z++) {
            String biome=x<18?"minecraft:badlands":"minecraft:desert";
            badlandsSamples.put(new ChunkCell(x,z),new TerrainSample(biome,TerrainKind.DESERT,2.0f,70));
        }
        var badlandsCand=new TerrainAnalysis().analyze(badlandsSamples,config).candidates().get(0);
        assertTrue(badlandsCand.wastelandDominant());
        assertEquals("卡兰迪荒漠",AutoNames.choose(badlandsCand,new RegionBook(),config,new Random(1)).orElseThrow());

        // Existing automatic region "拉文纳沙漠" automatically updates suffix to "拉文纳荒漠" when wasteland dominates
        RegionBook existingBook=new RegionBook();
        existingBook.automate("DESERT:HOT","拉文纳沙漠",0xd8b679,badlandsCand.cells());
        assertEquals("拉文纳荒漠",AutoNames.choose(badlandsCand,existingBook,config,new Random(1)).orElseThrow());

        Map<ChunkCell,TerrainSample> sandySamples=new HashMap<>();
        for(int x=0;x<25;x++) for(int z=0;z<10;z++) {
            String biome=x<5?"minecraft:badlands":"minecraft:desert";
            sandySamples.put(new ChunkCell(x,z),new TerrainSample(biome,TerrainKind.DESERT,2.0f,70));
        }
        var sandyCand=new TerrainAnalysis().analyze(sandySamples,config).candidates().get(0);
        assertFalse(sandyCand.wastelandDominant());
        assertEquals("卡兰迪沙漠",AutoNames.choose(sandyCand,new RegionBook(),config,new Random(1)).orElseThrow());

        assertTrue(TerrainClassifier.isWastelandBiome("terralith:gravel_desert"));
        assertTrue(TerrainClassifier.isWastelandBiome("terralith:sandstone_valley"));
        assertTrue(TerrainClassifier.isWastelandBiome("terralith:ashen_savanna"));
        assertFalse(TerrainClassifier.isWastelandBiome("minecraft:desert"));
    }

    @Test void skylandsFollowSubsidiaryRuleAndAbsorbIntoOceanBelowOneThird() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=64;
        config.thresholds.ocean=new AutoConfig.Threshold(320,0);

        // Standalone skylands_winter must NOT create any region
        Map<ChunkCell,TerrainSample> standalone=new HashMap<>();
        for(int x=0;x<25;x++) for(int z=0;z<10;z++)
            standalone.put(new ChunkCell(x,z),new TerrainSample("terralith:skylands_winter",TerrainKind.OCEAN,0.0f,180));
        assertTrue(new TerrainAnalysis().analyze(standalone,config).candidates().isEmpty(),
                "Standalone skylands must never create a region");

        // Small skylands (< 1/3) hovering over a large ocean IS absorbed into the ocean
        Map<ChunkCell,TerrainSample> overOcean=new HashMap<>();
        for(int x=0;x<25;x++) for(int z=0;z<10;z++) {
            String biome=(x>=10 && x<13 && z>=3 && z<6)?"terralith:skylands_winter":"minecraft:ocean";
            overOcean.put(new ChunkCell(x,z),new TerrainSample(biome,TerrainKind.OCEAN,0.5f,63));
        }
        var cands=new TerrainAnalysis().analyze(overOcean,config).candidates();
        assertEquals(1,cands.size());
        assertEquals(TerrainKind.OCEAN,cands.get(0).kind());
        assertEquals(250,cands.get(0).cells().size());
    }

    @Test void riversAreExemptForLakesButSubsidiaryBelowOneThirdForLandAndDoNotWidenNecks() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=64;
        config.thresholds.plain=new AutoConfig.Threshold(320,0);
        config.thresholds.lake=new AutoConfig.Threshold(160,2000);

        // 1) Lake composed 100% of warm_river (LAKE override): exempt from 1/3 cap -> still forms LAKE
        Map<ChunkCell,TerrainSample> riverLake=new HashMap<>();
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
            boolean border=x==0 || x==15 || z==0 || z==15;
            riverLake.put(new ChunkCell(x,z),border
                    ? new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.7f,70)
                    : new TerrainSample("terralith:warm_river",TerrainKind.LAKE,0.8f,62));
        }
        var lakeCands=new TerrainAnalysis().analyze(riverLake,config).candidates().stream()
                .filter(c -> c.kind()==TerrainKind.LAKE).toList();
        assertEquals(1,lakeCands.size(), "Lakes must absorb rivers without being blocked by the 1/3 cap");

        // 2) Two 20x10 plains bodies connected by a 2-chunk-wide plain corridor + 1-chunk adjacent river (total 3 chunks wide)
        //    River must NOT widen the corridor into core cells -> splitNecks must separate the two plains!
        Map<ChunkCell,TerrainSample> necked=new HashMap<>();
        for(int x=0;x<20;x++) for(int z=0;z<10;z++)
            necked.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.7f,64));
        for(int x=26;x<46;x++) for(int z=0;z<10;z++)
            necked.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.7f,64));
        for(int x=20;x<26;x++) {
            necked.put(new ChunkCell(x,4),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.7f,64));
            necked.put(new ChunkCell(x,5),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.7f,64));
            necked.put(new ChunkCell(x,6),new TerrainSample("minecraft:river",TerrainKind.PLAIN,0.7f,62));
        }
        var plainCands=new TerrainAnalysis().analyze(necked,config).candidates().stream()
                .filter(c -> c.kind()==TerrainKind.PLAIN).toList();
        assertEquals(2,plainCands.size(), "Adjacent river must not prevent splitNecks from severing a 2-chunk land corridor");
    }

    @Test void lakePriorityRiverStillBridgesLandAndAbsorbsIntoSinglePatch() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=64;
        config.thresholds.plain=new AutoConfig.Threshold(320,0);
        config.thresholds.forest=new AutoConfig.Threshold(320,0);
        // 默认配置下 minecraft:river 第一优先级为 LAKE；未围成独立湖泊时仍须作为陆地跨河桥梁
        assertEquals(TerrainKind.LAKE,TerrainClassifier.classify("minecraft:river",Set.of("minecraft:is_river"),0.5f,0,config));

        // 1) 两块平原被 2 区块宽未封闭河流隔开 -> 合并为一个完整平原并吸收中间河道
        Map<ChunkCell,TerrainSample> splitPlains=new HashMap<>();
        for(int x=0;x<12;x++) for(int z=0;z<10;z++)
            splitPlains.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        for(int x=14;x<26;x++) for(int z=0;z<10;z++)
            splitPlains.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        for(int x=12;x<14;x++) for(int z=-2;z<12;z++)
            splitPlains.put(new ChunkCell(x,z),new TerrainSample("minecraft:river",TerrainKind.LAKE,0.5f,62));
        var plainCands=new TerrainAnalysis().analyze(splitPlains,config).candidates().stream()
                .filter(c -> c.kind()==TerrainKind.PLAIN).toList();
        assertEquals(1,plainCands.size(),"Unclaimed LAKE-priority river must bridge split plains");
        assertTrue(plainCands.get(0).cells().contains(new ChunkCell(12,5)));
        assertTrue(plainCands.get(0).cells().contains(new ChunkCell(13,5)));

        // 2) 单一森林板块中间伸入 2 区块宽河道（C 形半切开）-> 内部河道被森林吸收
        Map<ChunkCell,TerrainSample> notchedForest=new HashMap<>();
        for(int x=0;x<24;x++) for(int z=0;z<12;z++) {
            boolean river=(x==11 || x==12) && z<8;
            notchedForest.put(new ChunkCell(x,z),river
                    ? new TerrainSample("regions_unexplored:muddy_river",TerrainKind.LAKE,0.6f,62)
                    : new TerrainSample("minecraft:forest",TerrainKind.FOREST,0.7f,70));
        }
        var forestCands=new TerrainAnalysis().analyze(notchedForest,config).candidates().stream()
                .filter(c -> c.kind()==TerrainKind.FOREST).toList();
        assertEquals(1,forestCands.size());
        assertTrue(forestCands.get(0).cells().contains(new ChunkCell(11,4)),
                "River carving halfway into a single forest patch must be absorbed");
    }

    @Test void neckCutWidthMorphologicalOpeningSeversCorridorsAndTrimsThinTails() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=64;
        config.thresholds.plain=new AutoConfig.Threshold(300,0);
        assertEquals(4,config.neckCutWidth);

        // 1) 宽度 3 区块的走廊（< 4）连接两个 20x10 主体 -> 切开成两个独立平原且不回填走廊
        Map<ChunkCell,TerrainSample> narrowCorridor=new HashMap<>();
        for(int x=0;x<20;x++) for(int z=0;z<10;z++)
            narrowCorridor.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        for(int x=28;x<48;x++) for(int z=0;z<10;z++)
            narrowCorridor.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        for(int x=20;x<28;x++) for(int z=3;z<6;z++)
            narrowCorridor.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        var severed=new TerrainAnalysis().analyze(narrowCorridor,config).candidates();
        assertEquals(2,severed.size(),"3-chunk corridor must be severed when neckCutWidth=4");
        assertEquals(200,severed.get(0).cells().size());
        assertEquals(200,severed.get(1).cells().size());

        // 2) 同样形状但走廊宽 4 区块（== 4）-> 保持连通为一个区域
        for(int x=20;x<28;x++)
            narrowCorridor.put(new ChunkCell(x,6),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        var joined=new TerrainAnalysis().analyze(narrowCorridor,config).candidates();
        assertEquals(1,joined.size(),"4-chunk corridor must stay connected when neckCutWidth=4");

        // 3) 单个 20x10 主体带 3 区块宽、15 区块长的细长尾端 -> 尾端被裁切
        Map<ChunkCell,TerrainSample> tailed=new HashMap<>();
        for(int x=0;x<20;x++) for(int z=0;z<10;z++)
            tailed.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        for(int x=20;x<35;x++) for(int z=3;z<6;z++)
            tailed.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        var trimmed=new TerrainAnalysis().analyze(tailed,config).candidates();
        assertEquals(1,trimmed.size());
        assertEquals(200,trimmed.get(0).cells().size(),"Thin <4-chunk tail must be trimmed");
    }

    @Test void neckCutWidthAndRegionFillOpacityValidateAndCopy() {
        AutoConfig config=new AutoConfig();
        assertEquals(4,config.neckCutWidth);
        assertEquals(20,config.regionFillOpacityPercent);
        assertEquals(2,config.regionBorderWidth);
        assertEquals(700,config.thresholds.lake.minimumSpan());
        assertEquals(600,config.thresholds.mountain.minimumSpan());
        assertEquals(1500,config.thresholds.plain.minimumSpan());
        assertEquals(1500,config.thresholds.forest.minimumSpan());
        assertEquals(1200,config.thresholds.flower.minimumSpan());
        assertEquals(85,config.mapFontOpacityPercent);
        assertTrue(config.suppressDeletedRegions);
        assertEquals(List.of(TerrainKind.FOREST,TerrainKind.FLOWER),
                TerrainClassifier.classifyPriorities("minecraft:cherry_grove",Set.of(),0.5f,0,config));
        assertEquals(List.of(TerrainKind.FLOWER,TerrainKind.FOREST),
                TerrainClassifier.classifyPriorities("biomeswevegone:sakura_grove",Set.of(),0.5f,0,config));

        config.neckCutWidth=6;
        config.regionFillOpacityPercent=45;
        AutoConfig copy=config.copy();
        assertEquals(6,copy.neckCutWidth);
        assertEquals(45,copy.regionFillOpacityPercent);

        copy.neckCutWidth=1;
        assertThrows(IllegalArgumentException.class,copy::validate);
        copy.neckCutWidth=17;
        assertThrows(IllegalArgumentException.class,copy::validate);
        copy.neckCutWidth=4;
        copy.regionFillOpacityPercent=-1;
        assertThrows(IllegalArgumentException.class,copy::validate);
        copy.regionFillOpacityPercent=101;
        assertThrows(IllegalArgumentException.class,copy::validate);
        copy.regionFillOpacityPercent=20;
        copy.regionBorderWidth=0;
        assertDoesNotThrow(copy::validate);
        copy.regionBorderWidth=-1;
        assertThrows(IllegalArgumentException.class,copy::validate);
        copy.regionBorderWidth=7;
        assertThrows(IllegalArgumentException.class,copy::validate);
    }

    @Test void fallbackPriorityBeltMergesIntoExistingSameKindRegionAndBridgesAdjacentPatch() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=64;
        config.thresholds.plain=new AutoConfig.Threshold(320,0);
        config.thresholds.flower=new AutoConfig.Threshold(1200,0);

        // 主平原 (x=0..24, z=0..10, span=400 >= 320，在第 0 轮成区)
        // 中间过渡带 (x=25..31, z=0..10, sunflower_plains = [FLOWER, PLAIN]，未达花甸门槛 1200)
        // 外侧未达门槛平原 (x=32..44, z=0..10, span=208 < 320，第 0 轮孤立落空)
        // 次优先级回退时，sunflower_plains 回退为 PLAIN 后应与已有主平原合并，并把外侧平原一并连入
        Map<ChunkCell,TerrainSample> samples=new HashMap<>();
        for(int z=0;z<10;z++) {
            for(int x=0;x<25;x++)
                samples.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
            for(int x=25;x<32;x++)
                samples.put(new ChunkCell(x,z),new TerrainSample("minecraft:sunflower_plains",TerrainKind.FLOWER,0.8f,64));
            for(int x=32;x<45;x++)
                samples.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        }

        var cands=new TerrainAnalysis().analyze(samples,config).candidates();
        assertEquals(1,cands.size(),"Fallback FLOWER->PLAIN belt must merge into existing PLAIN and bridge outer plains");
        assertEquals(TerrainKind.PLAIN,cands.get(0).kind());
        assertEquals(450,cands.get(0).cells().size());
        assertTrue(cands.get(0).cells().contains(new ChunkCell(28,5)));
        assertTrue(cands.get(0).cells().contains(new ChunkCell(40,5)));
    }

    @Test void enclosedLakeTrimsNarrowRiverTailAndProminentPeakQualifiesAsMountain() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=256;
        config.thresholds.lake=new AutoConfig.Threshold(256,2000);

        // 1) 20x16 宽阔湖体 + 宽度 2 区块、长 20 区块的狭长河道尾端（外围被陆地包围）-> 湖体保留、窄河尾端被切掉
        Map<ChunkCell,TerrainSample> lakeWithTail=new HashMap<>();
        for(int x=-1;x<=40;x++) for(int z=-1;z<=16;z++)
            lakeWithTail.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        for(int x=0;x<20;x++) for(int z=0;z<16;z++)
            lakeWithTail.put(new ChunkCell(x,z),new TerrainSample("minecraft:river",TerrainKind.LAKE,0.5f,62));
        for(int x=20;x<40;x++) for(int z=7;z<9;z++)
            lakeWithTail.put(new ChunkCell(x,z),new TerrainSample("minecraft:river",TerrainKind.LAKE,0.5f,62));
        var lakeCands=new TerrainAnalysis().analyze(lakeWithTail,config).candidates().stream()
                .filter(c -> c.kind()==TerrainKind.LAKE).toList();
        assertEquals(1,lakeCands.size());
        assertEquals(320,lakeCands.get(0).cells().size(),"Narrow river tail must be trimmed from enclosed lake");
        assertFalse(lakeCands.get(0).cells().contains(new ChunkCell(30,7)));

        // 2) 原版高耸独峰（18x10=180 区块，跨度 288 < 600，外围平原 y=64，峰顶 y=175，相对落差 111 >= 70）-> 成山
        Map<ChunkCell,TerrainSample> peak=new HashMap<>();
        for(int x=-1;x<=18;x++) for(int z=-1;z<=10;z++) {
            boolean inside=(x>=0 && x<18 && z>=0 && z<10);
            if(!inside) {
                peak.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
            } else {
                int h=(x>=7 && x<=10 && z>=3 && z<=6)?175:115;
                peak.put(new ChunkCell(x,z),new TerrainSample("minecraft:jagged_peaks",TerrainKind.MOUNTAIN,0.2f,h));
            }
        }
        var mtnCands=new TerrainAnalysis().analyze(peak,config).candidates().stream()
                .filter(c -> c.kind()==TerrainKind.MOUNTAIN).toList();
        assertEquals(1,mtnCands.size(),"Prominent peak (relative relief >= 80, >=64 chunks, span>=minimumSpan) must qualify as MOUNTAIN");

        // 3) 高海拔高原上的低矮土包（基准面 y=120，峰顶 y=155，相对落差仅 35 < 80，跨度 288 < 600）-> 不成山
        Map<ChunkCell,TerrainSample> highPlateauBump=new HashMap<>();
        for(int x=-1;x<=18;x++) for(int z=-1;z<=10;z++) {
            boolean inside=(x>=0 && x<18 && z>=0 && z<10);
            if(!inside) {
                highPlateauBump.put(new ChunkCell(x,z),new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,120));
            } else {
                int h=(x>=7 && x<=10 && z>=3 && z<=6)?155:130;
                highPlateauBump.put(new ChunkCell(x,z),new TerrainSample("minecraft:jagged_peaks",TerrainKind.MOUNTAIN,0.2f,h));
            }
        }
        var bumpCands=new TerrainAnalysis().analyze(highPlateauBump,config).candidates().stream()
                .filter(c -> c.kind()==TerrainKind.MOUNTAIN).toList();
        assertTrue(bumpCands.isEmpty(),"Small bump on high plateau with relative relief < 80 must not qualify as MOUNTAIN");
    }

    @Test void tinyInterRegionNotchesBetweenAdjacentRegionsAreFilledCleanly() {
        AutoConfig config=new AutoConfig();
        config.unlockSpan=256;
        config.minimumSpan=64;
        config.thresholds.plain=new AutoConfig.Threshold(300,0);
        config.thresholds.forest=new AutoConfig.Threshold(300,0);

        // 平原 (x=0..19) 与森林 (x=20..39) 在交界处互相伸出一个 2x2 的小锯齿（会被 4x4 切颈削掉形成两区间 2x2 封闭空隙）
        Map<ChunkCell,TerrainSample> map=new HashMap<>();
        for(int x=0;x<40;x++) for(int z=0;z<20;z++) {
            boolean isForest=x>=20;
            if(x>=18 && x<20 && z>=8 && z<10) isForest=true; // 森林向平原伸出 2x2 小齿
            map.put(new ChunkCell(x,z),isForest
                    ? new TerrainSample("minecraft:forest",TerrainKind.FOREST,0.7f,70)
                    : new TerrainSample("minecraft:plains",TerrainKind.PLAIN,0.8f,64));
        }
        var cands=new TerrainAnalysis().analyze(map,config).candidates();
        assertEquals(2,cands.size());
        long totalClaimed=cands.stream().mapToLong(c -> c.cells().size()).sum();
        assertEquals(800,totalClaimed,"Enclosed 2x2 inter-region notch must be filled with zero gap between plain and forest");
    }
}
