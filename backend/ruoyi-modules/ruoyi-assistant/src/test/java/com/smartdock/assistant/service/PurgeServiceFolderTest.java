package com.smartdock.assistant.service;

import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantActionMapper;
import com.smartdock.assistant.mapper.AssistantAttachmentMapper;
import com.smartdock.assistant.mapper.AssistantCompactionMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunIssueMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.mapper.AssistantSubagentEventMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.mapper.AssistantWebSearchLogMapper;
import com.smartdock.mission.mapper.NoticeMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 个人清除同步删项目行（契约 §4.3）：仅会话类清除、且 assistant_folder 表存在时按租户+用户删；
 * 表不存在 / 探表异常时跳过不炸事务；非会话类清除不碰项目表；categories 为 null（全清）包含会话类。
 */
@Tag("local")
class PurgeServiceFolderTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String DELETE_FOLDER = "DELETE FROM assistant_folder WHERE tenant_id=? AND user_id=?";

    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
    private final AssistantActionMapper actionMapper = mock(AssistantActionMapper.class);
    private final AssistantAttachmentMapper attachmentMapper = mock(AssistantAttachmentMapper.class);
    private final AssistantCompactionMapper compactionMapper = mock(AssistantCompactionMapper.class);
    private final AssistantRunIssueMapper issueMapper = mock(AssistantRunIssueMapper.class);
    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final NoticeMapper noticeMapper = mock(NoticeMapper.class);
    private final AssistantSubagentRunMapper subagentRunMapper = mock(AssistantSubagentRunMapper.class);
    private final AssistantSubagentEventMapper subagentEventMapper = mock(AssistantSubagentEventMapper.class);
    private final AssistantWebSearchLogMapper webSearchLogMapper = mock(AssistantWebSearchLogMapper.class);

    private PurgeService svc() {
        return new PurgeService(messageMapper, conversationMapper, runMapper, actionMapper,
            attachmentMapper, compactionMapper, issueMapper, jdbcTemplate,
            mock(com.smartdock.assistant.mapper.AssistantMemoryMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantMemoryPrefMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantMemoryAutoTaskMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantUserPrefMapper.class),
            noticeMapper,
            mock(com.smartdock.assistant.mapper.AutomationMapper.class),
            mock(com.smartdock.assistant.mapper.AutomationRunMapper.class),
            mock(WorkspaceTrashLedger.class),
            subagentRunMapper, subagentEventMapper, webSearchLogMapper);
    }

    private void folderTableProbe(boolean exists) {
        when(jdbcTemplate.queryForObject(anyString(), eq(Boolean.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            return sql.contains("assistant_folder") && exists;
        });
    }

    @Test
    void 会话类清除_表存在时按租户与用户删项目行() {
        folderTableProbe(true);
        when(conversationMapper.purgeUser(TENANT, USER)).thenReturn(2);

        PurgeService.CleanupCounts c = svc().purgePersonal(TENANT, USER, Set.of("conversations"));

        assertThat(c.conversations()).isEqualTo(2);
        verify(jdbcTemplate).update(DELETE_FOLDER, TENANT, USER);
    }

    @Test
    void 非会话类清除_不探项目表也不删项目行() {
        folderTableProbe(true);
        when(messageMapper.purgeUser(TENANT, USER)).thenReturn(3);

        svc().purgePersonal(TENANT, USER, Set.of("messages"));
        svc().purgePersonal(TENANT, USER, Set.of("memory"));

        verify(jdbcTemplate, never()).update(eq(DELETE_FOLDER), eq(TENANT), eq(USER));
        verify(jdbcTemplate, never()).update(contains("assistant_folder"), anyString(), eq(USER));
        verify(jdbcTemplate, never()).queryForObject(contains("assistant_folder"), eq(Boolean.class));
    }

    @Test
    void 探表为false_跳过删除且不抛() {
        folderTableProbe(false);
        when(conversationMapper.purgeUser(TENANT, USER)).thenReturn(1);

        PurgeService.CleanupCounts c = svc().purgePersonal(TENANT, USER, Set.of("conversations"));

        assertThat(c.conversations()).isEqualTo(1);
        verify(jdbcTemplate, never()).update(eq(DELETE_FOLDER), eq(TENANT), eq(USER));
    }

    @Test
    void 探表抛异常_按表不存在处理不炸事务() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Boolean.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            if (sql.contains("assistant_folder")) {
                throw new IllegalStateException("relation assistant_folder does not exist");
            }
            return false;
        });
        when(conversationMapper.purgeUser(TENANT, USER)).thenReturn(4);

        PurgeService.CleanupCounts c = svc().purgePersonal(TENANT, USER, Set.of("conversations"));

        assertThat(c.conversations()).isEqualTo(4);
        verify(jdbcTemplate, never()).update(eq(DELETE_FOLDER), eq(TENANT), eq(USER));
    }

    @Test
    void categories为null全清_包含会话类也删项目行() {
        folderTableProbe(true);

        svc().purgePersonal(TENANT, USER, null);

        verify(jdbcTemplate).update(DELETE_FOLDER, TENANT, USER);
    }
}
