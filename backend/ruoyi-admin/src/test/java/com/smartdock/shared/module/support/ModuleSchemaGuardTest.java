package com.smartdock.shared.module.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动自检：模块闸要的表、列、约束、数据不变量不在就拒绝启动，报错点名到该跑哪个迁移文件。
 *
 * <p>JdbcTemplate 用匿名子类顶替：按 SQL 内容把每一问路由到预先准备的答案上，没准备的直接让测试失败——
 * 这样「自检其实没问那一问」藏不住。</p>
 *
 * <p>变异验证结果记在 {@code .workshop/logs} 本批记录里。</p>
 *
 */
@Tag("local")
class ModuleSchemaGuardTest {

    /** 全部合格的答案 */
    private static Map<String, Long> healthy() {
        Map<String, Long> a = new HashMap<>();
        for (String table : List.of("sys_module", "sys_module_audit", "sys_deployment")) {
            a.put("table:" + table, 1L);
        }
        a.put("column", 1L);
        a.put("confirmedColumn", 1L);
        a.put("badMenuKeys", 0L);
        a.put("rowsNotFive", 0L);
        a.put("duplicates", 0L);
        a.put("uniqueKeys", 1L);
        a.put("depViolations", 0L);
        a.put("deployment", 1L);
        a.put("userCount", 4L);
        a.put("badOwners", 0L);
        return a;
    }

    @Test
    void 全部合格_没有问题() {
        FakeJdbc jdbc = new FakeJdbc(healthy());
        assertEquals(List.of(), new ModuleSchemaGuard(jdbc, "strict").inspect());
        assertEquals(13, jdbc.asked.size(), "每一问都要问到（防检查被悄悄删掉）");
    }

    @Test
    void 缺表_点名到表_后面的检查不再做() {
        Map<String, Long> answers = healthy();
        answers.put("table:sys_module_audit", 0L);
        FakeJdbc jdbc = new FakeJdbc(answers);

        List<String> problems = new ModuleSchemaGuard(jdbc, "strict").inspect();

        assertEquals(List.of("缺表 sys_module_audit"), problems);
        assertEquals(3, jdbc.asked.size(), "表都没有时不再查列和数据");
    }

    @Test
    void 查不到表是否存在_也按缺处理() {
        Map<String, Long> answers = healthy();
        answers.put("table:sys_deployment", null);
        FakeJdbc jdbc = new FakeJdbc(answers);

        assertEquals(List.of("缺表 sys_deployment"), new ModuleSchemaGuard(jdbc, "strict").inspect());
    }

    @Test
    void 缺列_只报缺列() {
        Map<String, Long> answers = healthy();
        answers.put("column", 0L);
        FakeJdbc jdbc = new FakeJdbc(answers);

        assertEquals(List.of("sys_menu 缺列 module_key"), new ModuleSchemaGuard(jdbc, "strict").inspect());
        assertEquals(4, jdbc.asked.size());
    }

    @Test
    void 部署形态表缺confirmed_at_只报缺列() {
        Map<String, Long> answers = healthy();
        answers.put("confirmedColumn", 0L);
        FakeJdbc jdbc = new FakeJdbc(answers);

        assertEquals(List.of("sys_deployment 缺列 confirmed_at"), new ModuleSchemaGuard(jdbc, "strict").inspect());
        assertEquals(5, jdbc.asked.size(), "缺列时不再查数据");

        answers.put("confirmedColumn", null);
        assertTrue(new ModuleSchemaGuard(new FakeJdbc(answers), "strict").inspect()
            .contains("sys_deployment 缺列 confirmed_at"), "查不到也按缺处理");
    }

    @Test
    void 数据不变量_逐项报数() {
        Map<String, Long> answers = healthy();
        answers.put("badMenuKeys", 2L);
        answers.put("rowsNotFive", 1L);
        answers.put("duplicates", 3L);
        answers.put("depViolations", 5L);
        answers.put("badOwners", 1L);
        FakeJdbc jdbc = new FakeJdbc(answers);

        assertEquals(List.of(
                "sys_menu.module_key 有 2 行是空的或不在值域内",
                "有 1 个启用租户的模块开关行不是 5 行",
                "sys_module 有 3 组（租户, 模块）重复",
                "有 5 处「任务开着但画像关着 / 文件安全开着但风控关着」的依赖违例",
                "有 1 个单人 / 小团队部署的 owner 账号不存在或已停用"),
            new ModuleSchemaGuard(jdbc, "strict").inspect());
    }

    @Test
    void 唯一键缺失_要报() {
        Map<String, Long> answers = healthy();
        answers.put("uniqueKeys", 0L);
        assertEquals(List.of("sys_module 缺 (tenant_id, module_key) 唯一键"),
            new ModuleSchemaGuard(new FakeJdbc(answers), "strict").inspect());

        answers.put("uniqueKeys", null);
        assertEquals(List.of("sys_module 缺 (tenant_id, module_key) 唯一键"),
            new ModuleSchemaGuard(new FakeJdbc(answers), "strict").inspect(), "查不到也按缺处理");
    }

    @Test
    void 有账号却没有部署形态那一行_要报_没有账号则不用() {
        Map<String, Long> answers = healthy();
        answers.put("deployment", 0L);
        FakeJdbc withUsers = new FakeJdbc(answers);
        assertTrue(new ModuleSchemaGuard(withUsers, "strict").inspect()
            .contains("sys_deployment 缺 id = 1 那一行（已有账号的库必须有）"));

        answers.put("userCount", 0L);
        answers.put("badOwners", 0L);
        assertEquals(List.of(), new ModuleSchemaGuard(new FakeJdbc(answers), "strict").inspect(), "全新空库允许没有这一行（首启向导来建）");
    }

    @Test
    void owner检查_允许首启前owner为空_只报指向失效账号的() {
        // 首启向导建 owner 之前 owner_user_id 是 NULL：这时拒绝启动会让空库永远打不开首启页
        Map<String, Long> answers = healthy();
        answers.put("userCount", 0L);
        FakeJdbc jdbc = new FakeJdbc(answers);
        assertEquals(List.of(), new ModuleSchemaGuard(jdbc, "strict").inspect());
        String sql = jdbc.sqlOf("badOwners");
        assertTrue(sql.contains("d.owner_user_id is not null"), "owner 为 NULL（未认领）不能算违例：" + sql);
    }

    @Test
    void strict_不合格拒绝启动_报错指到迁移文件() {
        Map<String, Long> answers = healthy();
        answers.put("table:sys_module", 0L);
        ModuleSchemaGuard guard = new ModuleSchemaGuard(new FakeJdbc(answers), "strict");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> guard.run(null));

        assertTrue(ex.getMessage().contains("缺表 sys_module"), ex.getMessage());
        assertTrue(ex.getMessage().contains("2026-12-14_platform_pivot_module_gate.sql"), "要告诉运维该跑哪个迁移：" + ex.getMessage());
    }

    @Test
    void strict_合格就放行() {
        assertDoesNotThrow(() -> new ModuleSchemaGuard(new FakeJdbc(healthy()), "strict").run(null));
    }

    @Test
    void warn_只报不拦() {
        Map<String, Long> answers = healthy();
        answers.put("table:sys_module", 0L);
        assertDoesNotThrow(() -> new ModuleSchemaGuard(new FakeJdbc(answers), "warn").run(null));
    }

    @Test
    void off_连查都不查() {
        assertDoesNotThrow(() -> new ModuleSchemaGuard(new FailOnQueryJdbc(), "off").run(null));
    }

    @Test
    void 模式名拼错_按最严的处理() {
        Map<String, Long> answers = healthy();
        answers.put("table:sys_module", 0L);
        assertThrows(IllegalStateException.class,
            () -> new ModuleSchemaGuard(new FakeJdbc(answers), "STRICTT").run(null), "拼错不能变成放行");
        assertThrows(IllegalStateException.class,
            () -> new ModuleSchemaGuard(new FakeJdbc(answers), "warn ").run(null), "带空格不算 warn——宁可起不来");
    }

    /**
     * 按 SQL 内容路由的 JdbcTemplate 替身。
     */
    private static class FakeJdbc extends JdbcTemplate {

        private final Map<String, Long> answers;
        final List<String> asked = new ArrayList<>();
        private final Map<String, String> sqlByKey = new HashMap<>();

        FakeJdbc(Map<String, Long> answers) {
            this.answers = answers;
        }

        String sqlOf(String key) {
            return sqlByKey.get(key);
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> type) {
            return type.cast(answer(sql, null));
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> type, Object... args) {
            return type.cast(answer(sql, args));
        }

        Object answer(String sql, Object[] args) {
            String key = key(sql, args);
            asked.add(key);
            sqlByKey.put(key, sql);
            if (!answers.containsKey(key)) {
                throw new AssertionError("测试桩没准备这一问：key=" + key + " SQL=" + sql);
            }
            return answers.get(key);
        }

        static String key(String sql, Object[] args) {
            if (sql.contains("information_schema.tables")) {
                return "table:" + args[0];
            }
            if (sql.contains("information_schema.columns") && sql.contains("sys_deployment")) {
                return "confirmedColumn";
            }
            if (sql.contains("information_schema.columns")) {
                return "column";
            }
            if (sql.contains("module_key is null")) {
                return "badMenuKeys";
            }
            if (sql.contains("<> 5")) {
                return "rowsNotFive";
            }
            if (sql.contains("having count(*) > 1")) {
                return "duplicates";
            }
            if (sql.contains("pg_constraint")) {
                return "uniqueKeys";
            }
            if (sql.contains("a.module_key = 'mission'")) {
                return "depViolations";
            }
            if (sql.contains("from sys_deployment where id = 1")) {
                return "deployment";
            }
            if (sql.contains("u.user_id = d.owner_user_id")) {
                return "badOwners";
            }
            if (sql.contains("from sys_user")) {
                return "userCount";
            }
            throw new AssertionError("自检多问了一问，测试要跟着补：" + sql);
        }
    }

    /** 一问都不许问的替身 */
    private static final class FailOnQueryJdbc extends FakeJdbc {

        FailOnQueryJdbc() {
            super(Map.of());
        }

        @Override
        Object answer(String sql, Object[] args) {
            throw new AssertionError("off 模式下不该查库，却查了：" + sql);
        }
    }
}
