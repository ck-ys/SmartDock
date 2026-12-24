package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.AssistantSubagentEventMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.mapper.AssistantWebSearchLogMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.scripting.xmltags.XMLLanguageDriver;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 子智能体批 SQL 形状与 DDL 同步守卫（WP-A，2026-12-19）。
 *
 * <p>纯静态反射/读文件，不连库：钉住 4 个新 mapper 的租户谓词、jsonb 写入强转、
 * 90 天分批清理 SQL（{@code cutoff + LIMIT batch}）、清人/租户删除的 tenant+user 谓词；
 * 以及 baseline / migration / deploy initdb / verify-schema 三处同步的幂等关键字。</p>
 */
@Tag("local")
class SubagentSqlContractTest {

    private static String sqlOf(Class<?> mapper, String method, Class<?>... params) throws Exception {
        Method m = mapper.getMethod(method, params);
        Insert insert = m.getAnnotation(Insert.class);
        if (insert != null) {
            return String.join(" ", insert.value());
        }
        Update update = m.getAnnotation(Update.class);
        if (update != null) {
            return String.join(" ", update.value());
        }
        Delete delete = m.getAnnotation(Delete.class);
        if (delete != null) {
            return String.join(" ", delete.value());
        }
        Select select = m.getAnnotation(Select.class);
        if (select != null) {
            return String.join(" ", select.value());
        }
        throw new AssertionError("无 SQL 注解: " + mapper.getSimpleName() + "#" + method);
    }

    private static String norm(String sql) {
        return sql.replaceAll("\\s+", " ");
    }

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录");
    }

    @Test
    void 四个新mapper均关闭租户插件注入_自带显式租户谓词() throws Exception {
        for (Class<?> mapper : new Class<?>[] {AssistantSubagentDefMapper.class,
            AssistantSubagentRunMapper.class, AssistantSubagentEventMapper.class,
            AssistantWebSearchLogMapper.class}) {
            InterceptorIgnore ignore = mapper.getAnnotation(InterceptorIgnore.class);
            assertThat(ignore).as("%s 需 @InterceptorIgnore", mapper.getSimpleName()).isNotNull();
            assertThat(ignore.tenantLine()).isEqualTo("true");
        }
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "selectByTenant", String.class)))
            .contains("tenant_id = #{tenantId}").contains("del_flag = '0'");
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "selectByIdTenant", String.class, Long.class)))
            .contains("tenant_id = #{tenantId}").contains("id = #{id}");
        assertThat(norm(sqlOf(AssistantSubagentRunMapper.class, "selectByRunId", String.class, String.class)))
            .contains("tenant_id = #{tenantId}").contains("subagent_run_id = #{runId}");
        assertThat(norm(sqlOf(AssistantSubagentEventMapper.class, "selectAfterSeq",
            String.class, String.class, String.class, int.class, int.class)))
            .contains("tenant_id = #{tenantId}").contains("seq > #{afterSeq}")
            .contains("ORDER BY seq ASC LIMIT #{limit}");
        assertThat(norm(sqlOf(AssistantSubagentEventMapper.class, "selectFileEditTotals",
            String.class, String.class, java.util.List.class)))
            .contains("e.tenant_id = #{tenantId}")
            .contains("e.parent_thread_id = #{parentThreadId}")
            .contains("e.type = 'file_edit'")
            .contains("SUM(").contains("GROUP BY");
    }

    @Test
    void 所有script注解SQL都能被MyBatis解析_防XML里裸小于号() throws Exception {
        Configuration cfg = new Configuration();
        int checked = 0;
        for (Class<?> mapper : new Class<?>[] {AssistantSubagentDefMapper.class,
            AssistantSubagentRunMapper.class, AssistantSubagentEventMapper.class,
            AssistantWebSearchLogMapper.class}) {
            for (Method m : mapper.getDeclaredMethods()) {
                for (java.lang.annotation.Annotation a : m.getAnnotations()) {
                    String[] value = null;
                    if (a instanceof Select) value = ((Select) a).value();
                    else if (a instanceof Update) value = ((Update) a).value();
                    else if (a instanceof Delete) value = ((Delete) a).value();
                    else if (a instanceof Insert) value = ((Insert) a).value();
                    if (value == null) continue;
                    String sql = String.join(" ", value);
                    if (!sql.startsWith("<script>")) continue;
                    checked++;
                    try {
                        new XMLLanguageDriver().createSqlSource(cfg, sql, Object.class);
                    } catch (RuntimeException e) {
                        throw new AssertionError(mapper.getSimpleName() + "#" + m.getName()
                            + " 的 <script> SQL 不是合法 XML，MyBatis 启动会失败: " + e.getMessage(), e);
                    }
                }
            }
        }
        assertThat(checked).as("必须真的扫到 script SQL（阳性计数，防扫空）").isGreaterThan(0);
    }

    @Test
    void jsonb写入全部强转_防MP标准insert报42804() throws Exception {
        String defInsert = norm(sqlOf(AssistantSubagentDefMapper.class, "insertDef",
            com.smartdock.assistant.domain.model.AssistantSubagentDef.class));
        assertThat(defInsert).contains("allowed_tools").contains("::jsonb").contains("tenant_id");
        String defUpdate = norm(sqlOf(AssistantSubagentDefMapper.class, "updateDef",
            com.smartdock.assistant.domain.model.AssistantSubagentDef.class));
        assertThat(defUpdate).contains("allowed_tools = #{d.allowedTools}::jsonb")
            .contains("WHERE tenant_id = #{d.tenantId}");
        String runInsert = norm(sqlOf(AssistantSubagentRunMapper.class, "insertRun",
            com.smartdock.assistant.domain.model.AssistantSubagentRun.class));
        assertThat(runInsert).contains("usage_json").contains("todo_items").contains("::jsonb")
            .contains("tenant_id");
        String runFinish = norm(sqlOf(AssistantSubagentRunMapper.class, "finishRun",
            String.class, String.class, String.class, String.class, String.class, String.class,
            Long.class, String.class));
        assertThat(runFinish).contains("usage_json = COALESCE(#{usageJson,jdbcType=VARCHAR}::jsonb")
            .contains("todo_items = COALESCE(#{todoItems,jdbcType=VARCHAR}::jsonb")
            .contains("ended_at = CURRENT_TIMESTAMP")
            .contains("status NOT IN ('completed','failed','cancelled','lost')");
        String evInsert = norm(sqlOf(AssistantSubagentEventMapper.class, "insertEvent",
            com.smartdock.assistant.domain.model.AssistantSubagentEvent.class));
        assertThat(evInsert).contains("payload_json").contains("::jsonb").contains("tenant_id");
    }

    @Test
    void 状态更新与停止SQL_终态保护与waiting直取消形状() throws Exception {
        String finishRun = norm(sqlOf(AssistantSubagentRunMapper.class, "finishRun",
            String.class, String.class, String.class, String.class, String.class, String.class,
            Long.class, String.class));
        assertThat(finishRun).contains("WHERE tenant_id = #{tenantId}")
            .contains("subagent_run_id = #{runId}")
            .contains("AND status NOT IN ('completed','failed','cancelled','lost')");
        String cancel = norm(sqlOf(AssistantSubagentRunMapper.class, "requestCancel",
            String.class, String.class));
        assertThat(cancel).contains("cancel_requested = '1'")
            .contains("AND status NOT IN ('completed','failed','cancelled','lost')");
        String deleteDef = norm(sqlOf(AssistantSubagentDefMapper.class, "softDelete",
            String.class, Long.class, Long.class));
        assertThat(deleteDef).contains("del_flag = '1'").contains("AND builtin = '0'");
    }

    @Test
    void waiting直接取消与done事件为单条原子SQL_取消未命中则事件也不写() throws Exception {
        String sql = norm(sqlOf(AssistantSubagentRunMapper.class, "cancelWaitingWithDoneEvent",
            String.class, String.class, long.class, String.class));
        assertThat(sql).contains("WITH target AS (").contains("UPDATE assistant_subagent_run")
            .contains("status = 'cancelled'").contains("cancel_requested = '1'")
            .contains("ended_at = CURRENT_TIMESTAMP").contains("elapsed_ms = 0")
            .contains("WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId} AND status = 'waiting'")
            .contains("RETURNING seq, user_id, parent_thread_id")
            .contains("INSERT INTO assistant_subagent_event")
            .contains("'done', #{payloadJson}::jsonb")
            .contains("FROM target t")
            .contains("SELECT COUNT(*) FROM ins")
            .contains("tenant_id = #{tenantId}");
    }

    @Test
    void 待办与高水位更新带终态谓词_终态后不可再改() throws Exception {
        String updateTodo = norm(sqlOf(AssistantSubagentRunMapper.class, "updateTodo",
            String.class, String.class, String.class));
        assertThat(updateTodo).contains("WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}")
            .contains("AND status NOT IN ('completed','failed','cancelled','lost')");
        String updateSeq = norm(sqlOf(AssistantSubagentRunMapper.class, "updateSeq",
            String.class, String.class, long.class));
        assertThat(updateSeq).contains("WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}")
            .contains("AND status NOT IN ('completed','failed','cancelled','lost')");
    }

    @Test
    void 终态收尾SQL同步落latestAction_避免终态后第二次改动作() throws Exception {
        String finishRun = norm(sqlOf(AssistantSubagentRunMapper.class, "finishRun",
            String.class, String.class, String.class, String.class, String.class, String.class,
            Long.class, String.class));
        assertThat(finishRun).contains("latest_action = CASE")
            .contains("WHEN #{status} = 'cancelled' THEN '已停止'")
            .contains("WHEN #{status} = 'lost' THEN '子智能体失联'");
    }

    @Test
    void 目录组装事件查询按run窗口有界且保留最新todo与file_edit() throws Exception {
        String sql = norm(sqlOf(AssistantSubagentEventMapper.class, "selectAssemblyEvents",
            String.class, String.class, java.util.List.class));
        assertThat(sql).contains("ROW_NUMBER() OVER")
            .contains("PARTITION BY e.subagent_run_id")
            .contains("ORDER BY e.seq DESC")
            .contains("type IN ('todo','file_edit')")
            .contains("WHERE run_rn &lt;= 50 OR latest_rn = 1")
            .contains("ORDER BY subagent_run_id ASC, seq ASC")
            .contains("tenant_id = #{tenantId}")
            .contains("parent_thread_id = #{parentThreadId}");
    }

    @Test
    void 清理SQL_90天cutoff分批与清人租户删除谓词() throws Exception {
        assertThat(norm(sqlOf(AssistantSubagentRunMapper.class, "deleteExpired",
            java.time.LocalDateTime.class, int.class)))
            .contains("COALESCE(ended_at, update_time, create_time) < #{cutoff}")
            .contains("LIMIT #{batch}");
        assertThat(norm(sqlOf(AssistantSubagentEventMapper.class, "deleteExpired",
            java.time.LocalDateTime.class, int.class)))
            .contains("create_time < #{cutoff}").contains("LIMIT #{batch}");
        assertThat(norm(sqlOf(AssistantWebSearchLogMapper.class, "deleteExpired",
            java.time.LocalDateTime.class, int.class)))
            .contains("create_time < #{cutoff}").contains("LIMIT #{batch}");
        for (Class<?> mapper : new Class<?>[] {AssistantSubagentRunMapper.class,
            AssistantSubagentEventMapper.class, AssistantWebSearchLogMapper.class}) {
            assertThat(norm(sqlOf(mapper, "deleteByUser", String.class, Long.class)))
                .as("%s.deleteByUser", mapper.getSimpleName())
                .contains("tenant_id = #{tenantId}").contains("user_id = #{userId}");
            assertThat(norm(sqlOf(mapper, "deleteByTenant", String.class)))
                .as("%s.deleteByTenant", mapper.getSimpleName())
                .contains("tenant_id = #{tenantId}");
        }
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "deleteByTenant", String.class)))
            .contains("DELETE FROM assistant_subagent_def WHERE tenant_id = #{tenantId}");
    }

    @Test
    void 专家守卫_四条旧写语句WHERE含publish_status_IS_NULL_读与整表删除不加过滤() throws Exception {
        Class<?> def = com.smartdock.assistant.domain.model.AssistantSubagentDef.class;
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "updateDef", def)))
            .contains("AND publish_status IS NULL");
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "updateEnabled",
            String.class, Long.class, String.class, Long.class)))
            .contains("AND publish_status IS NULL");
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "updateOverride",
            String.class, Long.class, Long.class, String.class, Long.class)))
            .contains("AND publish_status IS NULL");
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "softDelete",
            String.class, Long.class, Long.class)))
            .contains("AND builtin = '0'").contains("AND publish_status IS NULL");

        // 读路径与整表删除不得加过滤（专家读路径复用前两个；slug 唯一性跨类型；租户注销物理删全部）
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "selectByTenant", String.class)))
            .doesNotContain("publish_status");
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "selectByIdTenant", String.class, Long.class)))
            .doesNotContain("publish_status");
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "selectBySlug", String.class, String.class)))
            .doesNotContain("publish_status");
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "selectByTenantAndIds",
            String.class, java.util.Collection.class)))
            .doesNotContain("publish_status")
            // 专家 verifySnapshot 的软删回退靠它取到已删行（历史会话按冻结快照继续跑）：加了 del_flag 过滤就静默断掉
            .as("selectByTenantAndIds 必须连软删行一起取")
            .doesNotContain("del_flag");
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "deleteByTenant", String.class)))
            .doesNotContain("publish_status");
    }

    @Test
    void 专家写路径SQL_状态机谓词_乐观锁_快照冻结字段与jsonb强转() throws Exception {
        Class<?> def = com.smartdock.assistant.domain.model.AssistantSubagentDef.class;
        String insert = norm(sqlOf(AssistantSubagentDefMapper.class, "insertExpert", def));
        assertThat(insert).contains("publish_status", "owner_id", "source_kind", "version", "lock_version",
                "category", "tags", "quick_prompts")
            .contains("tags}::jsonb", "quickPrompts}::jsonb", "allowedTools}::jsonb")
            .contains("NULL, NULL, #{d.lockVersion}, NULL");
        assertThat(insert).doesNotContain("published_snapshot}::jsonb");

        String update = norm(sqlOf(AssistantSubagentDefMapper.class, "updateExpert", def, Integer.class));
        assertThat(update).contains("publish_status = #{d.publishStatus}")
            .contains("lock_version = #{d.lockVersion}")
            .contains("AND publish_status IS NOT NULL AND lock_version = #{expectedLockVersion}")
            .contains("tags}::jsonb", "quickPrompts}::jsonb", "allowedTools}::jsonb")
            .doesNotContain("published_snapshot", "snapshot_sha256", "version = #{d.version}");

        String submit = norm(sqlOf(AssistantSubagentDefMapper.class, "submitExpert", def, Integer.class));
        assertThat(submit).contains("publish_status = 'pending'")
            .contains("AND publish_status IN ('draft','rejected') AND lock_version = #{expectedLockVersion}");
        String withdraw = norm(sqlOf(AssistantSubagentDefMapper.class, "withdrawExpert", def, Integer.class));
        assertThat(withdraw).contains("publish_status = 'draft'")
            .contains("AND publish_status = 'pending' AND lock_version = #{expectedLockVersion}");
        String reject = norm(sqlOf(AssistantSubagentDefMapper.class, "rejectExpert", def, Integer.class));
        assertThat(reject).contains("publish_status = 'rejected'")
            .contains("AND publish_status = 'pending' AND lock_version = #{expectedLockVersion}");
        String approve = norm(sqlOf(AssistantSubagentDefMapper.class, "approveExpert", def, Integer.class));
        assertThat(approve).contains("publish_status = 'shared', enabled = '1'")
            .contains("version = #{d.version}")
            .contains("published_snapshot = #{d.publishedSnapshot}::jsonb")
            .contains("snapshot_sha256 = #{d.snapshotSha256}")
            .contains("published_at = #{d.publishedAt,jdbcType=TIMESTAMP}")
            .contains("AND publish_status = 'pending' AND lock_version = #{expectedLockVersion}");
        String disable = norm(sqlOf(AssistantSubagentDefMapper.class, "disableExpert", def, Integer.class));
        assertThat(disable).contains("publish_status = 'disabled', enabled = '0'")
            .contains("AND publish_status = 'shared' AND lock_version = #{expectedLockVersion}")
            .doesNotContain("published_snapshot");
        String enable = norm(sqlOf(AssistantSubagentDefMapper.class, "enableExpert", def, Integer.class));
        assertThat(enable).contains("publish_status = 'shared', enabled = '1'")
            .contains("AND publish_status = 'disabled' AND lock_version = #{expectedLockVersion}")
            .doesNotContain("published_snapshot");
        String softDeleteExpert = norm(sqlOf(AssistantSubagentDefMapper.class, "softDeleteExpert",
            String.class, Long.class, Long.class));
        assertThat(softDeleteExpert).contains("del_flag = '1'")
            .contains("AND builtin = '0'")
            .contains("AND publish_status IN ('draft','rejected')");

        String nick = norm(sqlOf(AssistantSubagentDefMapper.class, "selectUserNicknames",
            String.class, java.util.Collection.class));
        assertThat(nick).contains("FROM sys_user").contains("tenant_id = #{tenantId}")
            .contains("user_id IN").contains("nick_name");
    }

    @Test
    void 审核记录Mapper_只追加_租户谓词_时间倒序_租户注销删除() throws Exception {
        InterceptorIgnore ignore = AssistantExpertReviewMapper.class.getAnnotation(InterceptorIgnore.class);
        assertThat(ignore).isNotNull();
        assertThat(ignore.tenantLine()).isEqualTo("true");

        String insert = norm(sqlOf(AssistantExpertReviewMapper.class, "insertReview",
            com.smartdock.assistant.domain.model.AssistantExpertReview.class));
        assertThat(insert).contains("INSERT INTO assistant_expert_review")
            .contains("id, tenant_id, expert_id, action, reason, operator_id, snapshot_sha256, create_time")
            .contains("#{r.tenantId}", "#{r.expertId}", "#{r.action}", "#{r.snapshotSha256,jdbcType=VARCHAR}");
        String select = norm(sqlOf(AssistantExpertReviewMapper.class, "selectByExpert",
            String.class, Long.class));
        assertThat(select).contains("WHERE tenant_id = #{tenantId}").contains("expert_id = #{expertId}")
            .contains("ORDER BY create_time DESC, id DESC");
        String lastReject = norm(sqlOf(AssistantExpertReviewMapper.class, "selectLastRejectReason",
            String.class, Long.class));
        assertThat(lastReject).contains("tenant_id = #{tenantId}").contains("action = 'reject'")
            .contains("LIMIT 1");
        assertThat(norm(sqlOf(AssistantExpertReviewMapper.class, "deleteByTenant", String.class)))
            .contains("DELETE FROM assistant_expert_review WHERE tenant_id = #{tenantId}");
    }

    @Test
    void 旧新建两条INSERT都不写publish_status列_新建纯派活定义不会落成专家() throws Exception {
        Class<?> def = com.smartdock.assistant.domain.model.AssistantSubagentDef.class;
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "insertDef", def)))
            .doesNotContain("publish_status", "owner_id", "category", "published_snapshot");
        assertThat(norm(sqlOf(AssistantSubagentDefMapper.class, "insertBuiltinIfAbsent", def)))
            .doesNotContain("publish_status", "owner_id", "published_snapshot");
    }

    @Test
    void 专家图标列_insertExpert与updateExpert写入icon_读路径列含icon() throws Exception {
        Class<?> def = AssistantSubagentDef.class;
        String insert = norm(sqlOf(AssistantSubagentDefMapper.class, "insertExpert", def));
        int open = insert.indexOf('(');
        int close = matchingParen(insert, open);
        List<String> columns = splitTopLevel(insert.substring(open + 1, close));
        int valuesOpen = insert.indexOf("VALUES (");
        assertThat(valuesOpen).as("insertExpert 必须有 VALUES 子句").isGreaterThan(open);
        int valuesStart = insert.indexOf('(', valuesOpen);
        int valuesClose = matchingParen(insert, valuesStart);
        List<String> values = splitTopLevel(insert.substring(valuesStart + 1, valuesClose));
        assertThat(columns).as("insertExpert 列清单必须含 icon").contains("icon");
        assertThat(values).as("insertExpert 列与值数量必须一致").hasSameSizeAs(columns);
        int iconIndex = columns.indexOf("icon");
        assertThat(values.get(iconIndex))
            .as("insertExpert 的 icon 列必须绑定 #{d.icon}（不能错位）")
            .startsWith("#{d.icon");

        String update = norm(sqlOf(AssistantSubagentDefMapper.class, "updateExpert", def, Integer.class));
        int where = update.indexOf(" WHERE ");
        assertThat(where).isGreaterThan(0);
        assertThat(update.substring(0, where))
            .as("updateExpert 的 SET 段必须写 icon = #{d.icon}")
            .contains("icon = #{d.icon,jdbcType=VARCHAR}");

        assertThat(selectIncludesIcon(sqlOf(AssistantSubagentDefMapper.class, "selectByTenant", String.class)))
            .as("selectByTenant 必须带 icon 列（SELECT * 或显式列清单）").isTrue();
        assertThat(selectIncludesIcon(sqlOf(AssistantSubagentDefMapper.class, "selectBySlug",
            String.class, String.class)))
            .as("selectBySlug 必须带 icon 列").isTrue();
        assertThat(selectIncludesIcon(sqlOf(AssistantSubagentDefMapper.class, "selectByIdTenant",
            String.class, Long.class)))
            .as("selectByIdTenant 必须带 icon 列").isTrue();
        assertThat(selectIncludesIcon(sqlOf(AssistantSubagentDefMapper.class, "selectByTenantAndIds",
            String.class, java.util.Collection.class)))
            .as("selectByTenantAndIds 必须带 icon 列").isTrue();
    }

    @Test
    void 专家图标列_实体推导列与基线DDL一致() throws Exception {
        MybatisConfiguration configuration = new MybatisConfiguration();
        TableInfo info = TableInfoHelper.initTableInfo(new MapperBuilderAssistant(configuration, ""),
            AssistantSubagentDef.class);
        List<String> columns = new ArrayList<>();
        columns.add(info.getKeyColumn());
        for (TableFieldInfo field : info.getFieldList()) {
            columns.add(field.getColumn());
        }
        assertThat(columns).as("MyBatis-Plus 推导列必须含 icon").contains("icon");

        String baseline = Files.readString(backendRoot().resolve("script/sql/baseline/01_schema.sql"),
            StandardCharsets.UTF_8);
        String defTable = tableBlock(baseline, "assistant_subagent_def");
        assertThat(defTable).as("baseline 01_schema.sql 的 assistant_subagent_def 必须有 icon varchar(64)")
            .containsPattern(Pattern.compile("(?m)^\\s*icon\\s+character varying\\(64\\)"));
        String migration = Files.readString(
            backendRoot().resolve("script/sql/migration/20261222_expert_icon.sql"), StandardCharsets.UTF_8);
        assertThat(migration).contains("ADD COLUMN IF NOT EXISTS icon character varying(64)");
    }

    private static List<String> splitTopLevel(String text) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        boolean inQuote = false;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\'') {
                inQuote = !inQuote;
                cur.append(ch);
            } else if (!inQuote && (ch == '(' || ch == '{')) {
                depth++;
                cur.append(ch);
            } else if (!inQuote && (ch == ')' || ch == '}')) {
                depth--;
                cur.append(ch);
            } else if (!inQuote && depth == 0 && ch == ',') {
                parts.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        if (!cur.toString().trim().isEmpty()) {
            parts.add(cur.toString().trim());
        }
        return parts;
    }

    private static int matchingParen(String text, int openIndex) {
        int depth = 0;
        for (int i = openIndex; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        throw new AssertionError("括号不匹配: " + text);
    }

    private static boolean selectIncludesIcon(String sql) {
        String normalized = norm(sql).replaceFirst("^<script>", "").trim();
        if (normalized.toUpperCase(Locale.ROOT).startsWith("SELECT *")) {
            return true;
        }
        int from = normalized.toUpperCase(Locale.ROOT).indexOf(" FROM ");
        if (from < 0) {
            return false;
        }
        String selectList = normalized.substring("SELECT ".length(), from);
        return Pattern.compile("(?i)(^|,)\\s*icon\\s*(,|$)").matcher(selectList).find();
    }

    private static String tableBlock(String schema, String table) {
        Matcher m = Pattern.compile("CREATE TABLE (?:IF NOT EXISTS )?(?:public\\.)?" + Pattern.quote(table)
            + "\\s*\\(([\\s\\S]*?)\\n\\);").matcher(schema);
        assertThat(m.find()).as("schema 中找不到表 %s 建表语句", table).isTrue();
        return m.group(1);
    }

    @Test
    void 专家模式一期DDL_基线迁移deploy与verify同步新列新表新权限点() throws IOException {
        Path backend = backendRoot();
        Path repo = backend.getParent();
        String baseline01 = Files.readString(backend.resolve("script/sql/baseline/01_schema.sql"),
            StandardCharsets.UTF_8);
        assertThat(baseline01).contains("category character varying(32)")
            .contains("tags jsonb DEFAULT '[]'::jsonb NOT NULL")
            .contains("quick_prompts jsonb DEFAULT '[]'::jsonb NOT NULL")
            .contains("publish_status character varying(16)")
            .contains("owner_id bigint")
            .contains("source_kind character varying(16) DEFAULT 'manual'::character varying NOT NULL")
            .contains("version integer DEFAULT 1 NOT NULL")
            .contains("published_snapshot jsonb")
            .contains("snapshot_sha256 character varying(64)")
            .contains("lock_version integer DEFAULT 0 NOT NULL")
            .contains("published_at timestamp without time zone")
            .contains("expert_id bigint")
            .contains("CREATE TABLE public.assistant_expert_review")
            .contains("action character varying(16) NOT NULL")
            .contains("reason character varying(500)")
            .contains("operator_id bigint");
        String baseline02 = Files.readString(backend.resolve("script/sql/baseline/02_reference.sql"),
            StandardCharsets.UTF_8);
        assertThat(baseline02).contains("smartdock:assistant:expert:review");
        String baseline04 = Files.readString(backend.resolve("script/sql/baseline/04_role_menu.sql"),
            StandardCharsets.UTF_8);
        assertThat(baseline04).contains("UNION ALL SELECT '12083'");

        Path migration = backend.resolve("script/sql/migration/20261221_expert_autoread.sql");
        assertThat(migration).exists();
        String mig = Files.readString(migration, StandardCharsets.UTF_8);
        assertThat(mig).contains("ADD COLUMN IF NOT EXISTS publish_status")
            .contains("ADD COLUMN IF NOT EXISTS published_snapshot")
            .contains("ADD COLUMN IF NOT EXISTS expert_id")
            .contains("CREATE TABLE IF NOT EXISTS public.assistant_expert_review")
            .contains("CREATE INDEX IF NOT EXISTS")
            .contains("ON CONFLICT DO NOTHING")
            .contains("smartdock:assistant:expert:review")
            .contains("'12083'");

        Path initdb = repo.resolve("deploy/sql/initdb");
        String deploy01 = Files.readString(initdb.resolve("01_schema.sql"), StandardCharsets.UTF_8);
        assertThat(deploy01).contains("CREATE TABLE public.assistant_expert_review")
            .contains("publish_status character varying(16)");
        String deploy02 = Files.readString(initdb.resolve("02_reference.sql"), StandardCharsets.UTF_8);
        assertThat(deploy02).contains("smartdock:assistant:expert:review");
        String deploy04 = Files.readString(initdb.resolve("04_role_menu.sql"), StandardCharsets.UTF_8);
        assertThat(deploy04).contains("UNION ALL SELECT '12083'");
        String deploy08 = Files.readString(initdb.resolve("08_migrations.sql"), StandardCharsets.UTF_8);
        assertThat(deploy08).contains("20261221_expert_autoread.sql")
            .contains("CREATE TABLE IF NOT EXISTS public.assistant_expert_review")
            .contains("smartdock:assistant:expert:review");
        String verify = Files.readString(repo.resolve("deploy/sql/verify-schema.sql"), StandardCharsets.UTF_8);
        assertThat(verify).contains("public.assistant_expert_review")
            .contains("public.assistant_conversation.expert_id")
            .contains("smartdock:assistant:expert:review");
    }

    @Test
    void DDL三处同步_基线迁移deploy与verify清单() throws IOException {
        Path backend = backendRoot();
        Path repo = backend.getParent();
        String baseline01 = Files.readString(backend.resolve("script/sql/baseline/01_schema.sql"),
            StandardCharsets.UTF_8);
        for (String table : new String[] {"assistant_subagent_def", "assistant_subagent_run",
            "assistant_subagent_event", "assistant_web_search_log"}) {
            assertThat(baseline01).as("baseline 01 缺少表 %s", table)
                .contains("CREATE TABLE public." + table);
        }
        assertThat(baseline01).contains("subagent_always_background character(1) DEFAULT '1'::bpchar NOT NULL");
        String baseline02 = Files.readString(backend.resolve("script/sql/baseline/02_reference.sql"),
            StandardCharsets.UTF_8);
        assertThat(baseline02).contains("smartdock:assistant:subagent:edit");

        Path migration = backend.resolve("script/sql/migration/20261219_subagent_search.sql");
        assertThat(migration).exists();
        String mig = Files.readString(migration, StandardCharsets.UTF_8);
        assertThat(mig).contains("ADD COLUMN IF NOT EXISTS subagent_always_background")
            .contains("CREATE TABLE IF NOT EXISTS public.assistant_subagent_def")
            .contains("CREATE TABLE IF NOT EXISTS public.assistant_subagent_run")
            .contains("CREATE TABLE IF NOT EXISTS public.assistant_subagent_event")
            .contains("CREATE TABLE IF NOT EXISTS public.assistant_web_search_log")
            .contains("CREATE INDEX IF NOT EXISTS")
            .contains("ON CONFLICT DO NOTHING")
            .contains("'general-purpose'")
            .contains("'explore'")
            .contains("smartdock:assistant:subagent:edit")
            .contains("UPDATE public.sys_tenant_package p")
            .contains("UNION ALL SELECT '12082'");
        String baseline04 = Files.readString(backend.resolve("script/sql/baseline/04_role_menu.sql"),
            StandardCharsets.UTF_8);
        assertThat(baseline04).contains("UNION ALL SELECT '12082'");
        String deploy04 = Files.readString(repo.resolve("deploy/sql/initdb/04_role_menu.sql"),
            StandardCharsets.UTF_8);
        assertThat(deploy04).contains("UNION ALL SELECT '12082'");

        Path initdb = repo.resolve("deploy/sql/initdb");
        String deploy01 = Files.readString(initdb.resolve("01_schema.sql"), StandardCharsets.UTF_8);
        assertThat(deploy01).contains("CREATE TABLE public.assistant_subagent_def")
            .contains("subagent_always_background character(1) DEFAULT '1'::bpchar NOT NULL");
        String deploy08 = Files.readString(initdb.resolve("08_migrations.sql"), StandardCharsets.UTF_8);
        assertThat(deploy08).contains("20261219_subagent_search.sql")
            .contains("CREATE TABLE IF NOT EXISTS public.assistant_subagent_run")
            .contains("UNION ALL SELECT '12082'");
        String verify = Files.readString(repo.resolve("deploy/sql/verify-schema.sql"), StandardCharsets.UTF_8);
        for (String table : new String[] {"assistant_subagent_def", "assistant_subagent_run",
            "assistant_subagent_event", "assistant_web_search_log"}) {
            assertThat(verify).as("verify-schema 缺少 %s", table).contains("public." + table);
        }
    }

    @Test
    void 二期图标DDL三处同步_verify清单含icon() throws IOException {
        Path backend = backendRoot();
        Path repo = backend.getParent();
        String baseline01 = Files.readString(backend.resolve("script/sql/baseline/01_schema.sql"),
            StandardCharsets.UTF_8);
        assertThat(baseline01).contains("icon character varying(64)");
        Path migration = backend.resolve("script/sql/migration/20261222_expert_icon.sql");
        assertThat(migration).exists();
        assertThat(Files.readString(migration, StandardCharsets.UTF_8))
            .contains("ADD COLUMN IF NOT EXISTS icon character varying(64)");
        Path initdb = repo.resolve("deploy/sql/initdb");
        assertThat(Files.readString(initdb.resolve("01_schema.sql"), StandardCharsets.UTF_8))
            .contains("icon character varying(64)");
        assertThat(Files.readString(initdb.resolve("08_migrations.sql"), StandardCharsets.UTF_8))
            .contains("20261222_expert_icon.sql")
            .contains("ADD COLUMN IF NOT EXISTS icon character varying(64)");
        String verify = Files.readString(repo.resolve("deploy/sql/verify-schema.sql"), StandardCharsets.UTF_8);
        assertThat(verify).as("verify-schema 关键列自检清单缺 icon（漏跑 20261222_expert_icon.sql 时应报）")
            .contains("public.assistant_subagent_def.icon");
    }
}
