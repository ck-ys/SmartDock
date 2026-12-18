package com.smartdock.assistant.engine.runtime;

import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * 体检器工厂：按路线给体检器，把 {@code assistant.runtime.*} 配置读成实现
 * （运行环境与工具链板 R16-2 / R13，2026-12-09；旧的运行代理删掉后的替代）。
 *
 * <p>配了沙箱服务（地址与钥匙都非空，见 {@link RuntimeConfig#sandboxConfigured()}）→
 * {@link SandboxRuntimeProbe}（体检交给 OpenSandbox server）；否则 → {@link RuntimeProbe}
 * （本地路线，后端自己敲 docker 命令，开发机行为同以前）。</p>
 *
 * <p>做成独立 bean 是为了让 service 可测——单测注入一个用脚本化 {@link RuntimeProbe.CommandRunner}
 * 造出来的 {@link RuntimeProbe}，不需要真起 Docker。</p>
 */
@Component
public class RuntimeProbeFactory {

    @Value("${assistant.runtime.docker-bin:docker}")
    private String dockerBin;

    @Value("${assistant.runtime.probe-image:alpine:3.20}")
    private String probeImage;

    /**
     * 会话文件夹根目录（跑脚本的沙箱就挂在它的 tmp/ 下）：第 3 步要真挂一个它下面的目录，验文件进得去出得来
     * （2026-12-06 自抓：后端在容器里时这个目录没在宿主机上映成同一个路径，沙箱看到的是空目录，以前照样全绿）。
     * 单测 {@code new} 出来的工厂没有这个 bean＝不验文件进出，行为同以前。
     */
    @Autowired(required = false)
    private WorkspaceManager workspaceManager;

    /** 沙箱客户端只建一个、重复用（连接复用）；没配＝null */
    private volatile SandboxRunner sandboxClient;

    /** 后端这边的会话文件夹根目录；没有就是 null */
    public Path workspaceDir() {
        return workspaceManager == null ? null : workspaceManager.getWorkspace();
    }

    /** 按路线给体检器：沙箱路线 / 本地路线（开发机行为） */
    public RuntimeChecker create() {
        if (RuntimeConfig.sandboxConfigured()) {
            return new SandboxRuntimeProbe(sandboxClient(), workspaceDir());
        }
        // 体检用短宽限：几步探活各等 5–20 秒，再加 30 秒宽限会超过前端请求上限（多审 P1-9）
        return new RuntimeProbe(dockerBin, probeImage,
            new ProcessCommandRunner(ProcessCommandRunner.PROBE_TERMINATE_GRACE), workspaceDir());
    }

    /** 沙箱客户端（没配＝null；配了只建一个，重复用） */
    public synchronized SandboxRunner sandboxClient() {
        if (!RuntimeConfig.sandboxConfigured()) {
            return null;
        }
        if (sandboxClient == null) {
            sandboxClient = new OpenSandboxClient(
                RuntimeConfig.sandboxUrl(),
                RuntimeConfig.sandboxApiKey(),
                RuntimeConfig.sandboxImage(),
                workspaceDir(),
                RuntimeConfig.sandboxHostWorkspace(),
                RuntimeConfig.sandboxNetworkPolicy());
        }
        return sandboxClient;
    }

    /** 单测 / 特殊部署：用指定命令执行器造一个（本地路线的脚本化替身） */
    public RuntimeProbe create(RuntimeProbe.CommandRunner runner) {
        return new RuntimeProbe(dockerBin, probeImage, runner, workspaceDir());
    }

    /** 单测：指定命令执行器和会话文件夹根目录（本地路线的脚本化替身） */
    public RuntimeProbe create(RuntimeProbe.CommandRunner runner, Path workspaceBase) {
        return new RuntimeProbe(dockerBin, probeImage, runner, workspaceBase);
    }
}
