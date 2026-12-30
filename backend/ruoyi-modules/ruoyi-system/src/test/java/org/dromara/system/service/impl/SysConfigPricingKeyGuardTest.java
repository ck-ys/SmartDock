package org.dromara.system.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.domain.bo.SysConfigBo;
import org.dromara.system.domain.vo.SysConfigVo;
import org.dromara.system.mapper.SysConfigMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-12-30 定价中心 Q2/Q4：通用参数配置对定价键的保护与倍率下限校验下沉。
 * 定价键只能由定价中心经 SysConfigMapper 直查直写，通用 /system/config 一律拒绝。
 */
@Tag("local")
class SysConfigPricingKeyGuardTest {

    private final SysConfigMapper mapper = mock(SysConfigMapper.class);
    private final SysConfigServiceImpl service = new SysConfigServiceImpl(mapper);

    @BeforeAll
    static void initLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysConfig.class);
    }

    @Test
    void 定价键识别_覆盖四类前缀与pending_不误伤普通键() {
        assertThat(SysConfigServiceImpl.isPricingKey("ai.credit.standard-multiplier")).isTrue();
        assertThat(SysConfigServiceImpl.isPricingKey("ai.credit.standard-multiplier.pending")).isTrue();
        assertThat(SysConfigServiceImpl.isPricingKey("ai.credit.provider-multiplier.ZHIPU")).isTrue();
        assertThat(SysConfigServiceImpl.isPricingKey("ai.credit.provider-multiplier.ZHIPU.pending")).isTrue();
        assertThat(SysConfigServiceImpl.isPricingKey("ai.credit.model-multiplier.ZHIPU.glm-5.3")).isTrue();
        assertThat(SysConfigServiceImpl.isPricingKey("ai.credit.cost.ZHIPU.glm-5.3.pending")).isTrue();

        assertThat(SysConfigServiceImpl.isPricingKey("ai.credit.platform-factor")).isFalse();
        assertThat(SysConfigServiceImpl.isPricingKey("ai.credit.standard-multiplier-x")).isFalse();
        assertThat(SysConfigServiceImpl.isPricingKey("sys.account.registerUser")).isFalse();
        assertThat(SysConfigServiceImpl.isPricingKey(null)).isFalse();
    }

    @Test
    void 按键读取定价键_403且不查库() {
        assertThatThrownBy(() -> service.selectConfigByKey("ai.credit.standard-multiplier"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("定价中心")
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(403);
        verify(mapper, never()).selectOne(any());
    }

    @Test
    void 按id读取定价行_403_普通行照常返回() {
        SysConfigVo pricing = new SysConfigVo();
        pricing.setConfigId(1L);
        pricing.setConfigKey("ai.credit.cost.ZHIPU.glm-5.3");
        when(mapper.selectVoById(1L)).thenReturn(pricing);
        assertThatThrownBy(() -> service.selectConfigById(1L))
            .isInstanceOf(ServiceException.class)
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(403);

        SysConfigVo normal = new SysConfigVo();
        normal.setConfigId(2L);
        normal.setConfigKey("sys.account.registerUser");
        when(mapper.selectVoById(2L)).thenReturn(normal);
        assertThat(service.selectConfigById(2L)).isSameAs(normal);
    }

    @Test
    void 新增定价键_合法值403_非法值400_且都不落库() {
        assertThatThrownBy(() -> service.insertConfig(bo("ai.credit.standard-multiplier", "1.666667")))
            .isInstanceOf(ServiceException.class)
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(403);
        assertThatThrownBy(() -> service.insertConfig(bo("ai.credit.provider-multiplier.ZHIPU", "0.9")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不能小于 1")
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(400);
        assertThatThrownBy(() -> service.insertConfig(bo("ai.credit.model-multiplier.ZHIPU.glm-5.3", "abc")))
            .isInstanceOf(ServiceException.class)
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(400);
        assertThatThrownBy(() -> service.insertConfig(bo("ai.credit.cost.ZHIPU.glm-5.3", "USD|1|2|3")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("成本价")
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(400);
        assertThatThrownBy(() -> service.insertConfig(bo("ai.credit.cost.ZHIPU.glm-5.3", "CNY|1|-2|3")))
            .isInstanceOf(ServiceException.class)
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(400);
        verify(mapper, never()).insert(any(SysConfig.class));
    }

    @Test
    void 编辑定价键_403_按id改定价行也403() {
        assertThatThrownBy(() -> service.updateConfig(bo("ai.credit.standard-multiplier.pending", "1.5|2027-01-01T00:00:00+08:00|促销")))
            .isInstanceOf(ServiceException.class)
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(403);

        SysConfigBo byId = bo("sys.account.registerUser", "true");
        byId.setConfigId(9L);
        SysConfig pricingRow = new SysConfig();
        pricingRow.setConfigId(9L);
        pricingRow.setConfigKey("ai.credit.cost.ZHIPU.glm-5.3");
        when(mapper.selectById(9L)).thenReturn(pricingRow);
        assertThatThrownBy(() -> service.updateConfig(byId))
            .isInstanceOf(ServiceException.class)
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(403);
        verify(mapper, never()).updateById(any(SysConfig.class));
    }

    @Test
    void 删除定价行_403且不删库() {
        SysConfig row = new SysConfig();
        row.setConfigId(5L);
        row.setConfigKey("ai.credit.model-multiplier.ZHIPU.glm-5.3");
        when(mapper.selectByIds(List.of(5L))).thenReturn(List.of(row));
        assertThatThrownBy(() -> service.deleteConfigByIds(List.of(5L)))
            .isInstanceOf(ServiceException.class)
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(403);
        verify(mapper, never()).deleteByIds(any());
    }

    @Test
    void 唯一性检查遇定价键_直接403_不泄漏是否存在() {
        assertThatThrownBy(() -> service.checkConfigKeyUnique(bo("ai.credit.cost.ZHIPU.glm-5.3", "CNY|1|1|1")))
            .isInstanceOf(ServiceException.class)
            .extracting(e -> ((ServiceException) e).getCode()).isEqualTo(403);
        verify(mapper, never()).exists(any());
    }

    @Test
    void 列表查询_SQL层排除定价键前缀() {
        when(mapper.selectVoList(any())).thenReturn(List.of());
        service.selectConfigList(new SysConfigBo());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<SysConfig>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectVoList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertThat(sql).contains("config_key NOT LIKE");
        assertThat(captor.getValue().getParamNameValuePairs().values())
            .contains("ai.credit.standard-multiplier", "ai.credit.standard-multiplier.%",
                "ai.credit.provider-multiplier.%", "ai.credit.model-multiplier.%", "ai.credit.cost.%");
    }

    private static SysConfigBo bo(String key, String value) {
        SysConfigBo bo = new SysConfigBo();
        bo.setConfigKey(key);
        bo.setConfigValue(value);
        bo.setConfigName("test");
        return bo;
    }
}
