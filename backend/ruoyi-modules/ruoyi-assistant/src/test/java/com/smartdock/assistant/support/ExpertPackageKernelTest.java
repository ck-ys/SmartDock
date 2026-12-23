package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.smartdock.assistant.support.ExpertPackageTestSupport.RawEntry;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.expertMd;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.find;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.manifestJson;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.manifestJsonWithUnknown;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.skillMd;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.storedZip;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.utf8;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.validPackageFiles;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.validPng;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.withWarningFiles;
import static com.smartdock.assistant.support.ExpertPackageTestSupport.zip;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 专家包纯内核测试（二期之三 WP2）：内容指纹、ZIP 护栏、清单 / 投影 / 扫描恶意样本、
 * 图标 / frontmatter / 快照恢复与本地修改备份。全程内存运算，不依赖 Spring / DB / Redis。
 */
@Tag("local")
class ExpertPackageKernelTest {

    // ------------------------------------------------------------------
    // 指纹
    // ------------------------------------------------------------------

    @Test
    void 内容指纹_排序无关且跨平台分隔符一致() {
        Map<String, byte[]> a = new LinkedHashMap<>();
        a.put("b.md", utf8("B"));
        a.put("a/x.md", utf8("A"));
        a.put("LICENSE", utf8("MIT"));

        Map<String, byte[]> b = new LinkedHashMap<>();
        b.put("LICENSE", utf8("MIT"));
        b.put("a\\x.md", utf8("A"));
        b.put("./b.md", utf8("B"));

        String ha = ExpertPackageFingerprint.fingerprint(a);
        String hb = ExpertPackageFingerprint.fingerprint(b);
        assertThat(ha).hasSize(64).isEqualTo(hb);
    }

    @Test
    void 内容指纹_改一字节必变() {
        Map<String, byte[]> base = new LinkedHashMap<>();
        base.put("skills/a/SKILL.md", utf8("hello world"));
        String h1 = ExpertPackageFingerprint.fingerprint(base);

        Map<String, byte[]> changed = new LinkedHashMap<>(base);
        changed.put("skills/a/SKILL.md", utf8("hello worle"));
        String h2 = ExpertPackageFingerprint.fingerprint(changed);
        assertThat(h1).isNotEqualTo(h2);

        Map<String, byte[]> renamed = new LinkedHashMap<>();
        renamed.put("skills/b/SKILL.md", utf8("hello world"));
        assertThat(ExpertPackageFingerprint.fingerprint(renamed)).isNotEqualTo(h1);
    }

    @Test
    void 内容指纹_忽略隐藏文件缓存目录与pyc_固定样例可复算() {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("a.txt", utf8("A"));
        files.put(".DS_Store", utf8("ignored"));
        files.put(".hidden/x.md", utf8("ignored"));
        files.put("__pycache__/x.pyc", utf8("ignored"));
        files.put("pkg/x.pyc", utf8("ignored"));
        files.put("pkg/keep.py", utf8("P"));

        Map<String, byte[]> clean = new LinkedHashMap<>();
        clean.put("pkg/keep.py", utf8("P"));
        clean.put("a.txt", utf8("A"));

        String actual = ExpertPackageFingerprint.fingerprint(files);
        assertThat(actual).isEqualTo(ExpertPackageFingerprint.fingerprint(clean));
        assertThat(actual).isEqualTo(ExpertPackageFingerprint.fingerprint(clean));
        assertThat(ExpertPackageFingerprint.isIgnored(".git/config")).isTrue();
        assertThat(ExpertPackageFingerprint.isIgnored("x/__pycache__/a.pyc")).isTrue();
        assertThat(ExpertPackageFingerprint.isIgnored("skills/a/SKILL.md")).isFalse();
    }

    // ------------------------------------------------------------------
    // 合法包 / 投影 / 警告项
    // ------------------------------------------------------------------

    @Test
    void 技能正文超长_扫描阶段硬拒收_边界长度通过() {
        for (int len : new int[] {19_999, 20_000}) {
            Map<String, byte[]> files = validPackageFiles("demo-pack", "1.0.0");
            files.put("skills/long-skill/SKILL.md", utf8(longSkillMd(len)));
            ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(zip(files, true));
            assertThat(out.rejected()).as("正文 %d 字应通过", len).isFalse();
        }

        Map<String, byte[]> files = validPackageFiles("demo-pack", "1.0.0");
        files.put("skills/long-skill/SKILL.md", utf8(longSkillMd(20_001)));
        ExpertPackageScanner.Outcome rejected = ExpertPackageScanner.scan(zip(files, true));
        assertThat(rejected.rejected()).isTrue();
        ExpertPackageFinding finding = find(rejected.findings(), "SKILL_BODY_TOO_LARGE");
        assertThat(finding).isNotNull();
        assertThat(finding.isHard()).isTrue();
        assertThat(finding.path()).isEqualTo("skills/long-skill/SKILL.md");
        assertThat(finding.message()).contains("20000");
    }

    private static String longSkillMd(int bodyLength) {
        return "---\n"
            + "name: long-skill\n"
            + "description: \"超长正文测试\"\n"
            + "minRole: member\n"
            + "moduleKey: core\n"
            + "---\n"
            + "a".repeat(bodyLength);
    }

    @Test
    void 专家显示名_优先displayName_缺省回落name_slug不变_超长截断64() {
        Map<String, byte[]> files = validPackageFiles("demo-pack", "1.0.0");
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(zip(files));
        ExpertPackageProjection.ProjectedExpert reviewer = outcome.projection().experts().stream()
            .filter(e -> e.slug().equals("demo-pack-reviewer")).findFirst().orElseThrow();
        assertThat(reviewer.name()).isEqualTo("审查员");

        Map<String, byte[]> noDisplay = validPackageFiles("demo-pack", "1.0.0");
        noDisplay.put("agents/plain.md", utf8("---\nname: plain-id\ndescription: \"说明\"\n---\n"
            + "# 正文\n\n按给定边界完成分析并列出依据。\n"));
        ExpertPackageScanner.Outcome plainOutcome = ExpertPackageScanner.scan(zip(noDisplay));
        ExpertPackageProjection.ProjectedExpert plain = plainOutcome.projection().experts().stream()
            .filter(e -> e.slug().equals("demo-pack-plain")).findFirst().orElseThrow();
        assertThat(plain.name()).isEqualTo("plain-id");

        Map<String, byte[]> longDisplay = validPackageFiles("demo-pack", "1.0.0");
        longDisplay.put("agents/long.md", utf8(expertMd("long-id", "说明", "长".repeat(80))));
        ExpertPackageScanner.Outcome longOutcome = ExpertPackageScanner.scan(zip(longDisplay));
        ExpertPackageProjection.ProjectedExpert longExpert = longOutcome.projection().experts().stream()
            .filter(e -> e.slug().equals("demo-pack-long")).findFirst().orElseThrow();
        assertThat(longExpert.name()).hasSize(64);
        assertThat(longExpert.slug()).isEqualTo("demo-pack-long");
    }

    @Test
    void 专家重名_扫描阶段硬拒收_不同名通过() {
        Map<String, byte[]> files = validPackageFiles("demo-pack", "1.0.0");
        files.put("agents/dup-a.md", utf8(expertMd("same-name", "专家一", "专家一")));
        files.put("agents/dup-b.md", utf8(expertMd("same-name", "专家二", "专家二")));
        ExpertPackageScanner.Outcome rejected = ExpertPackageScanner.scan(zip(files));
        assertThat(rejected.rejected()).isTrue();
        ExpertPackageFinding finding = find(rejected.findings(), "DUPLICATE_EXPERT_NAME");
        assertThat(finding).isNotNull();
        assertThat(finding.isHard()).isTrue();
        assertThat(finding.path()).isEqualTo("agents/dup-b.md");
        assertThat(finding.message()).contains("same-name");

        Map<String, byte[]> okFiles = validPackageFiles("demo-pack", "1.0.0");
        okFiles.put("agents/a.md", utf8(expertMd("expert-a", "专家一", "专家一")));
        okFiles.put("agents/b.md", utf8(expertMd("expert-b", "专家二", "专家二")));
        okFiles.put("agents/c.md", utf8(expertMd("expert-c", "专家三", "专家三")));
        ExpertPackageScanner.Outcome passed = ExpertPackageScanner.scan(zip(okFiles));
        assertThat(passed.rejected()).isFalse();
        assertThat(passed.expertCount()).isEqualTo(4);
    }

    @Test
    void 合法包_扫描通过且非MCP脚本只标红不拒收_未知字段不落库() {
        Map<String, byte[]> files = validPackageFiles("demo-pack", "1.0.0");
        files.put("plugin.json", utf8(manifestJsonWithUnknown("demo-pack", "1.0.0")));
        files.putAll(withWarningFiles(Map.of()));
        files.put("assets/icon.png", validPng());
        files.put("README.md", utf8("# 说明\n"));

        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(zip(files));
        assertThat(outcome.rejected()).isFalse();
        assertThat(outcome.structureOk()).isTrue();
        assertThat(outcome.packageId()).isEqualTo("demo-pack");
        assertThat(outcome.version()).isEqualTo("1.0.0");
        assertThat(outcome.license()).isEqualTo("MIT");
        assertThat(outcome.expertCount()).isEqualTo(1);
        assertThat(outcome.skillCount()).isEqualTo(2);
        assertThat(outcome.scriptCount()).isEqualTo(2);
        assertThat(outcome.mcpCount()).isEqualTo(1);
        assertThat(outcome.hookCount()).isEqualTo(1);
        assertThat(outcome.hasScripts()).isTrue();
        assertThat(outcome.hasMcp()).isTrue();
        assertThat(outcome.hasHooks()).isTrue();
        assertThat(outcome.cautious()).isFalse();
        assertThat(find(outcome.findings(), "UNKNOWN_MANIFEST_FIELD")).isNotNull();
        assertThat(find(outcome.findings(), "SCRIPTS_NOT_EXECUTED")).isNotNull();
        assertThat(find(outcome.findings(), "MCP_NOT_MOUNTED")).isNotNull();
        assertThat(find(outcome.findings(), "HOOKS_NOT_EXECUTED")).isNotNull();
        assertThat(find(outcome.findings(), "BINARY_IGNORED")).isNotNull();
        assertThat(outcome.findings()).allMatch(f -> !f.isHard());
        assertThat(outcome.manifestJson()).doesNotContain("secretField");
        assertThat(outcome.manifestJson()).contains("\"name\":\"demo-pack\"");

        assertThat(outcome.projection().skills()).hasSize(2);
        ExpertPackageProjection.ProjectedSkill first = outcome.projection().skills().get(0);
        assertThat(first.skillId()).isEqualTo("demo-skill-a");
        assertThat(first.minRole()).isEqualTo("member");
        assertThat(first.moduleKey()).isEqualTo("core");
        assertThat(first.originSha256()).isEqualTo(first.sha256());
        assertThat(first.hasScripts()).isTrue();
        ExpertPackageProjection.ProjectedSkill second = outcome.projection().skills().get(1);
        assertThat(second.skillId()).isEqualTo("demo-skill-b");
        assertThat(second.hasScripts()).isFalse();
        assertThat(outcome.projection().skills().stream()
            .filter(s -> s.skillId().equals("demo-skill-a")).findFirst().orElseThrow().hasScripts())
            .isTrue();
        assertThat(outcome.projection().experts()).hasSize(1);
        ExpertPackageProjection.ProjectedExpert expert = outcome.projection().experts().get(0);
        assertThat(expert.name()).isEqualTo("审查员");
        assertThat(expert.slug()).isEqualTo("demo-pack-reviewer");
        assertThat(expert.systemPrompt()).contains("审查员");

        assertThat(outcome.filesJson()).contains("\"path\":\"LICENSE\"");
        assertThat(outcome.filesJson()).contains("\"path\":\"assets/icon.png\"");
        assertThat(outcome.filesJson()).doesNotContain("#!/bin/sh");
        assertThat(outcome.filesJson()).doesNotContain("never-run");
        assertThat(outcome.scanJson()).contains("\"rejected\":false");
    }

    @Test
    void 审慎包_健康与社工标记cautious() {
        Map<String, byte[]> medical = validPackageFiles("health-medical", "1.0.0");
        ExpertPackageScanner.Outcome m = ExpertPackageScanner.scan(zip(medical));
        assertThat(m.rejected()).isFalse();
        assertThat(m.cautious()).isTrue();

        Map<String, byte[]> social = validPackageFiles("social-casework", "1.0.0");
        assertThat(ExpertPackageScanner.scan(zip(social)).cautious()).isTrue();

        Map<String, byte[]> normal = validPackageFiles("other-pack", "1.0.0");
        assertThat(ExpertPackageScanner.scan(zip(normal)).cautious()).isFalse();
    }

    @Test
    void 图标_合法PNG保留_超限或非法PNG只告警并忽略() {
        Map<String, byte[]> okFiles = validPackageFiles("icon-ok", "1.0.0");
        okFiles.put("assets/icon.png", validPng());
        ExpertPackageScanner.Outcome ok = ExpertPackageScanner.scan(zip(okFiles));
        assertThat(ok.rejected()).isFalse();
        assertThat(ok.projection().icon().valid()).isTrue();
        assertThat(ok.projection().files().stream().anyMatch(f -> f.kind().equals("icon"))).isTrue();
        assertThat(ok.filesJson()).contains("contentBase64");

        Map<String, byte[]> badFiles = validPackageFiles("icon-bad", "1.0.0");
        badFiles.put("assets/icon.png", utf8("not-a-png"));
        ExpertPackageScanner.Outcome bad = ExpertPackageScanner.scan(zip(badFiles));
        assertThat(bad.rejected()).isFalse();
        assertThat(find(bad.findings(), "ICON_INVALID")).isNotNull();
        assertThat(bad.projection().icon().valid()).isFalse();
        assertThat(bad.filesJson()).doesNotContain("contentBase64");

        Map<String, byte[]> bigFiles = validPackageFiles("icon-big", "1.0.0");
        byte[] big = new byte[ExpertPackageZipGuard.MAX_ICON_BYTES + 1];
        System.arraycopy(validPng(), 0, big, 0, validPng().length);
        bigFiles.put("assets/icon.png", big);
        ExpertPackageScanner.Outcome huge = ExpertPackageScanner.scan(zip(bigFiles, true));
        assertThat(huge.rejected()).isFalse();
        assertThat(find(huge.findings(), "ICON_TOO_LARGE")).isNotNull();
        assertThat(huge.projection().icon().valid()).isFalse();
    }

    @Test
    void 专家目录声明_越界路径拒收_未知扩展告警() {
        Map<String, byte[]> files = validPackageFiles("path-pack", "1.0.0");
        files.put("plugin.json", utf8("{\"$schema\":\"https://agent-plugins.org/schemas/1.1.0/plugin.schema.json\","
            + "\"name\":\"path-pack\",\"version\":\"1.0.0\",\"license\":\"MIT\","
            + "\"extensions\":{\"com.smartdock.experts\":{\"dir\":\"../agents\"}}}"));
        ExpertPackageScanner.Outcome rejected = ExpertPackageScanner.scan(zip(files));
        assertThat(rejected.rejected()).isTrue();
        assertThat(find(rejected.findings(), "EXTENSION_PATH_OUTSIDE")).isNotNull();
        assertThat(ExpertPackageManifest.normalizeDirectory("../agents")).isNull();
        assertThat(ExpertPackageManifest.normalizeDirectory("/agents")).isNull();
        assertThat(ExpertPackageManifest.normalizeDirectory("agents\\x")).isNull();
        assertThat(ExpertPackageManifest.normalizeDirectory("./agents/")).isEqualTo("agents");

        Map<String, byte[]> unknownExt = validPackageFiles("ext-pack", "1.0.0");
        unknownExt.put("plugin.json", utf8("{\"$schema\":\"https://agent-plugins.org/schemas/1.1.0/plugin.schema.json\","
            + "\"name\":\"ext-pack\",\"version\":\"1.0.0\",\"license\":\"MIT\","
            + "\"extensions\":{\"com.other.extension\":{\"dir\":\"./x\"},"
            + "\"com.smartdock.experts\":{\"dir\":\"./agents\"}}}"));
        ExpertPackageScanner.Outcome warn = ExpertPackageScanner.scan(zip(unknownExt));
        assertThat(warn.rejected()).isFalse();
        assertThat(find(warn.findings(), "UNKNOWN_EXTENSION")).isNotNull();
    }

    @Test
    void frontmatter_块标量引号与正文解析() {
        String md = "---\n"
            + "name: 'demo-skill'\n"
            + "description: >\n"
            + "  folded description\n"
            + "  second line\n"
            + "body: |\n"
            + "  line 1\n"
            + "  line 2\n"
            + "---\n"
            + "\n"
            + "# 正文\n"
            + "内容。\n";
        ExpertPackageFrontmatter.Parsed parsed = ExpertPackageFrontmatter.parse(md);
        assertThat(parsed.hasFrontmatter()).isTrue();
        assertThat(parsed.get("name")).isEqualTo("demo-skill");
        assertThat(parsed.get("description")).isEqualTo("folded description second line");
        assertThat(parsed.get("body")).isEqualTo("line 1\nline 2");
        assertThat(parsed.body()).isEqualTo("# 正文\n内容。");
        ExpertPackageFrontmatter.Parsed noFm = ExpertPackageFrontmatter.parse("只是正文");
        assertThat(noFm.hasFrontmatter()).isFalse();
        assertThat(noFm.body()).isEqualTo("只是正文");
    }

    // ------------------------------------------------------------------
    // 12 类恶意 / 异常样本
    // ------------------------------------------------------------------

    @Test
    void 恶意样本_超限压缩包直接拒收() {
        byte[] huge = new byte[(int) ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 1];
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(huge);
        assertThat(out.rejected()).isTrue();
        assertThat(find(out.findings(), "ARCHIVE_TOO_LARGE")).isNotNull();
        assertThat(out.projection()).isNull();
    }

    @Test
    void 恶意样本_路径穿越拒收() {
        Map<String, byte[]> files = validPackageFiles("zip-slip", "1.0.0");
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scanFiles(withPath(files, "../evil.md"));
        assertThat(out.rejected()).isTrue();
        assertThat(find(out.findings(), "PATH_TRAVERSAL")).isNotNull();
    }

    @Test
    void 恶意样本_路径首尾空白或控制字符拒收() {
        Map<String, byte[]> files = validPackageFiles("path-ws", "1.0.0");
        ExpertPackageScanner.Outcome leading = ExpertPackageScanner.scanFiles(
            withPath(files, " README.md"));
        assertThat(leading.rejected()).isTrue();
        assertThat(find(leading.findings(), "INVALID_PATH")).isNotNull();

        ExpertPackageScanner.Outcome trailing = ExpertPackageScanner.scanFiles(
            withPath(files, "assets/tail.md "));
        assertThat(trailing.rejected()).isTrue();
        assertThat(find(trailing.findings(), "INVALID_PATH")).isNotNull();

        ExpertPackageScanner.Outcome control = ExpertPackageScanner.scanFiles(
            withPath(files, "assets/bad\u0007.md"));
        assertThat(control.rejected()).isTrue();
        assertThat(find(control.findings(), "INVALID_PATH")).isNotNull();
    }

    @Test
    void 恶意样本_绝对路径拒收() {
        Map<String, byte[]> files = validPackageFiles("abs-path", "1.0.0");
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scanFiles(withPath(files, "/etc/passwd"));
        assertThat(out.rejected()).isTrue();
        assertThat(find(out.findings(), "ABSOLUTE_PATH")).isNotNull();
    }

    @Test
    void 恶意样本_反斜杠逃逸路径拒收() {
        Map<String, byte[]> files = validPackageFiles("backslash", "1.0.0");
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scanFiles(withPath(files, "..\\evil.md"));
        assertThat(out.rejected()).isTrue();
        assertThat(find(out.findings(), "PATH_BACKSLASH")).isNotNull();
    }

    @Test
    void 恶意样本_符号链接与设备文件拒收() {
        Map<String, byte[]> base = validPackageFiles("link-pack", "1.0.0");
        List<RawEntry> entries = base.entrySet().stream()
            .map(e -> new RawEntry(e.getKey(), e.getValue())).toList();
        List<RawEntry> withLink = new java.util.ArrayList<>(entries);
        withLink.add(new RawEntry("agents/link.md", utf8("../../etc/passwd"), 0, 0, 0xA1FFL << 16));
        ExpertPackageScanner.Outcome link = ExpertPackageScanner.scan(storedZip(withLink));
        assertThat(link.rejected()).isTrue();
        assertThat(find(link.findings(), "LINK_OR_DEVICE_FILE")).isNotNull();

        List<RawEntry> withDevice = new java.util.ArrayList<>(entries);
        withDevice.add(new RawEntry("agents/device", new byte[] {1}, 0, 0, 0x21A4L << 16));
        ExpertPackageScanner.Outcome device = ExpertPackageScanner.scan(storedZip(withDevice));
        assertThat(device.rejected()).isTrue();
        assertThat(find(device.findings(), "LINK_OR_DEVICE_FILE")).isNotNull();
    }

    @Test
    void 恶意样本_嵌套压缩包拒收() {
        Map<String, byte[]> suffix = validPackageFiles("nested-pack", "1.0.0");
        suffix.put("vendor/tool.zip", utf8("not even zip"));
        ExpertPackageScanner.Outcome bySuffix = ExpertPackageScanner.scan(zip(suffix));
        assertThat(bySuffix.rejected()).isTrue();
        assertThat(find(bySuffix.findings(), "NESTED_ARCHIVE")).isNotNull();

        Map<String, byte[]> magic = validPackageFiles("nested-magic", "1.0.0");
        magic.put("vendor/inner.bin", new byte[] {'P', 'K', 3, 4, 0, 0});
        ExpertPackageScanner.Outcome byMagic = ExpertPackageScanner.scan(zip(magic));
        assertThat(byMagic.rejected()).isTrue();
        assertThat(find(byMagic.findings(), "NESTED_ARCHIVE")).isNotNull();
    }

    @Test
    void 恶意样本_缺少LICENSE拒收() {
        Map<String, byte[]> files = validPackageFiles("no-license", "1.0.0");
        files.remove("LICENSE");
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(zip(files));
        assertThat(out.rejected()).isTrue();
        assertThat(find(out.findings(), "MISSING_LICENSE")).isNotNull();
    }

    @Test
    void 恶意样本_缺少pluginJson拒收() {
        Map<String, byte[]> files = validPackageFiles("no-manifest", "1.0.0");
        files.remove("plugin.json");
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(zip(files));
        assertThat(out.rejected()).isTrue();
        assertThat(find(out.findings(), "MISSING_PLUGIN_JSON")).isNotNull();
    }

    @Test
    void 恶意样本_私有格式标记拒收() {
        Map<String, byte[]> files = validPackageFiles("private-format", "1.0.0");
        files.remove("plugin.json");
        files.put(".codebuddy-plugin/plugin.json", utf8("{}"));
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(zip(files));
        assertThat(out.rejected()).isTrue();
        assertThat(find(out.findings(), "PRIVATE_FORMAT")).isNotNull();
    }

    @Test
    void 恶意样本_疑似密钥硬拦截且不回显原文() {
        String secret = "AKIAABCDEFGHIJKLMNOP";
        Map<String, byte[]> files = validPackageFiles("secret-pack", "1.0.0");
        files.put("NOTICE", utf8("NOTICE\nkey=" + secret + "\n"));
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(zip(files));
        assertThat(out.rejected()).isTrue();
        ExpertPackageFinding f = find(out.findings(), "SUSPECTED_SECRET");
        assertThat(f).isNotNull();
        assertThat(f.message()).doesNotContain(secret);
        assertThat(out.scanJson()).doesNotContain(secret);
        assertThat(out.filesJson()).doesNotContain(secret);
    }

    @Test
    void 恶意样本_隐藏Unicode内容或路径硬拦截且脱敏() {
        Map<String, byte[]> content = validPackageFiles("hidden-content", "1.0.0");
        content.put("NOTICE", utf8("NOTICE\u202E reversed\n"));
        ExpertPackageScanner.Outcome hidden = ExpertPackageScanner.scan(zip(content));
        assertThat(hidden.rejected()).isTrue();
        assertThat(find(hidden.findings(), "HIDDEN_UNICODE")).isNotNull();
        assertThat(hidden.scanJson()).doesNotContain("\u202E");

        List<RawEntry> entries = validPackageFiles("hidden-path", "1.0.0").entrySet().stream()
            .map(e -> new RawEntry(e.getKey(), e.getValue())).collect(java.util.stream.Collectors.toList());
        entries.add(new RawEntry("assets/evil\u202E.md", utf8("x")));
        ExpertPackageScanner.Outcome pathHidden = ExpertPackageScanner.scan(storedZip(entries));
        assertThat(pathHidden.rejected()).isTrue();
        ExpertPackageFinding f = find(pathHidden.findings(), "HIDDEN_UNICODE");
        assertThat(f).isNotNull();
        assertThat(f.path()).contains("?").doesNotContain("\u202E");
    }

    @Test
    void 护栏_重复路径_加密条目_分卷或损坏ZIP拒收() {
        List<RawEntry> dup = new java.util.ArrayList<>();
        validPackageFiles("dup-pack", "1.0.0").forEach((k, v) -> dup.add(new RawEntry(k, v)));
        dup.add(new RawEntry("NOTICE", utf8("second")));
        ExpertPackageScanner.Outcome dupOut = ExpertPackageScanner.scan(storedZip(dup));
        assertThat(dupOut.rejected()).isTrue();
        assertThat(find(dupOut.findings(), "DUPLICATE_ENTRY")).isNotNull();

        List<RawEntry> encrypted = new java.util.ArrayList<>();
        validPackageFiles("enc-pack", "1.0.0").forEach((k, v) -> encrypted.add(new RawEntry(k, v)));
        encrypted.add(new RawEntry("NOTICE", utf8("x"), 1, 0, 0x8000L << 16));
        ExpertPackageScanner.Outcome encOut = ExpertPackageScanner.scan(storedZip(encrypted));
        assertThat(encOut.rejected()).isTrue();
        assertThat(find(encOut.findings(), "ENCRYPTED_ENTRY")).isNotNull();
        // 上面 duplicate NOTICE 也会先命中；单独加密样本避免重复干扰
        Map<String, byte[]> encOnly = validPackageFiles("enc-pack2", "1.0.0");
        List<RawEntry> encEntries = new java.util.ArrayList<>();
        encOnly.forEach((k, v) -> encEntries.add(new RawEntry(k, v)));
        encEntries.set(0, new RawEntry(encEntries.get(0).name(), encEntries.get(0).data(), 1, 0, 0x8000L << 16));
        ExpertPackageScanner.Outcome onlyEnc = ExpertPackageScanner.scan(storedZip(encEntries));
        assertThat(find(onlyEnc.findings(), "ENCRYPTED_ENTRY")).isNotNull();
    }

    @Test
    void 护栏_条目数量与压缩比上限拒收() {
        byte[] repeated = new byte[200_000];
        java.util.Arrays.fill(repeated, (byte) 'a');
        Map<String, byte[]> ratioFiles = validPackageFiles("ratio-pack", "1.0.0");
        ratioFiles.put("NOTICE", repeated);
        ExpertPackageScanner.Outcome ratio = ExpertPackageScanner.scan(zip(ratioFiles, false));
        assertThat(ratio.rejected()).isTrue();
        assertThat(find(ratio.findings(), "COMPRESSION_RATIO_LIMIT")).isNotNull();

        List<RawEntry> many = new java.util.ArrayList<>();
        for (int i = 0; i < 2001; i++) {
            many.add(new RawEntry("f/" + i + ".txt", utf8("x")));
        }
        ExpertPackageScanner.Outcome entries = ExpertPackageScanner.scan(storedZip(many));
        assertThat(entries.rejected()).isTrue();
        assertThat(find(entries.findings(), "ENTRY_COUNT_LIMIT")).isNotNull();
    }

    @Test
    void 护栏_压缩比边界100放行_100点99拒收() {
        assertThat(ExpertPackageZipGuard.exceedsCompressionRatio(10_000, 100)).isFalse();
        assertThat(ExpertPackageZipGuard.exceedsCompressionRatio(10_099, 100)).isTrue();
        assertThat(ExpertPackageZipGuard.exceedsCompressionRatio(10_100, 100)).isTrue();
    }

    @Test
    void 拒收findings_对外路径脱敏为文件名单段且不超240字() {
        List<RawEntry> bad = new java.util.ArrayList<>();
        bad.add(new RawEntry("C:\\Users\\alice\\secret.md", utf8("x")));
        bad.add(new RawEntry("/home/bob/private.md", utf8("x")));
        bad.add(new RawEntry("../escape.md", utf8("x")));
        bad.add(new RawEntry("a".repeat(300) + ".md", utf8("x")));
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(storedZip(bad));
        assertThat(out.rejected()).isTrue();
        assertThat(out.findings()).isNotEmpty();
        for (ExpertPackageFinding f : out.findings()) {
            String safe = String.valueOf(f.toMap().get("path"));
            assertThat(safe).doesNotContain("alice", "bob", "Users", "/home", "..");
            assertThat(safe.length()).isLessThanOrEqualTo(240);
        }
    }

    @Test
    void 专家指纹覆盖展示名与说明_只改元数据也变() {
        Map<String, byte[]> base = validPackageFiles("meta-pack", "1.0.0");
        ExpertPackageProjection.Projection p1 = ExpertPackageScanner.scan(zip(base)).projection();
        String md = new String(base.get("agents/reviewer.md"), StandardCharsets.UTF_8);
        Map<String, byte[]> changed = new LinkedHashMap<>(base);
        changed.put("agents/reviewer.md", utf8(md.replace("displayName: 审查员", "displayName: 审查员改")
            .replace("description: \"代码审查专家\"", "description: \"代码审查专家改\"")));
        ExpertPackageProjection.Projection p2 = ExpertPackageScanner.scan(zip(changed)).projection();
        assertThat(p1.experts().get(0).sha256()).isNotEqualTo(p2.experts().get(0).sha256());
        assertThat(p1.experts().get(0).systemPrompt()).isEqualTo(p2.experts().get(0).systemPrompt());
    }

    @Test
    void 专家说明超1024字_投影按DDL截断且指纹与截断后同口径() {
        Map<String, byte[]> base = validPackageFiles("long-desc-pack", "1.0.0");
        String baseMd = new String(base.get("agents/reviewer.md"), StandardCharsets.UTF_8);
        String longDesc = "说明".repeat(600);
        Map<String, byte[]> longFiles = new LinkedHashMap<>(base);
        longFiles.put("agents/reviewer.md", utf8(baseMd.replace(
            "description: \"代码审查专家\"", "description: \"" + longDesc + "\"")));
        ExpertPackageProjection.Projection longOut = ExpertPackageScanner.scan(zip(longFiles)).projection();
        ExpertPackageProjection.ProjectedExpert expert = longOut.experts().get(0);
        assertThat(expert.description()).hasSize(ExpertPackageProjection.EXPERT_DESCRIPTION_MAX);

        String cutDesc = longDesc.substring(0, ExpertPackageProjection.EXPERT_DESCRIPTION_MAX);
        Map<String, byte[]> cutFiles = new LinkedHashMap<>(base);
        cutFiles.put("agents/reviewer.md", utf8(baseMd.replace(
            "description: \"代码审查专家\"", "description: \"" + cutDesc + "\"")));
        ExpertPackageProjection.Projection cutOut = ExpertPackageScanner.scan(zip(cutFiles)).projection();
        assertThat(expert.sha256()).isEqualTo(cutOut.experts().get(0).sha256());
    }

    @Test
    void 扫描_ZIP损坏或为空拒收() {
        assertThat(ExpertPackageScanner.scan(new byte[0]).rejected()).isTrue();
        assertThat(ExpertPackageScanner.scan(utf8("not a zip")).rejected()).isTrue();
        byte[] valid = zip(validPackageFiles("broken", "1.0.0"));
        byte[] truncated = java.util.Arrays.copyOf(valid, valid.length / 2);
        assertThat(ExpertPackageScanner.scan(truncated).rejected()).isTrue();
    }

    // ------------------------------------------------------------------
    // 快照恢复 / 本地修改
    // ------------------------------------------------------------------

    @Test
    void 快照恢复与本地修改备份_保留原指纹并恢复本地内容() {
        Map<String, byte[]> files = validPackageFiles("snapshot-pack", "1.0.0");
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(zip(files));
        assertThat(outcome.rejected()).isFalse();

        ExpertPackageProjection.Projection restored = ExpertPackageProjection.fromSnapshot(
            outcome.manifestJson(), outcome.filesJson());
        assertThat(restored.skillCount()).isEqualTo(2);
        assertThat(restored.expertCount()).isEqualTo(1);
        assertThat(restored.filesJson()).isEqualTo(outcome.filesJson());

        String merged = ExpertPackageProjection.mergeLocalOverrides(outcome.filesJson(), List.of(
            new ExpertPackageProjection.LocalOverrideInput("demo-skill-a", "我的头脑风暴", null,
                "本地改写的正文", "publisher", "profile")));
        ExpertPackageProjection.Projection withOverrides =
            ExpertPackageProjection.fromSnapshot(outcome.manifestJson(), merged);
        ExpertPackageProjection.ProjectedSkill modified = withOverrides.skills().stream()
            .filter(s -> s.skillId().equals("demo-skill-a")).findFirst().orElseThrow();
        assertThat(modified.body()).isEqualTo("本地改写的正文");
        assertThat(modified.displayName()).isEqualTo("我的头脑风暴");
        assertThat(modified.minRole()).isEqualTo("publisher");
        assertThat(modified.moduleKey()).isEqualTo("profile");
        assertThat(modified.originSha256()).isEqualTo(ExpertPackageFingerprint.sha256Hex(
            restored.skills().stream().filter(s -> s.skillId().equals("demo-skill-a"))
                .findFirst().orElseThrow().body()));
        assertThat(modified.sha256()).isEqualTo(ExpertPackageFingerprint.sha256Hex("本地改写的正文"));
        assertThat(modified.sha256()).isNotEqualTo(modified.originSha256());
        ExpertPackageProjection.ProjectedSkill untouched = withOverrides.skills().stream()
            .filter(s -> s.skillId().equals("demo-skill-b")).findFirst().orElseThrow();
        assertThat(untouched.body()).isEqualTo(restored.skills().stream()
            .filter(s -> s.skillId().equals("demo-skill-b")).findFirst().orElseThrow().body());
        assertThat(untouched.sha256()).isEqualTo(untouched.originSha256());

        // 空 override 列表不改 files_json
        assertThat(ExpertPackageProjection.mergeLocalOverrides(outcome.filesJson(), List.of()))
            .isEqualTo(outcome.filesJson());
    }

    @Test
    void 专家slug_确定性且符合约束() {
        String slug = ExpertPackageProjection.deriveExpertSlug("demo-pack", "code-reviewer");
        assertThat(slug).isEqualTo("demo-pack-code-reviewer");
        assertThat(slug).isEqualTo(ExpertPackageProjection.deriveExpertSlug("demo-pack", "code-reviewer"));
        assertThat(slug).matches("[a-z0-9][a-z0-9_-]{0,47}");
        String longSlug = ExpertPackageProjection.deriveExpertSlug(
            "a-very-long-package-identifier-name-that-is-long", "a-very-long-expert-file-name");
        assertThat(longSlug.length()).isLessThanOrEqualTo(48);
        assertThat(longSlug).matches("[a-z0-9][a-z0-9_-]*");
    }

    private static Map<String, byte[]> withPath(Map<String, byte[]> base, String path) {
        Map<String, byte[]> files = new LinkedHashMap<>(base);
        files.put(path, utf8("evil"));
        return files;
    }

    @Test
    void 扫描统计_存储包展开字节条目数与压缩比三值精确() {
        Map<String, byte[]> files = validPackageFiles("stats-pack", "1.0.0");
        long expectedBytes = files.values().stream().mapToLong(b -> b.length).sum();
        ExpertPackageScanner.Outcome out =
            ExpertPackageScanner.scan(zip(files, true));
        assertThat(out.rejected()).isFalse();
        assertThat(stat(out, "expandedBytes")).isEqualTo(expectedBytes);
        assertThat(stat(out, "entryCount")).isEqualTo(files.size());
        assertThat(stat(out, "maxCompressionRatio")).isEqualTo(1.0);
    }

    @Test
    void 扫描统计_deflate包最大压缩比大于1且保留一位小数() {
        Map<String, byte[]> files = validPackageFiles("stats-pack", "1.0.0");
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(zip(files));
        assertThat(out.rejected()).isFalse();
        Object ratio = stat(out, "maxCompressionRatio");
        assertThat(ratio).isInstanceOf(Double.class);
        assertThat((Double) ratio).isGreaterThan(1.0);
        assertThat(java.math.BigDecimal.valueOf((Double) ratio).scale())
            .isLessThanOrEqualTo(1);
    }

    @Test
    void 扫描统计_硬拒收路径三值为0且不抛空指针() {
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(new byte[0]);
        assertThat(out.rejected()).isTrue();
        assertThat(stat(out, "expandedBytes")).isEqualTo(0L);
        assertThat(stat(out, "entryCount")).isEqualTo(0);
        assertThat(stat(out, "maxCompressionRatio")).isEqualTo(0.0);
    }

    @Test
    void 扫描提示_七类告警与图标非法均为大白话且不含术语() {
        Map<String, byte[]> files = validPackageFiles("msg-pack", "1.0.0");
        files.put("plugin.json", utf8("{\n"
            + "  \"$schema\": \"https://agent-plugins.org/schemas/1.1.0/plugin.schema.json\",\n"
            + "  \"name\": \"msg-pack\",\n"
            + "  \"version\": \"1.0.0\",\n"
            + "  \"license\": \"MIT\",\n"
            + "  \"displayName\": 123,\n"
            + "  \"unknownExtra\": \"x\",\n"
            + "  \"extensions\": {\"com.smartdock.experts\": {\"dir\": \"./agents\"}}\n"
            + "}\n"));
        files.put("skills/mismatch-folder/SKILL.md",
            utf8(skillMd("other-name", "说明", "显示名")));
        files.put("skills/bad-role/SKILL.md",
            utf8(skillMd("bad-role", "说明", "显示名").replace("minRole: member", "minRole: owner")));
        files.put("assets/blob.bin", new byte[] {0, 1, 2, 3, (byte) 0xFF});
        byte[] bigIcon = new byte[ExpertPackageZipGuard.MAX_ICON_BYTES + 1];
        System.arraycopy(validPng(), 0, bigIcon, 0, validPng().length);
        files.put("assets/icon.png", bigIcon);
        ExpertPackageScanner.Outcome out = ExpertPackageScanner.scan(zip(files, true));
        assertThat(out.rejected()).isFalse();
        assertMessage(out, "SKILL_NAME_MISMATCH", "技能文件夹名与清单里的名字不一致，已按文件夹名登记");
        assertMessage(out, "SKILL_MIN_ROLE_INVALID", "技能里写的「谁能用」不是有效档位，已按成员可用处理");
        assertMessage(out, "UNKNOWN_MANIFEST_FIELD", "包清单里有系统不认识的字段，已忽略");
        assertMessage(out, "INVALID_MANIFEST_FIELD", "包清单里有字段格式不对，已忽略");
        assertMessage(out, "BINARY_IGNORED", "包里带多余的二进制文件，已忽略，不会导入");
        assertMessage(out, "ICON_TOO_LARGE", "包图标超过 256 KB，已忽略");
        ExpertPackageProjection.ProjectedSkill badRole = out.projection().skills().stream()
            .filter(s -> "bad-role".equals(s.skillId())).findFirst().orElseThrow();
        assertThat(badRole.minRole()).isEqualTo("member");

        Map<String, byte[]> badIconFiles = validPackageFiles("msg-icon", "1.0.0");
        badIconFiles.put("assets/icon.png", utf8("not-a-png"));
        ExpertPackageScanner.Outcome badIcon = ExpertPackageScanner.scan(zip(badIconFiles));
        assertThat(badIcon.rejected()).isFalse();
        assertMessage(badIcon, "ICON_INVALID", "包图标不是有效的 PNG，已忽略");
    }

    @Test
    void 扫描提示_编码读不出来与专家缺字段消息不含术语() {
        Map<String, byte[]> badSkill = validPackageFiles("msg-enc", "1.0.0");
        badSkill.put("skills/bad-bytes/SKILL.md",
            new byte[] {(byte) 0xC3, (byte) 0x28, (byte) 0xFF});
        ExpertPackageScanner.Outcome skillOut = ExpertPackageScanner.scan(zip(badSkill));
        assertThat(skillOut.rejected()).isTrue();
        ExpertPackageFinding skillFinding = find(skillOut.findings(), "INVALID_SKILL");
        assertThat(skillFinding).isNotNull();
        assertThat(skillFinding.message()).contains("编码读不出来")
            .doesNotContain("frontmatter", "plugin.json#");

        Map<String, byte[]> missingExpert = validPackageFiles("msg-expert", "1.0.0");
        missingExpert.put("agents/no-desc.md", utf8("---\nname: no-desc\n---\n# 正文\n"));
        ExpertPackageScanner.Outcome missingOut = ExpertPackageScanner.scan(zip(missingExpert));
        assertThat(missingOut.rejected()).isTrue();
        ExpertPackageFinding missingFinding = find(missingOut.findings(), "INVALID_EXPERT");
        assertThat(missingFinding).isNotNull();
        assertThat(missingFinding.message()).doesNotContain("frontmatter", "plugin.json#");

        Map<String, byte[]> badExpert = validPackageFiles("msg-expert-enc", "1.0.0");
        badExpert.put("agents/bad-bytes.md",
            new byte[] {(byte) 0xC3, (byte) 0x28, (byte) 0xFF});
        ExpertPackageScanner.Outcome expertOut = ExpertPackageScanner.scan(zip(badExpert));
        assertThat(expertOut.rejected()).isTrue();
        ExpertPackageFinding expertFinding = find(expertOut.findings(), "INVALID_EXPERT");
        assertThat(expertFinding).isNotNull();
        assertThat(expertFinding.message()).contains("编码读不出来")
            .doesNotContain("frontmatter", "plugin.json#");
    }

    private static void assertMessage(ExpertPackageScanner.Outcome outcome, String code,
                                      String expected) {
        ExpertPackageFinding finding = find(outcome.findings(), code);
        assertThat(finding).as("finding %s", code).isNotNull();
        assertThat(finding.message()).as("message %s", code).isEqualTo(expected);
        assertThat(finding.message()).doesNotContain("frontmatter", "plugin.json#");
    }

    private static Object stat(Object target, String name) {
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (NoSuchMethodException e) {
            return null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
