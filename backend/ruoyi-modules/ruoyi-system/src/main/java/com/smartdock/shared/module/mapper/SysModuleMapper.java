package com.smartdock.shared.module.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.shared.module.domain.SysModule;
import com.smartdock.shared.module.domain.vo.ModuleAuditVo;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Date;
import java.util.List;

/**
 * 业务模块开关 数据层。
 *
 * <p>sys_module 是带 tenant_id 的业务表，但这里的语句一律绕开租户插件、自己写 tenant_id：
 * 开关要在「没有登录态」的地方也能读（定时任务、异步线程、工具调用），而租户插件在没有租户上下文时
 * 会不加条件、把所有租户的行都查出来。</p>
 *
 * @author smartdock
 */
public interface SysModuleMapper extends BaseMapper<SysModule> {

    @Select("select status from sys_module where tenant_id = #{tenantId} and module_key = #{moduleKey}")
    @InterceptorIgnore(tenantLine = "true")
    String selectStatus(@Param("tenantId") String tenantId, @Param("moduleKey") String moduleKey);

    @Select("select id, tenant_id, module_key, status, version, updated_by, updated_at from sys_module "
        + "where tenant_id = #{tenantId}")
    @InterceptorIgnore(tenantLine = "true")
    List<SysModule> selectByTenant(@Param("tenantId") String tenantId);

    @Select("select id, tenant_id, module_key, status, version, updated_by, updated_at from sys_module "
        + "where tenant_id = #{tenantId} order by module_key for update")
    @InterceptorIgnore(tenantLine = "true")
    List<SysModule> selectByTenantForUpdate(@Param("tenantId") String tenantId);

    @Insert("insert into sys_module (id, tenant_id, module_key, status, version, updated_by, updated_at) "
        + "values (#{id}, #{tenantId}, #{moduleKey}, #{status}, #{version}, #{updatedBy}, clock_timestamp())")
    @InterceptorIgnore(tenantLine = "true")
    int insertRow(SysModule row);

    @Update("update sys_module set status = #{status}, version = version + 1, updated_by = #{updatedBy}, "
        + "updated_at = clock_timestamp() where id = #{id}")
    @InterceptorIgnore(tenantLine = "true")
    int updateStatus(@Param("id") Long id, @Param("status") String status, @Param("updatedBy") Long updatedBy);

    /** 某模块开着哪些租户（只含启用、未删除的租户），按 tenant_id 排序——跨租户的后台任务用 */
    @Select("select m.tenant_id from sys_module m join sys_tenant t on t.tenant_id = m.tenant_id "
        + "where m.module_key = #{moduleKey} and m.status = '0' and t.status = '0' and t.del_flag = '0' "
        + "order by m.tenant_id")
    @InterceptorIgnore(tenantLine = "true")
    List<String> selectOpenTenantIds(@Param("moduleKey") String moduleKey);

    /**
     * 某租户五行的版本号：每行记（version + 1）再求和，没有行 = 0。
     * 加 1 是为了让「补上一行」也算一次变化——不然缺行的租户第一次开模块时这个数不动，指纹就失效了。
     */
    @Select("select coalesce(sum(version + 1), 0) from sys_module where tenant_id = #{tenantId}")
    @InterceptorIgnore(tenantLine = "true")
    long sumVersion(@Param("tenantId") String tenantId);

    /** 同一租户的开关操作串行化（事务级咨询锁，提交自动释放）。必须在读五行之前调用 */
    @Select("select count(*) from (select pg_advisory_xact_lock(hashtext(#{key}))) l")
    @InterceptorIgnore(tenantLine = "true")
    long lock(@Param("key") String key);

    @Select("<script>select a.id, a.tenant_id, a.module_key, a.action, a.before_status, a.after_status, a.version, "
        + "a.batch_id, a.actor_user_id, u.nick_name as actor_name, a.actor_ip, a.reason, a.created_at "
        + "from sys_module_audit a left join sys_user u on u.user_id = a.actor_user_id "
        + "where a.tenant_id = #{tenantId} "
        + "<if test=\"moduleKey != null and moduleKey != ''\">and a.module_key = #{moduleKey} </if>"
        + "order by a.created_at desc, a.id desc</script>")
    @InterceptorIgnore(tenantLine = "true")
    Page<ModuleAuditVo> selectAuditPage(@Param("page") Page<ModuleAuditVo> page,
                                        @Param("tenantId") String tenantId, @Param("moduleKey") String moduleKey);

    /** 最近一次「全部关闭」的批次号 */
    @Select("select batch_id from sys_module_audit where tenant_id = #{tenantId} and reason = #{reason} "
        + "order by created_at desc, id desc limit 1")
    @InterceptorIgnore(tenantLine = "true")
    String selectLastBatch(@Param("tenantId") String tenantId, @Param("reason") String reason);

    /** 某批次里「关之前是开着的」模块 */
    @Select("select module_key from sys_module_audit where tenant_id = #{tenantId} and batch_id = #{batchId} "
        + "and before_status = '0' order by module_key")
    @InterceptorIgnore(tenantLine = "true")
    List<String> selectOpenBeforeBatch(@Param("tenantId") String tenantId, @Param("batchId") String batchId);

    /** 某批次之后又被改过几次（判断「恢复上次」还作不作数） */
    @Select("select count(*) from sys_module_audit where tenant_id = #{tenantId} and batch_id <> #{batchId} "
        + "and created_at > (select max(created_at) from sys_module_audit where tenant_id = #{tenantId} "
        + "and batch_id = #{batchId})")
    @InterceptorIgnore(tenantLine = "true")
    long countChangesAfterBatch(@Param("tenantId") String tenantId, @Param("batchId") String batchId);

    /** 某批次的发生时间 */
    @Select("select max(created_at) from sys_module_audit where tenant_id = #{tenantId} and batch_id = #{batchId}")
    @InterceptorIgnore(tenantLine = "true")
    Date selectBatchTime(@Param("tenantId") String tenantId, @Param("batchId") String batchId);
}
