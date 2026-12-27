package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AssistantConversationMapper 手写 SQL 静态守卫（P2-6）：方法清单由反射取得而不是写死，
 * 每个带 @Insert/@Update/@Delete/@Select 的方法都断言：
 * ① 关闭租户插件注入（类级或方法级 @InterceptorIgnore(tenantLine=true)）；
 * ② 不使用 ${} 拼接，且每个参数都通过 #{…} 绑定；
 * ③ 归属条件齐全（带 tenantId/userId 参数的方法必须有 tenant_id/user_id 谓词；INSERT 显式写两列与绑定值；
 *    按参数推导 thread_id / id 条件）；
 * ④ 各方法应有的 is_draft / folder_id / del_flag / is_pinned 条件不缺失；
 * ⑤ 新增未登记的方法直接报错（逼同步补齐守卫条件），并有反向探针证明守卫不会静默失效。
 */
@Tag("local")
class AssistantConversationMapperSqlGuardTest {

    private record SqlSpec(String kind, String methodName, List<String> params, String sql) {
        boolean isInsert() {
            return "INSERT".equals(kind);
        }
    }

    private static List<SqlSpec> collectSpecs() {
        List<SqlSpec> specs = new ArrayList<>();
        for (Method m : AssistantConversationMapper.class.getDeclaredMethods()) {
            Select sel = m.getAnnotation(Select.class);
            Insert ins = m.getAnnotation(Insert.class);
            Update upd = m.getAnnotation(Update.class);
            Delete del = m.getAnnotation(Delete.class);
            String kind;
            String sql;
            if (sel != null) {
                kind = "SELECT";
                sql = String.join(" ", sel.value());
            } else if (ins != null) {
                kind = "INSERT";
                sql = String.join(" ", ins.value());
            } else if (upd != null) {
                kind = "UPDATE";
                sql = String.join(" ", upd.value());
            } else if (del != null) {
                kind = "DELETE";
                sql = String.join(" ", del.value());
            } else {
                continue;
            }
            List<String> params = new ArrayList<>();
            for (Parameter p : m.getParameters()) {
                Param ann = p.getAnnotation(Param.class);
                params.add(ann != null ? ann.value() : p.getName());
            }
            specs.add(new SqlSpec(kind, m.getName(), List.copyOf(params), sql));
        }
        return specs;
    }

    private static SqlSpec specByName(String name) {
        return collectSpecs().stream().filter(s -> s.methodName().equals(name)).findFirst()
            .orElseThrow(() -> new AssertionError("找不到 SQL 方法：" + name));
    }

    private static SqlSpec mutate(SqlSpec original, String mutatedSql) {
        return new SqlSpec(original.kind(), original.methodName(), original.params(), mutatedSql);
    }

    private static boolean containsRegex(String text, String regex) {
        return Pattern.compile(regex).matcher(text).find();
    }

    private static void require(String sql, List<String> problems, String method, String needle) {
        if (!sql.contains(needle)) {
            problems.add(method + " 缺：" + needle);
        }
    }

    private static void requireRegex(String sql, List<String> problems, String method, String regex, String label) {
        if (!containsRegex(sql, regex)) {
            problems.add(method + " 缺：" + label);
        }
    }

    /** 返回问题清单，空数组=通过 */
    static List<String> sqlProblems(SqlSpec spec) {
        List<String> problems = new ArrayList<>();
        String sql = spec.sql();
        String method = spec.methodName();

        if (sql.contains("${")) {
            problems.add(method + " 不得使用 ${} 拼接");
        }
        for (String param : spec.params()) {
            String binding = "#\\{\\s*" + Pattern.quote(param) + "\\s*[},.]";
            if (!containsRegex(sql, binding)) {
                problems.add(method + " 参数 " + param + " 未通过 #{…} 绑定");
            }
        }

        if (spec.isInsert()) {
            require(sql, problems, method, "tenant_id");
            require(sql, problems, method, "user_id");
            require(sql, problems, method, "#{c.tenantId}");
            require(sql, problems, method, "#{c.userId}");
            require(sql, problems, method, "ON CONFLICT");
        } else {
            // 归属谓词由实际参数推导：否则新增查询/更新把租户条件丢了也没人报
            if (spec.params().contains("tenantId")) {
                requireRegex(sql, problems, method, "tenant_id\\s*=\\s*#\\{tenantId\\}",
                    "tenant_id=#{tenantId} 归属谓词");
            }
            if (spec.params().contains("userId")) {
                requireRegex(sql, problems, method, "user_id\\s*=\\s*#\\{userId\\}",
                    "user_id=#{userId} 归属谓词");
            }
            if (spec.params().contains("threadId")) {
                requireRegex(sql, problems, method, "thread_id\\s*=\\s*#\\{threadId\\}",
                    "thread_id=#{threadId} 条件");
            }
            if (spec.params().contains("id")) {
                requireRegex(sql, problems, method, "\\bid\\s*=\\s*#\\{id\\}", "id=#{id} 条件");
            }
        }

        switch (method) {
            case "insertIgnoreThread" -> {
                require(sql, problems, method, "folder_id");
                require(sql, problems, method, "folder_task");
            }
            case "insertDraftIgnore" -> {
                require(sql, problems, method, "is_draft");
                require(sql, problems, method, "'1'");
                require(sql, problems, method, "is_pinned");
                require(sql, problems, method, "'0'");
            }
            case "insertFolderTaskIgnore" -> {
                require(sql, problems, method, "folder_id");
                require(sql, problems, method, "folder_task");
                require(sql, problems, method, "'1'");
                require(sql, problems, method, "is_draft");
                require(sql, problems, method, "del_flag");
            }
            case "insertProjectDraftIgnore" -> {
                require(sql, problems, method, "folder_id");
                require(sql, problems, method, "folder_task");
                require(sql, problems, method, "is_draft");
                require(sql, problems, method, "'1'");
                require(sql, problems, method, "del_flag");
            }
            case "bindDraftFolder" -> {
                requireRegex(sql, problems, method, "is_draft\\s*=\\s*'1'", "is_draft='1'");
                requireRegex(sql, problems, method, "folder_id\\s+IS\\s+NULL", "folder_id IS NULL");
                requireRegex(sql, problems, method, "del_flag\\s*=\\s*'0'", "del_flag='0'");
            }
            case "bindFolder" -> {
                requireRegex(sql, problems, method, "folder_id\\s+IS\\s+NULL", "folder_id IS NULL");
                requireRegex(sql, problems, method, "del_flag\\s*=\\s*'0'", "del_flag='0'");
                requireRegex(sql, problems, method, "is_draft\\s*=\\s*'0'", "is_draft='0'");
            }
            case "promoteDraft" -> {
                requireRegex(sql, problems, method, "is_draft\\s*=\\s*'0'", "is_draft='0'");
                requireRegex(sql, problems, method, "is_draft\\s*=\\s*'1'", "is_draft='1'");
                requireRegex(sql, problems, method, "del_flag\\s*=\\s*'0'", "del_flag='0'");
            }
            case "touch", "updateTitleIfMatch", "updateTodo", "selectByThread", "selectOwned",
                 "selectAllOwned" ->
                requireRegex(sql, problems, method, "del_flag\\s*=\\s*'0'", "del_flag='0'");
            case "updatePinned" -> {
                requireRegex(sql, problems, method, "del_flag\\s*=\\s*'0'", "del_flag='0'");
                require(sql, problems, method, "is_pinned=#{pinned}");
            }
            case "deleteExpired" -> {
                requireRegex(sql, problems, method, "is_pinned\\s*=\\s*'0'", "is_pinned='0'");
                requireRegex(sql, problems, method, "is_draft\\s*=\\s*'0'", "is_draft='0'");
                require(sql, problems, method, "LIMIT #{batch}");
            }
            case "selectStaleDrafts" -> {
                requireRegex(sql, problems, method, "is_draft\\s*=\\s*'1'", "is_draft='1'");
                requireRegex(sql, problems, method, "del_flag\\s*=\\s*'0'", "del_flag='0'");
                requireRegex(sql, problems, method, "is_pinned\\s*=\\s*'0'", "is_pinned='0'");
                requireRegex(sql, problems, method, "folder_id\\s+IS\\s+NULL", "folder_id IS NULL");
                require(sql, problems, method, "NOT EXISTS");
                require(sql, problems, method, "ORDER BY c.id ASC");
            }
            case "deleteDraft" -> {
                requireRegex(sql, problems, method, "is_draft\\s*=\\s*'1'", "is_draft='1'");
                requireRegex(sql, problems, method, "folder_id\\s+IS\\s+NULL", "folder_id IS NULL");
            }
            case "selectExpiringSoon" -> {
                requireRegex(sql, problems, method, "del_flag\\s*=\\s*'0'", "del_flag='0'");
                requireRegex(sql, problems, method, "is_draft\\s*=\\s*'0'", "is_draft='0'");
                requireRegex(sql, problems, method, "is_pinned\\s*=\\s*'0'", "is_pinned='0'");
                require(sql, problems, method, "GROUP BY tenant_id, user_id");
                require(sql, problems, method, "LIMIT #{batch}");
            }
            case "countCreatedBetween" -> {
                // 每日工作摘要计数（Q5）：只数正式未删会话，草稿与软删不计
                requireRegex(sql, problems, method, "del_flag\\s*=\\s*'0'", "del_flag='0'");
                requireRegex(sql, problems, method, "is_draft\\s*=\\s*'0'", "is_draft='0'");
            }
            case "threadIdsOfUser" -> {
                // 清内存缓存用：含已归档/软删行，加 del_flag 过滤会让悬挂缓存漏清
                if (sql.toLowerCase(Locale.ROOT).contains("del_flag")) {
                    problems.add(method + " 必须包含软删行（清悬挂缓存用），不得加 del_flag 过滤");
                }
            }
            case "purgeUser" -> {
                // 归属谓词已由上方 tenantId/userId 泛化规则断言
            }
            default -> problems.add(method + " 是未登记的 SQL 方法：请补充其应有的归属/is_draft/folder_id/del_flag 条件守卫");
        }
        return problems;
    }

    @Test
    void 所有自定义SQL方法均关闭租户注入且无美元拼接_方法清单由反射取得() {
        InterceptorIgnore classLevel = AssistantConversationMapper.class.getAnnotation(InterceptorIgnore.class);
        List<SqlSpec> specs = collectSpecs();
        assertThat(specs.size()).as("反射必须真的扫到 SQL 方法（防扫空）").isGreaterThanOrEqualTo(20);
        int checked = 0;
        for (Method m : AssistantConversationMapper.class.getDeclaredMethods()) {
            if (m.getAnnotation(Select.class) == null && m.getAnnotation(Insert.class) == null
                && m.getAnnotation(Update.class) == null && m.getAnnotation(Delete.class) == null) {
                continue;
            }
            checked++;
            InterceptorIgnore methodLevel = m.getAnnotation(InterceptorIgnore.class);
            String tenantLine = methodLevel != null ? methodLevel.tenantLine()
                : classLevel == null ? null : classLevel.tenantLine();
            assertThat(tenantLine).as(m.getName() + " 必须关闭租户插件注入（SQL 自带显式谓词）")
                .isEqualTo("true");
        }
        assertThat(checked).isEqualTo(specs.size());
        for (SqlSpec spec : specs) {
            assertThat(spec.sql()).as(spec.methodName() + " 不得使用 ${} 拼接").doesNotContain("${");
        }
    }

    @Test
    void 每个SQL方法参数都用井号绑定且归属与标志条件齐全() {
        List<SqlSpec> specs = collectSpecs();
        assertThat(specs).isNotEmpty();
        List<String> problems = new ArrayList<>();
        for (SqlSpec spec : specs) {
            problems.addAll(sqlProblems(spec));
        }
        assertThat(problems).as("AssistantConversationMapper SQL 守卫问题清单：\n  "
            + String.join("\n  ", problems)).isEmpty();
    }

    @Test
    void 守卫反向探针_去绑定放宽条件加美元拼接或新增未登记方法都会报错() {
        SqlSpec bindDraft = specByName("bindDraftFolder");
        assertThat(sqlProblems(bindDraft)).as("阳性对照：原文必须通过").isEmpty();
        assertMutantCaught("bindDraftFolder 去掉 tenantId 绑定",
            bindDraft, mutate(bindDraft, bindDraft.sql().replace("#{tenantId}", "'t1'")));
        assertMutantCaught("bindDraftFolder 放宽 is_draft='1'",
            bindDraft, mutate(bindDraft, bindDraft.sql().replace("is_draft='1'", "is_draft='0'")));
        assertMutantCaught("bindDraftFolder 去掉 folder_id IS NULL",
            bindDraft, mutate(bindDraft, bindDraft.sql().replace("folder_id IS NULL", "1=1")));
        assertMutantCaught("bindDraftFolder 追加 ${} 拼接",
            bindDraft, mutate(bindDraft, bindDraft.sql() + " ${x}"));

        SqlSpec projectDraft = specByName("insertProjectDraftIgnore");
        assertMutantCaught("insertProjectDraftIgnore 去掉租户值绑定",
            projectDraft, mutate(projectDraft, projectDraft.sql().replace("#{c.tenantId}", "'t1'")));

        SqlSpec titleUpdate = specByName("updateTitleIfMatch");
        assertMutantCaught("updateTitleIfMatch 去掉 del_flag",
            titleUpdate, mutate(titleUpdate, titleUpdate.sql().replace("AND del_flag='0'", "")));

        SqlSpec deleteDraft = specByName("deleteDraft");
        assertMutantCaught("deleteDraft 去掉 folder_id IS NULL",
            deleteDraft, mutate(deleteDraft, deleteDraft.sql().replace("AND folder_id IS NULL", "")));

        SqlSpec touch = specByName("touch");
        assertMutantCaught("touch 把 user_id 绑定换成字面量",
            touch, mutate(touch, touch.sql().replace("user_id=#{userId}", "user_id=1001")));

        SqlSpec stale = specByName("selectStaleDrafts");
        assertMutantCaught("selectStaleDrafts 去掉 folder_id IS NULL",
            stale, mutate(stale, stale.sql().replace("c.folder_id IS NULL", "1=1")));

        SqlSpec newMethod = new SqlSpec("SELECT", "brandNewQuery", List.of("tenantId"),
            "SELECT * FROM assistant_conversation WHERE tenant_id=#{tenantId}");
        assertThat(sqlProblems(newMethod)).as("新增未登记的 SQL 方法必须报错（方法清单不写死）").isNotEmpty();
    }

    private static void assertMutantCaught(String label, SqlSpec original, SqlSpec mutant) {
        assertThat(mutant.sql()).as(label + " 没有改到原始 SQL").isNotEqualTo(original.sql());
        assertThat(sqlProblems(mutant)).as(label + " 未被守卫捕获（检测逻辑失效）").isNotEmpty();
    }
}
