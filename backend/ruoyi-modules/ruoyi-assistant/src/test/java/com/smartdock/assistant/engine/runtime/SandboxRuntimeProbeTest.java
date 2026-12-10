package com.smartdock.assistant.engine.runtime;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 沙箱路线的三步体检（运行环境与工具链板 R16-2 / R13，2026-12-09；替代旧的运行代理那一版）。
 *
 * <p>不连网、不起容器：{@link SandboxRunner} 用脚本化替身，每一处都可拨成坏情形。
 * 钉住的是「哪一步没过就说哪一步」和「没测的不冒充结论」。</p>
 */
@Tag("local")
class SandboxRuntimeProbeTest {

    private static final String IMAGE =
        "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    /** 假沙箱：ping / probe 两个口；probe 正常路径返回一组「六道墙」的事实 */
    private static class FakeSandbox implements SandboxRunner {
        final List<String> calls = new ArrayList<>();
        boolean ready = true;
        String pingDetail = "已连上沙箱服务（OpenSandbox）";
        boolean probeBoom;
        SandboxRunner.SandboxRunException probeThrow;
        Probe probeReply = new Probe(true, 0,
            new Facts("65534", List.of("lo"), 805306368L, 128, "0000000000000000", true),
            "/host/work", "", "", 900, List.of(), List.of("python"));

        @Override
        public boolean configured() {
            return true;
        }

        @Override
        public Ping ping(Duration timeout) {
            calls.add("ping");
            return new Ping(ready, pingDetail, IMAGE, "/host/ws");
        }

        @Override
        public Ping pingQuick(Duration timeout) {
            calls.add("pingQuick");
            return new Ping(ready, pingDetail, IMAGE, "/host/ws");
        }

        @Override
        public Probe probe(Path localDir, String jobId, Duration timeout) throws SandboxRunException {
            calls.add("probe:" + jobId);
            if (probeBoom) {
                throw new IllegalStateException("测试摆的意外异常");
            }
            if (probeThrow != null) {
                throw probeThrow;
            }
            return probeReply;
        }

        @Override
        public Run run(Path localDir, String jobId, String command, int timeoutSeconds,
                       StreamingCommandRunner.OutputListener listener) {
            throw new UnsupportedOperationException("体检不走 run");
        }

        @Override
        public boolean kill(String jobId, Duration timeout) {
            calls.add("kill:" + jobId);
            return true;
        }

        @Override
        public int sweepOrphans(Duration maxAge) {
            return 0;
        }
    }

    private static SandboxRuntimeProbe probe(FakeSandbox fake, Path backendRoot) {
        return new SandboxRuntimeProbe(fake, backendRoot);
    }

    @Test
    void allGreenReportsThreeStepsAndKeepsWhatItMeasured(@TempDir Path root) throws Exception {
        FakeSandbox fake = new FakeSandbox();
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertTrue(out.allOk(), out.toString());
        assertTrue(out.find().ok());
        assertTrue(out.daemon().ok());
        assertTrue(out.probe().ok());
        assertTrue(out.probe().detail().contains("非 root"), out.probe().detail());
        assertTrue(out.probe().detail().contains("768 MB"), "内存按量到的报：" + out.probe().detail());
        assertNotNull(probe.lastPing(), "量到的 ping 要留着给两栏");
        assertNotNull(probe.lastProbe(), "量到的 probe 要留着给加固清单");
        assertTrue(probe.serverAnswered());
        // 测试目录用完即删
        try (var walk = Files.walk(root)) {
            assertFalse(walk.anyMatch(p -> p.getFileName().toString().startsWith("probe-")),
                "测试用的临时目录用完即删");
        }
        assertTrue(fake.calls.stream().anyMatch(c -> c.startsWith("probe:")), fake.calls.toString());
    }

    @Test
    void anUnreachableServerFailsStepOneAndDoesNotPretendToKnowTheRest(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.ready = false;
        fake.pingDetail = "连不上沙箱服务（OpenSandbox，http://x）：连接被拒绝";
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertFalse(out.allOk());
        assertFalse(out.find().ok());
        assertTrue(out.find().detail().contains("连不上"), out.find().detail());
        assertFalse(out.daemon().ok());
        assertEquals("前一步没过，没测", out.daemon().detail());
        assertEquals("前一步没过，没测", out.probe().detail());
        assertFalse(probe.serverAnswered(), "连不上＝server 没应答");
        assertFalse(fake.calls.stream().anyMatch(c -> c.startsWith("probe:")), "第 1 步没过就不许建房");
    }

    @Test
    void aWrongKeyStillCountsAsServerAnswered(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.ready = false;
        fake.pingDetail = "沙箱服务不认这把钥匙（HTTP 401）：核对后端与 server 的钥匙";
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertFalse(out.find().ok());
        assertTrue(probe.serverAnswered(), "401 说明 server 自己应答了，只是不认钥匙");
        assertTrue(SandboxRuntimeProbe.UNAUTHORIZED_MARK.length() > 0);
        assertTrue(out.find().detail().contains(SandboxRuntimeProbe.UNAUTHORIZED_MARK));
    }

    @Test
    void anImageThatIsNotOnTheServerFailsStepTwo(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.probeThrow = new SandboxRunner.SandboxRunException("IMAGE_MISSING", 409,
            "工具镜像不在服务器上：" + IMAGE);
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertTrue(out.find().ok());
        assertFalse(out.daemon().ok());
        assertTrue(out.daemon().detail().contains(SandboxRuntimeProbe.IMAGE_MISSING_MARK), out.daemon().detail());
        assertEquals("前一步没过，没测", out.probe().detail());
        assertNull(probe.lastProbe());
    }

    @Test
    void anImageWithoutDigestFailsStepTwo(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.probeThrow = new SandboxRunner.SandboxRunException("IMAGE_NOT_PINNED", 0,
            "镜像没按 digest 钉死：smartdock-tools:1.0");
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertFalse(out.daemon().ok());
        assertTrue(out.daemon().detail().contains(SandboxRuntimeProbe.IMAGE_NOT_PINNED_MARK));
        assertFalse(SandboxRuntimeProbe.isMappingFault(out.daemon().detail()), "钉不钉不是映射的错");
    }

    @Test
    void aHostPathOutsideTheAllowListFailsStepTwoAndCountsAsMappingFault(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.probeThrow = new SandboxRunner.SandboxRunException("HOST_PATH_NOT_ALLOWED", 403,
            "沙箱服务不允许挂这个宿主目录：/opt/ws");
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertFalse(out.daemon().ok());
        assertTrue(out.daemon().detail().contains(SandboxRuntimeProbe.HOST_PATH_MARK));
        assertTrue(SandboxRuntimeProbe.isMappingFault(out.daemon().detail()));
    }

    @Test
    void aMissingHostWorkspaceFailsStepTwo(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.probeThrow = new SandboxRunner.SandboxRunException("HOST_WORKSPACE_UNSET", 0,
            "没配会话文件夹在宿主机上的位置");
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertFalse(out.daemon().ok());
        assertTrue(out.daemon().detail().contains(SandboxRuntimeProbe.HOST_WORKSPACE_MARK));
    }

    @Test
    void aRoomThatCannotSeeTheFilesFailsStepThreeAsMappingFault(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.probeReply = new SandboxRunner.Probe(false, null, null, "/host/work", "", "", 500, List.of(), List.of());
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertTrue(out.daemon().ok(), "房起来了");
        assertFalse(out.probe().ok());
        assertTrue(out.probe().detail().contains("没映射成功"), out.probe().detail());
        assertTrue(SandboxRuntimeProbe.isMappingFault(out.probe().detail()));
        assertNotNull(probe.lastProbe());
    }

    @Test
    void aRoomWhoseCommandFailsFailsStepThree(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.probeReply = new SandboxRunner.Probe(true, 2, null, "/host/work", "", "python3: not found", 500,
            List.of(), List.of());
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertTrue(out.daemon().ok());
        assertFalse(out.probe().ok());
        assertTrue(out.probe().detail().contains("没跑通"), out.probe().detail());
        assertTrue(out.probe().detail().contains("python3: not found"), out.probe().detail());
        assertFalse(SandboxRuntimeProbe.isMappingFault(out.probe().detail()), "命令挂了不是映射的错");
    }

    @Test
    void aProbeTimeoutFailsStepThree(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.probeThrow = new SandboxRunner.SandboxRunException("TIMEOUT", 0, "等沙箱回话超过了 60 秒");
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertTrue(out.daemon().ok());
        assertFalse(out.probe().ok());
        assertFalse(SandboxRuntimeProbe.isMappingFault(out.probe().detail()));
    }

    @Test
    void probeBeforeUseOnlyPingsTheServer(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Step ok = probe.probeBeforeUse();
        assertTrue(ok.ok());
        assertEquals(List.of("pingQuick"), fake.calls, "用前探活只探 server，不建房");

        fake.ready = false;
        fake.pingDetail = "连不上沙箱服务（OpenSandbox）";
        RuntimeProbe.Step bad = probe.probeBeforeUse();
        assertFalse(bad.ok());
        assertTrue(bad.detail().contains("连不上"));
    }

    @Test
    void aProbeThatThrowsUnexpectedlyFailsStepThreeWithoutPretending(@TempDir Path root) {
        FakeSandbox fake = new FakeSandbox();
        fake.probeBoom = true;
        SandboxRuntimeProbe probe = probe(fake, root);

        RuntimeProbe.Outcome out = probe.fullCheck();

        assertTrue(out.daemon().ok());
        assertFalse(out.probe().ok());
        assertTrue(out.probe().detail().contains("没跑通"), out.probe().detail());
        assertNull(probe.lastProbe());
    }
}
