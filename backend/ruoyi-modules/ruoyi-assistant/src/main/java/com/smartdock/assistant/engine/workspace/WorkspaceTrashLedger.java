package com.smartdock.assistant.engine.workspace;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会话文件回收站台账端口（引擎层只认这个口；DB 实现下沉到 infrastructure）。
 *
 * <p>为什么单独建口：{@link WorkspaceStore} / {@link WorkspaceJanitor} 是纯引擎件（不能 import mapper /
 * service，单测只碰临时目录）；台账落 {@code assistant_workspace_trash}，由
 * {@code WorkspaceTrashLedgerAdapter} 用 MyBatis-Plus 实现。面向会话/用户的入口都带显式租户 / 用户 / 会话
 * 归属谓词（实现的 Mapper 开了 {@code @InterceptorIgnore(tenantLine="true")}，不靠租户插件注入）；
 * 仅供清理任务使用的 {@code listExpired} / {@code deleteById} 由系统内部按过期时间 / 主键跨租户处理，
 * 不接受外部请求入参。</p>
 */
public interface WorkspaceTrashLedger {

    /**
     * 插入一条回收站台账，返回落库后的主键 id。
     *
     * @throws RuntimeException 写库失败（调用方负责把已移入回收站的物理文件移回原处）
     */
    Long insert(WorkspaceTrashRecord record);

    /** 某会话的全部回收站条目（按 deletedAt 倒序；是否过期由调用方判断） */
    List<WorkspaceTrashRecord> listBySession(String tenantId, Long userId, String threadId);

    /** 按 trashKey 取某会话的条目（带 tenant/user/thread 归属谓词）；没有回 null */
    WorkspaceTrashRecord find(String tenantId, Long userId, String threadId, String trashKey);

    /** 删某会话的一条台账（幂等：没有这一行也正常返回） */
    void delete(String tenantId, Long userId, String threadId, String trashKey);

    /** 删某会话的全部台账（草稿会话清理时随会话回收站目录一并清；幂等） */
    void deleteBySession(String tenantId, Long userId, String threadId);

    /** 删某用户的全部台账（个人数据清除 / 租户注销；幂等） */
    void deleteByUser(String tenantId, Long userId);

    /** 全租户已过期条目（{@code expiresAt <= now}，按 expiresAt 升序，最多 limit 条），给清理任务用 */
    List<WorkspaceTrashRecord> listExpired(LocalDateTime now, int limit);

    /** 按主键删一条（清理任务删完物理文件后落账；幂等） */
    void deleteById(Long id);
}
