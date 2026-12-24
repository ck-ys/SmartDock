package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.gateway.kb.ProviderCapabilities;
import com.smartdock.assistant.domain.vo.KbProviderVo;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 知识库类型注册表（WP2，多库预留）：固定 5 家类型与展示顺序；只有已适配且声明可用的
 * provider（本批仅 WeKnora）允许保存连接，其余灰显「即将支持」。
 */
@Component
public class AssistantKbProviderRegistry {

    public static final String WEKNORA = "WEKNORA";
    public static final String RAGFLOW = "RAGFLOW";
    public static final String MAXKB = "MAXKB";
    public static final String LANGCHAIN_CHATCHAT = "LANGCHAIN_CHATCHAT";
    public static final String QANYTHING = "QANYTHING";

    private static final List<String> ORDERED_TYPES = List.of(
        WEKNORA, RAGFLOW, MAXKB, LANGCHAIN_CHATCHAT, QANYTHING);

    private static final Map<String, String> DISPLAY_NAMES = Map.of(
        WEKNORA, "WeKnora",
        RAGFLOW, "RAGFlow",
        MAXKB, "MaxKB",
        LANGCHAIN_CHATCHAT, "Langchain-Chatchat",
        QANYTHING, "QAnything");

    private static final ProviderCapabilities UNAVAILABLE_CAPABILITIES =
        new ProviderCapabilities(false, false, false, false, false, false);

    private final Map<String, KnowledgeProvider> providers = new LinkedHashMap<>();

    public AssistantKbProviderRegistry(List<KnowledgeProvider> providerList) {
        if (providerList != null) {
            for (KnowledgeProvider provider : providerList) {
                if (provider == null || provider.type() == null || provider.type().isBlank()) {
                    continue;
                }
                providers.put(provider.type().trim().toUpperCase(Locale.ROOT), provider);
            }
        }
    }

    /** 5 家类型与能力清单（顺序固定；未适配 / 缺 bean 的灰显不可用） */
    public List<KbProviderVo> listProviders() {
        List<KbProviderVo> result = new ArrayList<>();
        for (String type : ORDERED_TYPES) {
            KnowledgeProvider provider = providers.get(type);
            ProviderCapabilities caps = provider == null ? null : provider.capabilities();
            boolean available = caps != null && caps.available();
            result.add(new KbProviderVo(type, displayName(type), available,
                available ? "已适配" : "即将支持",
                available ? caps : UNAVAILABLE_CAPABILITIES));
        }
        return result;
    }

    /** 类型展示名（未知类型原样返回） */
    public String displayName(String type) {
        if (type == null) {
            return "";
        }
        String key = type.trim().toUpperCase(Locale.ROOT);
        return DISPLAY_NAMES.getOrDefault(key, key);
    }

    /** 取可用 provider；未适配 / 未知 / 为空一律 400，不靠前端隐藏兜底 */
    public KnowledgeProvider requireAvailable(String type) {
        if (type == null || type.isBlank()) {
            throw new ServiceException("知识库类型不能为空", 400);
        }
        String key = type.trim().toUpperCase(Locale.ROOT);
        KnowledgeProvider provider = providers.get(key);
        ProviderCapabilities caps = provider == null ? null : provider.capabilities();
        if (provider == null || caps == null || !caps.available()) {
            throw new ServiceException("该知识库类型暂未支持：" + displayName(key), 400);
        }
        return provider;
    }

    /** 类型是否可用 */
    public boolean isAvailable(String type) {
        if (type == null || type.isBlank()) {
            return false;
        }
        KnowledgeProvider provider = providers.get(type.trim().toUpperCase(Locale.ROOT));
        return provider != null && provider.capabilities() != null && provider.capabilities().available();
    }

    /** 类型能力清单；未适配返回全 false */
    public ProviderCapabilities capabilities(String type) {
        if (type == null || type.isBlank()) {
            return UNAVAILABLE_CAPABILITIES;
        }
        KnowledgeProvider provider = providers.get(type.trim().toUpperCase(Locale.ROOT));
        if (provider == null || provider.capabilities() == null || !provider.capabilities().available()) {
            return UNAVAILABLE_CAPABILITIES;
        }
        return provider.capabilities();
    }
}
