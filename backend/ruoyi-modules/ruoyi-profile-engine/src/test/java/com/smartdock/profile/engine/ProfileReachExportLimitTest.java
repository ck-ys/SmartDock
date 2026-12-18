package com.smartdock.profile.engine;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.profile.domain.ProfileSegment;
import com.smartdock.profile.domain.ProfileSegmentMember;
import com.smartdock.profile.mapper.ProfileSegmentMapper;
import com.smartdock.profile.mapper.ProfileSegmentMemberMapper;
import com.smartdock.profile.query.ProfileSegmentExportCountVo;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 分群导出行数上限(批12 D6-Q5)：5 万行内放行、5 万零 1 行拒绝；
 * 拒绝发生在整表读进内存之前(selectList 从未被调用)。
 */
@Tag("local")
class ProfileReachExportLimitTest {

    private static final long SEGMENT_ID = 8801L;
    private static final long RUN_ID = 9901L;

    @BeforeAll
    static void initMybatisTableCache() {
        // LambdaQueryWrapper 的 lambda 列解析依赖 MyBatis 表缓存, 纯单测须手工登记
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ProfileSegmentMember.class);
    }

    private final ProfileSegmentMapper segmentMapper = Mockito.mock(ProfileSegmentMapper.class);
    private final ProfileSegmentMemberMapper memberMapper = Mockito.mock(ProfileSegmentMemberMapper.class);
    private final ProfileReachService service = new ProfileReachService(
        null, null, segmentMapper, memberMapper, null, null, null, null, null);

    @BeforeEach
    void stubSegment() {
        ProfileSegment segment = new ProfileSegment();
        segment.setSegmentId(SEGMENT_ID);
        segment.setTenantId("000000");
        segment.setLastRunId(RUN_ID);
        when(segmentMapper.selectById(SEGMENT_ID)).thenReturn(segment);
    }

    @Test
    void 计数五万行_未超限() {
        when(memberMapper.selectCount(any())).thenReturn(50_000L);

        ProfileSegmentExportCountVo vo = service.exportCount(SEGMENT_ID);

        assertThat(vo.getCount()).isEqualTo(50_000L);
        assertThat(vo.getLimit()).isEqualTo(50_000);
        assertThat(vo.isOverLimit()).isFalse();
    }

    @Test
    void 计数五万零一行_超限() {
        when(memberMapper.selectCount(any())).thenReturn(50_001L);

        ProfileSegmentExportCountVo vo = service.exportCount(SEGMENT_ID);

        assertThat(vo.getCount()).isEqualTo(50_001L);
        assertThat(vo.isOverLimit()).isTrue();
    }

    @Test
    void 导出超限_在读取整表之前拒绝_并报真实行数与上限() {
        when(memberMapper.selectCount(any())).thenReturn(50_001L);

        assertThatThrownBy(() -> service.export(SEGMENT_ID, true))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("50001")
            .hasMessageContaining("50000")
            .hasMessageContaining("离线导出");
        verify(memberMapper, never()).selectList(any());
    }

    @Test
    void 未评估的分群_计数为零且不查成员表() {
        ProfileSegment fresh = new ProfileSegment();
        fresh.setSegmentId(SEGMENT_ID);
        fresh.setTenantId("000000");
        fresh.setLastRunId(null);
        when(segmentMapper.selectById(SEGMENT_ID)).thenReturn(fresh);

        ProfileSegmentExportCountVo vo = service.exportCount(SEGMENT_ID);

        assertThat(vo.getCount()).isZero();
        assertThat(vo.isOverLimit()).isFalse();
        verify(memberMapper, never()).selectCount(any());
    }
}
