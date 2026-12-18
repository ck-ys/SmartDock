package com.smartdock.assistant.engine.persist;

import com.baomidou.lock.annotation.Lock4j;
import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 会话文件保留期清理（写文件拍板板 Q8，2026-12-04）：每日 03:40，删「30 天没访问」的会话文件夹
 * 连同它的留底目录。
 *
 * <p>「访问」按树里最新的修改时间算（含 {@code large_tool_results} 里的驱逐归档）。文件栏的读接口
 * 读过会 {@code touch()} 会话文件夹；助手侧的 {@code read_file} / {@code list_files} 读过 / 列过也会把
 * 修改时间拨到现在（只拨时间、不建目录）——只看不写的会话同样不会被误删。</p>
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

    @Lock4j(keys = {"'assistant-workspace-retention-daily'"})
    @Scheduled(cron = "0 40 3 * * ?")
    public void sweep() {
        sweepNow();
    }

    /** 手动触发入口（测试 / 运维用）；返回这次一共删了几个会话 */
    public int sweepNow() {
        try {
            WorkspaceJanitor janitor = new WorkspaceJanitor(workspaceManager.getWorkspace(), trashLedger);
            int total = 0;
            int n;
            do {
                n = janitor.sweepExpired(BATCH);
                total += n;
            } while (n >= BATCH);
            if (total > 0) {
                log.info("[WorkspaceRetention] 清理了 {} 个 30 天没访问的会话文件（含留底）", total);
            }
            int purgedTrash = 0;
            int t;
            do {
                t = janitor.sweepExpiredTrash(BATCH);
                purgedTrash += t;
            } while (t >= BATCH);
            if (purgedTrash > 0) {
                log.info("[WorkspaceRetention] 清理了 {} 条过期回收站条目（30 天保留）", purgedTrash);
            }
            return total;
        } catch (Exception e) {
            log.error("[WorkspaceRetention] 会话文件清理失败(次日重试, 幂等安全)", e);
            return 0;
        }
    }
}
