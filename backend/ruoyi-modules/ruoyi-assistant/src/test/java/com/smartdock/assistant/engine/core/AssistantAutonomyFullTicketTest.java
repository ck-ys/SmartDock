package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.service.AssistantFullAccessTicketService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 业务走向板 Q7 D3（2026-12-16）：autoLevel 服务端策略校验。
 *
 * <p>钉死：{@code full}（以及权限面同为全放行的旧 {@code auto}）必须携带服务端签发且
 * 绑定当前租户+用户的 {@code forwardedProps.fullAccessTicket} 回执，否则降级为先问档
 * {@code ask}；缺、伪造、过期、跨用户、跨租户一律降级且写工具不放行；其余档位
 * （self / plan / 非法值）沿用原口径。回执按用户+租户绑定、不绑 threadId（同用户换会话
 * 无需重签，但换用户/换租户立即失效）。</p>
 */
@Tag("local")
class AssistantAutonomyFullTicketTest {

    private static final String TENANT = "000000";
    private static final Long USER = 42L;
    private static final String TH1 = "th-d3-full-1";
    private static final String TH2 = "th-d3-full-2";

    private final AssistantFullAccessTicketService tickets = new AssistantFullAccessTicketService();

    @AfterEach
    void reset() {
        AssistantAutonomyHolder.set(TH1, null);
        AssistantAutonomyHolder.set(TH2, null);
    }

    private String apply(String rawLevel, Object rawTicket, String thread, String tenant, Long user) {
        String effective = AssistantRuntimeContextResolver.resolveAutoLevel(
            rawLevel, rawTicket, tenant, user, tickets);
        AssistantAutonomyHolder.set(thread, effective);
        return effective;
    }

    @Test
    void fullWithoutTicketDegradesToAsk() {
        String effective = apply("full", null, TH1, TENANT, USER);

        assertEquals(AssistantAutonomyHolder.ASK, effective, "无回执的 full 必须降级 ask");
        assertEquals(AssistantAutonomyHolder.ASK, AssistantAutonomyHolder.level(TH1));
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "create_task"), "无回执不得放行业务写工具");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "write_file"), "无回执不得放行写文件");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "edit_file"));
    }

    @Test
    void legacyAutoWithoutTicketAlsoDegrades() {
        String effective = apply("auto", null, TH1, TENANT, USER);

        assertEquals(AssistantAutonomyHolder.ASK, effective, "旧 auto 权限面也是全放行，无回执同样降级");
        assertEquals(AssistantAutonomyHolder.ASK, AssistantAutonomyHolder.level(TH1));
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "create_task"));
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "write_file"));

        assertEquals(AssistantAutonomyHolder.ASK, apply("AUTO ", "", TH1, TENANT, USER),
            "大小写/空格/空回执字符串一律降级");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "create_task"));
    }

    @Test
    void forgedOrExpiredTicketsDegrade() {
        assertEquals(AssistantAutonomyHolder.ASK, apply("full", "forged-ticket", TH1, TENANT, USER),
            "伪造回执必须降级");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "write_file"));

        String expired = tickets.issue(TENANT, USER, 0L).getTicket();
        assertEquals(AssistantAutonomyHolder.ASK, apply("full", expired, TH1, TENANT, USER),
            "过期回执必须降级");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "create_task"));
    }

    @Test
    void validTicketAllowsFullWrites() {
        String ticket = tickets.issue(TENANT, USER).getTicket();

        String effective = apply("full", ticket, TH1, TENANT, USER);

        assertEquals(AssistantAutonomyHolder.FULL, effective, "有效回执的 full 保留原档");
        assertEquals(AssistantAutonomyHolder.FULL, AssistantAutonomyHolder.level(TH1));
        assertTrue(AssistantAutonomyHolder.autoAllows(TH1, "write_file"), "有效回执 full 档写文件规则放行");
        assertTrue(AssistantAutonomyHolder.autoAllows(TH1, "edit_file"));
        assertTrue(AssistantAutonomyHolder.autoAllows(TH1, "create_task"), "业务写工具同样放行");
        assertFalse(AssistantAutonomyHolder.fileAutoAllows(TH1, "write_file"),
            "full 仍然不是「自动改文件」口径");
    }

    @Test
    void validTicketAlsoAllowsLegacyAuto() {
        String ticket = tickets.issue(TENANT, USER).getTicket();

        String effective = apply("auto", ticket, TH1, TENANT, USER);

        assertEquals(AssistantAutonomyHolder.AUTO, effective, "旧 auto 带有效回执维持原档");
        assertTrue(AssistantAutonomyHolder.autoAllows(TH1, "create_task"));
    }

    @Test
    void ticketIsRejectedAcrossUsersAndTenants() {
        String ticket = tickets.issue(TENANT, USER).getTicket();

        assertEquals(AssistantAutonomyHolder.ASK, apply("full", ticket, TH1, TENANT, 99L),
            "同租户换用户必须降级");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "create_task"));

        assertEquals(AssistantAutonomyHolder.ASK, apply("full", ticket, TH1, "999999", USER),
            "同用户换租户必须降级");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "create_task"));

        assertEquals(AssistantAutonomyHolder.FULL, apply("full", ticket, TH1, TENANT, USER),
            "原主本人仍可用（他人冒用不烧掉有效回执）");
    }

    @Test
    void ticketWorksAcrossThreadsOfTheSameUserButNotOtherUsers() {
        String ticket = tickets.issue(TENANT, USER).getTicket();

        assertEquals(AssistantAutonomyHolder.FULL, apply("full", ticket, TH1, TENANT, USER));
        assertEquals(AssistantAutonomyHolder.FULL, apply("full", ticket, TH2, TENANT, USER),
            "回执绑定 userId+tenantId（不绑 threadId），同用户换会话无需重签");
        assertTrue(AssistantAutonomyHolder.autoAllows(TH2, "write_file"));

        String otherThread = "th-d3-full-other-user";
        try {
            assertEquals(AssistantAutonomyHolder.ASK,
                apply("full", ticket, otherThread, TENANT, 99L),
                "同一线程里换别的用户仍必须降级");
            assertFalse(AssistantAutonomyHolder.autoAllows(otherThread, "write_file"));
        } finally {
            AssistantAutonomyHolder.set(otherThread, null);
        }
    }

    @Test
    void nonFullLevelsKeepOriginalHandlingWithoutTicket() {
        assertEquals("self", apply("self", null, TH1, TENANT, USER), "self 档不要求回执");
        assertEquals("self", AssistantAutonomyHolder.level(TH1));
        assertTrue(AssistantAutonomyHolder.autoAllows(TH1, "write_file"));
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "create_task"));

        assertEquals("plan", apply("plan", null, TH1, TENANT, USER), "plan 档沿用原逻辑");
        assertEquals("plan", AssistantAutonomyHolder.level(TH1));

        assertEquals("yolo", apply("yolo", null, TH1, TENANT, USER));
        assertEquals(AssistantAutonomyHolder.ALWAYS, AssistantAutonomyHolder.level(TH1),
            "非法值仍回落默认（不能借本轮校验放宽）");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH1, "create_task"));
    }

    @Test
    void resolverWiringReadsTicketAndValidatesBeforeWritingHolder() throws IOException {
        Path file = backendRoot().resolve(
            "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantRuntimeContextResolver.java");
        String source = Files.readString(file, StandardCharsets.UTF_8);

        assertTrue(Pattern.compile("getForwardedProp\\(\"fullAccessTicket\"\\)").matcher(source).find(),
            "resolver 必须从 forwardedProps 读取 fullAccessTicket 回执");
        assertTrue(Pattern.compile("AssistantAutonomyHolder\\.set\\(\\s*aguiThreadId,\\s*resolveAutoLevel\\(")
                .matcher(source).find(),
            "resolver 写入档位前必须先走 resolveAutoLevel 服务端校验");
    }

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录");
    }
}
