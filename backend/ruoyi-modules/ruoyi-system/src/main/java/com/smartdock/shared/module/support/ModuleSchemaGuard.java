package com.smartdock.shared.module.support;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 启动自检：业务模块闸需要的表、列、约束、数据不变量都在，不在就拒绝启动。
 *
 * <p>「表不存在 = 迁移没跑完」是最危险的情况：入口闸会把所有业务接口当关闭处理，用户以为功能坏了。
 * 所以宁可起不来，也不要带病运行。报错只输出表名与数量，不输出连接信息。</p>
 *
 * <p>{@code smartdock.module.schema-guard-mode}：strict（默认，不合格拒绝启动）/ warn（只报错不拦）/ off（跳过）。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ModuleSchemaGuard implements ApplicationRunner {

    static final String MIGRATION = "backend/script/sql/migration/2026-12-14_platform_pivot_module_gate.sql";

    private static final List<String> TABLES = List.of("sys_module", "sys_module_audit", "sys_deployment");

    private final JdbcTemplate jdbcTemplate;
    private final String mode;

    public ModuleSchemaGuard(JdbcTemplate jdbcTemplate,
                             @Value("${smartdock.module.schema-guard-mode:strict}") String mode) {
        this.jdbcTemplate = jdbcTemplate;
        this.mode = mode;
    }

    @Override
    public void run(ApplicationArguments args) {
        if ("off".equalsIgnoreCase(mode)) {
            log.warn("业务模块 SchemaGuard 已关闭（smartdock.module.schema-guard-mode=off）");
            return;
        }
        List<String> problems = inspect();
        if (problems.isEmpty()) {
            log.info("业务模块 SchemaGuard 通过");
            return;
        }
        String detail = "业务模块 SchemaGuard 不通过，迁移没跑完。请先执行 " + MIGRATION + "：\n  - "
            + String.join("\n  - ", problems);
        if ("warn".equalsIgnoreCase(mode)) {
            log.error(detail);
            return;
        }
        throw new IllegalStateException(detail);
    }

    /** 逐项检查，返回问题描述（空列表 = 全部通过）。包可见是为了单测能直接打它 */
    List<String> inspect() {
        List<String> problems = new ArrayList<>();
        for (String table : TABLES) {
            Long exists = jdbcTemplate.queryForObject(
                "select count(*) from information_schema.tables where table_schema = 'public' and table_name = ?", Long.class, table);
            if (exists == null || exists == 0) {
                problems.add("缺表 " + table);
            }
        }
        if (!problems.isEmpty()) {
            // 表都没有，后面的列 / 数据检查没有意义
            return problems;
        }
        Long column = jdbcTemplate.queryForObject(
            "select count(*) from information_schema.columns where table_schema = 'public' and table_name = 'sys_menu' "
                + "and column_name = 'module_key'", Long.class);
        if (column == null || column == 0) {
            problems.add("sys_menu 缺列 module_key");
            return problems;
        }
        Long confirmedAt = jdbcTemplate.queryForObject(
            "select count(*) from information_schema.columns where table_schema = 'public' "
                + "and table_name = 'sys_deployment' and column_name = 'confirmed_at'", Long.class);
        if (confirmedAt == null || confirmedAt == 0) {
            problems.add("sys_deployment 缺列 confirmed_at");
            return problems;
        }
        addIfPositive(problems, jdbcTemplate.queryForObject(
            "select count(*) from sys_menu where module_key is null "
                + "or module_key not in ('core','profile','billing','risk','mission','file_security')", Long.class),
            "sys_menu.module_key 有 {} 行是空的或不在值域内");
        addIfPositive(problems, jdbcTemplate.queryForObject(
            "select count(*) from sys_tenant t where t.del_flag = '0' and t.status = '0' "
                + "and (select count(*) from sys_module m where m.tenant_id = t.tenant_id) <> 5", Long.class),
            "有 {} 个启用租户的模块开关行不是 5 行");
        addIfPositive(problems, jdbcTemplate.queryForObject(
            "select count(*) from (select tenant_id, module_key from sys_module group by tenant_id, module_key "
                + "having count(*) > 1) d", Long.class),
            "sys_module 有 {} 组（租户, 模块）重复");
        Long uniqueKeys = jdbcTemplate.queryForObject(
            "select count(*) from pg_constraint where conrelid = 'public.sys_module'::regclass and contype = 'u'", Long.class);
        if (uniqueKeys == null || uniqueKeys == 0) {
            problems.add("sys_module 缺 (tenant_id, module_key) 唯一键");
        }
        addIfPositive(problems, jdbcTemplate.queryForObject(
            "select count(*) from sys_module a join sys_module b on b.tenant_id = a.tenant_id where "
                + "(a.module_key = 'mission' and a.status = '0' and b.module_key = 'profile' and b.status = '1') or "
                + "(a.module_key = 'file_security' and a.status = '0' and b.module_key = 'risk' and b.status = '1')", Long.class),
            "有 {} 处「任务开着但画像关着 / 文件安全开着但风控关着」的依赖违例");
        Long deployments = jdbcTemplate.queryForObject("select count(*) from sys_deployment where id = 1", Long.class);
        Long users = jdbcTemplate.queryForObject("select count(*) from sys_user", Long.class);
        if ((deployments == null || deployments == 0) && users != null && users > 0) {
            problems.add("sys_deployment 缺 id = 1 那一行（已有账号的库必须有）");
        }
        // owner 为 NULL = 还没走首启向导（空库 / 演示库都这样），放行；只拦「指向已失效账号」的悬空 owner
        addIfPositive(problems, jdbcTemplate.queryForObject(
            "select count(*) from sys_deployment d where d.id = 1 and d.mode in ('solo','shared') "
                + "and d.owner_user_id is not null "
                + "and not exists (select 1 from sys_user u where u.user_id = d.owner_user_id "
                + "and u.del_flag = '0' and u.status = '0')", Long.class),
            "有 {} 个单人 / 小团队部署的 owner 账号不存在或已停用");
        return problems;
    }

    private static void addIfPositive(List<String> problems, Long count, String template) {
        if (count != null && count > 0) {
            problems.add(template.replace("{}", String.valueOf(count)));
        }
    }
}
