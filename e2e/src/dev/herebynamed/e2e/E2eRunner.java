package dev.herebynamed.e2e;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class E2eRunner {
    public record CaseResult(String id, int tier, String feature, String milestone, boolean passed, String detail) {}

    public static final class Ledger {
        private final List<CaseResult> results = new ArrayList<>();

        public void pass(String id, int tier, String feature, String milestone, String detail) {
            record(id, tier, feature, milestone, true, detail);
        }

        public void fail(String id, int tier, String feature, String milestone, String detail) {
            record(id, tier, feature, milestone, false, detail);
        }

        public void check(String id, int tier, String feature, String milestone, boolean ok, String detail) {
            record(id, tier, feature, milestone, ok, detail);
        }

        public void check(String id, int tier, String feature, String milestone, ThrowingAction action, String okMsg) {
            try {
                action.run();
                pass(id, tier, feature, milestone, okMsg);
            } catch (Throwable t) {
                Throwable root = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
                fail(id, tier, feature, milestone, root.getClass().getSimpleName() + ": " + root.getMessage());
            }
        }

        private void record(String id, int tier, String feature, String milestone, boolean passed, String detail) {
            CaseResult r = new CaseResult(id, tier, feature, milestone, passed, detail == null ? "" : detail);
            results.add(r);
            if (passed) {
                System.out.printf("[PASS] [T%d][%s][%s] %s: %s%n", tier, feature, milestone, id, r.detail());
            } else {
                System.out.printf("[FAIL] [T%d][%s][%s] %s: %s%n", tier, feature, milestone, id, r.detail());
            }
        }

        public List<CaseResult> results() {
            return List.copyOf(results);
        }
    }

    @FunctionalInterface
    public interface ThrowingAction {
        void run() throws Throwable;
    }

    public record Config(
            String tierArg,
            String version,
            boolean selfCheck,
            Path repoRoot,
            Path loadersJson,
            Path scenariosJson,
            Path outJson,
            Path dioramaDevJar,
            Path dioramaIntJar,
            Path fabric1211RuntimeJar
    ) {
        public boolean wantsTier(int tier) {
            return "all".equalsIgnoreCase(tierArg) || String.valueOf(tier).equals(tierArg);
        }
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> opts = parseArgs(args);
        Config cfg = new Config(
                opts.getOrDefault("tier", "All"),
                opts.getOrDefault("version", "1.0.0"),
                opts.containsKey("selfCheck"),
                Path.of(opts.getOrDefault("repoRoot", ".")).toAbsolutePath().normalize(),
                Path.of(opts.getOrDefault("loadersJson", "e2e/data/loaders.json")).toAbsolutePath().normalize(),
                Path.of(opts.getOrDefault("scenariosJson", "e2e/data/tier3_4_scenarios.json")).toAbsolutePath().normalize(),
                Path.of(opts.getOrDefault("outJson", "e2e/build/jvm-results.json")).toAbsolutePath().normalize(),
                pathOrNull(opts.get("dioramaDevJar")),
                pathOrNull(opts.get("dioramaIntJar")),
                pathOrNull(opts.get("fabric1211RuntimeJar"))
        );

        Ledger ledger = new Ledger();
        if (cfg.selfCheck()) {
            BytecodeAudit.runSelfCheck(cfg, ledger);
            CoreContractsSuite.runSelfCheck(cfg, ledger);
        } else {
            BytecodeAudit.run(cfg, ledger);
            CoreContractsSuite.run(cfg, ledger);
            DioramaContractsSuite.run(cfg, ledger);
        }

        writeJson(cfg.outJson(), ledger.results());
        long failed = ledger.results().stream().filter(r -> !r.passed()).count();
        System.exit(failed == 0 && !ledger.results().isEmpty() ? 0 : 1);
    }

    static List<JsonObject> loadLoaders(Config cfg) throws IOException {
        JsonObject root = JsonParser.parseString(Files.readString(cfg.loadersJson(), StandardCharsets.UTF_8)).getAsJsonObject();
        List<JsonObject> list = new ArrayList<>();
        for (JsonElement el : root.getAsJsonArray("loaders")) {
            list.add(el.getAsJsonObject());
        }
        return list;
    }

    static List<JsonObject> loadGateMatrix(Config cfg) throws IOException {
        JsonObject root = JsonParser.parseString(Files.readString(cfg.scenariosJson(), StandardCharsets.UTF_8)).getAsJsonObject();
        List<JsonObject> list = new ArrayList<>();
        for (JsonElement el : root.getAsJsonArray("gateMatrix")) {
            list.add(el.getAsJsonObject());
        }
        return list;
    }

    static Path resolveDistJar(Config cfg, JsonObject loader) {
        String name = loader.get("jarPattern").getAsString().replace("{version}", cfg.version());
        return cfg.repoRoot().resolve("dist").resolve(name);
    }

    static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static Path pathOrNull(String v) {
        return (v == null || v.isBlank()) ? null : Path.of(v).toAbsolutePath().normalize();
    }

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) continue;
            String k = a.substring(2);
            if ("selfCheck".equals(k)) {
                map.put(k, "true");
            } else if (i + 1 < args.length) {
                map.put(k, args[++i]);
            }
        }
        return map;
    }

    private static void writeJson(Path out, List<CaseResult> results) throws IOException {
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        JsonArray arr = new JsonArray();
        for (CaseResult r : results) {
            JsonObject o = new JsonObject();
            o.addProperty("id", r.id());
            o.addProperty("tier", r.tier());
            o.addProperty("feature", r.feature());
            o.addProperty("milestone", r.milestone());
            o.addProperty("passed", r.passed());
            o.addProperty("detail", r.detail());
            arr.add(o);
        }
        Files.writeString(out, gson.toJson(arr), StandardCharsets.UTF_8);
    }
}
