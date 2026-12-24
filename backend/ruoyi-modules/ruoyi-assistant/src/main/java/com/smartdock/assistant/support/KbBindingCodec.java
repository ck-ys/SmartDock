package com.smartdock.assistant.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.KbBinding;
import org.dromara.common.core.exception.ServiceException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 知识来源绑定 JSON 解析 / 校验（冻结形状，WP2 提供、WP3 消费）：
 * {@code {connectionId, kbIds, topK, scoreThreshold, failurePolicy, enabled}}。
 *
 * <p>边界：topK 1–10（默认 5）；scoreThreshold 0–1（默认 0.3）；failurePolicy 只认
 * {@code DEGRADE} / {@code BLOCK}（默认 DEGRADE）；{@code enabled=false} 或 {@code kbIds} 为空按
 * 「无知识来源」处理。非法输入一律 400。</p>
 */
public final class KbBindingCodec {

    public static final int DEFAULT_TOP_K = 5;
    public static final int MIN_TOP_K = 1;
    public static final int MAX_TOP_K = 10;
    public static final double DEFAULT_SCORE_THRESHOLD = 0.3;
    public static final String DEFAULT_FAILURE_POLICY = KbBinding.POLICY_DEGRADE;
    private static final int MAX_KB_IDS = 50;

    private static final ObjectMapper JSON = new ObjectMapper();

    private KbBindingCodec() {
    }

    /** null / 空白表示无知识来源；其它必须是指定形状的合法 JSON，否则 400 */
    public static KbBinding parse(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return null;
        }
        JsonNode root;
        try {
            root = JSON.readTree(rawJson);
        } catch (Exception e) {
            throw new ServiceException("知识来源配置格式非法", 400);
        }
        if (root == null || !root.isObject()) {
            throw new ServiceException("知识来源配置格式非法", 400);
        }
        Long connectionId = parseConnectionId(root.get("connectionId"));
        List<String> kbIds = parseKbIds(root.get("kbIds"));
        int topK = parseTopK(root.get("topK"));
        double threshold = parseThreshold(root.get("scoreThreshold"));
        String policy = parsePolicy(root.get("failurePolicy"));
        boolean enabled = parseEnabled(root.get("enabled"));
        return new KbBinding(connectionId, kbIds, topK, threshold, policy, enabled);
    }

    /** 规范 JSON（固定键顺序），供快照 / 绑定存储使用 */
    public static String toCanonicalJson(KbBinding binding) {
        if (binding == null) {
            return null;
        }
        Map<String, Object> ordered = new LinkedHashMap<>();
        ordered.put("connectionId", binding.connectionId());
        ordered.put("kbIds", binding.kbIds());
        ordered.put("topK", binding.topK());
        ordered.put("scoreThreshold", binding.scoreThreshold());
        ordered.put("failurePolicy", binding.failurePolicy());
        ordered.put("enabled", binding.enabled());
        try {
            return JSON.writeValueAsString(ordered);
        } catch (Exception e) {
            throw new ServiceException("知识来源配置序列化失败", 500);
        }
    }

    /**
     * 绑定范围必须是连接 {@code allowedKbIds} 的子集（管理员允许的库范围）；
     * 非生效绑定（空库 / 停用）不校验。越界 400。
     */
    public static void requireWithinAllowed(KbBinding binding, Collection<String> allowedKbIds) {
        if (binding == null || !binding.effective()) {
            return;
        }
        if (allowedKbIds == null || allowedKbIds.isEmpty()) {
            throw new ServiceException("尚未配置允许专家使用的知识库范围", 400);
        }
        Set<String> allowed = new LinkedHashSet<>(allowedKbIds);
        for (String kbId : binding.kbIds()) {
            if (!allowed.contains(kbId)) {
                throw new ServiceException("知识来源包含未允许的知识库：" + kbId, 400);
            }
        }
    }

    private static Long parseConnectionId(JsonNode node) {
        if (node == null || node.isNull()) {
            throw new ServiceException("知识来源缺少有效的 connectionId", 400);
        }
        long value;
        if (node.isIntegralNumber() && node.canConvertToLong()) {
            value = node.asLong();
        } else if (node.isTextual()) {
            // 雪花 ID 超出 JS 安全整数范围，前端按字符串回传（KbConnectionVo.id 也是字符串）；只接受纯数字
            String text = node.asText().trim();
            if (text.isEmpty() || text.length() > 19) {
                throw new ServiceException("知识来源缺少有效的 connectionId", 400);
            }
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c < '0' || c > '9') {
                    throw new ServiceException("知识来源缺少有效的 connectionId", 400);
                }
            }
            try {
                value = Long.parseLong(text);
            } catch (NumberFormatException e) {
                throw new ServiceException("知识来源缺少有效的 connectionId", 400);
            }
        } else {
            throw new ServiceException("知识来源缺少有效的 connectionId", 400);
        }
        if (value <= 0) {
            throw new ServiceException("知识来源缺少有效的 connectionId", 400);
        }
        return value;
    }

    private static List<String> parseKbIds(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new ServiceException("知识来源 kbIds 必须是字符串数组", 400);
        }
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (item == null || !item.isTextual()) {
                throw new ServiceException("知识来源 kbIds 必须是字符串数组", 400);
            }
            String id = item.asText().trim();
            if (!id.isEmpty()) {
                ids.add(id);
            }
        }
        if (ids.size() > MAX_KB_IDS) {
            throw new ServiceException("知识来源 kbIds 数量过多", 400);
        }
        return new ArrayList<>(ids);
    }

    private static int parseTopK(JsonNode node) {
        if (node == null || node.isNull()) {
            return DEFAULT_TOP_K;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new ServiceException("知识来源 topK 必须是 1–10 的整数", 400);
        }
        int value = node.intValue();
        if (value < MIN_TOP_K || value > MAX_TOP_K) {
            throw new ServiceException("知识来源 topK 必须是 1–10 的整数", 400);
        }
        return value;
    }

    private static double parseThreshold(JsonNode node) {
        if (node == null || node.isNull()) {
            return DEFAULT_SCORE_THRESHOLD;
        }
        if (!node.isNumber()) {
            throw new ServiceException("知识来源 scoreThreshold 必须是 0–1 的数字", 400);
        }
        double value = node.asDouble();
        if (Double.isNaN(value) || value < 0.0 || value > 1.0) {
            throw new ServiceException("知识来源 scoreThreshold 必须是 0–1 的数字", 400);
        }
        return value;
    }

    private static String parsePolicy(JsonNode node) {
        if (node == null || node.isNull()) {
            return DEFAULT_FAILURE_POLICY;
        }
        if (!node.isTextual()) {
            throw new ServiceException("知识来源 failurePolicy 只支持 DEGRADE / BLOCK", 400);
        }
        String value = node.asText().trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty()) {
            return DEFAULT_FAILURE_POLICY;
        }
        if (!KbBinding.POLICY_DEGRADE.equals(value) && !KbBinding.POLICY_BLOCK.equals(value)) {
            throw new ServiceException("知识来源 failurePolicy 只支持 DEGRADE / BLOCK", 400);
        }
        return value;
    }

    private static boolean parseEnabled(JsonNode node) {
        if (node == null || node.isNull()) {
            return true;
        }
        if (!node.isBoolean()) {
            throw new ServiceException("知识来源 enabled 必须是布尔值", 400);
        }
        return node.asBoolean();
    }
}
