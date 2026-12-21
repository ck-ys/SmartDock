package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.engine.conversion.ConversionException;
import com.smartdock.assistant.engine.conversion.ConversionQueuePort;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.mapper.AssistantConversionSettingMapper;
import com.smartdock.assistant.mapper.AssistantConversionTaskMapper;
import com.smartdock.assistant.mapper.AssistantConversionWorkerMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 转换服务项目口径（契约 §3.8 / Q5）：归档项目提交转换按 THREAD 拒绝并带同一人话；
 * 解析器 404 翻成 THREAD；项目任务走共享目录（非项目解题目录）。
 */
@Tag("local")
class AssistantConversionProjectScopeTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String THREAD = "th-conv-proj";
    private static final Long FOLDER_ID = 88L;
    private static final String PROJECT_KEY = "wk-conv-proj";

    private final AssistantConversionTaskMapper tasks = mock(AssistantConversionTaskMapper.class);
    private final AssistantConversionWorkerMapper workers = mock(AssistantConversionWorkerMapper.class);
    private final AssistantConversionSettingMapper settings = mock(AssistantConversionSettingMapper.class);
    private final AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
    private final ConversionQueuePort queue = mock(ConversionQueuePort.class);
    private final WorkspaceManager workspaceManager = mock(WorkspaceManager.class);
    private final AssistantWorkspaceScopeResolver resolver = mock(AssistantWorkspaceScopeResolver.class);

    private AssistantConversionService svc(Path base) {
        when(workspaceManager.getWorkspace()).thenReturn(base);
        when(queue.providerName()).thenReturn("memory");
        when(queue.healthy()).thenReturn(true);
        when(settings.selectGlobal()).thenReturn(null);
        AssistantConversation own = new AssistantConversation();
        own.setUserId(USER);
        own.setTenantId(TENANT);
        own.setThreadId(THREAD);
        own.setFolderId(FOLDER_ID);
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(own);
        return new AssistantConversionService(tasks, workers, settings, conversations, queue, workspaceManager,
            true, 120, 3, 60, resolver);
    }

    private static WorkspaceScope scope(boolean archived) {
        AssistantFolder f = new AssistantFolder();
        f.setId(FOLDER_ID);
        f.setTenantId(TENANT);
        f.setUserId(USER);
        f.setWorkspaceKey(PROJECT_KEY);
        f.setIsArchived(archived ? "1" : "0");
        return new WorkspaceScope(PROJECT_KEY, THREAD, FOLDER_ID, archived, f);
    }

    @Test
    void 归档项目_提交转换按THREAD拒绝且不下单不入队(@TempDir Path base) {
        when(resolver.resolve(TENANT, USER, THREAD)).thenReturn(scope(true));

        ConversionException e = org.junit.jupiter.api.Assertions.assertThrows(ConversionException.class,
            () -> svc(base).submit(TENANT, USER, THREAD, "Q4.pptx", "pdf"));

        assertThat(e.code()).isEqualTo("THREAD");
        assertThat(e.getMessage()).isEqualTo("项目已归档（只读回放），请先恢复项目后再操作");
        verify(tasks, never()).insertOne(any());
        verify(queue, never()).publish(any());
    }

    @Test
    void 解析器404_翻译成THREAD拒绝(@TempDir Path base) {
        when(resolver.resolve(TENANT, USER, THREAD))
            .thenThrow(WorkspaceFileException.notFound("项目不存在或无权访问"));

        ConversionException e = org.junit.jupiter.api.Assertions.assertThrows(ConversionException.class,
            () -> svc(base).submit(TENANT, USER, THREAD, "Q4.pptx", "pdf"));

        assertThat(e.code()).isEqualTo("THREAD");
        assertThat(e.getMessage()).isEqualTo("项目不存在或无权访问");
        verify(tasks, never()).insertOne(any());
        verify(queue, never()).publish(any());
    }

    @Test
    void 归档项目_旧10参构造不识别项目时按THREAD拒绝failClosed(@TempDir Path base) {
        when(workspaceManager.getWorkspace()).thenReturn(base);
        when(queue.providerName()).thenReturn("memory");
        when(queue.healthy()).thenReturn(true);
        when(settings.selectGlobal()).thenReturn(null);
        AssistantConversation own = new AssistantConversation();
        own.setUserId(USER);
        own.setTenantId(TENANT);
        own.setThreadId(THREAD);
        own.setFolderId(FOLDER_ID);
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(own);
        AssistantConversionService legacy = new AssistantConversionService(tasks, workers, settings, conversations,
            queue, workspaceManager, true, 120, 3, 60);

        ConversionException e = org.junit.jupiter.api.Assertions.assertThrows(ConversionException.class,
            () -> legacy.submit(TENANT, USER, THREAD, "Q4.pptx", "pdf"));

        assertThat(e.code()).isEqualTo("THREAD");
        assertThat(e.getMessage()).contains("项目不存在或无权访问");
    }
}
