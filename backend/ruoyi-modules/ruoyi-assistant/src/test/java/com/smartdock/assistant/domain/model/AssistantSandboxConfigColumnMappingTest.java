package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q17 沙箱资源参数：实体经 MyBatis-Plus 推导出的列名，必须和建表语句对得上。
 *
 * <p>背景（2026-12-17 实测，MyBatis-Plus 3.5.16）：字段 {@code memoryMiB} / {@code diskWatchdogMiB}
 * 不写 {@code @TableField} 时会被推导成 {@code memory_mi_b} / {@code disk_watchdog_mi_b}
 * （每个大写字母前都加下划线），而表里的列是 {@code memory_mib} / {@code disk_watchdog_mib}。
 * 后果是保存与读取都会报「列不存在」；把 mapper mock 掉的单测看不出来，所以要拿真实的推导结果对账。</p>
 */
@Tag("local")
class AssistantSandboxConfigColumnMappingTest {

    @Test
    void 实体推导出的每一列都要出现在建表语句里() throws Exception {
        String ddl = tableDdl(read("backend/script/sql/baseline/01_schema.sql"));
        for (String column : entityColumns()) {
            assertThat(ddl)
                .as("实体列 %s 必须出现在 assistant_sandbox_config 建表语句里", column)
                .containsPattern(Pattern.compile("(?m)^\\s*" + Pattern.quote(column) + "\\s+\\w+"));
        }
    }

    @Test
    void 连续大写的字段要钉死到真实列名() {
        assertThat(entityColumns()).contains("memory_mib", "disk_watchdog_mib");
        assertThat(entityColumns()).doesNotContain("memory_mi_b", "disk_watchdog_mi_b");
    }

    /** 走一遍 MyBatis-Plus 真实的列名推导（与运行时 insert / update / select 用的是同一套规则） */
    private static List<String> entityColumns() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        TableInfo info = TableInfoHelper.initTableInfo(new MapperBuilderAssistant(configuration, ""), AssistantSandboxConfig.class);
        List<String> columns = new ArrayList<>();
        columns.add(info.getKeyColumn());
        for (TableFieldInfo field : info.getFieldList()) {
            columns.add(field.getColumn());
        }
        return columns;
    }

    private static String tableDdl(String schema) {
        Matcher m = Pattern.compile(
            "CREATE TABLE (?:IF NOT EXISTS )?(?:public\\.)?assistant_sandbox_config\\s*\\(([\\s\\S]*?)\\n\\);",
            Pattern.CASE_INSENSITIVE).matcher(schema);
        assertThat(m.find()).as("baseline 01_schema.sql 里要能找到 assistant_sandbox_config 建表语句").isTrue();
        return m.group(1);
    }

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 6 && p != null; i++) {
            if (Files.isDirectory(p.resolve("backend/ruoyi-modules/ruoyi-assistant/src/main"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath() + " 向上没看到 ruoyi-assistant/src/main）");
    }

    private static String read(String relative) throws Exception {
        return Files.readString(repoRoot().resolve(relative), StandardCharsets.UTF_8);
    }
}
