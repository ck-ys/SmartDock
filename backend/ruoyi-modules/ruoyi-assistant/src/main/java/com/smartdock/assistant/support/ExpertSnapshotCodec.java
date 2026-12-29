package com.smartdock.assistant.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.KbBinding;
import org.dromara.common.core.exception.ServiceException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 专家发布快照的规范 JSON 与 sha256 校验（专家模式一期）。
 *
 * <p><b>为什么固定字段顺序</b>：sha256 必须对「同一份语义内容」恒等——JSON 对象键顺序、
 * 空白都会改变原始字节；写入侧与服务端装配侧必须共用本类，先按固定字段集重建有序对象再哈希。
 * 篡改快照里任一字段都会让重算哈希与 snapshot_sha256 不一致，装配侧据此 fail-closed。</p>
 */
public final class ExpertSnapshotCodec {

    /** 快照固定字段集（写入、校验、读取三方共用这一份顺序）。 */
    public static final List<String> SNAPSHOT_FIELDS = List.of(
        "slug", "name", "color", "description", "category", "tags", "quickPrompts",
        "modelConfigId", "thinkTier", "toolsMode", "allowedTools", "systemPrompt",
        "injectConventions");

    private static final ObjectMapper JSON = new ObjectMapper();

    private ExpertSnapshotCodec() {
    }

    /** 由定义行生成规范 JSON（固定字段顺序；jsonb 列先解析为数组再序列化）。 */
    public static String buildSnapshotJson(AssistantSubagentDef d) {
        Map<String, Object> ordered = new LinkedHashMap<>();
        ordered.put("slug", d.getSlug());
        ordered.put("name", d.getName());
        ordered.put("color", d.getColor());
        ordered.put("description", d.getDescription());
        ordered.put("category", d.getCategory());
        ordered.put("tags", parseStringList(d.getTags()));
        ordered.put("quickPrompts", parseStringList(d.getQuickPrompts()));
        ordered.put("modelConfigId", d.getModelConfigId());
        ordered.put("thinkTier", d.getThinkTier());
        ordered.put("toolsMode", d.getToolsMode());
        ordered.put("allowedTools", parseStringList(d.getAllowedTools()));
        ordered.put("systemPrompt", d.getSystemPrompt());
        ordered.put("injectConventions", d.getInjectConventions());
        // 图标是可选扩展字段：无图标时不写键，保证无图标快照与旧版规范 JSON 逐字节一致、旧 sha256 不变
        if (d.getIcon() != null && !d.getIcon().isBlank()) {
            ordered.put("icon", d.getIcon());
        }
        // 知识来源绑定同为可选扩展字段，固定排在 icon 之后；无绑定/停用/空库不写键，旧快照逐字节不变
        if (d.getKbBinding() != null && !d.getKbBinding().isBlank()) {
            KbBinding binding = KbBindingCodec.parse(d.getKbBinding());
            if (binding != null && binding.effective()) {
                try {
                    ordered.put("kbBinding", JSON.readTree(KbBindingCodec.toCanonicalJson(binding)));
                } catch (Exception e) {
                    throw new ServiceException("专家快照序列化失败", 500);
                }
            }
        }
        // 审慎边界强制：仅 true 时写键（固定排在 kbBinding 之后）；false/缺省不写键，旧快照逐字节不变
        if ("1".equals(d.getKbEnforced())) {
            ordered.put("kbEnforced", true);
        }
        try {
            return JSON.writeValueAsString(ordered);
        } catch (Exception e) {
            throw new ServiceException("专家快照序列化失败", 500);
        }
    }

    /** 把已存储的 JSON 文本按固定字段顺序重建为规范串（容忍键顺序/空白差异）。 */
    public static String canonicalize(String storedJson) {
        JsonNode root;
        try {
            root = JSON.readTree(storedJson);
        } catch (Exception e) {
            throw new ServiceException("专家快照格式非法", 500);
        }
        if (root == null || !root.isObject()) {
            throw new ServiceException("专家快照格式非法", 500);
        }
        ObjectNode ordered = JSON.createObjectNode();
        for (String field : SNAPSHOT_FIELDS) {
            JsonNode value = root.get(field);
            ordered.set(field, value == null ? JSON.nullNode() : value);
        }
        // 旧快照没有 icon 键：不补 null，规范串与旧版完全一致、sha256 不变；只有带了 icon 才放最后
        if (root.has("icon")) {
            ordered.set("icon", root.get("icon"));
        }
        // kbBinding 同理：无键不补；有键才校验并重排为固定键顺序，参与 canonical 与哈希
        if (root.has("kbBinding")) {
            JsonNode kb = root.get("kbBinding");
            if (kb == null || kb.isNull()) {
                ordered.set("kbBinding", JSON.nullNode());
            } else {
                try {
                    KbBinding binding = KbBindingCodec.parse(JSON.writeValueAsString(kb));
                    ordered.set("kbBinding", JSON.readTree(KbBindingCodec.toCanonicalJson(binding)));
                } catch (ServiceException e) {
                    throw new ServiceException("专家快照格式非法", 500);
                } catch (Exception e) {
                    throw new ServiceException("专家快照格式非法", 500);
                }
            }
        }
        // kbEnforced 可选：无键不补（旧快照逐字节不变）；有键必须是布尔值，原样保留参与哈希
        if (root.has("kbEnforced")) {
            JsonNode enforced = root.get("kbEnforced");
            if (enforced == null || !enforced.isBoolean()) {
                throw new ServiceException("专家快照格式非法", 500);
            }
            ordered.set("kbEnforced", enforced);
        }
        try {
            return JSON.writeValueAsString(ordered);
        } catch (Exception e) {
            throw new ServiceException("专家快照序列化失败", 500);
        }
    }

    /** 规范 JSON 的 SHA-256（小写十六进制，64 位）。 */
    public static String sha256(String canonicalJson) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(canonicalJson.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256 实现", e);
        }
    }

    /**
     * 校验快照并解析为 {@link ExpertSnapshot}：缺失、格式非法、哈希失配一律抛
     * {@link ServiceException}(500)——装配侧必须明确报错，不得静默回落实时行。
     */
    public static ExpertSnapshot verify(String storedJson, String expectedSha256) {
        if (storedJson == null || storedJson.isBlank()) {
            throw new ServiceException("专家配置快照缺失，无法装配会话", 500);
        }
        if (expectedSha256 == null || expectedSha256.isBlank()) {
            throw new ServiceException("专家配置快照校验值缺失，无法装配会话", 500);
        }
        String canonical = canonicalize(storedJson);
        String actualSha = sha256(canonical);
        if (!actualSha.equalsIgnoreCase(expectedSha256.trim())) {
            throw new ServiceException("专家配置快照校验失败（内容与签名不一致），请重新发布或联系管理员", 500);
        }
        JsonNode root;
        try {
            root = JSON.readTree(canonical);
        } catch (Exception e) {
            throw new ServiceException("专家快照格式非法", 500);
        }
        return new ExpertSnapshot(
            text(root, "slug"),
            text(root, "name"),
            text(root, "color"),
            text(root, "description"),
            text(root, "category"),
            stringList(root.get("tags")),
            stringList(root.get("quickPrompts")),
            modelConfigId(root.get("modelConfigId")),
            text(root, "thinkTier"),
            text(root, "toolsMode"),
            stringList(root.get("allowedTools")),
            text(root, "systemPrompt"),
            text(root, "injectConventions"),
            text(root, "icon"),
            kbBinding(root.get("kbBinding")),
            bool(root.get("kbEnforced")));
    }

    /** 快照里 kbEnforced 键：缺失/null/false → false；true → true（canonicalize 已校验布尔类型）。 */
    private static boolean bool(JsonNode n) {
        return n != null && n.isBoolean() && n.asBoolean();
    }

    /** 校验后的快照里 kbBinding 键：缺失/null → null；否则按冻结形状解析（canonicalize 已校验过）。 */
    private static KbBinding kbBinding(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        return KbBindingCodec.parse(n.toString());
    }

    private static String text(JsonNode root, String field) {
        JsonNode n = root.get(field);
        return n == null || n.isNull() ? null : n.asText();
    }

    private static Long modelConfigId(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        if (n.isIntegralNumber()) {
            return n.asLong();
        }
        if (n.isTextual()) {
            try {
                return Long.parseLong(n.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static List<String> stringList(JsonNode n) {
        if (n == null || !n.isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : n) {
            if (item != null && !item.isNull() && !item.asText().isBlank()) {
                out.add(item.asText().trim());
            }
        }
        return List.copyOf(out);
    }

    /** 解析 jsonb 数组列为字符串列表；null/非法按空表处理（列表展示容错）。 */
    public static List<String> parseStringList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = JSON.readTree(raw);
            return stringList(node);
        } catch (Exception e) {
            return List.of();
        }
    }
}
