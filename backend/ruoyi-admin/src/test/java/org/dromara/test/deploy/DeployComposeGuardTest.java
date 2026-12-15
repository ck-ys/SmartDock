package org.dromara.test.deploy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 部署包「默认不加载 05 演示数据」的防回退守卫（平台转向 B5，2026-12-14）。
 *
 * <p>病根（真事故）：{@code deploy/docker-compose.yml} 原先把整个 {@code ./sql/initdb} 目录挂进
 * {@code /docker-entrypoint-initdb.d}。PostgreSQL 官方镜像首次初始化时按文件名序执行该目录下
 * <b>全部</b> *.sql，于是 {@code 05_demo_data.optional.sql}（admin/admin123 等 4 个出厂口令演示账号）
 * 在「默认生产安装」里被自动建出来，和「生产基线不预置任何账号、首装走 /bootstrap 建 owner」直接冲突。
 * 2026-12-14 已改成逐文件挂载，但没有任何测试钉住：下次有人图省事改回一行目录挂载，
 * 构建、启动、页面全看不出异常，只有新装的库多出四个默认账号。所以这里从仓根读 compose 原文
 * （纯文本 ＋ 正则，不解析 YAML、不连 Docker）钉四件事：</p>
 * <ol>
 *   <li>{@code ./sql/initdb} 整目录不许挂到 {@code /docker-entrypoint-initdb.d}（事故本体）；</li>
 *   <li>00/01/02/03/04/06/07/08 八份建库脚本各自单独挂进 initdb（缺一份新环境就建库失败）；</li>
 *   <li>05 演示数据不在 initdb 下，只挂在 {@code /opt/smartdock/demo/} 供手工 psql -f；</li>
 *   <li>backend 服务透传 {@code SMARTDOCK_BOOTSTRAP_TOKEN}（首装建 owner 的唯一入口）。</li>
 * </ol>
 *
 * <p>怎么改才对：新增 initdb 脚本时在 postgres.volumes 里按
 * {@code ./sql/initdb/&lt;名字&gt;.sql:/docker-entrypoint-initdb.d/&lt;名字&gt;.sql:ro} 加一行，
 * 并把名字补进 {@link #INITDB_FILES}。要演示数据时手工执行
 * {@code docker compose exec -T postgres psql -U postgres -d smartdock -f /opt/smartdock/demo/05_demo_data.optional.sql}，
 * 不要为了省一步把 05 或整个目录挂回 initdb——公开安装包默认带出厂口令的超管账号才是真正的问题，
 * 「少建几个用户」只是表象。</p>
 *
 * <p>变异验证（2026-12-14）：把 postgres.volumes 的八行逐文件挂载临时换回
 * {@code - ./sql/initdb:/docker-entrypoint-initdb.d:ro} → 「目录挂载」「八份单独挂载」两条变红；
 * 单独删掉 05 的演示目录挂载 → 「05 位置」变红；把口令插值改成字面值 → 「口令透传」变红；每次还原后全绿。
 * 其中 {@code 守卫探针…} 一条专门证明检测逻辑对事故写法不是空的（防止测试本身静默失效）。</p>
 */
@Tag("local")
class DeployComposeGuardTest {

    /** PostgreSQL 官方镜像首启自动执行 *.sql 的目录。 */
    private static final String INITDB_TARGET = "/docker-entrypoint-initdb.d";
    /** 演示数据留在容器里的位置；文件头注释与部署文档让人手工 psql -f 这个路径。 */
    private static final String DEMO_TARGET = "/opt/smartdock/demo";
    private static final String DEMO_FILE = "05_demo_data.optional.sql";

    /** 新环境建库必需的八份脚本；05 演示数据故意不在其中。 */
    private static final List<String> INITDB_FILES = List.of(
        "00_extensions.sql", "01_schema.sql", "02_reference.sql", "03_identity.sql",
        "04_role_menu.sql", "06_profile_protocol.sql", "07_analytics.sql", "08_migrations.sql");

    /** 长语法挂载的字段行：{@code source: ./x} / {@code target: /y}（去掉行首的 "- " 以后匹配）。 */
    private static final Pattern LONG_KEY = Pattern.compile("^(source|target):\\s*[\"']?([^\"'\\s]+)[\"']?$");

    /** backend 服务里必须引用的宿主环境变量。 */
    private static final Pattern BOOTSTRAP_PASSTHROUGH =
        Pattern.compile("^SMARTDOCK_BOOTSTRAP_TOKEN:\\s*\"?\\$\\{SMARTDOCK_BOOTSTRAP_TOKEN[^}]*}\"?\\s*$");

    @Test
    void initdb不许整目录挂载() throws IOException {
        List<Mount> offenders = initdbDirectoryMounts(compose());
        assertTrue(offenders.isEmpty(),
            "deploy/docker-compose.yml 又把整个目录挂进了 " + INITDB_TARGET + "：\n  " + offenders + "\n"
                + "PostgreSQL 首启会按文件名序执行该目录下全部 *.sql——05_demo_data.optional.sql"
                + "（admin/admin123 等 4 个出厂口令演示账号）会被自动建进「默认生产安装」，"
                + "与「生产基线不预置任何账号、首装走 /bootstrap 建 owner」直接冲突；"
                + "以后往 initdb 里多放任何 .sql 也会被静默自动执行。\n"
                + "怎么改回去：postgres.volumes 只逐文件挂 00/01/02/03/04/06/07/08 八份"
                + "（一行一个文件，清单见本类 INITDB_FILES），05 只挂到 " + DEMO_TARGET + "/。"
                + "不要用一行目录挂载图省事。");
    }

    @Test
    void 八份建库脚本各自单独挂进initdb() throws IOException {
        Path initdb = repoRoot().resolve("deploy/sql/initdb");
        List<String> onDisk = new ArrayList<>();
        try (Stream<Path> list = Files.list(initdb)) {
            list.map(p -> p.getFileName().toString())
                .filter(n -> n.endsWith(".sql") && !n.equals(DEMO_FILE))
                .sorted()
                .forEach(onDisk::add);
        }
        List<Mount> mounts = mounts(compose());
        List<String> problems = new ArrayList<>();
        if (!new TreeSet<>(INITDB_FILES).equals(new TreeSet<>(onDisk))) {
            problems.add("deploy/sql/initdb 下的 *.sql（不含 05）和本类 INITDB_FILES 对不上："
                + "目录里=" + onDisk + "，清单=" + INITDB_FILES
                + "（新增脚本要同时进清单并逐文件挂载，否则新环境静默少建一段；删脚本要同步删清单）");
        }
        for (String name : INITDB_FILES) {
            Path file = initdb.resolve(name);
            if (!Files.isRegularFile(file) || Files.size(file) == 0) {
                problems.add("部署包里没有（或为空）：deploy/sql/initdb/" + name + "（新环境建库会缺这一段）");
            }
            String target = INITDB_TARGET + "/" + name;
            Mount mount = mounts.stream().filter(m -> m.target().equals(target)).findFirst().orElse(null);
            if (mount == null) {
                problems.add("没有把 sql/initdb/" + name + " 单独挂到 " + target + "（缺一份，新环境建库就失败）");
            } else if (!mount.source().endsWith("/sql/initdb/" + name)) {
                problems.add("挂到 " + target + " 的源不是 sql/initdb/" + name + "：" + mount.raw());
            }
        }
        for (Mount mount : mounts) {
            if (mount.target().startsWith(INITDB_TARGET + "/")) {
                String mounted = mount.target().substring(INITDB_TARGET.length() + 1);
                if (!Files.isRegularFile(initdb.resolve(mounted))) {
                    problems.add("initdb 挂载了部署包里不存在的脚本（拼错了文件名？）：" + mount.raw());
                }
            }
        }
        assertTrue(problems.isEmpty(),
            "initdb 的八份建库脚本必须逐文件各自挂载（PostgreSQL 只执行 initdb 目录下的直接子文件）：\n  "
                + String.join("\n  ", problems) + "\n"
                + "怎么改回去：在 postgres.volumes 下逐行写 "
                + "`- ./sql/initdb/<名字>.sql:/docker-entrypoint-initdb.d/<名字>.sql:ro`，"
                + "每份一行；用一行目录挂载代替会让 05 演示数据一起被自动执行（见 initdb不许整目录挂载 的说明）。");
    }

    @Test
    void 演示数据只放演示目录不进initdb() throws IOException {
        List<Mount> mounts = mounts(compose());
        List<String> problems = new ArrayList<>();
        for (Mount m : mounts) {
            boolean underInitdb = m.target().equals(INITDB_TARGET) || m.target().startsWith(INITDB_TARGET + "/");
            if (underInitdb && m.source().endsWith("/" + DEMO_FILE)) {
                problems.add("05 演示数据被挂进了 initdb，首启会自动建 4 个出厂口令账号：" + m.raw());
            }
        }
        // 允许两种写法：单文件挂到 /opt/smartdock/demo/05_...sql，或整个 initdb 目录挂到 /opt/smartdock/demo；
        // 两者都能让文档里的 psql -f /opt/smartdock/demo/05_demo_data.optional.sql 找得到文件。
        boolean reachable = mounts.stream().anyMatch(m ->
            (m.target().equals(DEMO_TARGET + "/" + DEMO_FILE) && m.source().endsWith("/" + DEMO_FILE))
                || (m.target().equals(DEMO_TARGET) && m.source().endsWith("/sql/initdb")));
        if (!reachable) {
            problems.add("没有把 05 演示数据挂到 " + DEMO_TARGET + "/" + DEMO_FILE
                + "：文件头注释和部署文档让人手工 psql -f 这个路径，挂不上就是照文档做也加载不了");
        }
        assertTrue(problems.isEmpty(),
            "05 演示数据的位置不对：\n  " + String.join("\n  ", problems) + "\n"
                + "为什么不能进 initdb：它是 4 个出厂口令演示账号（admin/admin123 等），"
                + "公开安装包的「默认生产安装」不许预置任何账号。\n"
                + "怎么改回去：postgres.volumes 保留一行 "
                + "`- ./sql/initdb/05_demo_data.optional.sql:/opt/smartdock/demo/05_demo_data.optional.sql:ro`，"
                + "initdb 下不许出现它。");
    }

    @Test
    void backend服务透传首启建owner的口令() throws IOException {
        List<String> backend = serviceBlock(compose(), "backend");
        List<String> hits = backend.stream()
            .filter(line -> line.trim().startsWith("SMARTDOCK_BOOTSTRAP_TOKEN:"))
            .map(String::trim)
            .toList();
        assertTrue(!hits.isEmpty(),
            "backend 服务的 environment 里没有 SMARTDOCK_BOOTSTRAP_TOKEN："
                + "新装默认不预置任何账号，owner 只能靠首启页 + 这个口令创建，不透传就永远建不了第一个负责人。\n"
                + "怎么改回去：在 backend.environment 下写 "
                + "`SMARTDOCK_BOOTSTRAP_TOKEN: ${SMARTDOCK_BOOTSTRAP_TOKEN:-}`（Compose 只把这里显式引用的变量送进容器）。");
        assertTrue(hits.stream().anyMatch(l -> BOOTSTRAP_PASSTHROUGH.matcher(l).matches()),
            "backend 服务里的 SMARTDOCK_BOOTSTRAP_TOKEN 没有引用宿主环境变量 " + hits
                + "：必须写成 `${SMARTDOCK_BOOTSTRAP_TOKEN:-}` 这种插值形式，"
                + "写死字面值等于把首启口令提交进 git（公开仓）。");
    }

    /**
     * 守卫探针：拿事故原文与现行写法喂给同一套检测逻辑。
     * 没有这条，解析一改错（比如正则全不命中）四条的「绿」就是假的。
     */
    @Test
    void 守卫探针能认出事故写法且不误报现行写法() {
        List<String> accidents = List.of(
            "services:\n  postgres:\n    volumes:\n      - ./sql/initdb:/docker-entrypoint-initdb.d\n",
            "    volumes:\n      - ./sql/initdb:/docker-entrypoint-initdb.d:ro\n",
            "    volumes:\n      - ./sql/initdb/:/docker-entrypoint-initdb.d/:ro\n",
            "    volumes:\n      - \"${PWD}/sql/initdb:/docker-entrypoint-initdb.d\"\n",
            "    volumes:\n      - type: bind\n        source: ./sql/initdb\n        target: /docker-entrypoint-initdb.d\n");
        for (String accident : accidents) {
            assertEquals(1, initdbDirectoryMounts(accident).size(),
                "守卫漏掉了事故写法——检测逻辑是空的，四条断言再绿也没用：\n" + accident);
        }

        String good = "    volumes:\n"
            + "      - ./sql/initdb/00_extensions.sql:/docker-entrypoint-initdb.d/00_extensions.sql:ro\n"
            + "      - ./sql/initdb/05_demo_data.optional.sql:/opt/smartdock/demo/05_demo_data.optional.sql:ro\n";
        List<Mount> parsed = mounts(good);
        assertTrue(initdbDirectoryMounts(good).isEmpty(), "现行逐文件挂载被误报成目录挂载：\n" + good);
        assertEquals(2, parsed.size(), "逐文件挂载没被完整解析（守卫会误报缺文件）：" + parsed);
        assertEquals("./sql/initdb/00_extensions.sql", parsed.get(0).source(), "源路径解析错了：" + parsed.get(0));
        assertEquals("/docker-entrypoint-initdb.d/00_extensions.sql", parsed.get(0).target(), "目标路径解析错了：" + parsed.get(0));
        assertEquals("/opt/smartdock/demo/05_demo_data.optional.sql", parsed.get(1).target(), "目标路径解析错了：" + parsed.get(1));
    }

    // ------------------------------------------------------------------ 读取与解析

    private static String compose() throws IOException {
        return Files.readString(repoRoot().resolve("deploy/docker-compose.yml"), StandardCharsets.UTF_8)
            .replace("\r\n", "\n");
    }

    /** 挂载条目：源、目标（去掉行尾斜杠）、原文（报错时贴出来）。 */
    private record Mount(String source, String target, String raw) {
    }

    /** 目标正好是 initdb 目录本身 = 整目录挂载（逐文件挂载的目标都带 /文件名.sql 后缀）。 */
    private static List<Mount> initdbDirectoryMounts(String yaml) {
        List<Mount> out = new ArrayList<>();
        for (Mount m : mounts(yaml)) {
            if (m.target().equals(INITDB_TARGET)) {
                out.add(m);
            }
        }
        return out;
    }

    /**
     * 从 compose 原文里认挂载条目，短语法（- 源:目标[:模式]）为主，长语法（type/source/target）兼容。
     * 端口映射（9000:9000）、具名卷、tmpfs 参数（/tmp:size=512m）没有绝对路径目标，一律不算挂载条目。
     */
    private static List<Mount> mounts(String yaml) {
        List<Mount> out = new ArrayList<>();
        String longSource = null;
        String longTarget = null;
        for (String raw : yaml.split("\n", -1)) {
            String body = stripComment(raw).trim();
            if (body.isEmpty()) {
                continue;
            }
            boolean entryStart = body.startsWith("-");
            if (entryStart) {
                body = body.substring(1).trim();
                longSource = null;
                longTarget = null;
            }
            // 短语法只认列表项（"  - 源:目标"）；普通键值行里的冒号（JDBC URL 等）不是挂载
            Mount mount = entryStart ? shortMount(body, raw.trim()) : null;
            if (mount != null) {
                out.add(mount);
                continue;
            }
            Matcher key = LONG_KEY.matcher(body);
            if (key.matches()) {
                String value = unquote(key.group(2));
                if ("source".equals(key.group(1))) {
                    longSource = value;
                } else {
                    longTarget = normalizeTarget(value);
                }
                if (longSource != null && longTarget != null) {
                    out.add(new Mount(longSource, longTarget, raw.trim()));
                    longSource = null;
                    longTarget = null;
                }
            }
        }
        return out;
    }

    private static Mount shortMount(String body, String raw) {
        if (body.isEmpty()
            || body.startsWith("source:") || body.startsWith("target:") || body.startsWith("type:")) {
            return null;
        }
        List<String> parts = splitAtTopLevelColons(unquote(body));
        for (int i = 1; i < parts.size(); i++) {
            if (parts.get(i).startsWith("/")) {
                return new Mount(String.join(":", parts.subList(0, i)), normalizeTarget(parts.get(i)), raw);
            }
        }
        return null;
    }

    /** 按冒号切分，但 ${VAR:-default} 里的冒号不算（否则源路径会被切碎）。 */
    private static List<String> splitAtTopLevelColons(String s) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{' && i > 0 && s.charAt(i - 1) == '$') {
                depth++;
            } else if (c == '}' && depth > 0) {
                depth--;
            } else if (c == ':' && depth == 0) {
                parts.add(s.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(s.substring(start));
        return parts;
    }

    /** 去掉注释行与行尾注释（YAML 里「空格 + #」起注释；URL 里的 # 不受影响）。 */
    private static String stripComment(String raw) {
        if (raw.trim().startsWith("#")) {
            return "";
        }
        int hash = raw.indexOf(" #");
        return hash >= 0 ? raw.substring(0, hash) : raw;
    }

    private static String unquote(String s) {
        String t = s.trim();
        if (t.length() >= 2
            && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'")))) {
            return t.substring(1, t.length() - 1);
        }
        return t;
    }

    private static String normalizeTarget(String s) {
        String t = s.trim();
        while (t.length() > 1 && t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    /** 取 compose 里某个服务的块（从「  name:」到下一个同级服务键），找不到返回空列表。 */
    private static List<String> serviceBlock(String yaml, String service) {
        List<String> lines = List.of(yaml.split("\n", -1));
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).matches("^  " + Pattern.quote(service) + ":\\s*$")) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            return List.of();
        }
        int end = lines.size();
        for (int i = start + 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.matches("^  [A-Za-z0-9_.-]+:\\s*$") || line.matches("^[A-Za-z0-9_.-]+:\\s*$")) {
                end = i;
                break;
            }
        }
        return lines.subList(start + 1, end);
    }

    /** 仓根定位与 {@link DeploySqlSyncTest} 同一口径：向上找同时有 baseline 与 initdb 的目录。 */
    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))
                && Files.isDirectory(p.resolve("deploy/sql/initdb"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath()
            + " 向上没看到 backend/script/sql/baseline 和 deploy/sql/initdb）");
    }
}
