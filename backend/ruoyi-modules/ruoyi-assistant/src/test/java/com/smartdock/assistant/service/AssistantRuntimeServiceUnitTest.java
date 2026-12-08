package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantRuntimeSetting;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeGate;
import com.smartdock.assistant.engine.runtime.BrokerRuntimeProbe;
import com.smartdock.assistant.engine.runtime.RuntimeBrokerClient;
import com.smartdock.assistant.engine.runtime.RuntimeChecker;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.runtime.RuntimeIdentity;
import com.smartdock.assistant.engine.runtime.RuntimeProbe;
import com.smartdock.assistant.engine.runtime.RuntimeProbeFactory;
import com.smartdock.assistant.mapper.AssistantRuntimeSettingMapper;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 运行环境开关与体检（写文件总板 v1.2 Q4-1 / Q5-1 / Q15-1，2026-12-06；运行环境与工具链板 R1/R2/R9，2026-12-08）。
 *
 * <p>不真起 Docker：命令执行用脚本化替身，把「三步各是什么结果」摆成队列。</p>
 */
@Tag("local")
class AssistantRuntimeServiceUnitTest {

    private final AssistantRuntimeSettingMapper mapper = mock(AssistantRuntimeSettingMapper.class);
    private final ConfigService config = mock(ConfigService.class);

    /** 按顺序回结果：每跑一条命令取一条（队列空了按「失败」处理，测试能发现少摆了一条） */
    private static final class ScriptedRunner implements RuntimeProbe.CommandRunner {
        final Deque<RuntimeProbe.CmdResult> results = new ArrayDeque<>();
        final List<List<String>> calls = new ArrayList<>();

        ScriptedRunner then(boolean ok, String out, String err) {
            results.add(new RuntimeProbe.CmdResult(ok, out, err, false));
            return this;
        }

        ScriptedRunner thenTimeout() {
            results.add(new RuntimeProbe.CmdResult(false, "", "", true));
            return this;
        }

        /** 这一条命令等到一半，线程被叫停了（没得出结论）——真执行器这时回的就是这个形态 */
        ScriptedRunner thenStopped() {
            results.add(new RuntimeProbe.CmdResult(false, "", "执行被中断", false, true));
            return this;
        }

        @Override
        public RuntimeProbe.CmdResult run(List<String> argv, Duration timeout) {
            calls.add(argv);
            RuntimeProbe.CmdResult r = results.poll();
            return r == null ? new RuntimeProbe.CmdResult(false, "", "没摆结果", false) : r;
        }
    }

    private final RuntimeProbeFactory factory = new RuntimeProbeFactory();

    private AssistantRuntimeService service(ScriptedRunner runner) {
        return new AssistantRuntimeService(mapper, factory, config) {
            @Override
            RuntimeChecker probe() {
                return factory.create(runner);
            }
        };
    }

    /** broker 路线的测试：体检器整个换成给定的（用 RuntimeBrokerClient 的脚本化替身，见 BrokerRuntimeProbeTest） */
    private AssistantRuntimeService service(RuntimeChecker checker) {
        return new AssistantRuntimeService(mapper, factory, config) {
            @Override
            RuntimeChecker probe() {
                return checker;
            }
        };
    }

    @AfterEach
    void resetGate() {
        AssistantRuntimeGate.set(false);
        RuntimeConfig.publishForTest("", "");
    }

    @Test
    void defaultIsOffAndSaysNotCheckedYet() {
        when(mapper.selectOne(any())).thenReturn(null);
        AssistantRuntimeService svc = service(new ScriptedRunner());

        AssistantRuntimeService.RuntimeVo vo = svc.view();

        assertFalse(vo.enabled(), "默认关（Q4-1）");
        assertFalse(vo.ready(), "没打开过就不许放「运行脚本」");
        assertEquals("local", vo.route(), "没配 broker 就是本地路线");
        assertEquals("还没检测", vo.statusText());
        assertEquals(3, vo.steps().size());
        assertTrue(vo.steps().stream().allMatch(s -> !s.ok() && s.detail().contains("还没检测")));
        assertNull(vo.hint(), "没检测过就不该先给「没有控制通道」的结论");
        assertNull(vo.hintKind());
        assertNull(vo.hintLines(), "没有提示就没有要加的行");
        assertNull(vo.layers(), "本地路线没有两栏（那是 broker 路线的布局）");
        assertNull(vo.missing());
    }

    @Test
    void onlyRemindsItNeverInstalls() {
        when(mapper.selectOne(any())).thenReturn(null);
        AssistantRuntimeService.RuntimeVo vo = service(new ScriptedRunner()).view();

        assertEquals(4, vo.installs().size());
        assertTrue(vo.installs().stream().anyMatch(i -> i.command().contains("apt-get install")));
        assertTrue(vo.installs().stream().anyMatch(i -> i.command().contains("dnf install")));
        assertTrue(vo.docsHint().contains("docs/deploy.md"));
        // 类里没有任何「安装」入口（Q15-1：服务端不替管理员改系统）——reflection 兜一层
        assertFalse(Arrays.stream(AssistantRuntimeService.class.getMethods())
            .anyMatch(m -> m.getName().toLowerCase(Locale.ROOT).contains("install")));
    }

    @Test
    void enableOnlyWhenAllThreeStepsPass() {
        when(mapper.selectOne(any())).thenReturn(null);
        ScriptedRunner runner = new ScriptedRunner()
            .then(true, "Docker version 26.1.0, build 9714adc", "")
            .then(true, "26.1.0", "")
            .then(true, "ok\n", "");
        AssistantRuntimeService svc = service(runner);

        AssistantRuntimeService.RuntimeVo vo = svc.setEnabled(true, 9001L);

        assertTrue(vo.enabled(), "三步全绿才落库为开");
        assertEquals("可用", vo.statusText());
        assertTrue(vo.ready());
        assertTrue(AssistantRuntimeGate.ready());
        verify(mapper).insert(any(AssistantRuntimeSetting.class));
        // 三条命令的形态：version / info / run（加固参数一个都不少）
        assertEquals(List.of("docker", "--version"), runner.calls.get(0));
        assertTrue(runner.calls.get(1).contains("info"));
        List<String> run = runner.calls.get(2);
        assertTrue(run.contains("--network") && run.contains("none"), "断网");
        assertTrue(run.contains("--user") && run.contains("65534:65534"), "非 root");
        assertTrue(run.contains("--memory") && run.contains("512m"), "限内存");
        // 内存上限是硬的：--memory-swap 紧跟 --memory、值相同（体检量的就是真跑时的样子，两处必须一致）
        int memAt = run.indexOf("--memory");
        assertTrue(memAt >= 0 && "--memory-swap".equals(run.get(memAt + 2))
            && run.get(memAt + 1).equals(run.get(memAt + 3)), "内存硬上限（不给交换分区）：" + run);
        assertTrue(run.contains("--cap-drop") && run.contains("ALL"), "去能力");
        assertTrue(run.contains("--rm"), "用完即删");
    }

    @Test
    void missingSocketKeepsItOffAndGivesTheTwoLines() {
        when(mapper.selectOne(any())).thenReturn(null);
        ScriptedRunner runner = new ScriptedRunner()
            .then(true, "Docker version 26.1.0, build 9714adc", "")
            .then(false, "", "Cannot connect to the Docker daemon at unix:///var/run/docker.sock. Is the docker daemon running?");
        AssistantRuntimeService svc = service(runner);

        AssistantRuntimeService.RuntimeVo vo = svc.setEnabled(true, 9001L);

        assertFalse(vo.enabled(), "第 2 步没过 = 保持关");
        assertFalse(vo.ready());
        assertFalse(AssistantRuntimeGate.ready());
        assertFalse(vo.steps().get(1).ok());
        assertTrue(vo.steps().get(1).detail().contains("控制通道"));
        assertNotNull(vo.hint(), "Q12-2：明说原因 + 给出要加的两行");
        assertTrue(vo.hint().contains("docker-compose.yml"));
        assertTrue(vo.hint().contains("/var/run/docker.sock"));
        assertTrue(vo.hint().contains("最高权限"), "代价要跟着写");
        assertEquals("socket", vo.hintKind());
        assertTrue(vo.steps().get(2).detail().contains("前一步没过"), "前一步没过不冒充后一步的结论");
        // 「复制这两行」复制进去的只能是这两行（2026-12-06 自抓：按钮写着复制两行，页面复制的是整段 5 行说明）
        assertEquals("    volumes:\n      - /var/run/docker.sock:/var/run/docker.sock", vo.hintLines());
        assertEquals(2, vo.hintLines().lines().count());
        assertTrue(vo.hint().contains(vo.hintLines()), "整段说明里原样带着这两行——两处不能各写各的");
    }

    @Test
    void workspaceAtADifferentPlaceOnTheHostKeepsItOffAndGivesTheLineToAdd(@TempDir Path base) {
        // 2026-12-06 自抓（12 机器实测）：后端在容器里、会话文件夹目录没在宿主机上映成同一个路径时，
        // 小房间看到的是空目录。以前第 3 步不挂目录照样全绿、开关照开，用的时候才静默失效。
        when(mapper.selectOne(any())).thenReturn(null);
        ScriptedRunner runner = new ScriptedRunner()
            .then(true, "Docker version 27.0.0", "")
            .then(true, "27.0.0", "")
            .then(true, "ok\n", "")
            .then(false, "", "docker: Error response from daemon: bind source path does not exist: " + base);
        // 真的 WorkspaceManager 会开一个索引库，用完要关，否则临时目录删不掉
        try (WorkspaceManager wm = new WorkspaceManager(base, new LocalFilesystem(base))) {
            ReflectionTestUtils.setField(factory, "workspaceManager", wm);
            AssistantRuntimeService svc = service(runner);

            AssistantRuntimeService.RuntimeVo vo = svc.setEnabled(true, 9001L);

            assertFalse(vo.enabled(), "目录对不上 = 保持关");
            assertFalse(vo.ready());
            assertFalse(AssistantRuntimeGate.ready());
            assertFalse(vo.steps().get(2).ok());
            assertTrue(vo.steps().get(2).detail().contains(RuntimeProbe.PATH_MARK), vo.steps().get(2).detail());
            String dir = base.toAbsolutePath().normalize().toString();
            assertNotNull(vo.hint(), "要明说怎么修");
            assertTrue(vo.hint().contains("docker-compose.yml") && vo.hint().contains(dir), vo.hint());
            assertEquals("path", vo.hintKind(), "页面按它写标题和按钮：目录对不上是「加一行」，不是「没有控制通道」");
            // 「复制这一行」复制进去的只能是那一行（冒号两边是同一个路径，粘进 volumes 列表下就能用）
            assertEquals("      - " + dir + ":" + dir, vo.hintLines());
            assertEquals(1, vo.hintLines().lines().count());
            assertTrue(vo.hint().contains(vo.hintLines()));
            // 之后打开页面再看：提示还在（按库里存的「哪一步没过、为什么」重新给）
            ArgumentCaptor<AssistantRuntimeSetting> saved = ArgumentCaptor.forClass(AssistantRuntimeSetting.class);
            verify(mapper).insert(saved.capture());
            when(mapper.selectOne(any())).thenReturn(saved.getValue());
            assertTrue(svc.view().hint().contains(dir), svc.view().hint());
            assertEquals(vo.hintLines(), svc.view().hintLines(), "要加的那一行也还在");
        }
    }

    @Test
    void sandboxTimeoutIsSaidNotSwallowed() {
        when(mapper.selectOne(any())).thenReturn(null);
        ScriptedRunner runner = new ScriptedRunner()
            .then(true, "Docker version 26.1.0", "")
            .then(true, "26.1.0", "")
            .thenTimeout();
        AssistantRuntimeService.RuntimeVo vo = service(runner).setEnabled(true, 9001L);

        assertFalse(vo.enabled());
        assertFalse(vo.steps().get(2).ok());
        assertTrue(vo.steps().get(2).detail().contains("20 秒"));
    }

    @Test
    void dailyRecheckSkipsWhenNeverEnabled() {
        AssistantRuntimeSetting row = new AssistantRuntimeSetting();
        row.setId(1L);
        row.setTenantId("000000");
        row.setEnabled("0");
        row.setStatus("UNKNOWN");
        when(mapper.selectOne(any())).thenReturn(row);
        ScriptedRunner runner = new ScriptedRunner();
        service(runner).dailyRecheck();

        assertTrue(runner.calls.isEmpty(), "默认关的用户不该每天被体检（页面不该一片红）");
        verify(mapper, never()).updateById(any(AssistantRuntimeSetting.class));
    }

    @Test
    void dailyRecheckDowngradesWhenDockerBreaks() {
        AssistantRuntimeSetting row = new AssistantRuntimeSetting();
        row.setId(1L);
        row.setTenantId("000000");
        row.setEnabled("1");
        row.setStatus("READY");
        row.setStepFind("1");
        row.setStepDaemon("1");
        row.setStepProbe("1");
        when(mapper.selectOne(any())).thenReturn(row);
        ScriptedRunner runner = new ScriptedRunner()
            .then(true, "Docker version 26.1.0", "")
            .then(false, "", "Cannot connect to the Docker daemon at unix:///var/run/docker.sock");
        service(runner).dailyRecheck();

        assertEquals("UNAVAILABLE", row.getStatus());
        assertEquals("1", row.getEnabled(), "管理员仍开着，只是暂不可用");
        assertFalse(AssistantRuntimeGate.ready(), "复检没过 = 摘掉「运行脚本」");
    }

    @Test
    void probeForUseRefusesAndPersistsDowngrade() {
        AssistantRuntimeSetting row = new AssistantRuntimeSetting();
        row.setId(2L);
        row.setTenantId("000000");
        row.setEnabled("1");
        row.setStatus("READY");
        when(mapper.selectOne(any())).thenReturn(row);
        ScriptedRunner runner = new ScriptedRunner().then(false, "", "connection refused");
        RuntimeProbe.Step step = service(runner).probeForUse();

        assertFalse(step.ok());
        assertEquals("UNAVAILABLE", row.getStatus());
        assertFalse(AssistantRuntimeGate.ready());
        verify(mapper).updateById(row);
    }

    @Test
    void probeForUseSaysAdminDidNotOpenIt() {
        AssistantRuntimeSetting row = new AssistantRuntimeSetting();
        row.setId(3L);
        row.setTenantId("000000");
        row.setEnabled("0");
        row.setStatus("UNKNOWN");
        when(mapper.selectOne(any())).thenReturn(row);
        ScriptedRunner runner = new ScriptedRunner();

        RuntimeProbe.Step step = service(runner).probeForUse();

        assertFalse(step.ok());
        assertTrue(step.detail().contains("管理员没有打开"));
        assertTrue(runner.calls.isEmpty(), "没打开就不探");
    }

    // ------------------------------------------------------------------
    // 第四轮多审 dspro DS-1：检测被叫停 = 没得出结论。不落库「不可用」、不关闸——
    // 探活那几秒里线程恰好被打断（进程关停这类；用户点「停止」不会打断正在等的命令，见 RuntimeProbe 类注释），
    // 不能让运行环境一直关到凌晨复检
    // ------------------------------------------------------------------

    private static AssistantRuntimeSetting readyRow() {
        AssistantRuntimeSetting row = new AssistantRuntimeSetting();
        row.setId(12L);
        row.setTenantId("000000");
        row.setEnabled("1");
        row.setStatus("READY");
        row.setStepFind("1");
        row.setStepDaemon("1");
        row.setStepProbe("1");
        return row;
    }

    @Test
    void aStoppedProbeForUseRefusesThisRunButChangesNothing() {
        AssistantRuntimeSetting row = readyRow();
        when(mapper.selectOne(any())).thenReturn(row);
        AssistantRuntimeGate.set(true);

        RuntimeProbe.Step step = service(new ScriptedRunner().thenStopped()).probeForUse();

        assertFalse(step.ok(), "被叫停的这一趟不跑");
        assertTrue(step.interrupted(), "要带「被叫停」的标记：" + step);
        assertFalse(step.detail().contains("连不上 Docker 服务"), "被叫停不是 Docker 的错：" + step.detail());
        assertEquals("READY", row.getStatus(), "没得出结论：状态不动，不能记成「不可用」");
        assertEquals("1", row.getStepDaemon(), "第 2 步的灯不能被打断的这一趟带灭");
        assertTrue(AssistantRuntimeGate.ready(), "不能因为一趟被叫停就把「跑脚本」摘掉");
        verify(mapper, never()).updateById(any(AssistantRuntimeSetting.class));
        verify(mapper, never()).insert(any(AssistantRuntimeSetting.class));
    }

    /**
     * 「重新检测」被叫停：不算数。页面上还是上一次的结论，库里一个字不改。
     *（第五轮多审 glm54 G1：以前「重新检测」和「每天复检」挤在一条测试里，前一半先断了后一半就看不到——
     * 「每天复检」那道闸从没单独红过，所以拆成两条）
     */
    @Test
    void aStoppedRecheckChangesNothing() {
        AssistantRuntimeSetting row = readyRow();
        when(mapper.selectOne(any())).thenReturn(row);
        AssistantRuntimeGate.set(true);

        AssistantRuntimeService.RuntimeVo vo = service(new ScriptedRunner().thenStopped()).checkNow(9001L);

        assertEquals("可用", vo.statusText(), "被叫停的复检不算数：" + vo.statusText());
        assertTrue(vo.ready());
        assertTrue(vo.steps().get(0).detail().contains("通过"),
            "页面上还是上一次的结论，不是「没找到 docker 命令」：" + vo.steps().get(0).detail());
        assertEquals("READY", row.getStatus(), "状态不动：" + row.getStatus());
        assertTrue(AssistantRuntimeGate.ready(), "闸不动");
        verify(mapper, never()).updateById(any(AssistantRuntimeSetting.class));
        verify(mapper, never()).insert(any(AssistantRuntimeSetting.class));
    }

    /** 「每天复检」被叫停：同样不算数——状态、闸、库都不动（和上一条各守各的口） */
    @Test
    void aStoppedDailyRecheckChangesNothing() {
        AssistantRuntimeSetting row = readyRow();
        when(mapper.selectOne(any())).thenReturn(row);
        AssistantRuntimeGate.set(true);

        service(new ScriptedRunner().thenStopped()).dailyRecheck();

        assertEquals("READY", row.getStatus(), "状态不动，不能记成「不可用」：" + row.getStatus());
        assertEquals("1", row.getStepDaemon(), "第 2 步的灯不能被打断的这一趟带灭");
        assertTrue(AssistantRuntimeGate.ready(), "闸不动，不能把「跑脚本」摘掉");
        verify(mapper, never()).updateById(any(AssistantRuntimeSetting.class));
        verify(mapper, never()).insert(any(AssistantRuntimeSetting.class));
    }

    @Test
    void turningOnIsNotRecordedWhenTheCheckWasStopped() {
        when(mapper.selectOne(any())).thenReturn(null);

        AssistantRuntimeService.RuntimeVo vo = service(new ScriptedRunner().thenStopped()).setEnabled(true, 9001L);

        assertFalse(vo.enabled(), "没测完不算打开");
        assertFalse(vo.ready());
        assertFalse(AssistantRuntimeGate.ready());
        assertEquals("还没检测", vo.statusText(), "也不能记成「不可用」：" + vo.statusText());
        verify(mapper, never()).insert(any(AssistantRuntimeSetting.class));
        verify(mapper, never()).updateById(any(AssistantRuntimeSetting.class));
    }


    // ------------------------------------------------------------------
    // 运行环境与工具链施工计划（20261208-runenv）第 2 节裁定 1：加固清单不拿「容器」当墙，
    // 也不拿「是不是 root」当唯一判据。本地路线：是 root 就不过（在容器里也不算墙）；
    // 第 2–7 行（小房间的墙）本地路线量不到，如实写「没量」，不再写死的绿。
    // 清单本体挪进了 RuntimeHardening（纯函数），这里只留行为级断言。
    // ------------------------------------------------------------------

    @Test
    void hardeningAccountWallInContainer() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.localRows(new RuntimeIdentity(true, true, "root"), Duration.ofSeconds(60));

        assertEquals(10, rows.size(), "十行：账号墙 ＋ 六道小房间的墙 ＋ 三行文档动作");
        AssistantRuntimeService.HardeningVo account = rows.get(0);
        assertFalse(account.ok(), "容器里 ＋ root：第 1 行不过（旧口径「墙是容器」已废）");
        assertTrue(account.detail().contains("root"), account.detail());
        assertTrue(account.measured(), "身份是随时能量的事实，量过");
    }

    @Test
    void hardeningSandboxWallsAreNotGreenWhenNothingWasMeasured() {
        // 本地路线第 2–7 行统一「没量」：直连路线的体检只验「小房间跑得起来」，没有逐项量墙
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.localRows(new RuntimeIdentity(true, true, "root"), Duration.ofSeconds(60));

        for (int i = 1; i <= 6; i++) {
            AssistantRuntimeService.HardeningVo row = rows.get(i);
            assertFalse(row.ok(), "第 " + (i + 1) + " 行没量就不许打勾：" + row.label());
            assertFalse(row.measured(), "第 " + (i + 1) + " 行没量要如实说：" + row.label());
            assertTrue(row.detail().contains("没量"), row.detail());
        }
    }

    @Test
    void hardeningAccountWallOnRootIsNoWithCommand() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.localRows(new RuntimeIdentity(false, true, "root"), Duration.ofSeconds(60));

        AssistantRuntimeService.HardeningVo account = rows.get(0);
        assertFalse(account.ok(), "A27：root 直接启动 → 没有，不写成有");
        assertTrue(account.detail().contains("root"));
        assertTrue(account.detail().contains("useradd"), "要给换专用账号的命令");
        assertTrue(account.detail().contains("broker"), "裁定 1：写明换账号那条路跑脚本会失败、建议改走 broker：" + account.detail());
        // 文档动作那三行哪种部署都量得到
        assertTrue(rows.subList(7, 10).stream().allMatch(AssistantRuntimeService.HardeningVo::ok));
    }

    @Test
    void hardeningAccountWallOnNormalUserIsYes() {
        List<AssistantRuntimeService.HardeningVo> rows =
            RuntimeHardening.localRows(new RuntimeIdentity(false, false, "smartdock"), Duration.ofSeconds(60));

        assertTrue(rows.get(0).ok(), "普通账号 → 有");
        assertTrue(rows.get(0).detail().contains("smartdock"));
    }

    @Test
    void hardeningWordingCarriesNoBoardJargon() {
        // 波 A 第 9 件：加固清单是给管理员看的页面话术，不能把拍板页的题号（Q11 / Q12）漏出去
        List<RuntimeIdentity> identities = List.of(
            new RuntimeIdentity(true, true, "root"),
            new RuntimeIdentity(false, true, "root"),
            new RuntimeIdentity(false, false, "smartdock"));
        for (RuntimeIdentity id : identities) {
            for (AssistantRuntimeService.HardeningVo row : RuntimeHardening.localRows(id, Duration.ofSeconds(60))) {
                assertFalse(row.label().matches(".*Q\\d+.*"), "标题漏了题号: " + row.label());
                assertFalse(row.detail().matches(".*Q\\d+.*"), "说明漏了题号: " + row.detail());
            }
            for (AssistantRuntimeService.HardeningVo row : RuntimeHardening.brokerRows(id, Boolean.FALSE, null, Duration.ofSeconds(60))) {
                assertFalse(row.label().matches(".*Q\\d+.*"), "标题漏了题号: " + row.label());
                assertFalse(row.detail().matches(".*Q\\d+.*"), "说明漏了题号: " + row.detail());
            }
        }
    }

    // ------------------------------------------------------------------
    // broker 路线（运行环境与工具链板 R2-1 / R9，2026-12-08）：route 告诉页面走哪套布局，
    // 两栏「这台机器 / 这个服务进程」、缺件卡，都由后端下发——前端不在本地猜
    // ------------------------------------------------------------------

    @Test
    void brokerRouteSaysWhoMeasured() {
        RuntimeConfig.publishForTest("http://127.0.0.1:8090", "broker-token-for-test");
        when(mapper.selectOne(any())).thenReturn(null);
        try {
            AssistantRuntimeService.RuntimeVo vo = service(new ScriptedRunner()).view();

            assertEquals("broker", vo.route());
            assertNotNull(vo.layers(), "broker 路线下发两栏");
            assertEquals(2, vo.layers().size());
            assertEquals("这台机器", vo.layers().get(0).title());
            assertEquals("这个服务进程", vo.layers().get(1).title());
            assertEquals("看不到", vo.layers().get(0).badge(), "还没测到 broker：机器一栏不冒充「docker 在跑」");
            assertTrue(vo.layers().get(0).rows().stream().allMatch(r -> "skip".equals(r.state()) && r.value().contains("还没检测")),
                "没量过的行写「还没检测」，不写结论：" + vo.layers().get(0).rows());
            assertNull(vo.missing(), "没测过就没有缺件卡");
            assertEquals(List.of(), vo.installs(), "broker 路线不给「装 docker」的命令表（机器上不用装）");
            // 栏二三行的字形照模拟界面是 ✓ ✓ –。没体检过之前「能叫到 broker」也不能打勾（还没叫过）；第三行是「不做、也不需要」，画 –
            List<AssistantRuntimeService.RowVo> proc = vo.layers().get(1).rows();
            assertEquals("skip", proc.get(0).state(), "还没叫过 broker，不能先打勾说「能叫到」：" + proc.get(0));
            assertEquals("skip", proc.get(2).state(), "「本进程直接用 docker」不做也不需要＝没测，画 –：" + proc.get(2));
        } finally {
            RuntimeConfig.publishForTest("", "");
        }
    }

    /**
     * 「没测」要分清是哪种没测（主审对账，2026-12-08）：后端刚重启、这个进程还没体检过 → 写「还没检测」、徽章灰，
     * 别写成「broker 没应答」（broker 可能好好的）；真去叫过、broker 没应答 → 才写「没测（broker 没应答）」、徽章红。
     */
    @Test
    void notCheckedAfterRestartIsNotBlamedOnTheBroker(@TempDir Path root) {
        RuntimeConfig.publishForTest("http://127.0.0.1:8090", "broker-token-for-test");
        when(mapper.selectOne(any())).thenReturn(null);
        try {
            // 刚重启：这个进程还没体检过
            AssistantRuntimeService.RuntimeVo fresh = service(new ScriptedRunner()).view();
            assertEquals("muted", fresh.layers().get(0).tone(), "没体检过不是坏了，徽章用灰：" + fresh.layers().get(0));
            assertTrue(fresh.layers().get(0).rows().stream().allMatch(r -> r.value().contains("还没检测")),
                "后端刚重启过＝这个进程还没量，如实说：" + fresh.layers().get(0).rows());
            assertTrue(fresh.layers().get(0).rows().stream().noneMatch(r -> r.value().contains("没应答")),
                "没去叫过 broker，不能说它「没应答」");
            // 真去叫了、broker 没应答
            RuntimeBrokerClient.Transport silent = (method, url, authorization, bodyJson, timeout) -> {
                if (url.endsWith("/v1/ping")) {
                    throw new IOException("Connection refused");
                }
                throw new IOException("测试替身：不该走到这里 " + url);
            };
            BrokerRuntimeProbe down = new BrokerRuntimeProbe(
                new RuntimeBrokerClient("http://127.0.0.1:8090", "broker-token-for-test", silent), root);
            AssistantRuntimeService.RuntimeVo tried = service(down).checkNow(9001L);

            assertEquals("UNAVAILABLE", tried.status());
            assertEquals("bad", tried.layers().get(0).tone(), "叫过了没应答才是坏了，徽章红：" + tried.layers().get(0));
            // 「最近检测」那一行是刚量到的时间，不算没测；其余三行都是「没测（broker 没应答）」
            List<AssistantRuntimeService.RowVo> skipped = tried.layers().get(0).rows().stream()
                .filter(r -> "skip".equals(r.state())).toList();
            assertEquals(3, skipped.size(), "docker / 运行小房间 / 磁盘余量三行没测：" + tried.layers().get(0).rows());
            assertTrue(skipped.stream().allMatch(r -> r.value().contains("没测（broker 没应答）")),
                "叫过没应答如实写：" + skipped);
            assertEquals("fail", tried.layers().get(1).rows().get(0).state(), "「能叫到 broker」这一行量过了，是 ✗：" + tried.layers().get(1).rows().get(0));
            assertTrue(tried.layers().get(1).rows().get(0).value().contains("叫不到运行代理"), "要把第 1 步的原话写进两栏：" + tried.layers().get(1).rows().get(0));
            assertEquals("skip", tried.layers().get(1).rows().get(1).state(), "映射没量到，画 –");
            assertEquals("broker", tried.hintKind(), "叫不到 broker：给启动它的那一条");
        } finally {
            RuntimeConfig.publishForTest("", "");
        }
    }

    /**
     * broker 布局不画「三步」那一列：第 2 步（broker 那边的 Docker 不通）、第 3 步（镜像没构建 / 目录没挂在卷上）
     * 没过时，原因和怎么修必须在两栏和「怎么接上」里看得到（主审对账，2026-12-08）。
     */
    @Test
    void brokerLayoutCarriesWhyEachStepFailed(@TempDir Path root) throws IOException {
        RuntimeConfig.publishForTest("http://127.0.0.1:8090", "broker-token-for-test");
        when(mapper.selectOne(any())).thenReturn(null);
        String dockerDown = "{\"ok\":false,\"error\":\"DOCKER_ERROR\",\"message\":\"docker version 没成功："
            + "Cannot connect to the Docker daemon at unix:///var/run/docker.sock. Is the docker daemon running?\"}";
        RuntimeBrokerClient.Transport dockerDead = (method, url, authorization, bodyJson, timeout) -> {
            if (url.endsWith("/v1/ping")) {
                return new RuntimeBrokerClient.Reply(502, dockerDown);
            }
            throw new IOException("测试替身：Docker 都不通不该走到这里 " + url);
        };
        try {
            AssistantRuntimeService.RuntimeVo vo = service(new BrokerRuntimeProbe(
                new RuntimeBrokerClient("http://127.0.0.1:8090", "broker-token-for-test", dockerDead), root)).checkNow(9001L);

            assertEquals("UNAVAILABLE", vo.status());
            assertEquals("docker 连不上", vo.layers().get(0).badge(), "第 2 步没过：机器一栏的徽章说 docker：" + vo.layers().get(0));
            AssistantRuntimeService.RowVo docker = vo.layers().get(0).rows().get(0);
            assertEquals("fail", docker.state());
            assertTrue(docker.value().contains("运行代理在") && docker.value().contains("连不上 Docker"), docker.value());
            assertFalse(docker.value().contains("Cannot connect to the Docker daemon"), "原始报错不混在人话里：" + docker.value());
            assertEquals("pass", vo.layers().get(1).rows().get(0).state(), "第 1 步是过的：broker 应答了");
            assertNull(vo.hint(), "broker 在跑、只是它那边 Docker 不通：不给「启动 broker」那套提示");
            AssistantRuntimeService.RowVo reason = vo.layers().get(0).rows().get(vo.layers().get(0).rows().size() - 1);
            assertEquals("原始报错", reason.label(), "原始报错另起一行（相当于本地路线的「查看原因」）：" + vo.layers().get(0).rows());
            assertTrue(reason.value().contains("Cannot connect to the Docker daemon"), reason.value());
            assertTrue(vo.layers().get(0).rows().get(1).value().contains("没往下测"), "小房间没往下测：" + vo.layers().get(0).rows().get(1));
        } finally {
            RuntimeConfig.publishForTest("", "");
        }

        // 第 3 步：后端容器的会话文件夹目录没挂在卷上 → 给「加一行卷」那套（和本地路线同一种修法）。
        // 「复制这一行」的内容取自工厂的会话文件夹根目录，所以这里要给工厂一个真的 WorkspaceManager（会开索引库，用完要关）
        Path ws = Files.createDirectories(root.resolve("assistant-workspace"));
        try (WorkspaceManager wm = new WorkspaceManager(ws, new LocalFilesystem(ws))) {
            ReflectionTestUtils.setField(factory, "workspaceManager", wm);
            RuntimeConfig.publishForTest("http://127.0.0.1:8090", "broker-token-for-test");
            when(mapper.selectOne(any())).thenReturn(null);
            String rootJson = wm.getWorkspace().toString().replace("\\", "\\\\").replace("\"", "\\\"");
            String okPing = "{\"ok\":true,\"docker\":{\"serverVersion\":\"26.1.4\"},"
                + "\"image\":{\"ref\":\"smartdock-tools:1.0\",\"present\":true},"
                + "\"policy\":{\"workspaceRoot\":\"" + rootJson + "\"},"
                + "\"host\":{},\"jobs\":{\"running\":0,\"max\":2},\"missing\":[],\"readyTools\":[],\"ready\":true}";
            String unmapped = "{\"ok\":false,\"error\":\"PATH_UNMAPPED\",\"message\":\"后端容器的 /app/data 不在任何挂载上\"}";
            RuntimeBrokerClient.Transport noMount = (method, url, authorization, bodyJson, timeout) -> {
                if (url.endsWith("/v1/ping")) {
                    return new RuntimeBrokerClient.Reply(200, okPing);
                }
                if (url.endsWith("/v1/ticket")) {
                    return new RuntimeBrokerClient.Reply(200, "{\"ok\":true,\"ticket\":\"t\",\"expiresInSeconds\":30}");
                }
                if (url.endsWith("/v1/probe")) {
                    return new RuntimeBrokerClient.Reply(409, unmapped);
                }
                throw new IOException("测试替身：不该走到这里 " + url);
            };
            try {
                AssistantRuntimeService.RuntimeVo vo = service(new BrokerRuntimeProbe(
                    new RuntimeBrokerClient("http://127.0.0.1:8090", "broker-token-for-test", noMount), wm.getWorkspace()))
                    .checkNow(9001L);

                assertFalse(vo.steps().get(2).ok());
                // broker 路线的修法是「挂一个卷」（放哪都行，broker 自己换算），不是本地路线的「两边同一个路径」
                //（主审对账 2026-12-08：以前这里复用了本地路线那套话，等于让管理员去做一件不必要的事）
                assertEquals("volume", vo.hintKind(), "目录没挂在卷上＝挂一个卷：" + vo.hintKind());
                assertEquals(RuntimeProbe.volumeLines(wm.getWorkspace()), vo.hintLines(), "「复制这一行」复制的就是要加的那一行");
                assertEquals(1, vo.hintLines().lines().count(), "加的是一行");
                assertTrue(vo.hintLines().endsWith(":" + wm.getWorkspace().toString().replace('\\', '/')),
                    "冒号右边是后端容器里的目录，一字不差：" + vo.hintLines());
                assertFalse(vo.hint().contains("同一个路径"), "broker 路线不要求两边同一个路径：" + vo.hint());
                assertTrue(vo.hint().contains("卷"), "要说清要做的是挂一个卷：" + vo.hint());
                assertEquals("docker 在跑", vo.layers().get(0).badge(), "前两步是好的");
                assertEquals("pass", vo.layers().get(1).rows().get(0).state(), "broker 叫得到了，这一行才是 ✓");
                assertEquals("fail", vo.layers().get(0).rows().get(1).state(), "运行小房间那一行是 ✗");
                assertTrue(vo.layers().get(0).rows().get(1).value().contains("怎么修见下面"), "下面已经有「怎么接上」，行里指一下：" + vo.layers().get(0).rows().get(1));
                assertEquals("fail", vo.layers().get(1).rows().get(1).state(), "映射那一行是 ✗");
            } finally {
                RuntimeConfig.publishForTest("", "");
            }
        }
    }

    // ------------------------------------------------------------------
    // 闸自愈（裁定 5）：broker 抖 3 秒不能把全站脚本能力关到凌晨复检。
    // 探活失败 → 这一趟不跑、状态落库成不可用、闸放下（与今天一致）；
    // 每 60 秒自动复检：开关开着而状态不是「可用」→ 跑一遍三步，全绿就自己恢复；
    // 开关没开的不跑（不制造红）；和手动检测同一把锁，上一轮没跑完就跳过这一轮
    // ------------------------------------------------------------------

    @Test
    void brokerOutageClosesGateAndRecoversWithoutAdmin() {
        AssistantRuntimeSetting row = readyRow();
        when(mapper.selectOne(any())).thenReturn(row);
        AssistantRuntimeGate.set(true);

        RuntimeProbe.Step step = service(new ScriptedRunner().then(false, "", "connection refused")).probeForUse();

        assertFalse(step.ok(), "探活没过：这一趟不跑");
        assertEquals("UNAVAILABLE", row.getStatus(), "状态落库成不可用");
        assertFalse(AssistantRuntimeGate.ready(), "闸放下");

        ScriptedRunner back = new ScriptedRunner()
            .then(true, "Docker version 27.0.0", "")
            .then(true, "27.0.0", "")
            .then(true, "ok\n", "");
        service(back).recoverIfNotReady();

        assertEquals("READY", row.getStatus(), "自愈：三步全绿就回「可用」，不用等管理员");
        assertTrue(AssistantRuntimeGate.ready(), "自愈：闸抬起来");
        verify(mapper, atLeastOnce()).updateById(row);
    }

    @Test
    void recoverySkipsWhenSwitchIsOff() {
        AssistantRuntimeSetting row = new AssistantRuntimeSetting();
        row.setId(20L);
        row.setTenantId("000000");
        row.setEnabled("0");
        row.setStatus("UNKNOWN");
        when(mapper.selectOne(any())).thenReturn(row);
        ScriptedRunner runner = new ScriptedRunner();

        service(runner).recoverIfNotReady();

        assertTrue(runner.calls.isEmpty(), "开关没开的不跑：不制造红");
        verify(mapper, never()).updateById(any(AssistantRuntimeSetting.class));
        verify(mapper, never()).insert(any(AssistantRuntimeSetting.class));
        assertFalse(AssistantRuntimeGate.ready());
    }

    @Test
    void recoverySkipsWhileAnotherCheckRuns() throws Exception {
        // 上一轮（手动检测 / 复检 / 上一次自愈）还没跑完就跳过这一轮，不排队堆检测
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            AssistantRuntimeService.LOCK.lock();
            try {
                locked.countDown();
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                // 测试收尾被打断，无所谓
            } finally {
                AssistantRuntimeService.LOCK.unlock();
            }
        }, "w3a-lock-holder");
        holder.start();
        assertTrue(locked.await(5, TimeUnit.SECONDS), "先把锁拿住");
        try {
            AssistantRuntimeSetting row = readyRow();
            row.setStatus("UNAVAILABLE");
            when(mapper.selectOne(any())).thenReturn(row);
            ScriptedRunner runner = new ScriptedRunner().then(true, "Docker version 27.0.0", "");

            service(runner).recoverIfNotReady();

            assertTrue(runner.calls.isEmpty(), "锁被占着：这一轮直接跳过，不再起命令");
            verify(mapper, never()).updateById(any(AssistantRuntimeSetting.class));
        } finally {
            release.countDown();
            holder.join(5000);
        }
    }

    // ------------------------------------------------------------------
    // 波 A 第 12 件：人话留在外面，Java / Docker 原始报错收进「查看原因」
    // ------------------------------------------------------------------

    @Test
    void theRawDockerErrorGoesBehindTheReasonFold() {
        when(mapper.selectOne(any())).thenReturn(null);
        ScriptedRunner runner = new ScriptedRunner()
            .then(false, "", "Cannot run program \"docker\": error=2, No such file or directory");

        AssistantRuntimeService.RuntimeVo vo = service(runner).setEnabled(true, 9001L);

        AssistantRuntimeService.StepVo find = vo.steps().get(0);
        assertFalse(find.ok());
        assertEquals("没找到可用的 docker 命令（docker）", find.detail(), "外面只留一句人话");
        assertNotNull(find.reason(), "原文收进「查看原因」");
        assertTrue(find.reason().contains("Cannot run program"), find.reason());
        assertFalse(find.detail().contains("Cannot run program"), "外面不许露原文");
    }

    @Test
    void theSocketRawErrorKeepsTheHumanSentenceOutside() {
        when(mapper.selectOne(any())).thenReturn(null);
        ScriptedRunner runner = new ScriptedRunner()
            .then(true, "Docker version 26.1.0", "")
            .then(false, "", "Cannot connect to the Docker daemon at unix:///var/run/docker.sock. Is the docker daemon running?");

        AssistantRuntimeService.RuntimeVo vo = service(runner).setEnabled(true, 9001L);

        AssistantRuntimeService.StepVo daemon = vo.steps().get(1);
        assertTrue(daemon.detail().contains("控制通道"), "人话要留着: " + daemon.detail());
        assertFalse(daemon.detail().contains("Cannot connect"), "原文不许留在外面: " + daemon.detail());
        assertTrue(daemon.reason() != null && daemon.reason().contains("Cannot connect"), "原文进「查看原因」: " + daemon.reason());
    }

    @Test
    void aPassingStepHasNoRawReason() {
        String[] split = AssistantRuntimeService.splitRaw("通过");
        assertEquals("通过", split[0]);
        assertNull(split[1], "没有原文就不给「查看原因」");
        String[] timeout = AssistantRuntimeService.splitRaw("执行 docker --version 超时（5 秒）");
        assertEquals("执行 docker --version 超时（5 秒）", timeout[0], "人话里的冒号/括号不硬拆");
        assertNull(timeout[1]);
    }

    @Test
    void aResultFromBeforeThisProcessIsNotPresentedAsCurrent() {
        // 波 A 第 36 件：后端重启后还没测过，库里是上一次的「三步全过」——runId 为空，页面只能标「上次检测于 …」
        when(mapper.selectOne(any())).thenReturn(readyRow());

        AssistantRuntimeService.RuntimeVo vo = service(new ScriptedRunner()).view();

        assertNull(vo.runId(), "旧进程的结论没有本进程的 runId");
        assertEquals("可用", vo.statusText(), "状态词照旧（Q1 案 1），页面另标「上次检测于 …」");
    }

    @Test
    void aFreshCheckCarriesItsOwnRunId() {
        when(mapper.selectOne(any())).thenReturn(null);
        ScriptedRunner runner = new ScriptedRunner()
            .then(true, "Docker version 26.1.0", "")
            .then(true, "26.1.0", "")
            .then(true, "ok\n", "");

        AssistantRuntimeService.RuntimeVo vo = service(runner).setEnabled(true, 9001L);

        assertNotNull(vo.runId(), "本进程刚测过：带 runId");
    }

    @Test
    void turningOffClearsReady() {
        AssistantRuntimeSetting row = new AssistantRuntimeSetting();
        row.setId(4L);
        row.setTenantId("000000");
        row.setEnabled("1");
        row.setStatus("READY");
        when(mapper.selectOne(any())).thenReturn(row);
        AssistantRuntimeGate.set(true);

        AssistantRuntimeService.RuntimeVo vo = service(new ScriptedRunner()).setEnabled(false, 1L);

        assertFalse(vo.enabled());
        assertFalse(vo.ready());
        assertFalse(AssistantRuntimeGate.ready());
        assertEquals("还没检测", vo.statusText());
        verify(mapper).updateById(row);
    }

    // ------------------------------------------------------------------
    // 主审对账（2026-12-08）：后端刚重启过——库里是「可用」，量到的数却只在内存里，重启就没了
    // ------------------------------------------------------------------

    /** 重启后「没量」那几行的话（照视觉验收脚本的 stale 状态逐字） */
    private static final String NUMBERS_LOST = "没量：后端刚重启过，上次量到的数丢了；一分钟内会自动重量（也可以点「重新检测」）";

    /** 数调用次数的体检器替身（broker 路线）：三步全绿 */
    private static final class GreenChecker implements RuntimeChecker {
        int fullChecks;

        @Override
        public RuntimeProbe.Outcome fullCheck() {
            fullChecks++;
            return new RuntimeProbe.Outcome(new RuntimeProbe.Step(true, "叫到了运行代理（broker）"),
                new RuntimeProbe.Step(true, "运行代理那边连得上 Docker（26.1.4）"),
                new RuntimeProbe.Step(true, "加固后的小房间跑通了"), null);
        }

        @Override
        public RuntimeProbe.Step probeBeforeUse() {
            return new RuntimeProbe.Step(true, "已连上运行代理（broker）");
        }
    }

    /** broker 路线、库里是「可用」、这个进程还没量过。体检器与「本进程连不连得上 Docker」都换成替身，不起进程 */
    private AssistantRuntimeService readySinceBeforeThisProcess(RuntimeChecker checker) {
        AssistantRuntimeSetting row = readyRow();
        row.setLastCheckAt(new Date(System.currentTimeMillis() - 20_000));
        when(mapper.selectOne(any())).thenReturn(row);
        return new AssistantRuntimeService(mapper, factory, config) {
            @Override
            RuntimeChecker probe() {
                return checker;
            }

            @Override
            RuntimeProbe.CmdResult dockerReach() {
                return new RuntimeProbe.CmdResult(false, "", "连不上", false);
            }
        };
    }

    /**
     * 重启后加固清单第 1–7 行不许再写「运行环境没打开（三步没全过）」——开关明明是开的；
     * 如实写「后端刚重启过，上次量到的数丢了；一分钟内会自动重量」，和两栏的「还没检测（后端刚重启过…）」对得上。
     */
    @Test
    void afterARestartTheUnmeasuredRowsSayTheNumbersWereLostNotThatTheGateIsClosed() {
        RuntimeConfig.publishForTest("http://127.0.0.1:8090", "broker-token-for-test");
        try {
            AssistantRuntimeService.RuntimeVo vo = readySinceBeforeThisProcess(new GreenChecker()).view();

            List<AssistantRuntimeService.HardeningVo> lost = vo.hardening().stream().filter(h -> !h.measured()).toList();
            assertEquals(7, lost.size(), "第 1–7 行没量：" + vo.hardening());
            for (AssistantRuntimeService.HardeningVo h : lost) {
                assertFalse(h.ok(), h.key());
                assertEquals(NUMBERS_LOST, h.detail(), h.key());
            }
            assertTrue(vo.ready(), "库里的结论是可用：开关没关");
        } finally {
            RuntimeConfig.publishForTest("", "");
        }
    }

    /**
     * 自愈也要认这种情况：开关开着、库里是「可用」、可这个进程还没量过 → 60 秒内自己跑一遍三步，量到的数才回得来。
     * 以前「可用」就直接跳过：重启后那些数一直空着，要等管理员手点「重新检测」。
     */
    @Test
    void afterARestartTheSelfHealMeasuresAgainEvenThoughTheStatusIsReady() {
        RuntimeConfig.publishForTest("http://127.0.0.1:8090", "broker-token-for-test");
        try {
            GreenChecker checker = new GreenChecker();
            AssistantRuntimeService svc = readySinceBeforeThisProcess(checker);

            svc.recoverIfNotReady();

            assertEquals(1, checker.fullChecks, "库里可用、内存里没数：自愈要重量一遍");
            AssistantRuntimeService.RuntimeVo vo = svc.view();
            assertEquals("READY", vo.status());
            assertNotNull(vo.runId(), "重量过：带本进程的 runId（页面不再标「上次检测于」）");
            assertTrue(vo.hardening().stream().noneMatch(h -> NUMBERS_LOST.equals(h.detail())),
                "量过了就不许再说「数丢了」：" + vo.hardening());
        } finally {
            RuntimeConfig.publishForTest("", "");
        }
    }

    /** 本地路线没有「内存里的现场」这回事：库里可用就照旧跳过，不许每分钟白跑一遍三步 */
    @Test
    void inTheLocalRouteASwitchThatIsReadyIsStillLeftAloneByTheSelfHeal() {
        when(mapper.selectOne(any())).thenReturn(readyRow());
        ScriptedRunner runner = new ScriptedRunner();

        service(runner).recoverIfNotReady();

        assertTrue(runner.calls.isEmpty(), "本地路线：可用就不跑：" + runner.calls);
        verify(mapper, never()).updateById(any(AssistantRuntimeSetting.class));
    }

    /**
     * 第 3 步没过、但不是映射的错（镜像没构建、小房间压根没起来）：映射那一行是「没验到」，画 –；
     * 只有映射真出错了（目录没挂在卷上、文件没原样回来）才画 ✗（主审对账 2026-12-08）
     */
    @Test
    void whenTheRoomNeverStartedTheMappingRowIsNotTestedNotFailed(@TempDir Path root) {
        RuntimeConfig.publishForTest("http://127.0.0.1:8090", "broker-token-for-test");
        when(mapper.selectOne(any())).thenReturn(null);
        String rootJson = root.toString().replace("\\", "\\\\").replace("\"", "\\\"");
        String okPing = "{\"ok\":true,\"docker\":{\"serverVersion\":\"26.1.4\"},"
            + "\"image\":{\"ref\":\"smartdock-tools:1.0\",\"present\":false},"
            + "\"policy\":{\"workspaceRoot\":\"" + rootJson + "\"},"
            + "\"host\":{},\"jobs\":{\"running\":0,\"max\":2},\"missing\":[],\"readyTools\":[],\"ready\":false}";
        String noImage = "{\"ok\":false,\"error\":\"IMAGE_MISSING\",\"message\":\"工具镜像 smartdock-tools:1.0 还没构建\"}";
        RuntimeBrokerClient.Transport transport = (method, url, authorization, bodyJson, timeout) -> {
            if (url.endsWith("/v1/ping")) {
                return new RuntimeBrokerClient.Reply(200, okPing);
            }
            if (url.endsWith("/v1/ticket")) {
                return new RuntimeBrokerClient.Reply(200, "{\"ok\":true,\"ticket\":\"t\",\"expiresInSeconds\":30}");
            }
            if (url.endsWith("/v1/probe")) {
                return new RuntimeBrokerClient.Reply(409, noImage);
            }
            throw new IOException("测试替身：不该走到这里 " + url);
        };
        try {
            AssistantRuntimeService.RuntimeVo vo = service(new BrokerRuntimeProbe(
                new RuntimeBrokerClient("http://127.0.0.1:8090", "broker-token-for-test", transport), root)).checkNow(9001L);

            assertEquals("image", vo.hintKind());
            assertEquals("fail", vo.layers().get(0).rows().get(1).state(), "「运行小房间」那一行才是 ✗：" + vo.layers().get(0).rows());
            AssistantRuntimeService.RowVo mapping = vo.layers().get(1).rows().get(1);
            assertEquals("skip", mapping.state(), "小房间没跑通，映射根本没验到——不是 ✗：" + mapping);
            assertEquals("没测（小房间没跑通，没验到映射）", mapping.value());
        } finally {
            RuntimeConfig.publishForTest("", "");
        }
    }
}
