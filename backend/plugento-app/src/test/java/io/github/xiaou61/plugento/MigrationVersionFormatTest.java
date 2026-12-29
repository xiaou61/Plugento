package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 迁移版本号守卫（ADR-0063）：活跃迁移按方言分目录扫描、归档按 rc.N/方言 扫描；
 * 文件名必须是 {@code V<14位时间戳>__描述.sql}，同目录内不能同秒重复，各方言活跃版本集合一致。
 */
class MigrationVersionFormatTest {

    private static final Pattern TIMESTAMP = Pattern.compile("^V(\\d{14})__[a-z0-9_]+\\.sql$");
    private static final Pattern RC_DIR = Pattern.compile("^rc\\.\\d+$");

    @Test
    @DisplayName("活跃迁移按方言分目录，文件名使用 14 位时间戳且不重复")
    void activeMigrationsUseTimestampVersionsPerDialect() throws IOException {
        Path migration = dbDir().resolve("migration");
        List<Path> dialects = subdirs(migration);
        assertThat(dialects).as("db/migration 下应至少有一个方言目录（如 mysql）").isNotEmpty();
        Map<String, Set<String>> versionsByDialect = new LinkedHashMap<>();
        for (Path dialect : dialects) {
            versionsByDialect.put(dialect.getFileName().toString(), versionsOf(dialect));
        }
        assertThat(versionsByDialect.keySet()).as("活跃方言目录").contains("mysql");
    }

    @Test
    @DisplayName("各方言活跃迁移版本集合一致")
    void dialectsShareTheSameActiveVersionSet() throws IOException {
        List<Path> dialects = subdirs(dbDir().resolve("migration"));
        if (dialects.size() < 2) {
            return;
        }
        Set<String> expected = versionsOf(dialects.get(0));
        for (Path dialect : dialects.subList(1, dialects.size())) {
            assertThat(versionsOf(dialect))
                    .as("方言目录 %s 的活跃迁移版本应与 %s 一致",
                            dialect.getFileName(), dialects.get(0).getFileName())
                    .isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("归档按 rc.N/<方言> 组织，归档迁移文件名使用 14 位时间戳且不重复")
    void archiveMigrationsUseTimestampVersions() throws IOException {
        for (Path rc : subdirs(dbDir().resolve("archive"))) {
            assertThat(RC_DIR.matcher(rc.getFileName().toString()).matches())
                    .as("归档子目录应命名为 rc.N：%s", rc.getFileName())
                    .isTrue();
            List<Path> dialects = subdirs(rc);
            assertThat(dialects).as("归档目录 %s 下应有方言子目录", rc.getFileName()).isNotEmpty();
            for (Path dialect : dialects) {
                versionsOf(dialect);
            }
        }
    }

    /** 校验目录下 .sql 迁移文件名格式与版本号唯一，返回版本号集合。 */
    private static Set<String> versionsOf(Path dialectDir) throws IOException {
        List<String> violations = new ArrayList<>();
        Set<String> versions = new HashSet<>();
        try (Stream<Path> files = Files.list(dialectDir)) {
            List<Path> migrations = files.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".sql"))
                    .sorted()
                    .toList();
            assertThat(migrations).as("迁移目录不应为空：%s", dialectDir).isNotEmpty();
            for (Path file : migrations) {
                String name = file.getFileName().toString();
                Matcher m = TIMESTAMP.matcher(name);
                if (!m.matches()) {
                    violations.add(dialectDir.getFileName() + "/" + name
                            + " → 必须是 V<14位时间戳>__小写描述.sql（例如 V20261218161000__init_schema.sql）");
                } else if (!versions.add(m.group(1))) {
                    violations.add(dialectDir.getFileName() + "/" + name + " → 与另一个迁移使用了同一秒的时间戳");
                }
            }
        }
        assertThat(violations).isEmpty();
        return versions;
    }

    private static List<Path> subdirs(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isDirectory).sorted().toList();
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
