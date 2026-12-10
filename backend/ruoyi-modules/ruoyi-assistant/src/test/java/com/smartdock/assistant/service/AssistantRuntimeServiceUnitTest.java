package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantRuntimeSetting;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeSandboxHolder;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeGate;
import com.smartdock.assistant.engine.runtime.SandboxRunner;
import com.smartdock.assistant.engine.runtime.SandboxRuntimeProbe;
import com.smartdock.assistant.engine.runtime.StreamingCommandRunner;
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

    /** 沙箱路线的测试：体检器整个换成给定的（用 SandboxRunner 的脚本化替身，见 SandboxRuntimeProbeTest） */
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
        AssistantRuntimeSandboxHolder.bind(null);
        RuntimeConfig.publishSandboxForTest("", "");
    }

    /**
     * 真机缺陷回归（v2.7，2026-12-09 在 12 上抓到）：service 启动时 {@code RuntimeConfig} 可能还没发布
     * （Spring 不保证 bean 初始化顺序）。以前 init() 绑的是「启动那一刻的快照」——那一刻没配沙箱服务，
     * 快照就是 null，整个进程的 execute 都静默走本地路线（后端容器没装 docker，10 ms 内退出码 1）。
     * 现在绑的是「每次现取」的来源：配置晚到，取的时候也能拿到客户端。
     */
    @Test
    void sandboxHolderBindsLazilySoStartupOrderDoesNotMatter() {
        when(mapper.selectOne(any())).thenReturn(null);
        RuntimeConfig.publishSandboxForTest("", ""); // 模拟：本 bean 初始化时配置还没发布
        AssistantRuntimeService svc = service(new ScriptedRunner());

        svc.init();

        assertNull(AssistantRuntimeSandboxHolder.get(), "那一刻没配沙箱服务，取到的就该是 null");
        RuntimeConfig.publishSandboxForTest("http://sandbox:8080", "test-key"); // 配置晚到（别的 bean 先初始化完）
        assertNotNull(AssistantRuntimeSandboxHolder.get(),
            "配置发布后必须现取到客户端——不能被启动时的 null 快照绑死");
    }

    @Test
    void defaultIsOffAndSaysNotCheckedYet() {
        when(mapper.selectOne(any())).thenReturn(null);
        AssistantRuntimeService svc = service(new ScriptedRunner());

        AssistantRuntimeService.RuntimeVo vo = svc.view();

        assertFalse(vo.enabled(), "默认关（Q4-1）");
        assertFalse(vo.ready(), "没打开过就不许放「运行脚本」");
        assertEquals("local", vo.route(), "没配沙箱服务就是本地路线");
        assertEquals("还没检测", vo.statusText());
        assertEquals(3, vo.steps().size());
        assertTrue(vo.steps().stream().allMatch(s -> !s.ok() && s.detail().contains("还没检测")));
        assertNull(vo.hint(), "没检测过就不该先给「没有控制通道」的结论");
        assertNull(vo.hintKind());
        assertNull(vo.hintLines(), "没有提示就没有要加的行");
        assertNull(vo.layers(), "本地路线没有两栏（那是沙箱路线的布局）");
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
        assertTrue(account.detail().contains("沙箱服务"), "裁定 1：写明换账号那条路跑脚本会失败、建议改走沙箱服务：" + account.detail());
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
            for (AssistantRuntimeService.HardeningVo row : RuntimeHardening.sandboxRows(id, Boolean.FALSE, null, Duration.ofSeconds(60))) {
                assertFalse(row.label().matches(".*Q\\d+.*"), "标题漏了题号: " + row.label());
                assertFalse(row.detail().matches(".*Q\\d+.*"), "说明漏了题号: " + row.detail());
            }
        }
    }

    // ------------------------------------------------------------------
    // 沙箱路线（运行环境与工具链板 R16-2 / R13，2026-12-09）：route 告诉页面走哪套布局，
    // 两栏「沙箱服务 / 这个服务进程」、缺件卡，都由后端下发——前端不在本地猜
    // ------------------------------------------------------------------

    private static final String IMAGE =
        "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    /** 沙箱执行者的替身：ping / probe 摆成给定的样子（体检不走 run） */
    private static final class ScriptedSandbox implements SandboxRunner {
        final Ping ping;
        final Probe probe;
        final SandboxRunner.SandboxRunException probeError;

        ScriptedSandbox(Ping ping, Probe probe, SandboxRunner.SandboxRunException probeError) {
            this.ping = ping;
            this.probe = probe;
            this.probeError = probeError;
        }

        @Override
        public boolean configured() {
            return true;
        }

        @Override
        public Ping ping(Duration timeout) {
            return ping;
        }

        @Override
        public Ping pingQuick(Duration timeout) {
            return ping;
        }

        @Override
        public Probe probe(Path localDir, String jobId, Duration timeout) throws SandboxRunException {
            if (probeError != null) {
                throw probeError;
            }
            return probe;
        }

        @Override
        public Run run(Path localDir, String jobId, String command, int timeoutSeconds,
                       StreamingCommandRunner.OutputListener listener) {
            throw new UnsupportedOperationException("体检不走 run");
        }

        @Override
        public boolean kill(String jobId, Duration timeout) {
            return true;
        }

        @Override
        public int sweepOrphans(Duration maxAge) {
            return 0;
        }
    }

    private static SandboxRunner.Ping readyPing() {
        return new SandboxRunner.Ping(true, "已连上沙箱服务（OpenSandbox）", IMAGE, "/host/ws");
    }

    private static SandboxRunner.Ping downPing() {
        return new SandboxRunner.Ping(false, "连不上沙箱服务（OpenSandbox）：连接被拒绝", IMAGE, "/host/ws");
    }

    @Test
    void sandboxRouteSaysWhoMeasured() {
        RuntimeConfig.publishSandboxForTest("http://127.0.0.1:8080", "sandbox-key-for-test");
        when(mapper.selectOne(any())).thenReturn(null);
        try {
            AssistantRuntimeService.RuntimeVo vo = service(new ScriptedRunner()).view();

            assertEquals("sandbox", vo.route());
            assertNotNull(vo.layers(), "沙箱路线下发两栏");
            assertEquals(2, vo.layers().size());
            assertEquals("沙箱服务", vo.layers().get(0).title());
            assertEquals("这个服务进程", vo.layers().get(1).title());
            assertEquals("看不到", vo.layers().get(0).badge(), "还没测到沙箱服务：这一栏不冒充「在应答」");
            assertTrue(vo.layers().get(0).rows().stream().allMatch(r -> "skip".equals(r.state()) && r.value().contains("还没检测")),
                "没量过的行写「还没检测」，不写结论：" + vo.layers().get(0).rows());
            assertNull(vo.missing(), "没测过就没有缺件卡");
            assertEquals(List.of(), vo.installs(), "沙箱路线不给「装 docker」的命令表（机器上不用装）");
            // 栏二三行的字形照模拟界面是 ✓ ✓ –。没体检过之前「能叫到沙箱服务」也不能打勾（还没叫过）；第三行是「不做、也不需要」，画 –
            List<AssistantRuntimeService.RowVo> proc = vo.layers().get(1).rows();
            assertEquals("skip", proc.get(0).state(), "还没叫过沙箱服务，不能先打勾说「能叫到」：" + proc.get(0));
            assertEquals("skip", proc.get(2).state(), "「本进程直接用 docker」不做也不需要＝没测，画 –：" + proc.get(2));
        } finally {
            RuntimeConfig.publishSandboxForTest("", "");
        }
    }

    /**
     * 「没测」要分清是哪种没测（主审对账，2026-12-08）：后端刚重启、这个进程还没体检过 → 写「还没检测」、徽章灰，
     * 别写成「沙箱服务没应答」（它可能好好的）；真去叫过、没应答 → 才写「没测（沙箱服务没应答）」、徽章红。
     */
    @Test
    void notCheckedAfterRestartIsNotBlamedOnTheSandbox(@TempDir Path root) {
        RuntimeConfig.publishSandboxForTest("http://127.0.0.1:8080", "sandbox-key-for-test");
        when(mapper.selectOne(any())).thenReturn(null);
        try {
            // 刚重启：这个进程还没体检过
            AssistantRuntimeService.RuntimeVo fresh = service(new ScriptedRunner()).view();
            assertEquals("muted", fresh.layers().get(0).tone(), "没体检过不是坏了，徽章用灰：" + fresh.layers().get(0));
            assertTrue(fresh.layers().get(0).rows().stream().allMatch(r -> r.value().contains("还没检测")),
                "后端刚重启过＝这个进程还没量，如实说：" + fresh.layers().get(0).rows());
            assertTrue(fresh.layers().get(0).rows().stream().noneMatch(r -> r.value().contains("没应答")),
                "没去叫过沙箱服务，不能说它「没应答」");
            // 真去叫了、没应答
            SandboxRuntimeProbe down = new SandboxRuntimeProbe(
                new ScriptedSandbox(downPing(), null, null), root);
            AssistantRuntimeService.RuntimeVo tried = service(down).checkNow(9001L);

            assertEquals("UNAVAILABLE", tried.status());
            assertEquals("bad", tried.layers().get(0).tone(), "叫过了没应答才是坏了，徽章红：" + tried.layers().get(0));
            // 第 1 步就没过：只有「运行小房间」这一行是「没测（沙箱服务没应答）」；
            // 固定镜像 / 宿主目录是配置里就有的值（如实显示，不当成测过），沙箱服务那一行是 ✗
            AssistantRuntimeService.RowVo roomRow = tried.layers().get(0).rows().get(3);
            assertEquals("skip", roomRow.state(), "小房间没测：" + tried.layers().get(0).rows());
            assertEquals("没测（沙箱服务没应答）", roomRow.value());
            assertEquals("fail", tried.layers().get(0).rows().get(0).state(), "沙箱服务那一行是 ✗：" + tried.layers().get(0).rows());
            assertEquals("plain", tried.layers().get(0).rows().get(1).state(), "固定镜像是配置值，不是测出来的：" + tried.layers().get(0).rows());
            assertEquals("plain", tried.layers().get(0).rows().get(2).state(), "宿主目录是配置值，不是测出来的：" + tried.layers().get(0).rows());
            assertEquals("fail", tried.layers().get(1).rows().get(0).state(), "「能叫到沙箱服务」这一行量过了，是 ✗：" + tried.layers().get(1).rows().get(0));
            assertTrue(tried.layers().get(1).rows().get(0).value().contains("连不上"), "要把第 1 步的原话写进两栏：" + tried.layers().get(1).rows().get(0));
            assertEquals("skip", tried.layers().get(1).rows().get(1).state(), "映射没量到，画 –");
            assertEquals("sandbox", tried.hintKind(), "叫不到沙箱服务：给启动它的那一条");
        } finally {
            RuntimeConfig.publishSandboxForTest("", "");
        }
    }

    /**
     * 沙箱布局不画「三步」那一列：第 2 步（镜像不在 / 宿主目录没配）、第 3 步（文件没原样回来）
     * 没过时，原因和怎么修必须在两栏和「怎么接上」里看得到（主审对账，2026-12-08）。
     */
    @Test
    void sandboxLayoutCarriesWhyEachStepFailed(@TempDir Path root) {
        RuntimeConfig.publishSandboxForTest("http://127.0.0.1:8080", "sandbox-key-for-test");
        when(mapper.selectOne(any())).thenReturn(null);
        try {
            // ① 服务在、镜像不在
            SandboxRuntimeProbe noImage = new SandboxRuntimeProbe(new ScriptedSandbox(readyPing(), null,
                new SandboxRunner.SandboxRunException("IMAGE_MISSING", 409,
                    "工具镜像不在服务器上：" + IMAGE)), root);
            AssistantRuntimeService.RuntimeVo vo = service(noImage).checkNow(9001L);

            assertEquals("UNAVAILABLE", vo.status());
            assertEquals("起不了房", vo.layers().get(0).badge(), "第 2 步没过：这一栏的徽章说房没起来：" + vo.layers().get(0));
            AssistantRuntimeService.RowVo image = vo.layers().get(0).rows().get(1);
            assertEquals("fail", image.state());
            assertTrue(image.value().contains("用不了"), image.value());
            assertEquals("pass", vo.layers().get(1).rows().get(0).state(), "第 1 步是过的：沙箱服务应答了");
            assertEquals("image", vo.hintKind(), "镜像不在：给构建命令");
            assertTrue(vo.hint().contains("不在服务器上"), vo.hint());
            assertEquals("docker compose --profile tools build tools", vo.hintLines(),
                "「复制这一条」复制的命令要在 deploy/ 目录下真能跑（多席审查 2026-12-09 P2）");
            AssistantRuntimeService.RowVo room = vo.layers().get(0).rows().get(3);
            assertEquals("fail", room.state(), "小房间没跑成：" + vo.layers().get(0).rows());
            assertTrue(room.value().contains("怎么修见下面"), "下面已经有「怎么接上」，行里指一下：" + room);
            // 这句不是 Java / Docker 的原始报错（没有可拆的原文）：整句留在「怎么接上」里，
            // 不硬造一个「原始报错」行
            assertTrue(vo.hint().contains("工具镜像不在服务器上"), "整句要留在「怎么接上」里：" + vo.hint());

            // ② 服务在、宿主目录没配 → 给「怎么接上」的 volume 那套
            SandboxRuntimeProbe noHost = new SandboxRuntimeProbe(new ScriptedSandbox(
                new SandboxRunner.Ping(true, "已连上沙箱服务（OpenSandbox）", IMAGE, ""), null,
                new SandboxRunner.SandboxRunException("HOST_WORKSPACE_UNSET", 0,
                    "没配会话文件夹在宿主机上的位置（assistant.runtime.sandbox-host-workspace）")), root);
            AssistantRuntimeService.RuntimeVo vo2 = service(noHost).checkNow(9001L);

            assertEquals("volume", vo2.hintKind(), "宿主目录没配：" + vo2.hintKind());
            assertEquals(AssistantRuntimeService.sandboxVolumeLines(), vo2.hintLines(), "「复制这一行」复制的就是要配的那一行");
            assertTrue(vo2.hint().contains("allowed_host_paths"), "要说清 server 那边的允许清单：" + vo2.hint());
            assertEquals("fail", vo2.layers().get(0).rows().get(2).state(), "宿主目录那一行是 ✗");
            assertTrue(vo2.layers().get(0).rows().get(2).value().contains("怎么修见下面"), vo2.layers().get(0).rows().get(2).value());
            assertEquals("fail", vo2.layers().get(1).rows().get(1).state(), "映射那一行是 ✗");
        } finally {
            RuntimeConfig.publishSandboxForTest("", "");
        }
    }

    // ------------------------------------------------------------------
    // 闸自愈（裁定 5）：沙箱服务抖 3 秒不能把全站脚本能力关到凌晨复检。
    // 探活失败 → 这一趟不跑、状态落库成不可用、闸放下（与今天一致）；
    // 每 60 秒自动复检：开关开着而状态不是「可用」→ 跑一遍三步，全绿就自己恢复；
    // 开关没开的不跑（不制造红）；和手动检测同一把锁，上一轮没跑完就跳过这一轮
    // ------------------------------------------------------------------

    @Test
    void sandboxOutageClosesGateAndRecoversWithoutAdmin() {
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

    /** 数调用次数的体检器替身（沙箱路线）：三步全绿 */
    private static final class GreenChecker implements RuntimeChecker {
        int fullChecks;

        @Override
        public RuntimeProbe.Outcome fullCheck() {
            fullChecks++;
            return new RuntimeProbe.Outcome(new RuntimeProbe.Step(true, "叫到了沙箱服务（OpenSandbox）"),
                new RuntimeProbe.Step(true, "沙箱服务能按固定镜像起房"),
                new RuntimeProbe.Step(true, "加固后的小房间跑通了"), null);
        }

        @Override
        public RuntimeProbe.Step probeBeforeUse() {
            return new RuntimeProbe.Step(true, "已连上沙箱服务（OpenSandbox）");
        }
    }

    /** 沙箱路线、库里是「可用」、这个进程还没量过。体检器与「本进程连不连得上 Docker」都换成替身，不起进程 */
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
        RuntimeConfig.publishSandboxForTest("http://127.0.0.1:8090", "sandbox-key-for-test");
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
            RuntimeConfig.publishSandboxForTest("", "");
        }
    }

    /**
     * 自愈也要认这种情况：开关开着、库里是「可用」、可这个进程还没量过 → 60 秒内自己跑一遍三步，量到的数才回得来。
     * 以前「可用」就直接跳过：重启后那些数一直空着，要等管理员手点「重新检测」。
     */
    @Test
    void afterARestartTheSelfHealMeasuresAgainEvenThoughTheStatusIsReady() {
        RuntimeConfig.publishSandboxForTest("http://127.0.0.1:8090", "sandbox-key-for-test");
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
            RuntimeConfig.publishSandboxForTest("", "");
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
     * 第 2 步没过、但不是映射的错（镜像不在服务器上、小房间压根没起来）：映射那一行是「没验到」，画 –；
     * 只有映射真出错了（宿主目录没配 / 不在允许清单 / 文件没原样回来）才画 ✗（主审对账 2026-12-08）
     */
    @Test
    void whenTheRoomNeverStartedTheMappingRowIsNotTestedNotFailed(@TempDir Path root) {
        RuntimeConfig.publishSandboxForTest("http://127.0.0.1:8080", "sandbox-key-for-test");
        when(mapper.selectOne(any())).thenReturn(null);
        try {
            SandboxRuntimeProbe noImage = new SandboxRuntimeProbe(new ScriptedSandbox(readyPing(), null,
                new SandboxRunner.SandboxRunException("IMAGE_MISSING", 409,
                    "工具镜像不在服务器上：" + IMAGE)), root);
            AssistantRuntimeService.RuntimeVo vo = service(noImage).checkNow(9001L);

            assertEquals("image", vo.hintKind());
            assertEquals("fail", vo.layers().get(0).rows().get(1).state(), "「固定镜像」那一行是 ✗：" + vo.layers().get(0).rows());
            assertEquals("fail", vo.layers().get(0).rows().get(3).state(), "「运行小房间」那一行也是 ✗：" + vo.layers().get(0).rows());
            AssistantRuntimeService.RowVo mapping = vo.layers().get(1).rows().get(1);
            assertEquals("skip", mapping.state(), "小房间没跑通，映射根本没验到——不是 ✗：" + mapping);
            assertEquals("没测（小房间没跑通，没验到映射）", mapping.value());
        } finally {
            RuntimeConfig.publishSandboxForTest("", "");
        }
    }

    /**
     * 构建命令必须与 docs/deploy.md 的部署口径一致：说明让在 deploy/ 目录跑，
     * 命令本身就不能再带 deploy/ 前缀，否则变成 deploy/deploy/tools（多席审查 2026-12-09 P2）。
     */
    @Test
    void imageBuildHintIsRunnableFromTheDeployDir() {
        assertEquals("docker compose --profile tools build tools", AssistantRuntimeService.IMAGE_BUILD_LINES);
        assertEquals(AssistantRuntimeService.IMAGE_BUILD_LINES, AssistantRuntimeService.MISSING_COMMAND,
            "「怎么接上」和缺件卡给的是同一条命令，不能各写各的");
        assertTrue(AssistantRuntimeService.MISSING_COMMAND_NOTE.contains("deploy/"),
            "复制这一条不带 cd，说明里必须写清在哪个目录跑");
    }
}
