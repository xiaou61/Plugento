import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 按 RC 归档工具（ADR-0063）：
 * - generate：重放 archive/rc.1..rc.N/<dialect>/ 的增量迁移，dump 全量 schema 写入活跃目录基线文件；
 * - verify：对比「重放归档增量」与「只跑基线」两套 schema 是否一致。
 * 由 scripts/archive-rc.sh 调用，连接参数来自 PLUGENTO_TEST_DB_*。
 */
public class ArchiveTool {

    private static final String DB_REL = "backend/plugento-app/src/main/resources/db";
    private static final Pattern MIGRATION = Pattern.compile("^V(\\d{14})__[a-z0-9_]+\\.sql$");
    private static final Pattern AUTO_INCREMENT = Pattern.compile(" AUTO_INCREMENT=\\d+");

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            usage();
        }
        Path root = Path.of(args[0]);
        String mode = args[1];
        int rc = parseRc(args[2]);
        String dialect = "mysql";
        String version = null;
        for (int i = 3; i < args.length; i++) {
            switch (args[i]) {
                case "--version" -> version = args[++i];
                case "--dialect" -> dialect = args[++i];
                default -> usage();
            }
        }
        if (!"mysql".equals(dialect)) {
            System.err.println("archive-rc.sh 目前仅支持 --dialect mysql 的 generate/verify；"
                    + "PostgreSQL 基线归档见 ADR-0087 与 spec/operations/testing-and-delivery.md（发版前用 pg_dump 生成）。");
            System.exit(2);
        }
        Path dbRoot = root.resolve(DB_REL);
        switch (mode) {
            case "generate" -> generate(dbRoot, dialect, rc, version);
            case "verify" -> verify(dbRoot, dialect, rc);
            default -> usage();
        }
    }

    private static void usage() {
        System.err.println("用法：archive-rc.sh generate <rc.N> --version <VyyyyMMddHHmmss> [--dialect mysql]");
        System.err.println("      archive-rc.sh verify <rc.N> [--dialect mysql]");
        System.exit(2);
    }

    private static int parseRc(String raw) {
        String s = raw.startsWith("rc") ? raw.substring(2) : raw;
        if (s.startsWith(".")) {
            s = s.substring(1);
        }
        try {
            int n = Integer.parseInt(s);
            if (n < 1) {
                throw new NumberFormatException();
            }
            return n;
        } catch (NumberFormatException e) {
            System.err.println("无法识别的 RC： " + raw + "（示例：rc.3 或 rc3）");
            System.exit(2);
            return 0;
        }
    }

    private static void generate(Path dbRoot, String dialect, int rc, String version) throws Exception {
        if (version == null || !version.matches("\\d{14}")) {
            System.err.println("generate 必须提供 14 位时间戳 --version，例如 20261224000000");
            System.exit(2);
        }
        List<Path> archived = archivedIncrements(dbRoot, dialect, rc);
        if (archived.isEmpty()) {
            System.err.println("archive/rc.1..rc." + rc + "/" + dialect + " 下没有可重放的迁移");
            System.exit(2);
        }
        validateVersion(dbRoot, dialect, rc, version);

        Path outDir = dbRoot.resolve("migration").resolve(dialect);
        Path target = outDir.resolve("V" + version + "__baseline_rc" + rc + ".sql");
        if (Files.exists(target)) {
            System.err.println("基线文件已存在：" + target + "（已发布基线不可改写）");
            System.exit(2);
        }

        String db = tempDbName("gen");
        try {
            createDatabase(db);
            try (Connection c = connect(db)) {
                for (Path file : archived) {
                    runScript(c, Files.readString(file, StandardCharsets.UTF_8));
                }
                Map<String, String> schema = dumpSchema(c);
                Files.createDirectories(outDir);
                Files.writeString(target, renderBaseline(schema, dialect, rc, version), StandardCharsets.UTF_8);
                System.out.println("已生成 " + dbRoot.relativize(target) + "（重放 " + archived.size()
                        + " 个归档迁移，" + schema.size() + " 张表）");
            }
        } finally {
            dropDatabase(db);
        }
    }

    private static void verify(Path dbRoot, String dialect, int rc) throws Exception {
        List<Path> archived = archivedIncrements(dbRoot, dialect, rc);
        if (archived.isEmpty()) {
            System.err.println("archive/rc.1..rc." + rc + "/" + dialect + " 下没有可重放的迁移");
            System.exit(2);
        }
        Path activeDir = dbRoot.resolve("migration").resolve(dialect);
        List<Path> baselines;
        try (Stream<Path> files = Files.list(activeDir)) {
            baselines = files.filter(p -> p.getFileName().toString().matches("^V\\d{14}__baseline_rc" + rc + "\\.sql$"))
                    .sorted()
                    .toList();
        }
        if (baselines.size() != 1) {
            System.err.println("活跃目录 " + dbRoot.relativize(activeDir) + " 下应恰有一个 __baseline_rc" + rc
                    + " 基线文件，实际找到 " + baselines.size() + " 个");
            System.exit(1);
        }
        Path baseline = baselines.get(0);

        String dbA = tempDbName("replay");
        String dbB = tempDbName("base");
        try {
            createDatabase(dbA);
            createDatabase(dbB);
            Map<String, String> replay;
            try (Connection c = connect(dbA)) {
                for (Path file : archived) {
                    runScript(c, Files.readString(file, StandardCharsets.UTF_8));
                }
                replay = dumpSchema(c);
            }
            Map<String, String> base;
            try (Connection c = connect(dbB)) {
                runScript(c, Files.readString(baseline, StandardCharsets.UTF_8));
                base = dumpSchema(c);
            }
            List<String> diffs = compare(replay, base);
            if (!diffs.isEmpty()) {
                System.err.println("校验失败：重放 archive/rc.1..rc." + rc + " 与 " + baseline.getFileName() + " 不一致");
                diffs.forEach(System.err::println);
                System.exit(1);
            }
            System.out.println("校验通过：重放 " + archived.size() + " 个归档迁移 == " + baseline.getFileName()
                    + "（" + replay.size() + " 张表）");
        } finally {
            dropDatabase(dbA);
            dropDatabase(dbB);
        }
    }

    /** 读取 archive/rc.1..rc.N/<dialect>/ 的增量迁移，按版本号排序。 */
    private static List<Path> archivedIncrements(Path dbRoot, String dialect, int rc) throws Exception {
        List<Path> files = new ArrayList<>();
        for (int k = 1; k <= rc; k++) {
            Path dir = dbRoot.resolve("archive").resolve("rc." + k).resolve(dialect);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> list = Files.list(dir)) {
                list.filter(p -> p.getFileName().toString().endsWith(".sql")).forEach(files::add);
            }
        }
        files.sort((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()));
        return files;
    }

    /** 基线版本号必须落在「上一 RC 最后一个增量」与「目标 RC 第一个增量」之间。 */
    private static void validateVersion(Path dbRoot, String dialect, int rc, String version) throws Exception {
        String currentFirst = null;
        try (Stream<Path> list = Files.list(dbRoot.resolve("archive").resolve("rc." + rc).resolve(dialect))) {
            currentFirst = list.map(p -> p.getFileName().toString())
                    .filter(n -> MIGRATION.matcher(n).matches())
                    .map(n -> n.substring(1, 15))
                    .sorted()
                    .findFirst()
                    .orElse(null);
        }
        if (currentFirst == null) {
            System.err.println("archive/rc." + rc + "/" + dialect + " 为空，无法校验版本号区间");
            System.exit(2);
        }
        String prevLast = null;
        if (rc > 1) {
            try (Stream<Path> list = Files.list(dbRoot.resolve("archive").resolve("rc." + (rc - 1)).resolve(dialect))) {
                prevLast = list.map(p -> p.getFileName().toString())
                        .filter(n -> MIGRATION.matcher(n).matches())
                        .map(n -> n.substring(1, 15))
                        .sorted()
                        .reduce((a, b) -> b)
                        .orElse(null);
            }
        }
        boolean ok = (prevLast == null || version.compareTo(prevLast) > 0) && version.compareTo(currentFirst) < 0;
        if (!ok) {
            System.err.println("基线版本号 " + version + " 必须满足：" + (prevLast == null ? "" : prevLast + " < ")
                    + version + " < " + currentFirst + "（上一 RC 最后增量 < 基线 < 本 RC 首个增量）");
            System.exit(2);
        }
    }

    private static String renderBaseline(Map<String, String> schema, String dialect, int rc, String version) {
        StringBuilder sb = new StringBuilder();
        sb.append("-- 归档基线：rc.").append(rc).append(" 全量 schema（ADR-0063）\n");
        sb.append("-- 由 scripts/archive-rc.sh 从 db/archive/rc.1..rc.").append(rc).append("/").append(dialect)
                .append("/ 的增量迁移重放生成，请勿手改。\n");
        sb.append("-- 基线版本 ").append(version).append(" 位于上一 RC 最后增量与本 RC 首个增量之间：\n");
        sb.append("-- 新装按序执行本基线 + 后续增量；已在上一 RC 的库升级时本基线按 out-of-order 忽略（见 ADR-0063）。\n");
        for (Map.Entry<String, String> e : schema.entrySet()) {
            sb.append("\n").append(e.getValue()).append(";\n");
        }
        return sb.toString();
    }

    private static List<String> compare(Map<String, String> replay, Map<String, String> base) {
        List<String> diffs = new ArrayList<>();
        for (String table : replay.keySet()) {
            if (!base.containsKey(table)) {
                diffs.add("  仅重放侧有表：" + table);
            } else if (!replay.get(table).equals(base.get(table))) {
                diffs.add("  表定义不一致：" + table);
            }
        }
        for (String table : base.keySet()) {
            if (!replay.containsKey(table)) {
                diffs.add("  仅基线侧有表：" + table);
            }
        }
        return diffs;
    }

    private static Map<String, String> dumpSchema(Connection c) throws SQLException {
        Map<String, String> schema = new TreeMap<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT TABLE_NAME FROM information_schema.TABLES "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE' ORDER BY TABLE_NAME")) {
            List<String> tables = new ArrayList<>();
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
            for (String table : tables) {
                try (Statement q = c.createStatement();
                        ResultSet cr = q.executeQuery("SHOW CREATE TABLE `" + table + "`")) {
                    if (cr.next()) {
                        schema.put(table, normalizeCreate(cr.getString(2)));
                    }
                }
            }
        }
        return schema;
    }

    private static String normalizeCreate(String create) {
        Matcher m = AUTO_INCREMENT.matcher(create);
        return m.replaceAll("").replace("\r\n", "\n").trim();
    }

    private static void runScript(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            boolean hasResult = s.execute(sql);
            while (hasResult || s.getUpdateCount() != -1) {
                hasResult = s.getMoreResults();
            }
        }
    }

    private static String tempDbName(String tag) {
        return "plugento_arch_" + tag + "_" + Long.toHexString(System.nanoTime());
    }

    private static String jdbcUrl(String db, boolean multiQueries) {
        String url = System.getenv("PLUGENTO_TEST_DB_URL");
        int slash = url.indexOf('/', url.indexOf("//") + 2);
        String hostPart = url.substring(0, slash);
        String query = url.contains("?") ? url.substring(url.indexOf('?') + 1) : "";
        StringBuilder q = new StringBuilder(query);
        if (multiQueries) {
            if (q.length() > 0) {
                q.append("&");
            }
            q.append("allowMultiQueries=true");
        }
        return hostPart + "/" + db + (q.length() > 0 ? "?" + q : "");
    }

    private static Connection connect(String db) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(db, true),
                System.getenv("PLUGENTO_TEST_DB_USER"), System.getenv("PLUGENTO_TEST_DB_PASSWORD"));
    }

    private static void createDatabase(String db) throws SQLException {
        try (Connection c = DriverManager.getConnection(jdbcUrl("information_schema", false),
                        System.getenv("PLUGENTO_TEST_DB_USER"), System.getenv("PLUGENTO_TEST_DB_PASSWORD"));
                Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE `" + db + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
    }

    private static void dropDatabase(String db) {
        try (Connection c = DriverManager.getConnection(jdbcUrl("information_schema", false),
                        System.getenv("PLUGENTO_TEST_DB_USER"), System.getenv("PLUGENTO_TEST_DB_PASSWORD"));
                Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS `" + db + "`");
        } catch (SQLException e) {
            System.err.println("清理临时库失败（可手工 DROP）：" + db + "：" + e.getMessage());
        }
    }
}
