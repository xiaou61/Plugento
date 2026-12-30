package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * PostgreSQL 迁移链守卫（ADR-0063 / ADR-0087，纯文件校验，不连数据库）：
 * 1. PG 活跃迁移不含 MySQL 专有语法；
 * 2. PG 与 MySQL 活跃迁移的建表集合、列集合一致（逐表翻译完整性）；
 * 3. PG 索引 / 唯一约束名在 schema 内不重复且不超过 PostgreSQL 63 字符标识符上限；
 * 4. devdata 种子数据按方言分目录。
 */
class PostgresMigrationDialectTest {

    private static final Pattern TABLE = Pattern.compile("CREATE\\s+TABLE\\s+`?(\\w+)`?\\s*\\((.*?)\\)\\s*(?:ENGINE[^;]*)?;",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern FORBIDDEN = Pattern.compile(
            "`|AUTO_INCREMENT|ENGINE=|CHARSET|COLLATE|ON DUPLICATE KEY|INSERT IGNORE|MATCH\\s*\\(|AGAINST"
                    + "|JSON_OVERLAPS|JSON_CONTAINS|JSON_ARRAY|JSON_QUOTE|LOCATE\\(|<=>|\\bIF\\(",
            Pattern.CASE_INSENSITIVE);

    @Test
    @DisplayName("PostgreSQL 迁移不含 MySQL 专有语法")
    void postgresMigrationsHaveNoMySqlOnlySyntax() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : sqlFiles(dbDir().resolve("migration/postgres"))) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            List<String> codeLines = new ArrayList<>();
            for (String line : text.split("\\R")) {
                // 仅校验非注释行（注释里会说明「对应 MySQL 的 INSERT IGNORE」等）
                if (!line.trim().startsWith("--")) {
                    codeLines.add(line);
                }
            }
            String body = String.join("\n", codeLines);
            Matcher m = FORBIDDEN.matcher(body);
            while (m.find()) {
                violations.add(file.getFileName() + " 含 MySQL 专有写法：" + m.group());
            }
            // BOOLEAN 列默认值必须是 TRUE/FALSE（合法数值列的 DEFAULT 0/1 不在此列）
            Matcher boolDefault = Pattern.compile("BOOLEAN[^,\\n]*DEFAULT\\s+['\"]?[01]'?", Pattern.CASE_INSENSITIVE)
                    .matcher(body);
            if (boolDefault.find()) {
                violations.add(file.getFileName() + " BOOLEAN 列使用了数值默认值：" + boolDefault.group());
            }
        }
        assertThat(violations).isEmpty();
    }

    @Test
    @DisplayName("PostgreSQL 与 MySQL 活跃迁移的建表与列集合一致")
    void postgresSchemaMatchesMySqlTablesAndColumns() throws IOException {
        Map<String, Set<String>> mysql = schemaOf(dbDir().resolve("migration/mysql"));
        Map<String, Set<String>> postgres = schemaOf(dbDir().resolve("migration/postgres"));
        assertThat(mysql.size()).as("MySQL 活跃迁移表数").isGreaterThanOrEqualTo(76);
        assertThat(postgres.keySet()).as("PostgreSQL 应与 MySQL 建同样的表").isEqualTo(mysql.keySet());
        for (Map.Entry<String, Set<String>> e : mysql.entrySet()) {
            assertThat(postgres.get(e.getKey()))
                    .as("表 %s 的列集合应与 MySQL 一致", e.getKey())
                    .isEqualTo(e.getValue());
        }
    }

    @Test
    @DisplayName("PostgreSQL 索引与唯一约束名唯一且不超过 63 字符")
    void postgresIdentifiersAreUniqueAndWithinLimit() throws IOException {
        List<String> names = new ArrayList<>();
        for (Path file : sqlFiles(dbDir().resolve("migration/postgres"))) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            names.addAll(findAll(text, "CONSTRAINT\\s+(\\w+)\\s+UNIQUE"));
            names.addAll(findAll(text, "CREATE\\s+(?:UNIQUE\\s+)?INDEX\\s+(\\w+)"));
        }
        assertThat(new HashSet<>(names).size()).as("PG 索引/约束名不应重复").isEqualTo(names.size());
        assertThat(names).allSatisfy(name -> assertThat(name.length()).as("标识符长度：%s", name).isLessThanOrEqualTo(63));
    }

    @Test
    @DisplayName("devdata 种子按方言分目录（MySQL / PostgreSQL）")
    void devDataSeedsAreSplitByDialect() {
        assertThat(dbDir().resolve("devdata/mysql/V20261231000000__seed_dev.sql")).isRegularFile();
        assertThat(dbDir().resolve("devdata/postgres/V20261231000000__seed_dev.sql")).isRegularFile();
    }

    private static Map<String, Set<String>> schemaOf(Path dir) throws IOException {
        Map<String, Set<String>> tables = new LinkedHashMap<>();
        for (Path file : sqlFiles(dir)) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Matcher m = TABLE.matcher(text);
            while (m.find()) {
                String table = m.group(1);
                Set<String> columns = new LinkedHashSet<>();
                for (String raw : m.group(2).split("\\R")) {
                    String item = raw.trim().replaceAll(",$", "").trim();
                    if (item.isEmpty() || item.matches("(?i)^(PRIMARY\\s+KEY|UNIQUE\\s+KEY|CONSTRAINT|KEY\\s|FULLTEXT).*")) {
                        continue;
                    }
                    Matcher cm = Pattern.compile("^`?(\\w+)`?\\s+\\w+").matcher(item);
                    if (cm.find()) {
                        columns.add(cm.group(1));
                    }
                }
                tables.put(table, columns);
            }
            Matcher am = Pattern.compile("ALTER\\s+TABLE\\s+`?(\\w+)`?\\s+([^;]*);", Pattern.DOTALL).matcher(text);
            while (am.find()) {
                String table = am.group(1);
                Matcher cols = Pattern.compile("(?i)ADD\\s+COLUMN\\s+`?(\\w+)`?").matcher(am.group(2));
                while (cols.find()) {
                    tables.computeIfAbsent(table, k -> new LinkedHashSet<>()).add(cols.group(1));
                }
            }
        }
        return tables;
    }

    private static List<String> findAll(String text, String regex) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile(regex, Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(text);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private static List<Path> sqlFiles(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".sql"))
                    .sorted()
                    .toList();
        }
    }

    private static Path dbDir() {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 5 && dir != null; i++, dir = dir.getParent()) {
            Path direct = dir.resolve("src/main/resources/db");
            if (Files.isDirectory(direct) && dir.getFileName() != null
                    && dir.getFileName().toString().equals("plugento-app")) {
                return direct;
            }
            Path underBackend = dir.resolve("plugento-app/src/main/resources/db");
            if (Files.isDirectory(underBackend)) {
                return underBackend;
            }
            Path underRoot = dir.resolve("backend/plugento-app/src/main/resources/db");
            if (Files.isDirectory(underRoot)) {
                return underRoot;
            }
        }
        throw new IllegalStateException("找不到 plugento-app db 资源目录（user.dir=" + Path.of("").toAbsolutePath() + "）");
    }
}
