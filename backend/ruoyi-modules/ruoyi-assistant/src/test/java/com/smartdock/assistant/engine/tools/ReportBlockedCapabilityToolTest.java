package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.engine.core.ToolRegistry;
import io.agentscope.core.tool.Tool;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 被挡能力登记工具（{@code report_blocked_capability}）A / B / C 三态与登记行为（三张板并行 Q2，
 * 2026-12-17）。纯单测：运行环境状态与登记写入口都走包内可注入的桩，不依赖 Spring 上下文。
 */
@Tag("local")
class ReportBlockedCapabilityToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ToolIdentity ID = new ToolIdentity(7L, "000000", ToolIdentity.LEVEL_MEMBER, null);

    private record Recorded(String tenant, String user, String thread, String need, String state) {
    }

    private static ReportBlockedCapabilityTool tool(ReportBlockedCapabilityTool.RuntimeState state,
                                                     List<Recorded> recorded) {
        return new ReportBlockedCapabilityTool(ID, "000000", "th-blocked",
            () -> state,
            (tenant, user, thread, need, st) ->
                recorded.add(new Recorded(tenant, String.valueOf(user), thread, need, st)));
    }

    /** 字段固定九项，顺序照契约（ok / tool / recorded / state / title / reason / outlets / buttonLabel / message） */
    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void classify纯函数三态() {
        assertEquals("A", ReportBlockedCapabilityTool.classify(false, false));
        assertEquals("A", ReportBlockedCapabilityTool.classify(false, true), "没开启时不看 ready，一律 A");
        assertEquals("B", ReportBlockedCapabilityTool.classify(true, false));
        assertEquals("C", ReportBlockedCapabilityTool.classify(true, true));
    }

    @Test
    void A档_写一条tool登记并返回契约文案() throws Exception {
        List<Recorded> recorded = new ArrayList<>();
        ReportBlockedCapabilityTool tool = tool(new ReportBlockedCapabilityTool.RuntimeState(false, false), recorded);

        JsonNode card = JSON.readTree(tool.reportBlockedCapability("按公式重算这张表"));

        assertEquals(Set.of("ok", "tool", "recorded", "state", "title", "reason", "outlets", "buttonLabel", "message"),
            Set.copyOf(fieldNames(card)));
        assertTrue(card.get("ok").asBoolean());
        assertEquals("report_blocked_capability", card.get("tool").asText());
        assertTrue(card.get("recorded").asBoolean());
        assertEquals("A", card.get("state").asText());
        assertEquals("这项需要运行环境", card.get("title").asText());
        assertEquals("原因：运行环境还没开启（管理员还没打开运行环境）", card.get("reason").asText());
        assertEquals(3, card.get("outlets").size());
        assertEquals("① 换成不用脚本的做法试一试", card.get("outlets").get(0).asText());
        assertEquals("② 下载到本地自己做", card.get("outlets").get(1).asText());
        assertEquals("③ 请管理员看运行环境（没开就请开；开了不可用就请修）", card.get("outlets").get(2).asText());
        assertEquals("我需要这个能力", card.get("buttonLabel").asText());
        assertEquals("已把这项需要登记给管理员。请把这三条可走的下一步告诉用户，不要用别的办法绕。",
            card.get("message").asText());

        assertEquals(1, recorded.size());
        Recorded r = recorded.get(0);
        assertEquals("000000", r.tenant());
        assertEquals("7", r.user());
        assertEquals("th-blocked", r.thread());
        assertEquals("按公式重算这张表", r.need());
        assertEquals("A", r.state());
    }

    @Test
    void B档_写一条B登记并返回B原因() throws Exception {
        List<Recorded> recorded = new ArrayList<>();
        ReportBlockedCapabilityTool tool = tool(new ReportBlockedCapabilityTool.RuntimeState(true, false), recorded);

        JsonNode card = JSON.readTree(tool.reportBlockedCapability("批量改文件名"));

        assertEquals("B", card.get("state").asText());
        assertTrue(card.get("recorded").asBoolean());
        assertEquals("原因：管理员已开启，但当前检测未通过（不可用）", card.get("reason").asText());
        assertEquals("这项需要运行环境", card.get("title").asText());
        assertEquals("我需要这个能力", card.get("buttonLabel").asText());
        assertEquals(1, recorded.size());
        assertEquals("B", recorded.get(0).state());
        assertEquals("批量改文件名", recorded.get(0).need());
    }

    @Test
    void C档_不登记并提示直接用运行脚本工具() throws Exception {
        List<Recorded> recorded = new ArrayList<>();
        ReportBlockedCapabilityTool tool = tool(new ReportBlockedCapabilityTool.RuntimeState(true, true), recorded);

        JsonNode card = JSON.readTree(tool.reportBlockedCapability("跑一段统计"));

        assertTrue(card.get("ok").asBoolean());
        assertEquals("report_blocked_capability", card.get("tool").asText());
        assertFalse(card.get("recorded").asBoolean());
        assertEquals("C", card.get("state").asText());
        assertEquals("运行环境当前可用", card.get("title").asText());
        assertEquals("", card.get("reason").asText());
        assertEquals(0, card.get("outlets").size());
        assertEquals("", card.get("buttonLabel").asText());
        assertEquals("现在可以运行脚本，无需登记，直接使用运行脚本工具即可。", card.get("message").asText());
        assertEquals(0, recorded.size(), "C 档不能写登记");
    }

    @Test
    void 状态读不到_返回安全失败卡且不抛异常() throws Exception {
        List<Recorded> recorded = new ArrayList<>();
        ReportBlockedCapabilityTool tool = new ReportBlockedCapabilityTool(ID, "000000", "th-blocked",
            () -> {
                throw new IllegalStateException("runtime gone");
            }, (t, u, th, need, st) -> recorded.add(new Recorded(t, String.valueOf(u), th, need, st)));

        JsonNode card = JSON.readTree(tool.reportBlockedCapability("跑脚本"));

        assertFalse(card.get("ok").asBoolean());
        assertFalse(card.get("recorded").asBoolean());
        assertEquals("", card.get("state").asText());
        assertEquals(0, card.get("outlets").size());
        assertEquals("运行环境状态暂时读不到，请稍后再试；先别用别的办法绕。", card.get("message").asText());
        assertEquals(0, recorded.size());
    }

    @Test
    void 登记失败_说明卡照发但recorded为false() throws Exception {
        ReportBlockedCapabilityTool tool = new ReportBlockedCapabilityTool(ID, "000000", "th-blocked",
            () -> new ReportBlockedCapabilityTool.RuntimeState(false, false),
            (t, u, th, need, st) -> {
                throw new IllegalStateException("db down");
            });

        JsonNode card = JSON.readTree(tool.reportBlockedCapability("按公式重算"));

        assertTrue(card.get("ok").asBoolean(), "写库失败不能让模型崩掉");
        assertFalse(card.get("recorded").asBoolean());
        assertEquals("A", card.get("state").asText());
        assertEquals(3, card.get("outlets").size());
        assertEquals("已把这项需要登记给管理员。请把这三条可走的下一步告诉用户，不要用别的办法绕。",
            card.get("message").asText());
    }

    @Test
    void need为空用兜底文案_过长截到200字() throws Exception {
        List<Recorded> shortNeed = new ArrayList<>();
        tool(new ReportBlockedCapabilityTool.RuntimeState(false, false), shortNeed).reportBlockedCapability("   ");
        assertEquals("用户想做的事需要运行环境", shortNeed.get(0).need());

        List<Recorded> longNeed = new ArrayList<>();
        String raw = "想".repeat(260);
        tool(new ReportBlockedCapabilityTool.RuntimeState(false, false), longNeed).reportBlockedCapability(raw);
        assertEquals(200, longNeed.get(0).need().length());
        assertTrue(longNeed.get(0).need().startsWith("想想想"));
    }

    @Test
    void 公开构造器与工具方法名固定_供注册表装配() throws Exception {
        Constructor<ReportBlockedCapabilityTool> ctor = ReportBlockedCapabilityTool.class
            .getConstructor(ToolIdentity.class, ToolRegistry.ToolDeps.class);
        assertTrue(Modifier.isPublic(ctor.getModifiers()));
        Method m = ReportBlockedCapabilityTool.class.getMethod("reportBlockedCapability", String.class);
        Tool tool = m.getAnnotation(Tool.class);
        assertNotNull(tool, "工具方法必须带 @Tool");
        assertEquals("report_blocked_capability", tool.name());
        assertFalse(tool.readOnly(), "会写登记台账：不能标成只读工具（否则 EXPLORE 模式会绕过确认）");
    }
}
