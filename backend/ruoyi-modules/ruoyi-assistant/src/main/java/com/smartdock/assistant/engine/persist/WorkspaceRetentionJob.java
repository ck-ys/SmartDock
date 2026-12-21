package com.smartdock.assistant.engine.persist;

import com.baomidou.lock.annotation.Lock4j;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 会话文件保留期清理（写文件拍板板 Q8，2026-12-04）：每日 03:40，删「30 天没访问」的会话文件夹
 * 连同它的留底目录。
 *
 * <p>「访问」按树里最新的修改时间算（含 {@code large_tool_results} 里的驱逐归档）。文件栏的读接口
 * 读过会 {@code touch()} 会话文件夹；助手侧的 {@code read_file} / {@code list_files} 读过 / 列过也会把
 * 修改时间拨到现在（只拨时间、不建目录）——只看不写的会话同样不会被误删。</p>
 *
 * <p>项目共享工作区保护（项目工作区批次，2026-12-20，Q6 / P0-1）：{@code assistant_folder} 里仍存在
 * （{@code del_flag='0'}，含归档）的项目共享目录不能被 30 天会话清理删掉，否则项目行还在、文件却没了。
 * 每轮先加载全部保护键（租户 / 用户 / 工作区键）传给 {@link WorkspaceJanitor}；<b>读取保护清单抛任何
 * {@code RuntimeException} 时跳过本轮 {@code sweepExpired}（不删任何会话目录），但回收站清理照常执行</b>
 * ——保护信息读不到时宁可这一轮不删会话，也不能审计盲删。</p>
 *
 * <p>锁内实时复查（收口回修）：轮初快照加载之后才建的项目行（旧目录被认领 / 旧任务补挂）不在快照里，
 * 所以 {@link WorkspaceJanitor} 在会话锁内对快照没命中的候选目录再调 {@link #isLiveProtected} 复查一次；
 * 实时查询读不到或出错按「受保护」处理（fail-closed，该目录本轮不删）。</p>
 *
 * <p>多实例：{@code @Lock4j} 只让一个实例扫；分批（每批 500 个）循环到不足一批，避免一次删太多
 * 拖住调度线程。单个会话删失败只打日志：没清干净的会话仍然算过期，次日接着清
 * （幂等：删过的目录不存在就跳过）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkspaceRetentionJob {

    /** 一批删多少个（够小，单批耗时可预期） */
    private static final int BATCH = 500;

    private final WorkspaceManager workspaceManager;
    /** 回收站台账（会话文件整理 Q1，2026-12-17）：过期回收站的物理目录与台账行由同一趟保留期任务清 */
    private final WorkspaceTrashLedger trashLedger;
    /** 项目保护清单来源（30 天保留期保护，Q6）：每轮全量读未删除项目的 workspace_key */
    private final AssistantFolderMapper folderMapper;

    @Lock4j(keys = {"'assistant-workspace-retention-daily'"})
    @Scheduled(cron = "0 40 3 * * ?")
    public void sweep() {
        sweepNow();
    }

    /** 手动触发入口（测试 / 运维用）；返回这次一共删了几个会话 */
    public int sweepNow() {
        try {
            return sweepOnce();
        } catch (Exception e) {
            log.error("[WorkspaceRetention] 会话文件清理失败(次日重试, 幂等安全)", e);
            return 0;
        }
    }

    private int sweepOnce() {
        WorkspaceJanitor janitor = new WorkspaceJanitor(workspaceManager.getWorkspace(), trashLedger);
        int total = 0;
        List<WorkspaceJanitor.ProtectedWorkspace> protectedWorkspaces = null;
        try {
            protectedWorkspaces = loadProtectedWorkspaces();
        } catch (RuntimeException e) {
            // 保护清单读不到 = 不知道哪些目录属于项目；本轮会话目录清理整轮跳过，绝不盲删（fail-closed）
            log.error("[WorkspaceRetention] 读取项目工作区保护清单失败，跳过本轮会话目录清理（不删任何会话目录）", e);
        }
        if (protectedWorkspaces != null) {
            try {
                WorkspaceJanitor protectedJanitor =
                    new WorkspaceJanitor(workspaceManager.getWorkspace(), trashLedger, protectedWorkspaces,
                        this::isLiveProtected);
                int n;
                do {
                    n = protectedJanitor.sweepExpired(BATCH);
                    total += n;
                } while (n >= BATCH);
                if (total > 0) {
                    log.info("[WorkspaceRetention] 清理了 {} 个 30 天没访问的会话文件（含留底）", total);
                }
            } catch (Exception e) {
                log.error("[WorkspaceRetention] 会话文件清理失败(次日重试, 幂等安全)", e);
            }
        }
        int purgedTrash = 0;
        try {
            int t;
            do {
                t = janitor.sweepExpiredTrash(BATCH);
                purgedTrash += t;
            } while (t >= BATCH);
            if (purgedTrash > 0) {
                log.info("[WorkspaceRetention] 清理了 {} 条过期回收站条目（30 天保留）", purgedTrash);
            }
        } catch (Exception e) {
            log.error("[WorkspaceRetention] 回收站清理失败(次日重试, 幂等安全)", e);
        }
        return total;
    }

    /** 每轮从 assistant_folder 读保护清单（del_flag='0'，含归档）；返回 null 视为读取异常，按 fail-closed 跳过清理 */
    private List<WorkspaceJanitor.ProtectedWorkspace> loadProtectedWorkspaces() {
        List<AssistantFolder> rows = folderMapper.selectAllWorkspaceProtectionKeys();
        if (rows == null) {
            throw new IllegalStateException("项目工作区保护清单查询返回 null");
        }
        List<WorkspaceJanitor.ProtectedWorkspace> out = new ArrayList<>(rows.size());
        for (AssistantFolder f : rows) {
            if (f == null || f.getTenantId() == null || f.getWorkspaceKey() == null) {
                continue;
            }
            out.add(new WorkspaceJanitor.ProtectedWorkspace(f.getTenantId(), f.getUserId(), f.getWorkspaceKey()));
        }
        return out;
    }

    /**
     * 锁内实时保护复查（收口回修）：该 (租户, 用户) 下未删除项目里是否有盘上目录名等于
     * {@code diskWorkspaceName} 的（用 {@link WorkspacePaths#safeSegment(String)} 对齐）。
     * 读不到 / 查询出错一律返回 {@code true}（按受保护处理，本轮不删该目录）。
     */
    private boolean isLiveProtected(String tenantId, Long userId, String diskWorkspaceName) {
        if (tenantId == null || userId == null || diskWorkspaceName == null) {
            return true;
        }
        try {
            List<AssistantFolder> rows = folderMapper.selectWorkspaceProtectionKeys(tenantId, userId);
            if (rows == null) {
                return true;
            }
            for (AssistantFolder f : rows) {
                if (f != null && f.getWorkspaceKey() != null
                    && WorkspacePaths.safeSegment(f.getWorkspaceKey()).equals(diskWorkspaceName)) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException e) {
            log.warn("[WorkspaceRetention] 锁内复查项目保护失败，本次按受保护跳过: {}/{}: {}",
                tenantId, userId, e.toString());
            return true;
        }
    }
}
