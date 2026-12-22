package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.service.AssistantSubagentDefService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 子智能体定义只读适配器（执行计划 §5.1）：走 WP-A 的 @InterceptorIgnore Mapper 查询，
 * SQL 自带 tenant_id + del_flag='0'；异步线程不依赖租户插件。
 * 读目录前按显式 tenantId 先补齐内置定义
 * （{@link AssistantSubagentDefService#ensureBuiltins(String)}，只用显式 tenantId，
 * 不读请求线程登录态）——新租户/只跑基线、还没打开过设置页时，派活也能拿到两个内置定义。
 * 只返回 enabled='1' 且 publish_status IS NULL（纯派活定义）的快照——专家（任何非 NULL 发布态）
 * 不进派活目录（派活查找与可用名单同源一条查询）。
 */
@Slf4j
@Component
public class JdbcSubagentDefCatalog implements SubagentDefCatalog {

    private final AssistantSubagentDefMapper defMapper;
    private final AssistantSubagentDefService defService;

    public JdbcSubagentDefCatalog(AssistantSubagentDefMapper defMapper,
                                  AssistantSubagentDefService defService) {
        this.defMapper = defMapper;
        this.defService = defService;
    }

    @Override
    public List<SubagentDefSnapshot> listEnabled(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return List.of();
        }
        defService.ensureBuiltins(tenantId);
        List<AssistantSubagentDef> rows = defMapper.selectByTenant(tenantId);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<SubagentDefSnapshot> out = new ArrayList<>();
        for (AssistantSubagentDef row : rows) {
            if (row == null || !"1".equals(row.getEnabled()) || "1".equals(row.getDelFlag())) {
                continue;
            }
            // 专家模式一期严格隔离：只有 publish_status IS NULL 的行是纯派活子智能体；
            // 任何非 NULL 发布态（draft/pending/shared/rejected/disabled）都是专家，不进派活目录
            if (row.getPublishStatus() != null) {
                continue;
            }
            out.add(toSnapshot(row));
        }
        return out;
    }

    static SubagentDefSnapshot toSnapshot(AssistantSubagentDef d) {
        Set<String> allowed = parseAllowedTools(d.getAllowedTools());
        return new SubagentDefSnapshot(
            d.getId(),
            d.getTenantId(),
            d.getSlug(),
            d.getName(),
            d.getColor(),
            d.getModelConfigId(),
            d.getThinkTier(),
            d.getDescription(),
            d.getToolsMode() == null || d.getToolsMode().isBlank() ? "all" : d.getToolsMode(),
            allowed,
            d.getSystemPrompt() == null ? "" : d.getSystemPrompt(),
            "1".equals(d.getInjectConventions()),
            "1".equals(d.getEnabled()),
            "1".equals(d.getBuiltin()));
    }

    static Set<String> parseAllowedTools(String json) {
        if (json == null || json.isBlank()) {
            return Set.of();
        }
        try {
            List<String> parsed = SubagentJson.MAPPER.readValue(json, new TypeReference<List<String>>() {
            });
            if (parsed == null || parsed.isEmpty()) {
                return Set.of();
            }
            Set<String> out = new LinkedHashSet<>();
            for (String item : parsed) {
                if (item != null && !item.isBlank()) {
                    out.add(item.trim());
                }
            }
            return Set.copyOf(out);
        } catch (Exception e) {
            log.warn("[Subagent] allowed_tools JSON 解析失败，按空清单处理: {}", e.getMessage());
            return Set.of();
        }
    }
}
