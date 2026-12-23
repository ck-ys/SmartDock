package com.smartdock.assistant.support;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 专家包单测夹具：构造标准 ZIP 与 Agent Plugins 1.1.0 最小合法包，以及任意 ZIP 元数据
 * （符号链接 / 加密 / 重复路径等）样本。只供 {@code @Tag("local")} 纯单测使用。
 */
public final class ExpertPackageTestSupport {

    private ExpertPackageTestSupport() {
    }

    /** 标准 ZIP（deflate / stored 自动）；条目按传入顺序写入。 */
    public static byte[] zip(Map<String, byte[]> files) {
        return zip(files, false);
    }

    public static byte[] zip(Map<String, byte[]> files, boolean stored) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream zos = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
                for (Map.Entry<String, byte[]> e : files.entrySet()) {
                    ZipEntry entry = new ZipEntry(e.getKey());
                    if (stored) {
                        entry.setMethod(ZipEntry.STORED);
                        byte[] data = e.getValue() == null ? new byte[0] : e.getValue();
                        entry.setSize(data.length);
                        entry.setCompressedSize(data.length);
                        CRC32 crc = new CRC32();
                        crc.update(data);
                        entry.setCrc(crc.getValue());
                    }
                    zos.putNextEntry(entry);
                    if (e.getValue() != null) {
                        zos.write(e.getValue());
                    }
                    zos.closeEntry();
                }
            }
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("测试 ZIP 构造失败", e);
        }
    }

    public record RawEntry(String name, byte[] data, int flags, int method, long externalAttr) {
        public RawEntry(String name, byte[] data) {
            this(name, data, 0, 0, (0x8000L << 16)); // Unix 普通文件 0644
        }
    }

    /** 手工拼 central directory 的 stored ZIP：可控制 flags / externalAttr / 重复条目。 */
    public static byte[] storedZip(List<RawEntry> entries) {
        try {
            ByteArrayOutputStream local = new ByteArrayOutputStream();
            List<byte[]> names = new ArrayList<>();
            List<Long> offsets = new ArrayList<>();
            List<Long> crcs = new ArrayList<>();
            for (RawEntry entry : entries) {
                byte[] name = entry.name().getBytes(StandardCharsets.UTF_8);
                byte[] data = entry.data() == null ? new byte[0] : entry.data();
                CRC32 crc = new CRC32();
                crc.update(data);
                long offset = local.size();
                names.add(name);
                offsets.add(offset);
                crcs.add(crc.getValue());
                writeInt(local, 0x04034b50L);
                writeShort(local, 20);
                writeShort(local, entry.flags());
                writeShort(local, entry.method());
                writeShort(local, 0);
                writeShort(local, 0);
                writeInt(local, crc.getValue());
                writeInt(local, data.length);
                writeInt(local, data.length);
                writeShort(local, name.length);
                writeShort(local, 0);
                local.write(name);
                local.write(data);
            }
            int cdOffset = local.size();
            for (int i = 0; i < entries.size(); i++) {
                RawEntry entry = entries.get(i);
                byte[] name = names.get(i);
                byte[] data = entry.data() == null ? new byte[0] : entry.data();
                writeInt(local, 0x02014b50L);
                writeShort(local, (3 << 8) | 20); // version made by: Unix
                writeShort(local, 20);
                writeShort(local, entry.flags());
                writeShort(local, entry.method());
                writeShort(local, 0);
                writeShort(local, 0);
                writeInt(local, crcs.get(i));
                writeInt(local, data.length);
                writeInt(local, data.length);
                writeShort(local, name.length);
                writeShort(local, 0);
                writeShort(local, 0);
                writeShort(local, 0);
                writeShort(local, 0);
                writeInt(local, entry.externalAttr());
                writeInt(local, offsets.get(i));
                local.write(name);
            }
            int cdSize = local.size() - cdOffset;
            writeInt(local, 0x06054b50L);
            writeShort(local, 0);
            writeShort(local, 0);
            writeShort(local, entries.size());
            writeShort(local, entries.size());
            writeInt(local, cdSize);
            writeInt(local, cdOffset);
            writeShort(local, 0);
            return local.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("测试 raw ZIP 构造失败", e);
        }
    }

    private static void writeShort(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
    }

    private static void writeInt(ByteArrayOutputStream out, long v) {
        out.write((int) (v & 0xFF));
        out.write((int) ((v >>> 8) & 0xFF));
        out.write((int) ((v >>> 16) & 0xFF));
        out.write((int) ((v >>> 24) & 0xFF));
    }

    public static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public static String skillMd(String id, String description, String displayName) {
        return "---\n"
            + "name: " + id + "\n"
            + "description: \"" + description + "\"\n"
            + "version: \"1.0.0\"\n"
            + "displayName: " + displayName + "\n"
            + "minRole: member\n"
            + "moduleKey: core\n"
            + "---\n"
            + "# " + displayName + "\n\n"
            + "按步骤执行 " + id + " 的正文内容。\n";
    }

    public static String expertMd(String name, String description, String displayName) {
        return "---\n"
            + "name: " + name + "\n"
            + "description: \"" + description + "\"\n"
            + "displayName: " + displayName + "\n"
            + "---\n"
            + "# " + displayName + "\n\n"
            + "你是 " + displayName + "，按给定边界完成分析并列出依据。\n";
    }

    public static String expertBody(String name, String description, String displayName) {
        return ExpertPackageFrontmatter.parse(expertMd(name, description, displayName)).body();
    }

    public static String manifestJson(String name, String version, String license) {
        return "{\n"
            + "  \"$schema\": \"https://agent-plugins.org/schemas/1.1.0/plugin.schema.json\",\n"
            + "  \"name\": \"" + name + "\",\n"
            + "  \"displayName\": \"" + name + " 包\",\n"
            + "  \"description\": \"" + name + " 描述\",\n"
            + "  \"version\": \"" + version + "\",\n"
            + "  \"license\": \"" + license + "\",\n"
            + "  \"extensions\": {\"com.smartdock.experts\": {\"dir\": \"./agents\"}}\n"
            + "}\n";
    }

    public static String manifestJsonWithUnknown(String name, String version) {
        return "{\n"
            + "  \"$schema\": \"https://agent-plugins.org/schemas/1.1.0/plugin.schema.json\",\n"
            + "  \"name\": \"" + name + "\",\n"
            + "  \"version\": \"" + version + "\",\n"
            + "  \"license\": \"MIT\",\n"
            + "  \"secretField\": \"should-not-land\",\n"
            + "  \"extensions\": {\"com.smartdock.experts\": {\"dir\": \"./agents\"}}\n"
            + "}\n";
    }

    /** 最小合法包：1 专家 + 2 技能 + LICENSE。 */
    public static Map<String, byte[]> validPackageFiles(String packageId, String version) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("plugin.json", utf8(manifestJson(packageId, version, "MIT")));
        files.put("LICENSE", utf8("MIT License\n\nCopyright (c) 2026 SmartDock\n"));
        files.put("NOTICE", utf8("NOTICE\nSource: test fixture\n"));
        files.put("agents/reviewer.md", utf8(expertMd("reviewer", "代码审查专家", "审查员")));
        files.put("skills/demo-skill-a/SKILL.md", utf8(skillMd("demo-skill-a",
            "先问清目标再做方案", "演示技能A")));
        files.put("skills/demo-skill-b/SKILL.md", utf8(skillMd("demo-skill-b",
            "连续追问澄清假设", "演示技能B")));
        return files;
    }

    public static Map<String, byte[]> withWarningFiles(Map<String, byte[]> base) {
        Map<String, byte[]> files = new LinkedHashMap<>(base);
        files.put("scripts/run.sh", utf8("#!/bin/sh\necho never-run\n"));
        files.put("skills/demo-skill-a/scripts/check.py", utf8("print('never-run')\n"));
        files.put("hooks.json", utf8("{\"hooks\":[]}\n"));
        files.put("mcp.json", utf8("{\"mcpServers\":{}}\n"));
        files.put("assets/blob.bin", new byte[] {0, 1, 2, 3, (byte) 0xFF});
        return files;
    }

    /** 1x1 合法 PNG（结构：签名 + IHDR + IDAT + IEND）。 */
    public static byte[] validPng() {
        return new byte[] {
            (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A,
            0, 0, 0, 13, 'I', 'H', 'D', 'R',
            0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0,
            0, 0, 0, 0,
            0, 0, 0, 0, 'I', 'D', 'A', 'T',
            0, 0, 0, 0,
            0, 0, 0, 0, 'I', 'E', 'N', 'D',
            0, 0, 0, 0
        };
    }

    public static String verifyOrigin(ExpertPackageScanner.Outcome outcome, String skillId) {
        return outcome.projection().skills().stream()
            .filter(s -> skillId.equals(s.skillId()))
            .map(ExpertPackageProjection.ProjectedSkill::originSha256)
            .findFirst().orElseThrow();
    }

    public static String verifySha(String body) {
        return ExpertPackageFingerprint.sha256Hex(body);
    }

    public static ExpertPackageFinding find(List<ExpertPackageFinding> findings, String code) {
        if (findings == null) {
            return null;
        }
        for (ExpertPackageFinding f : findings) {
            if (f != null && code.equals(f.code())) {
                return f;
            }
        }
        return null;
    }
}
