package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.domain.vo.AssistantFolderTaskCountVo;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 项目（{@code assistant_folder}）Mapper（项目工作区批次，2026-12-20）。
 *
 * <p><b>租户隔离红线</b>：每个自定义方法逐方法标 {@code @InterceptorIgnore(tenantLine = "true")}
 * （接口级不标，避免把继承的 {@code BaseMapper} 方法整体变成裸查询），因此每条手写 SQL
 * 必须自带 {@code tenant_id} + {@code user_id}（必要时 {@code del_flag='0'}）谓词；
 * 唯一例外是保留期保护清单 {@link #selectAllWorkspaceProtectionKeys()}——它是跨租户全量只读
 * 扫描，明确只取三列（tenant/user/workspace_key）。全部参数只用井号花括号绑定，禁止美元花括号拼接。</p>
 *
 * <p>不提供硬删接口；归档是 {@code is_archived='1'} 的软标记。</p>
 */
public interface AssistantFolderMapper extends BaseMapper<AssistantFolder> {

    /**
     * 新建项目（并发幂等）：唯一索引 {@code uk_asst_folder_workspace(tenant_id, user_id, workspace_key)}
     * 冲突时 DO NOTHING 返回 0，由 service 回查复用胜出方。审计用户/部门列保持可空，
     * 时间列由 {@code CURRENT_TIMESTAMP} 写入；{@code icon} 为 null 时显式 {@code jdbcType=VARCHAR}。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Insert("INSERT INTO assistant_folder (id, tenant_id, user_id, name, workspace_key, is_pinned, is_archived, icon,"
        + " create_time, update_time, del_flag)"
        + " VALUES (#{c.id}, #{c.tenantId}, #{c.userId}, #{c.name}, #{c.workspaceKey}, '0', '0',"
        + " #{c.icon,jdbcType=VARCHAR}, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, '0')"
        + " ON CONFLICT (tenant_id, user_id, workspace_key) DO NOTHING")
    int insertIgnore(@Param("c") AssistantFolder folder);

    /** 按归属取项目（不存在 / 异主 / 跨租户 / 已删一律返回 null，由 service 统一 404 防探测）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM assistant_folder WHERE tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND id=#{id} AND del_flag='0'")
    AssistantFolder selectOwned(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                @Param("id") Long id);

    /** 按工作区键取本人项目（并发建项目回查复用用）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM assistant_folder WHERE tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND workspace_key=#{workspaceKey} AND del_flag='0'")
    AssistantFolder selectByWorkspace(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                      @Param("workspaceKey") String workspaceKey);

    /**
     * 本人项目列表；{@code includeArchived=false} 只回未归档。
     * 排序：置顶优先 → 更新时间倒序（{@code NULLS LAST}，防回填旧行 update_time 为空排到最前）→ id 倒序决胜。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("<script>SELECT * FROM assistant_folder WHERE tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND del_flag='0'"
        + "<if test='!includeArchived'> AND is_archived='0'</if>"
        + " ORDER BY is_pinned DESC, update_time DESC NULLS LAST, id DESC</script>")
    List<AssistantFolder> selectListForUser(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                            @Param("includeArchived") boolean includeArchived);

    /** 改名（本人项目；0 行=不存在或异主）。每次更新刷新 update_time（列表排序键）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE assistant_folder SET name=#{name}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id} AND del_flag='0'")
    int rename(@Param("tenantId") String tenantId, @Param("userId") Long userId,
               @Param("id") Long id, @Param("name") String name);

    /** 置顶 / 取消置顶（本人项目；'1'/'0'）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE assistant_folder SET is_pinned=#{pinned}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id} AND del_flag='0'")
    int updatePinned(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                     @Param("id") Long id, @Param("pinned") String pinned);

    /** 软归档 / 恢复（本人项目；'1'/'0'），不物理删。 */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE assistant_folder SET is_archived=#{archived}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id} AND del_flag='0'")
    int updateArchived(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                       @Param("id") Long id, @Param("archived") String archived);

    /** 更改图标（本人项目）；{@code icon} 为 null 时显式 {@code jdbcType=VARCHAR} 置空（恢复默认图标）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Update("UPDATE assistant_folder SET icon=#{icon,jdbcType=VARCHAR}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id} AND del_flag='0'")
    int updateIcon(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                   @Param("id") Long id, @Param("icon") String icon);

    /**
     * 批量统计各项目任务数（含归档任务，不筛 status；不含草稿与已删）：
     * 项目列表 / 改名 / 改图标返回 {@code taskCount} 时避免 N+1。
     * {@code folderIds} 由 service 保证非空；列别名用双引号保留 camelCase，保证映射到 VO 属性。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("<script>SELECT folder_id AS \"folderId\", COUNT(*) AS \"taskCount\""
        + " FROM assistant_conversation WHERE tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND del_flag='0' AND is_draft='0' AND folder_id IN"
        + "<foreach item='fid' collection='folderIds' open='(' separator=',' close=')'>#{fid}</foreach>"
        + " GROUP BY folder_id</script>")
    List<AssistantFolderTaskCountVo> countTasksByFolderIds(@Param("tenantId") String tenantId,
                                                           @Param("userId") Long userId,
                                                           @Param("folderIds") List<Long> folderIds);

    /**
     * 30 天保留期清理的项目保护清单（契约 §4.3，Q6）：返回全部未删除项目（含归档）的
     * {@code tenant_id / user_id / workspace_key} 三列（其余字段为 null）。
     * 跨租户全量只读，供 {@code WorkspaceRetentionJob} 每轮加载后传给 {@code WorkspaceJanitor}；
     * 比较盘上目录名时必须对 {@code workspace_key} 做 {@code safeSegment} 对齐。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT tenant_id, user_id, workspace_key FROM assistant_folder WHERE del_flag='0'"
        + " ORDER BY tenant_id, user_id, workspace_key")
    List<AssistantFolder> selectAllWorkspaceProtectionKeys();

    /**
     * 30 天保留期保护 · 锁内实时复查（收口回修）：该租户 + 用户下未删除项目（含归档）的
     * {@code tenant_id / user_id / workspace_key} 三列。保留期任务在会话锁内对「轮初快照没命中」的
     * 候选目录再查一次，挡住快照加载之后才建的项目行（旧目录被认领 / 旧任务补挂）被误删；
     * 比较盘上目录名时同样用 {@code safeSegment(workspace_key)} 对齐。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT tenant_id, user_id, workspace_key FROM assistant_folder"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND del_flag='0'"
        + " ORDER BY workspace_key")
    List<AssistantFolder> selectWorkspaceProtectionKeys(@Param("tenantId") String tenantId,
                                                        @Param("userId") Long userId);

    /**
     * 草稿清理锁内复核（契约 §4.3，P1-2）：该 (tenant, user, workspace_key) 是否已有未删除项目。
     * BE-3 的 {@code DraftCleanupService} 在删行后、删目录前于会话锁内调用，防刚建项目目录被误删。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT EXISTS(SELECT 1 FROM assistant_folder WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND workspace_key=#{workspaceKey} AND del_flag='0')")
    boolean existsByWorkspace(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                              @Param("workspaceKey") String workspaceKey);
}
