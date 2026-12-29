package com.smartdock.mission.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.mission.domain.Notice;
import com.smartdock.mission.mapper.NoticeMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q6.2 / Q6.3（2026-12-29 缺陷审计）：归档通知不再进入「我的消息」列表，也不计入未读数。
 * 归档行保留原 read_flag='0'，所以只在查询层加 archived='0' 过滤。
 */
@Tag("local")
class NoticeServiceArchivedFilterTest {

    @BeforeAll
    static void initTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(
            new MybatisConfiguration(), "notice-archived-filter");
        TableInfoHelper.initTableInfo(assistant, Notice.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void myNoticesAndUnreadCountExcludeArchivedRows() {
        NoticeMapper mapper = mock(NoticeMapper.class);
        when(mapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(new Page<Notice>());
        when(mapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        NoticeService service = new NoticeService(mapper);

        service.myNotices(null, "PROFILE_REACH", new PageQuery(10, 1), 7L);
        service.unreadCount(7L);

        ArgumentCaptor<AbstractWrapper<Notice, String, ?>> pageCaptor = ArgumentCaptor.forClass(AbstractWrapper.class);
        verify(mapper).selectPage(any(Page.class), pageCaptor.capture());
        AbstractWrapper<Notice, String, ?> pageWrapper = pageCaptor.getValue();
        assertThat(pageWrapper.getSqlSegment()).contains("archived").contains("notice_type");
        assertThat(pageWrapper.getParamNameValuePairs().values()).contains(7L, "0", "PROFILE_REACH");

        ArgumentCaptor<AbstractWrapper<Notice, String, ?>> countCaptor = ArgumentCaptor.forClass(AbstractWrapper.class);
        verify(mapper).selectCount(countCaptor.capture());
        AbstractWrapper<Notice, String, ?> countWrapper = countCaptor.getValue();
        assertThat(countWrapper.getSqlSegment()).contains("archived");
        // 未读条件 read_flag='0' 与归档条件 archived='0' 同时存在
        assertThat(countWrapper.getParamNameValuePairs().values().stream().filter("0"::equals).count()).isEqualTo(2);
    }
}
