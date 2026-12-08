package com.smartdock.assistant.service;

import com.smartdock.assistant.engine.runtime.RuntimeBrokerClient;
import com.smartdock.assistant.engine.runtime.RuntimeIdentity;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 加固清单实测化（运行环境与工具链施工计划 20261208-runenv 第 2 节裁定 1 ＋ 第 3.4 节，2026-12-08）。
 *
 * <p>每一行三个状态：量过且过 ✓ / 量过没过 ✗ / 没量 –。不许再出现「没量就打勾」的写死的绿；
 * 行 8–10 的数字必须来自运行时真正用的来源（AssistantDocWorkLimits / WorkspaceStore / DocumentEngine / AssistantDocSlots）。</p>
 */
@Tag("local")
class RuntimeHardeningTest {

    /** 量到的小房间事实：65534 / 只有 lo / 768 MB / 128 进程 / CapEff 全 0 / 根只读，挂目录那趟也是通的 */
    private static RuntimeBrokerClient.Probe measuredProbe() {
        RuntimeBrokerClient.Facts facts = new RuntimeBrokerClient.Facts(
            "65534", List.of("lo"), 805306368L, 128, "0000000000000000", true);
        return new RuntimeBrokerClient.Probe(true, 0, facts, "/host/work", "", "", 900);
    }

    // ------------------------------------------------------------------
    // 本地路线（后端自己直连 docker）
    // ------------------------------------------------------------------

    @Test
    void containerPlusRootIsNotAWallOnTheLocalRoute() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.localRows(new RuntimeIdentity(true, true, "root"), Duration.ofSeconds(60));

        AssistantRuntimeService.HardeningVo account = rows.get(0);
        assertFalse(account.ok(), "裁定 1：容器不是墙，root 就是 root");
        assertTrue(account.detail().contains("root"), account.detail());
        assertTrue(account.detail().contains("broker"), "要写明建议改走 broker：" + account.detail());
        assertTrue(account.measured());
    }

    @Test
    void localRouteSandboxWallsSayTheyWereNotMeasured() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.localRows(new RuntimeIdentity(false, false, "smartdock"), Duration.ofSeconds(60));

        for (int i = 1; i <= 6; i++) {
            AssistantRuntimeService.HardeningVo row = rows.get(i);
            assertFalse(row.ok(), "第 " + (i + 1) + " 行（" + row.label() + "）没量不许打勾");
            assertFalse(row.measured(), "第 " + (i + 1) + " 行没量要如实说");
            assertTrue(row.detail().contains("没量"), row.detail());
            assertTrue(row.detail().contains("broker"), "要指向 broker：" + row.detail());
        }
    }

    @Test
    void localRouteNormalUserStillPassesRowOne() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.localRows(new RuntimeIdentity(false, false, "smartdock"), Duration.ofSeconds(60));

        assertTrue(rows.get(0).ok());
        assertTrue(rows.get(0).detail().contains("smartdock"));
    }

    // ------------------------------------------------------------------
    // broker 路线
    // ------------------------------------------------------------------

    @Test
    void brokerRouteRowOneIsMeasuredFromThisProcess() {
        RuntimeIdentity root = new RuntimeIdentity(true, true, "root");

        // 够不着 Docker → 过；后端是 root 时把「房间交接靠的就是这个权限」写进去
        AssistantRuntimeService.HardeningVo unreachable =
            RuntimeHardening.brokerRows(root, Boolean.FALSE, measuredProbe(), null).get(0);
        assertTrue(unreachable.ok(), "连不上 Docker 的控制通道 → 过");
        assertTrue(unreachable.detail().contains("量过"), unreachable.detail());
        assertTrue(unreachable.detail().contains("运行代理（broker）代跑"), unreachable.detail());
        assertTrue(unreachable.detail().contains("root"), "root 的补充要写进去：" + unreachable.detail());
        assertTrue(unreachable.measured());

        // 自己就能连上 → 不过，且话要说到「最高权限」
        AssistantRuntimeService.HardeningVo reachable =
            RuntimeHardening.brokerRows(root, Boolean.TRUE, measuredProbe(), null).get(0);
        assertFalse(reachable.ok());
        assertTrue(reachable.detail().contains("最高权限"), reachable.detail());

        // 这次没量到（比如体检被叫停）→ 没量，不许冒充
        AssistantRuntimeService.HardeningVo notMeasured =
            RuntimeHardening.brokerRows(root, null, measuredProbe(), null).get(0);
        assertFalse(notMeasured.ok());
        assertFalse(notMeasured.measured());
        assertTrue(notMeasured.detail().contains("没量"), notMeasured.detail());
    }

    @Test
    void brokerRouteSandboxWallsComeFromMeasuredFacts() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.brokerRows(new RuntimeIdentity(true, true, "root"), Boolean.FALSE, measuredProbe(),
                Duration.ofSeconds(60));

        for (int i = 1; i <= 6; i++) {
            AssistantRuntimeService.HardeningVo row = rows.get(i);
            assertTrue(row.ok(), "第 " + (i + 1) + " 行（" + row.label() + "）量过且过：" + row.detail());
            assertTrue(row.measured(), "第 " + (i + 1) + " 行要标「量过」");
            assertTrue(row.detail().contains("在小房间里量的"), row.detail());
        }
        assertEquals("在小房间里量的：身份 65534（nobody）", rows.get(1).detail());
        assertTrue(rows.get(3).detail().contains("768 MB"), rows.get(3).detail());
        assertEquals("在小房间里量的：CapEff 全 0", rows.get(5).detail());
        assertTrue(rows.get(6).detail().contains("根目录写不进"), rows.get(6).detail());
    }

    @Test
    void brokerRouteSandboxFailuresNameTheNumbers() {
        RuntimeBrokerClient.Facts bad = new RuntimeBrokerClient.Facts(
            "0", List.of("lo", "eth0"), -1L, 0, "00000000aabbccdd", false);
        RuntimeBrokerClient.Probe probe = new RuntimeBrokerClient.Probe(true, 0, bad, "/host/work", "", "", 900);

        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.brokerRows(new RuntimeIdentity(false, false, "smartdock"), Boolean.FALSE, probe, null);

        assertFalse(rows.get(1).ok());
        assertTrue(rows.get(1).detail().contains("身份 0"), rows.get(1).detail());
        assertFalse(rows.get(2).ok());
        assertTrue(rows.get(2).detail().contains("eth0"), rows.get(2).detail());
        assertFalse(rows.get(5).ok());
        assertTrue(rows.get(5).detail().contains("aabbccdd"), rows.get(5).detail());
        assertFalse(rows.get(6).ok());
        assertTrue(rows.get(6).detail().contains("根目录写得进"), rows.get(6).detail());
    }

    @Test
    void brokerRouteWithoutMeasuredFactsDoesNotPretend() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.brokerRows(new RuntimeIdentity(true, true, "root"), Boolean.FALSE, null,
                Duration.ofSeconds(60));

        for (int i = 1; i <= 6; i++) {
            AssistantRuntimeService.HardeningVo row = rows.get(i);
            assertFalse(row.ok(), "第 " + (i + 1) + " 行没量不许打勾");
            assertFalse(row.measured());
            assertTrue(row.detail().contains("没量：运行环境没打开"), row.detail());
        }
    }

    // ------------------------------------------------------------------
    // 行 8–10：数字从运行时真正用的来源读，不许再抄一遍常量
    // ------------------------------------------------------------------

    @Test
    void operationalRowsReadTheLiveSources() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.localRows(new RuntimeIdentity(false, false, "smartdock"), Duration.ofSeconds(45));

        AssistantRuntimeService.HardeningVo timeout = rows.get(7);
        assertTrue(timeout.measured());
        assertTrue(timeout.ok());
        assertEquals("当前生效：45 秒", timeout.detail());

        AssistantRuntimeService.HardeningVo limits = rows.get(8);
        assertTrue(limits.measured());
        assertTrue(limits.detail().contains("10 MB"), "单文件上限来自 WorkspaceStore.DEFAULT_FILE_LIMIT：" + limits.detail());
        assertTrue(limits.detail().contains("2000000"), "单元格上限来自 DocumentEngine.Limits.defaults().maxCells()：" + limits.detail());

        AssistantRuntimeService.HardeningVo slots = rows.get(9);
        assertTrue(slots.measured());
        assertTrue(slots.detail().contains("3 个"), "并发数来自 AssistantDocSlots.shared().max()：" + slots.detail());
    }

    @Test
    void operationalRowsSayWhenTheValueCannotBeRead() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.localRows(new RuntimeIdentity(false, false, "smartdock"), null);

        AssistantRuntimeService.HardeningVo timeout = rows.get(7);
        assertFalse(timeout.ok());
        assertFalse(timeout.measured());
        assertEquals("读不到生效值", timeout.detail());
    }

    @Test
    void noBoardJargonOnEitherRoute() {
        for (List<AssistantRuntimeService.HardeningVo> rows : List.of(
            RuntimeHardening.localRows(new RuntimeIdentity(true, true, "root"), null),
            RuntimeHardening.brokerRows(new RuntimeIdentity(true, true, "root"), Boolean.TRUE, measuredProbe(),
                Duration.ofSeconds(60)))) {
            for (AssistantRuntimeService.HardeningVo row : rows) {
                assertFalse(row.label().matches(".*Q\\d+.*"), "标题漏了题号: " + row.label());
                assertFalse(row.detail().matches(".*Q\\d+.*"), "说明漏了题号: " + row.detail());
            }
        }
    }
}
