package com.smartdock.mission.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.mission.domain.Audit;
import com.smartdock.mission.domain.Submission;
import com.smartdock.mission.domain.Task;
import com.smartdock.mission.mapper.AuditMapper;
import com.smartdock.mission.mapper.SubmissionMapper;
import com.smartdock.mission.mapper.TaskMapper;
import com.smartdock.mission.support.SubjectNameResolver;
import com.smartdock.profile.ProfileEventPublisher;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q5.6（2026-12-29 缺陷审计）：审核轨迹批量回填 auditorName，无值时保持 null 供前端回退数字 ID。
 */
@Tag("local")
class AuditServiceAuditorNameTest {

    @BeforeAll
    static void initTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(
            new MybatisConfiguration(), "audit-auditor-name");
        TableInfoHelper.initTableInfo(assistant, Audit.class);
        TableInfoHelper.initTableInfo(assistant, Submission.class);
        TableInfoHelper.initTableInfo(assistant, Task.class);
    }

    @Test
    void trailOfBatchFillsAuditorNameAndLeavesUnknownNull() {
        AuditMapper auditMapper = mock(AuditMapper.class);
        SubmissionMapper submissionMapper = mock(SubmissionMapper.class);
        TaskMapper taskMapper = mock(TaskMapper.class);
        NoticeService noticeService = mock(NoticeService.class);
        ProfileEventPublisher eventPublisher = mock(ProfileEventPublisher.class);
        SubjectNameResolver resolver = mock(SubjectNameResolver.class);
        AuditService service = new AuditService(auditMapper, submissionMapper, taskMapper,
            noticeService, eventPublisher, resolver);

        long me = 7L;
        Submission submission = new Submission();
        submission.setId(100L);
        submission.setTaskId(1L);
        submission.setSubmitterUserId(9L);
        when(submissionMapper.selectById(100L)).thenReturn(submission);
        Task task = new Task();
        task.setId(1L);
        task.setPublisherUserId(me);
        when(taskMapper.selectById(1L)).thenReturn(task);
        when(auditMapper.selectList(any())).thenReturn(List.of(
            audit(1L, 7L),
            audit(2L, 8L),
            audit(3L, 7L),
            audit(4L, 999L)));
        when(resolver.resolveBatch(anyCollection())).thenReturn(Map.of(7L, "审核员甲", 8L, "审核员乙"));

        List<Audit> trail = service.trailOf(100L, me);

        assertThat(trail).extracting(Audit::getAuditorName)
            .containsExactly("审核员甲", "审核员乙", "审核员甲", null);
        verify(resolver).resolveBatch(anyCollection());
    }

    private static Audit audit(Long id, Long auditorUserId) {
        Audit a = new Audit();
        a.setId(id);
        a.setSubmissionId(100L);
        a.setAuditorUserId(auditorUserId);
        return a;
    }
}
