package com.smartdock.mission.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.mission.domain.Submission;
import com.smartdock.mission.domain.Task;
import com.smartdock.mission.mapper.SubmissionMapper;
import com.smartdock.mission.mapper.TaskMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q5.5（2026-12-29 缺陷审计）：任务中心看板 member.pendingAudit 的口径钉死为
 * 「我已提交、等待审核」的条数，而不是「待我审核」的队列。
 */
@Tag("local")
class StatsServiceSemanticsTest {

    @BeforeAll
    static void initTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(
            new MybatisConfiguration(), "stats-service-semantics");
        TableInfoHelper.initTableInfo(assistant, Task.class);
        TableInfoHelper.initTableInfo(assistant, Submission.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pendingAuditCountsMySubmittedSubmissions() {
        TaskMapper taskMapper = mock(TaskMapper.class);
        SubmissionMapper submissionMapper = mock(SubmissionMapper.class);
        NoticeService noticeService = mock(NoticeService.class);
        StatsService service = new StatsService(taskMapper, submissionMapper, noticeService);
        long me = 7L;

        when(taskMapper.selectList(any())).thenReturn(List.of());
        when(submissionMapper.selectList(any())).thenReturn(List.of(
            submission(Submission.STATUS_PENDING_AUDIT),
            submission(Submission.STATUS_PENDING_AUDIT),
            submission(Submission.STATUS_APPROVED),
            submission(Submission.STATUS_REJECTED)));
        when(noticeService.unreadCount(me)).thenReturn(4L);

        Map<String, Object> out = service.overview(me);

        Map<String, Object> member = (Map<String, Object>) out.get("member");
        assertThat(member.get("pendingAudit")).isEqualTo(2L);
        assertThat(member.get("approved")).isEqualTo(1L);
        assertThat(member.get("rejected")).isEqualTo(1L);
        assertThat(member.get("unreadNotices")).isEqualTo(4L);

        // 统计「我的提交」必须按 submitter_user_id = 本人取数，而不是审核队列的「等别人审」
        ArgumentCaptor<Wrapper<Submission>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(submissionMapper, times(2)).selectList(captor.capture());
        Wrapper<Submission> statusQuery = captor.getAllValues().get(1);
        assertThat(statusQuery.getSqlSegment()).contains("submitter_user_id");
        assertThat(((com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?>) statusQuery)
            .getParamNameValuePairs().values()).contains(me);
    }

    private static Submission submission(String status) {
        Submission s = new Submission();
        s.setStatus(status);
        return s;
    }
}
