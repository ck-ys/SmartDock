package com.smartdock.assistant.support;

import com.smartdock.assistant.engine.core.DocumentSkillCatalog;
import com.smartdock.assistant.engine.core.SkillAssets;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.jar.JarEntry;

/**
 * 内置技能目录（二期之三 · WP2，协调补充）。
 *
 * <p>「内置技能」判据扩展为 classpath {@code skills/<id>/SKILL.md} 全部内置技能：
 * 旧 10 个内嵌技能 + 4 个文档技能 + 16 个通用技能（尚未随 WP3 落资源时按最小兜底元数据列出）。
 * 管理列表来源徽章、租户覆写「最低角色只升不降」、内置停用遮罩都走同一判据。</p>
 */
public final class BuiltinSkillCatalog {

    /** 16 个通用技能（板 Q3-1，固定顺序）。 */
    public static final List<String> GENERAL_SKILL_IDS = List.of(
        "brainstorming",
        "writing-plans",
        "executing-plans",
        "systematic-debugging",
        "verification-before-completion",
        "requesting-code-review",
        "receiving-code-review",
        "writing-skills",
        "grill-me",
        "grilling",
        "grill-with-docs",
        "codebase-design",
        "first-principles",
        "thinking-pre-mortem",
        "thinking-second-order",
        "thinking-socratic"
    );

    private static final Map<String, String> GENERAL_NAMES = Map.ofEntries(
        Map.entry("brainstorming", "头脑风暴"),
        Map.entry("writing-plans", "写计划"),
        Map.entry("executing-plans", "执行计划"),
        Map.entry("systematic-debugging", "系统调试"),
        Map.entry("verification-before-completion", "完成前验证"),
        Map.entry("requesting-code-review", "发起代码评审"),
        Map.entry("receiving-code-review", "接收代码评审"),
        Map.entry("writing-skills", "写技能"),
        Map.entry("grill-me", "自我拷问"),
        Map.entry("grilling", "连续追问"),
        Map.entry("grill-with-docs", "带文档拷问"),
        Map.entry("codebase-design", "代码库设计"),
        Map.entry("first-principles", "第一性原理"),
        Map.entry("thinking-pre-mortem", "事前验尸"),
        Map.entry("thinking-second-order", "二阶思考"),
        Map.entry("thinking-socratic", "苏格拉底式提问")
    );

    private static final Map<String, String> GENERAL_DESCRIPTIONS = Map.ofEntries(
        Map.entry("brainstorming", "把模糊想法过一遍需求、约束与候选方案，先想清楚再动手"),
        Map.entry("writing-plans", "把多步骤任务拆成可验证的计划与验收口径"),
        Map.entry("executing-plans", "按既定计划分批执行并逐项验证"),
        Map.entry("systematic-debugging", "先复现再定位，按证据排查系统性问题"),
        Map.entry("verification-before-completion", "完成前逐条验证，不凭感觉宣布做完"),
        Map.entry("requesting-code-review", "发起聚焦范围的代码评审并写清检查单"),
        Map.entry("receiving-code-review", "接收评审意见后逐条核实与修正"),
        Map.entry("writing-skills", "按规范编写可被模型正确触发的技能说明"),
        Map.entry("grill-me", "用连续追问拷问自己的方案与假设"),
        Map.entry("grilling", "多轮追问把需求与风险问透"),
        Map.entry("grill-with-docs", "对照文档与源码逐条核验方案假设"),
        Map.entry("codebase-design", "先读现有结构与模块边界，再做最小改动设计"),
        Map.entry("first-principles", "从第一性原理拆解问题与约束"),
        Map.entry("thinking-pre-mortem", "事前假设已经失败，倒推最可能的原因"),
        Map.entry("thinking-second-order", "考虑决策的二阶影响与长期后果"),
        Map.entry("thinking-socratic", "用苏格拉底式提问澄清概念与前提")
    );

    private static final Map<String, Integer> FALLBACK_MIN_ROLES = fallbackRoles();
    private static volatile Map<String, Integer> cachedDefault;

    private BuiltinSkillCatalog() {
    }

    public record BuiltinSkillMeta(
        String skillId,
        String name,
        String displayName,
        String description,
        String version,
        int minRole,
        String body
    ) {
    }

    public static int minRoleLevel(String raw) {
        if (raw == null) {
            return 0;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "publisher", "1" -> 1;
            case "admin", "2" -> 2;
            default -> 0;
        };
    }

    public static String minRoleName(int minRole) {
        return switch (minRole) {
            case 2 -> "admin";
            case 1 -> "publisher";
            default -> "member";
        };
    }

    /** 内置技能最低角色档（0=member / 1=publisher / 2=admin）；非内置返回 null。 */
    public static Integer minRoleOf(String skillId) {
        if (skillId == null) {
            return null;
        }
        Map<String, Integer> map = cachedDefault;
        if (map == null) {
            synchronized (BuiltinSkillCatalog.class) {
                map = cachedDefault;
                if (map == null) {
                    map = computeMinRoles(defaultClassLoader());
                    cachedDefault = map;
                }
            }
        }
        return map.get(skillId);
    }

    public static boolean isBuiltin(String skillId) {
        return minRoleOf(skillId) != null;
    }

    public static String builtinMinRoleName(String skillId) {
        Integer role = minRoleOf(skillId);
        return role == null ? "" : minRoleName(role);
    }

    /** 全量内置最低角色映射（供测试 / 自定义 classloader 场景使用）。 */
    public static Map<String, Integer> builtinMinRoles(ClassLoader classLoader) {
        return computeMinRoles(classLoader == null ? defaultClassLoader() : classLoader);
    }

    public static Map<String, Integer> builtinMinRoles() {
        return computeMinRoles(defaultClassLoader());
    }

    /** 16 个通用技能（classpath 有资源时以资源 frontmatter 为准，缺失时用兜底元数据）。 */
    public static List<BuiltinSkillMeta> generalSkills(ClassLoader classLoader) {
        ClassLoader cl = classLoader == null ? defaultClassLoader() : classLoader;
        List<BuiltinSkillMeta> out = new ArrayList<>();
        for (String id : GENERAL_SKILL_IDS) {
            String text = readSkillText(cl, id);
            if (text == null) {
                out.add(new BuiltinSkillMeta(id, id, GENERAL_NAMES.getOrDefault(id, id),
                    GENERAL_DESCRIPTIONS.getOrDefault(id, "通用技能"), "1.0.0", 0, ""));
                continue;
            }
            out.add(parseSkill(id, text, GENERAL_NAMES.getOrDefault(id, id),
                GENERAL_DESCRIPTIONS.getOrDefault(id, "通用技能")));
        }
        return List.copyOf(out);
    }

    public static List<BuiltinSkillMeta> generalSkills() {
        return generalSkills(defaultClassLoader());
    }

    public static Optional<BuiltinSkillMeta> readClasspathSkill(ClassLoader classLoader, String skillId) {
        if (skillId == null || skillId.isBlank()) {
            return Optional.empty();
        }
        String text = readSkillText(classLoader == null ? defaultClassLoader() : classLoader, skillId);
        if (text == null) {
            return Optional.empty();
        }
        return Optional.of(parseSkill(skillId, text, skillId, ""));
    }

    static BuiltinSkillMeta parseSkill(String skillId, String text, String fallbackName,
                                       String fallbackDescription) {
        ExpertPackageFrontmatter.Parsed parsed = ExpertPackageFrontmatter.parse(text);
        String name = trimToNull(parsed.get("name"));
        String displayName = trimToNull(parsed.get("displayName"));
        String description = trimToNull(parsed.get("description"));
        String version = trimToNull(parsed.get("version"));
        String roleRaw = trimToNull(parsed.get("minRole"));
        int minRole = roleRaw == null ? 0 : minRoleLevel(roleRaw);
        if (name == null) {
            name = skillId;
        }
        if (displayName == null) {
            displayName = fallbackName == null || fallbackName.isBlank() ? name : fallbackName;
        }
        if (description == null) {
            description = fallbackDescription == null ? "" : fallbackDescription;
        }
        if (version == null) {
            version = "1.0.0";
        }
        String body = parsed.body() == null ? "" : parsed.body();
        return new BuiltinSkillMeta(skillId, name, displayName, description, version, minRole, body);
    }

    private static Map<String, Integer> computeMinRoles(ClassLoader cl) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String id : discoverClasspathSkillIds(cl)) {
            String text = readSkillText(cl, id);
            Integer role = null;
            if (text != null) {
                String raw = trimToNull(ExpertPackageFrontmatter.parse(text).get("minRole"));
                if (raw != null && raw.matches("member|publisher|admin|0|1|2")) {
                    role = minRoleLevel(raw);
                }
            }
            if (role == null) {
                role = FALLBACK_MIN_ROLES.get(id);
            }
            if (role != null) {
                out.put(id, role);
            }
        }
        return Collections.unmodifiableMap(out);
    }

    private static Set<String> discoverClasspathSkillIds(ClassLoader cl) {
        Set<String> ids = new LinkedHashSet<>(FALLBACK_MIN_ROLES.keySet());
        try {
            Enumeration<URL> roots = cl.getResources("skills");
            while (roots.hasMoreElements()) {
                URL root = roots.nextElement();
                if ("file".equals(root.getProtocol())) {
                    Path dir = Path.of(root.toURI());
                    if (Files.isDirectory(dir)) {
                        try (var children = Files.list(dir)) {
                            children.filter(Files::isDirectory)
                                .filter(p -> Files.isRegularFile(p.resolve("SKILL.md")))
                                .forEach(p -> ids.add(p.getFileName().toString()));
                        }
                    }
                } else if ("jar".equals(root.getProtocol())) {
                    try {
                        JarURLConnection conn = (JarURLConnection) root.openConnection();
                        try (var jar = conn.getJarFile()) {
                            Enumeration<JarEntry> entries = jar.entries();
                            while (entries.hasMoreElements()) {
                                String name = entries.nextElement().getName();
                                if (name.startsWith("skills/") && name.endsWith("/SKILL.md")) {
                                    String rest = name.substring("skills/".length());
                                    if (rest.indexOf('/') == rest.length() - "/SKILL.md".length()) {
                                        String id = rest.substring(0, rest.indexOf('/'));
                                        if (!id.isBlank()) {
                                            ids.add(id);
                                        }
                                    }
                                }
                            }
                        }
                    } catch (IOException | RuntimeException ignore) {
                        // jar 目录枚举失败时仍按已知内置 id 兜底
                    }
                }
            }
        } catch (Exception ignore) {
            // 枚举失败时仍按已知内置 id 兜底
        }
        for (String id : new ArrayList<>(ids)) {
            if (cl.getResource("skills/" + id + "/SKILL.md") == null) {
                ids.remove(id);
            }
        }
        // 已知内置 id 即使资源尚未随 WP3 落盘也纳入同一判据（16 通用技能）
        ids.addAll(FALLBACK_MIN_ROLES.keySet());
        return ids;
    }

    private static Map<String, Integer> fallbackRoles() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (SkillAssets.Skill skill : SkillAssets.SKILLS) {
            out.put(skill.id(), skill.minRole());
        }
        for (DocumentSkillCatalog.DocSkill doc : DocumentSkillCatalog.DOC_SKILLS) {
            out.put(doc.id(), 0);
        }
        for (String id : GENERAL_SKILL_IDS) {
            out.putIfAbsent(id, 0);
        }
        return Collections.unmodifiableMap(out);
    }

    private static String readSkillText(ClassLoader cl, String skillId) {
        if (skillId == null || !skillId.matches("[a-z0-9][a-z0-9-]{0,63}")) {
            return null;
        }
        try (InputStream in = cl.getResourceAsStream("skills/" + skillId + "/SKILL.md")) {
            if (in == null) {
                return null;
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String s = value.trim();
        return s.isEmpty() ? null : s;
    }

    private static ClassLoader defaultClassLoader() {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        return cl == null ? BuiltinSkillCatalog.class.getClassLoader() : cl;
    }

    /** 测试 / 开发期热加载用：清空默认 classloader 缓存。 */
    public static void clearCacheForTest() {
        cachedDefault = null;
    }
}
