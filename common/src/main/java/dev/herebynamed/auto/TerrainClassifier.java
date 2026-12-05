package dev.herebynamed.auto;

import java.util.*;

/** Names are a conservative fallback for untagged mod biomes, never an altitude assumption. */
public final class TerrainClassifier {
    private TerrainClassifier() { }
    /** 返回显式配置的有序允许类型列表；若该群系未被显式覆盖则返回 null；空列表表示显式拒绝被任何自动区域吸收。 */
    public static List<TerrainKind> explicitPriorities(String id, AutoConfig config) {
        if (config != null && config.biomeOverrides != null && config.biomeOverrides.containsKey(id)) {
            try {
                List<TerrainKind> parsed = AutoConfig.parseKindPriorities(config.biomeOverrides.get(id));
                if (parsed != null) return parsed;
            } catch (Exception ignored) { }
        }
        if (config != null && config.biomeRules != null) {
            for (var rule : config.biomeRules) {
                String pattern = rule.biome();
                if (pattern.endsWith("*") ? id.startsWith(pattern.substring(0, pattern.length() - 1)) : id.equals(pattern)) {
                    return rule.kind() == TerrainKind.OTHER ? List.of() : List.of(rule.kind());
                }
            }
        }
        return null;
    }

    static TerrainKind explicitRule(String id, AutoConfig config) {
        List<TerrainKind> explicit = explicitPriorities(id, config);
        if (explicit == null) return null;
        return explicit.isEmpty() ? TerrainKind.OTHER : explicit.get(0);
    }

    /** 按优先级返回该群系允许被吸收的区域类型列表（空列表表示不归属任何自动区域）。 */
    public static List<TerrainKind> classifyPriorities(String id, Set<String> tags, float temperature, int relief, AutoConfig config) {
        List<TerrainKind> explicit = explicitPriorities(id, config);
        if (explicit != null) return explicit;
        String path = id.substring(id.indexOf(':') + 1);
        if (has(tags, "is_nether", "is_end", "caves", "is_cave")
                || contains(path, "cave", "caves", "grotto", "deep_dark", "chasm", "void", "abyss", "undergrowth", "inferno", "infernal", "spider_nest", "visceral_heap")
                || id.startsWith("galosphere:") || id.startsWith("yungscavebiomes:") || id.startsWith("heaven:")
                || contains(path, "end_corruption", "end_reef", "end_wilds", "blackstone_basin", "placeholder"))
            return List.of();
        if (has(tags, "is_ocean") || contains(path, "ocean", "sea_", "_sea", "reef", "deeps")) {
            boolean frozen = contains(path, "frozen", "icy") || (temperature <= 0.15f && !contains(path, "cold_ocean"));
            return List.of(frozen ? TerrainKind.FROZEN_OCEAN : TerrainKind.OCEAN);
        }
        boolean highland = contains(path, "highland", "highlands", "plateau", "upland");
        if (highland) return List.of(TerrainKind.MOUNTAIN, TerrainKind.PLAIN);
        if (contains(path, "skylands")) {
            return List.of(TerrainKind.OCEAN, TerrainKind.FROZEN_OCEAN, TerrainKind.PLAIN, TerrainKind.MOUNTAIN,
                    TerrainKind.FOREST, TerrainKind.FLOWER, TerrainKind.DESERT, TerrainKind.NORTHLAND);
        }
        if (has(tags, "is_mountain", "is_peak", "is_mountain/peak", "is_mountain/slope")
                || contains(path, "mountain", "mountains", "peaks", "peak", "alpine", "crag", "ridge", "cliff", "cliffs", "canyon", "canyons", "spire", "spires", "slope", "slopes", "hill", "hills", "volcano", "caldera", "crater", "stacks", "barrera", "bluff"))
            return List.of(TerrainKind.MOUNTAIN);

        boolean savanna = has(tags, "is_savanna") || contains(path, "savanna");
        boolean shrubPlain = contains(path, "shrubland", "scrubland", "brushland", "bushland", "chaparral", "moor");
        boolean shore = isShorePath(path);
        boolean plains = has(tags, "is_plains", "is_swamp", "swamps") || savanna || shrubPlain || shore
                || contains(path, "plains", "prairie", "grassland", "steppe", "tundra", "wasteland", "meadow", "pasture", "field", "patch", "greens", "swamp", "swamplands", "marsh", "bog", "fen", "bayou", "wetland", "wetlands", "floodplain", "floodlands", "valley", "vale", "basin", "lowlands", "delta", "gour", "wilds", "island", "islands", "isle", "isles", "yellowstone");
        boolean forestLike = has(tags, "is_forest", "is_taiga", "is_jungle")
                || contains(path, "forest", "woodland", "woods", "wooded", "grove", "rainforest", "taiga", "jungle", "thicket", "redwood", "old_growth", "bamboo", "glade", "clearing", "orchard", "covert", "boreal", "tangle", "garden", "shield", "tropics", "erdtree", "canopy", "timber", "fir", "auroral");
        boolean wasteland = has(tags, "is_badlands") || isWastelandPath(path);

        // 石岸、沙滩等海岸群系默认允许被任意陆地类型吸收（但不可单独成区，且占比须小于区域面积 1/3）
        if (shore) {
            return temperature <= 0.15f
                    ? List.of(TerrainKind.NORTHLAND, TerrainKind.PLAIN, TerrainKind.MOUNTAIN, TerrainKind.FOREST, TerrainKind.FLOWER, TerrainKind.DESERT)
                    : List.of(TerrainKind.PLAIN, TerrainKind.MOUNTAIN, TerrainKind.FOREST, TerrainKind.FLOWER, TerrainKind.DESERT, TerrainKind.NORTHLAND);
        }

        if (plains && relief >= 32) return List.of(TerrainKind.MOUNTAIN, TerrainKind.PLAIN);
        if (temperature <= 0.15f && relief >= 48 && !forestLike && !contains(path, "swamp", "marsh", "cave", "beach", "shore"))
            return List.of(TerrainKind.MOUNTAIN);
        // 寒带林地（冷杉林、极光森林、寒带针叶林等）：最高优先级北地，其次森林
        if (temperature <= 0.15f && forestLike) return List.of(TerrainKind.NORTHLAND, TerrainKind.FOREST);
        if (temperature <= 0.15f) return List.of(TerrainKind.NORTHLAND);
        if (has(tags, "is_river") || contains(path, "river", "stream")) return List.of(TerrainKind.RIVER);
        if (contains(path, "lake", "lagoon", "hot_springs")) return List.of(TerrainKind.LAKE);
        // 花草甸所属全部群系：花草甸 > 原野
        if (has(tags, "is_floral", "is_flower_forest")
                || contains(path, "flower", "blossom", "lavender", "bloom", "sakura", "floral", "orchid", "poppy", "tulip", "dandelion", "clover"))
            return List.of(TerrainKind.FLOWER, TerrainKind.PLAIN);
        // 荒漠：沙漠 > 原野
        if (wasteland) return List.of(TerrainKind.DESERT, TerrainKind.PLAIN);
        if (has(tags, "is_desert") || contains(path, "desert", "dunes", "outback", "arid", "mesa", "sands", "oasis", "dryland", "drylands"))
            return List.of(TerrainKind.DESERT);
        // 果园：森林 > 原野
        if (contains(path, "orchard")) return List.of(TerrainKind.FOREST, TerrainKind.PLAIN);
        if (forestLike) return List.of(TerrainKind.FOREST);
        // 灌木丛原野/平原：原野 > 森林；热带草原归属原野（不再归入沙漠）
        if (shrubPlain) return List.of(TerrainKind.PLAIN, TerrainKind.FOREST);
        if (plains) return List.of(TerrainKind.PLAIN);
        if (relief >= 48 && !contains(path, "swamp", "marsh", "cave", "beach", "shore")) return List.of(TerrainKind.MOUNTAIN);
        return List.of();
    }

    public static TerrainKind classify(String id, Set<String> tags, float temperature, int relief, AutoConfig config) {
        List<TerrainKind> priorities = classifyPriorities(id, tags, temperature, relief, config);
        return priorities.isEmpty() ? TerrainKind.OTHER : priorities.get(0);
    }

    public static TerrainKind defaultClassify(String id) {
        return classify(id, Set.of(), 0.7f, 0, new AutoConfig());
    }

    public static List<TerrainKind> defaultClassifyPriorities(String id) {
        return classifyPriorities(id, Set.of(), 0.7f, 0, new AutoConfig());
    }

    /** 河流群系判定（对湖泊豁免 1/3 限制，对其他区域作为附属群系参与 < 1/3 吸收判定）。 */
    public static boolean isRiverBiome(String id) {
        if (id == null || id.isEmpty()) return false;
        String path = id.substring(id.indexOf(':') + 1);
        return contains(path, "river", "stream");
    }

    /**
     * 判断群系对目标区域类型是否属于“附属群系”（石岸、沙滩、浮空岛，以及非湖泊区域的河流）：
     * 附属群系禁止单独成区，仅当总占比严格小于区域面积 1/3 时允许被吸收，且不作为切颈核心撑宽窄走廊。
     */
    public static boolean isSubsidiaryFor(String id, TerrainKind targetKind) {
        if (id == null || id.isEmpty()) return false;
        String path = id.substring(id.indexOf(':') + 1);
        if (isShorePath(path) || contains(path, "skylands")) return true;
        return targetKind != TerrainKind.LAKE && contains(path, "river", "stream");
    }

    private static boolean isShorePath(String path) {
        return contains(path, "beach", "shore", "shores");
    }

    /** 荒地、恶地、砾石沙漠、砂岩谷地等硬质荒漠群系（用于沙漠区域多数判定后缀“荒漠” vs “沙漠”）。 */
    public static boolean isWastelandBiome(String id) {
        if (id == null || id.isEmpty()) return false;
        return isWastelandPath(id.substring(id.indexOf(':') + 1));
    }

    private static boolean isWastelandPath(String path) {
        return contains(path, "wasteland", "badlands", "barrens", "xeric", "mesa",
                "dryland", "drylands", "outback", "gravel_desert", "sandstone_valley", "ashen_savanna");
    }
    private static boolean has(Set<String> tags,String... paths) {
        for(String p:paths) if(tags.contains("minecraft:"+p) || tags.contains("c:"+p) || tags.contains("forge:"+p)) return true;
        return false;
    }
    private static boolean contains(String value,String... words) { for(String word:words) if(value.contains(word)) return true;return false; }
}
