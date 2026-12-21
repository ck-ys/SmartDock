package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.support.AssistantMemoryCards;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 长期记忆清单读取工具：memory_read（P2，2026-12-20）。
 *
 * <p>清单（每轮注入）里每条只带编号、标题和一句摘要；模型觉得某条可能有用时调本工具
 * 按编号读完整卡片。只读本人的记忆（租户 + 用户双谓词在 SQL，出参再做二次归属过滤）；
 * 查不到与无权查看统一报「不存在或无权查看」，不区分「没有这条」与「不是你的」，避免探测。
 * 出口统一过 {@link ToolSupport#secureJson}（PII 脱敏 + 注入打标）。</p>
 */
public class MemoryReadTool {

    /** 一次最多读几条（防止模型一次把全部记忆拉进上下文） */
    public static final int MAX_IDS = 10;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ToolIdentity identity;
    private final AssistantMemoryService memoryService;

    public MemoryReadTool(ToolIdentity identity, AssistantMemoryService memoryService) {
        this.identity = identity;
        this.memoryService = memoryService;
    }

    @Tool(name = "memory_read",
        description = "按编号读取长期记忆的完整内容：清单里每行只有编号、标题和一句摘要，"
            + "需要某条的完整内容（为什么记 / 何时用 / 关联）时调用本工具。"
            + "编号取自清单里 # 后面的数字；ids 用逗号分隔，一次最多 10 个。只读本人自己的记忆。",
        readOnly = true)
    public String readMemory(
        @ToolParam(name = "ids", required = true,
            description = "要读的长期记忆编号，逗号分隔，最多 10 个（如 7202612200000000001,7202612200000000002）")
        String ids) {
        ObjectNode out = MAPPER.createObjectNode();
        List<Long> wanted;
        try {
            wanted = parseIds(ids);
        } catch (IllegalArgumentException e) {
            out.put("status", "ERROR");
            out.put("message", e.getMessage());
            return ToolSupport.secureJson(out, identity);
        }
        List<AssistantMemory> cards;
        try {
            cards = memoryService.readCards(identity.getTenantId(), identity.getUserId(), wanted);
        } catch (RuntimeException e) {
            out.put("status", "ERROR");
            out.put("message", "读取长期记忆失败，请稍后再试");
            return ToolSupport.secureJson(out, identity);
        }
        Set<Long> found = new LinkedHashSet<>();
        ArrayNode cardArray = out.putArray("cards");
        if (cards != null) {
            for (AssistantMemory m : cards) {
                if (m == null || m.getId() == null || !found.add(m.getId())) {
                    continue;
                }
                writeCard(cardArray.addObject(), m);
            }
        }
        List<Long> missing = new ArrayList<>();
        for (Long id : wanted) {
            if (!found.contains(id)) {
                missing.add(id);
            }
        }
        out.put("count", found.size());
        if (missing.isEmpty()) {
            out.put("status", "OK");
            out.put("message", "已读到 " + found.size() + " 条长期记忆");
        } else {
            out.put("status", found.isEmpty() ? "NOT_FOUND" : "PARTIAL");
            StringBuilder sb = new StringBuilder("编号 ");
            for (int i = 0; i < missing.size(); i++) {
                if (i > 0) {
                    sb.append('、');
                }
                sb.append(missing.get(i));
            }
            sb.append(" 不存在或无权查看");
            out.put("message", sb.toString());
        }
        return ToolSupport.secureJson(out, identity);
    }

    /** 解析编号串：逗号（含中文逗号）分隔、去重保序、最多 10 个；格式不对直接拒绝。 */
    static List<Long> parseIds(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("缺少记忆编号（ids）：请填清单里 # 后面的数字，逗号分隔");
        }
        LinkedHashSet<Long> unique = new LinkedHashSet<>();
        for (String part : raw.split("[,，]")) {
            String text = part.trim();
            if (text.isEmpty()) {
                continue;
            }
            if (!text.matches("[0-9]+")) {
                throw new IllegalArgumentException("记忆编号格式不对：请只填 # 后面的数字，逗号分隔");
            }
            long id;
            try {
                id = Long.parseLong(text);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("记忆编号超出范围：请填清单里 # 后面的数字，逗号分隔");
            }
            if (id <= 0) {
                throw new IllegalArgumentException("记忆编号格式不对：请只填 # 后面的数字，逗号分隔");
            }
            unique.add(id);
            if (unique.size() > MAX_IDS) {
                throw new IllegalArgumentException("一次最多读 " + MAX_IDS + " 条记忆编号");
            }
        }
        if (unique.isEmpty()) {
            throw new IllegalArgumentException("缺少记忆编号（ids）：请填清单里 # 后面的数字，逗号分隔");
        }
        return new ArrayList<>(unique);
    }

    private static void writeCard(ObjectNode card, AssistantMemory m) {
        card.put("id", String.valueOf(m.getId()));
        String title = m.getTitle();
        if (title == null || title.isBlank()) {
            title = AssistantMemoryCards.titleFallback(m.getContent());
        }
        card.put("title", title);
        card.put("summary", m.getSummary());
        card.put("content", m.getContent());
        card.put("why", m.getWhy());
        card.put("appliesWhen", m.getAppliesWhen());
        card.put("memoryType", m.getMemoryType());
        card.put("source", m.getSource());
        ArrayNode related = card.putArray("relatedIds");
        for (Long id : AssistantMemoryCards.relatedIdsFromJson(m.getRelatedIds())) {
            related.add(String.valueOf(id));
        }
    }
}
