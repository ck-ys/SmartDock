package com.smartdock.risk.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.risk.domain.SensitiveWord;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import com.smartdock.risk.domain.vo.SensitiveWordStatsVo;
import com.smartdock.risk.mapper.RiskEventMapper;
import com.smartdock.risk.mapper.SensitiveWordMapper;
import com.smartdock.risk.mapper.WordFpFeedbackMapper;
import com.smartdock.risk.service.SensitiveWordFilterService;
import com.smartdock.risk.service.SensitiveWordInputPolicy;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.mockito.ArgumentCaptor;

/**
 * Q5.8（2026-12-29 缺陷审计）：敏感词统计按「当前生效规则数」口径——
 * 启用且场景含表单/文件才生效；暂停聊天的词、停用词、未配置场景的存量聊天词都不计入生效与动作统计。
 */
@Tag("local")
class SensitiveWordStatsUnitTest {

    @BeforeAll
    static void initTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(
            new MybatisConfiguration(), "sensitive-word-stats");
        TableInfoHelper.initTableInfo(assistant, SensitiveWord.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void statsCountOnlyEffectiveFormOrFileRules() {
        SensitiveWordMapper wordMapper = mock(SensitiveWordMapper.class);
        when(wordMapper.selectList(any())).thenReturn(List.of(
            row("1", "FORM", "BLOCK"),
            row("1", "FILE,CHAT", "REVIEW"),
            row("1", "FORM", "MASK"),
            row("1", "CHAT", "BLOCK"),
            row("0", "FORM", "BLOCK"),
            row("1", null, "REVIEW"),
            row("1", "form", "REVIEW")));
        SensitiveWordServiceImpl service = new SensitiveWordServiceImpl(
            wordMapper,
            mock(SensitiveWordInputPolicy.class),
            mock(SensitiveWordFilterService.class),
            mock(RiskEventMapper.class),
            mock(WordFpFeedbackMapper.class));

        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<List<SensitiveWord>>) inv.getArgument(0)).get());

            SensitiveWordStatsVo vo = service.stats();

            assertThat(vo.getTotal()).isEqualTo(7L);
            assertThat(vo.getEnabled()).as("生效规则数（表单/文件场景且启用）").isEqualTo(4L);
            assertThat(vo.getActionMask()).isEqualTo(1L);
            assertThat(vo.getActionBlock()).isEqualTo(1L);
            assertThat(vo.getActionReview()).isEqualTo(2L);
        }
    }

    @Test
    void effectiveRuleMatchesExactSceneTokenIgnoringCase() {
        assertThat(SensitiveWordServiceImpl.isEffectiveRule(row("1", "FORMATTED", "BLOCK"))).isFalse();
        assertThat(SensitiveWordServiceImpl.isEffectiveRule(row("1", "form,CHAT", "BLOCK"))).isTrue();
        assertThat(SensitiveWordServiceImpl.isEffectiveRule(row("1", "FILE", "BLOCK"))).isTrue();
        assertThat(SensitiveWordServiceImpl.isEffectiveRule(row("1", "CHAT", "BLOCK"))).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void statsQueryIncludesPlatformSharedWords() {
        SensitiveWordMapper wordMapper = mock(SensitiveWordMapper.class);
        when(wordMapper.selectList(any())).thenReturn(List.of());
        SensitiveWordServiceImpl service = new SensitiveWordServiceImpl(
            wordMapper,
            mock(SensitiveWordInputPolicy.class),
            mock(SensitiveWordFilterService.class),
            mock(RiskEventMapper.class),
            mock(WordFpFeedbackMapper.class));
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getTenantId).thenReturn("T1");
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<List<SensitiveWord>>) inv.getArgument(0)).get());
            service.stats();
            ArgumentCaptor<LambdaQueryWrapper<SensitiveWord>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
            verify(wordMapper).selectList(captor.capture());
            assertThat(captor.getValue().getSqlSegment()).contains("tenant_id");
            assertThat(captor.getValue().getParamNameValuePairs().values()).contains("T1", "000000");
        }
    }

    private static SensitiveWord row(String enabled, String scene, String action) {
        SensitiveWord w = new SensitiveWord();
        w.setWordId(1L);
        w.setTenantId("000000");
        w.setWordText("占位词");
        w.setEnabled(enabled);
        w.setScene(scene);
        w.setAction(action);
        w.setDelFlag("0");
        return w;
    }
}
