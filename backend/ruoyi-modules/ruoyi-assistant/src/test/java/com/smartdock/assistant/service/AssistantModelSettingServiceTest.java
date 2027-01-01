package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.model.AssistantModelSetting;
import com.smartdock.assistant.mapper.AssistantModelSettingMapper;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.service.IAiConfigService;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模型默认开放 / 开放范围校验 / 新模型自动追加（2026-12-31 拍板 Q1-1 + Q2-1）单测。
 *
 * <p>纯单测 mock mapper/service，不连库不启 Spring。覆盖：① 无设置行默认 allowUserSwitch="1"；
 * ② 显式 "0" 原样返回；③ 行存在但开关列为 null 视同没设置返回 "1"；④ 新建行未传开关缺省
 * 写 "1"（捕获 upsert 实参）；⑤ 非法 switchScope（缺价 / 停用 / 非本租户 / 非 CHAT / 坏 JSON）
 * 被拒且文案含模型名与原因；⑥ 合法 switchScope 通过、空白串=显式清空、null=保持原值不校验；
 * ⑦ appendToExplicitScope 只追加显式白名单（空范围/已存在/坏 JSON/无行都不写，且只更新
 * switch_scope 列、走 FOR UPDATE 锁行）；⑧ 事件监听在另一测试类。</p>
 *
 * <p>新增 API（appendToExplicitScope）用反射调：改前代码上测试必须能编译、靠断言失败变红，
 * 不能是编译失败。</p>
 */
@Tag("local")
class AssistantModelSettingServiceTest {

    private static final String TENANT = "t-model-setting";
    private static final Long DEFAULT_ID = 10L;

    private final AssistantModelSettingMapper settingMapper = mock(AssistantModelSettingMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final IAiConfigService aiConfigService = mock(IAiConfigService.class);
    private final CapabilityService capabilityService = mock(CapabilityService.class);
    private final AssistantModelSettingService service = new AssistantModelSettingService(
        settingMapper, aiConfigMapper, aiConfigService, capabilityService);

    @BeforeAll
    static void initTableInfo() {
        // Lambda 列解析依赖 TableInfo，纯单测环境先手工初始化
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "assistant-model-setting-test"),
            AssistantModelSetting.class);
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "ai-config-model-setting-test"),
            AiConfig.class);
    }

    // ------------------------------------------------------------------ view 默认值

    @Test
    void 无设置行时默认允许用户自选() {
        when(settingMapper.selectOne(any())).thenReturn(null);

        AssistantModelSettingService.SettingView view = service.view(TENANT);

        assertThat(view.allowUserSwitch()).isEqualTo("1");
    }

    @Test
    void 显式关闭0原样返回() {
        when(settingMapper.selectOne(any())).thenReturn(setting("0", null));

        assertThat(service.view(TENANT).allowUserSwitch()).isEqualTo("0");
    }

    @Test
    void 行存在但开关列为空视同没设置默认允许() {
        when(settingMapper.selectOne(any())).thenReturn(setting(null, null));

        assertThat(service.view(TENANT).allowUserSwitch()).isEqualTo("1");
    }

    // ------------------------------------------------------------------ update 缺省值

    @Test
    void 新建行未传开关传null由mapper首插缺省1() {
        // 2027-01-01 审查回修：service 不再预填 '1'，首插缺省由 mapper VALUES 的 COALESCE 负责；
        // 冲突分支才能保留并发窗口里别人刚写入的显式 '0'
        when(settingMapper.selectOne(any())).thenReturn(null);
        stubDefaultModelValid();

        service.update(TENANT, DEFAULT_ID, null, null, null, null, null);

        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        assertThat(captor.getValue().getAllowUserSwitch()).isNull();
    }

    @Test
    void 已有行未传开关传null由mapper保留原值() {
        // 不回填旧读值：并发窗口内别人改的开关不会被旧值覆盖；mapper COALESCE 保留库中当前值
        when(settingMapper.selectOne(any())).thenReturn(setting("0", null));
        stubDefaultModelValid();

        service.update(TENANT, DEFAULT_ID, null, null, null, null, null);

        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        assertThat(captor.getValue().getAllowUserSwitch()).isNull();
    }

    @Test
    void 已有行未传范围不回填旧值避免覆盖并发追加() {
        // 自动追加在独立事务写 switch_scope；无关保存（只改默认模型）不能把旧读到的范围写回覆盖
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[\"10\"]"));
        stubDefaultModelValid();

        service.update(TENANT, DEFAULT_ID, null, null, null, null, null);

        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        assertThat(captor.getValue().getSwitchScope()).isNull();
    }

    @Test
    void 已有行开关列为空未传开关也传null由mapper冲突分支补1() {
        // Q1-1：列为 null 视同没设置；不预填 "1" 防并发覆盖显式 0，缺省值由 mapper 冲突分支负责
        when(settingMapper.selectOne(any())).thenReturn(setting(null, null));
        stubDefaultModelValid();

        service.update(TENANT, DEFAULT_ID, null, null, null, null, null);

        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        assertThat(captor.getValue().getAllowUserSwitch()).isNull();
    }

    @Test
    void 读取存量数字雪花数组时规范化为字符串数组避免前端精度丢失() {
        when(settingMapper.selectOne(any()))
            .thenReturn(setting("1", "[9200000000000000101]"));

        AssistantModelSettingService.SettingView view = service.view(TENANT);

        assertThat(view.switchScope()).isEqualTo("[\"9200000000000000101\"]");
    }

    @Test
    void 读取存量坏JSON时保持原文交给读取侧failOpen告警() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "oops"));

        assertThat(service.view(TENANT).switchScope()).isEqualTo("oops");
    }

    // ------------------------------------------------------------------ switchScope 校验

    @Test
    void 开放范围含缺价模型被拒且文案带模型名与原因() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[\"10\"]"));
        stubDefaultModelValid();
        when(aiConfigService.listUsableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(usableVo(DEFAULT_ID, "MINIMAX", "M2"),
                blockedVo(20L, "MINIMAX", "M3", "缺积分价：没有独立积分价，也没有人民币价可换算")));

        assertThatThrownBy(() -> service.update(TENANT, DEFAULT_ID, "1", "[10,20]", null, null, null))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("开放范围里有不可选的模型")
            .hasMessageContaining("MiniMax/M3")
            .hasMessageContaining("缺积分价");
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    void 开放范围含别租户非对话停用模型分别给出原因() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[\"10\"]"));
        stubDefaultModelValid();
        when(aiConfigService.listUsableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(usableVo(DEFAULT_ID, "MINIMAX", "M2")));
        when(aiConfigMapper.selectOne(any())).thenReturn(
            null,
            rawConfig(102L, "QWEN", "text-embedding-v3", "1", "EMBEDDING", null),
            rawConfig(103L, "DEEPSEEK", "deepseek-chat", "0", "CHAT", null));

        assertThatThrownBy(() -> service.update(TENANT, DEFAULT_ID, "1", "[101,102,103]", null, null, null))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("模型#101（不是本租户的可用模型）")
            .hasMessageContaining("通义千问/text-embedding-v3（不是对话模型）")
            .hasMessageContaining("DeepSeek/deepseek-chat（已停用）");
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    void 不可选模型超过三个时只列前三个并带总数() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[\"10\"]"));
        stubDefaultModelValid();
        when(aiConfigService.listUsableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(usableVo(DEFAULT_ID, "MINIMAX", "M2")));
        when(aiConfigMapper.selectOne(any())).thenReturn(
            null,
            rawConfig(202L, "QWEN", "text-embedding-v3", "1", "EMBEDDING", null),
            rawConfig(203L, "DEEPSEEK", "deepseek-chat", "0", "CHAT", null),
            rawConfig(204L, "MINIMAX", "M4", "1", "CHAT", "ANTHROPIC_MESSAGES"));

        assertThatThrownBy(() -> service.update(TENANT, DEFAULT_ID, "1", "[201,202,203,204]", null, null, null))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("开放范围里有不可选的模型：")
            .hasMessageContaining("等 4 个")
            .hasMessageNotContaining("MiniMax/M4");
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    void 存量白名单里的旧不可选模型允许保留并可逐条取消() {
        // 2027-01-01 审查回修：旧脏数据（20 缺价）已在存量白名单里时，不能因为它挡住管理员取消其它项/清理
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[10,20]"));
        stubDefaultModelValid();
        when(aiConfigService.listUsableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(usableVo(DEFAULT_ID, "MINIMAX", "M2")));

        // 保留旧项：允许（20 不是本次新加）
        service.update(TENANT, DEFAULT_ID, "1", "[10,20]", null, null, null);
        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        assertThat(captor.getValue().getSwitchScope()).isEqualTo("[\"10\",\"20\"]");

        // 清掉旧项：允许
        service.update(TENANT, DEFAULT_ID, "1", "[10]", null, null, null);

        // 新加不可选模型仍拒绝
        org.mockito.Mockito.clearInvocations(settingMapper);
        assertThatThrownBy(() -> service.update(TENANT, DEFAULT_ID, "1", "[10,20,30]", null, null, null))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("开放范围里有不可选的模型");
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    void 开放范围数字雪花ID规范化为字符串数组且去重() {
        when(settingMapper.selectOne(any())).thenReturn(null);
        stubDefaultModelValid();
        when(aiConfigService.listUsableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(usableVo(10L, "MINIMAX", "M2"),
                usableVo(9200000000000000101L, "DEEPSEEK", "deepseek-chat")));

        service.update(TENANT, DEFAULT_ID, "1", "[9200000000000000101,10,10]", null, null, null);

        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        assertThat(captor.getValue().getSwitchScope()).isEqualTo("[\"9200000000000000101\",\"10\"]");
    }

    @Test
    void 开放范围不是JSON数组时拒绝并给人话() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "not-json"));
        stubDefaultModelValid();

        assertThatThrownBy(() -> service.update(TENANT, DEFAULT_ID, "1", "not-json", null, null, null))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("开放范围格式不对");
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    void 合法开放范围通过校验并规范化为字符串数组() {
        when(settingMapper.selectOne(any())).thenReturn(null);
        stubDefaultModelValid();
        when(aiConfigService.listUsableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(usableVo(DEFAULT_ID, "MINIMAX", "M2"),
                usableVo(20L, "DEEPSEEK", "deepseek-chat")));

        service.update(TENANT, DEFAULT_ID, "1", "[10,20]", null, null, null);

        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        assertThat(captor.getValue().getSwitchScope()).isEqualTo("[\"10\",\"20\"]");
    }

    @Test
    void 开放范围数字字符串数组也通过校验() {
        when(settingMapper.selectOne(any())).thenReturn(null);
        stubDefaultModelValid();
        when(aiConfigService.listUsableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(usableVo(DEFAULT_ID, "MINIMAX", "M2")));

        service.update(TENANT, DEFAULT_ID, "1", "[\"10\"]", null, null, null);

        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        assertThat(captor.getValue().getSwitchScope()).isEqualTo("[\"10\"]");
    }

    @Test
    void 空白开放范围是显式清空不校验不看价格() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[999]"));
        stubDefaultModelValid();

        service.update(TENANT, DEFAULT_ID, "1", "", null, null, null);

        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        assertThat(captor.getValue().getSwitchScope()).isEqualTo("");
        verify(aiConfigService, never()).listUsableWithPrice(any(), any());
    }

    @Test
    void 开放范围传null保持原值且不校验存量数据() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[999]"));
        stubDefaultModelValid();

        service.update(TENANT, DEFAULT_ID, "1", null, null, null, null);

        ArgumentCaptor<AssistantModelSetting> captor = ArgumentCaptor.forClass(AssistantModelSetting.class);
        verify(settingMapper).upsert(captor.capture());
        // 不把读到的旧值回填进 merge：mapper 的 COALESCE 保留库值，避免覆盖并发自动追加/开关改动
        assertThat(captor.getValue().getSwitchScope()).isNull();
        verify(aiConfigService, never()).listUsableWithPrice(any(), any());
    }

    @Test
    void mapper开关首插缺省1且更新冲突只看入参保留存量值() throws Exception {
        Insert insert = AssistantModelSettingMapper.class
            .getMethod("upsert", AssistantModelSetting.class)
            .getAnnotation(Insert.class);
        assertThat(insert).as("AssistantModelSettingMapper.upsert 必须是 @Insert").isNotNull();
        String sql = String.join("", insert.value());
        // 首插（VALUES）缺省开放 '1'；更新冲突分支必须用入参而不是 EXCLUDED（VALUES 里的 COALESCE 会把 null 变 '1' 覆盖存量关闭）
        assertThat(sql).contains("COALESCE(#{s.allowUserSwitch}, '1')");
        assertThat(sql).contains(
            "allow_user_switch = COALESCE(#{s.allowUserSwitch}, COALESCE(assistant_model_setting.allow_user_switch, '1'))");
        assertThat(sql).doesNotContain("allow_user_switch = COALESCE(EXCLUDED.allow_user_switch");
        assertThat(sql).contains("switch_scope = COALESCE(EXCLUDED.switch_scope, assistant_model_setting.switch_scope)");
    }

    // ------------------------------------------------------------------ appendToExplicitScope

    @Test
    void 追加方法带事务且回滚全异常() {
        Method method = appendMethod();
        Transactional tx = method.getAnnotation(Transactional.class);
        assertThat(tx).as("appendToExplicitScope 必须标 @Transactional").isNotNull();
        assertThat(tx.rollbackFor()).contains(Exception.class);
        // 自动追加是保存模型的便利增强：必须独立事务，失败回滚不得把外层模型保存事务标成 rollback-only
        assertThat(tx.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    }

    @Test
    @SuppressWarnings("unchecked")
    void 显式白名单追加新模型且只更新开关范围列() {
        // 前端当前落库形态是数字字符串数组 ["10"]
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[\"10\"]"));

        callAppend(TENANT, 20L);

        ArgumentCaptor<LambdaQueryWrapper<AssistantModelSetting>> queryCaptor =
            ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(settingMapper).selectOne(queryCaptor.capture());
        String sql = queryCaptor.getValue().getSqlSegment().toLowerCase();
        assertThat(sql).contains("tenant_id").contains("for update");

        ArgumentCaptor<LambdaUpdateWrapper<AssistantModelSetting>> updateCaptor =
            ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(settingMapper).update(isNull(), updateCaptor.capture());
        LambdaUpdateWrapper<AssistantModelSetting> wrapper = updateCaptor.getValue();
        assertThat(wrapper.getSqlSet()).contains("switch_scope")
            .doesNotContain("allow_user_switch")
            .doesNotContain("assistant_default_config_id");
        assertThat(wrapper.getSqlSegment().toLowerCase()).contains("tenant_id");
        assertThat(wrapper.getParamNameValuePairs().values()).contains("[\"10\",\"20\"]", TENANT);
        assertThat(wrapper.getParamNameValuePairs().values()).anyMatch(v -> v instanceof Date);
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void 追加序列化为字符串数组避免雪花编号精度丢失() {
        // 前端 JSON.parse 把 19 位雪花数字当双精度浮点 → 9200000000000000101 会变成 9200000000000000000，
        // 与 configId 字符串对不上（规则页复选框不勾）。追加写回必须是字符串数组，与前端 saveScope 同形态。
        when(settingMapper.selectOne(any()))
            .thenReturn(setting("1", "[\"9200000000000000101\"]"));

        callAppend(TENANT, 9200000000000000102L);

        ArgumentCaptor<LambdaUpdateWrapper<AssistantModelSetting>> updateCaptor =
            ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(settingMapper).update(isNull(), updateCaptor.capture());
        LambdaUpdateWrapper<AssistantModelSetting> wrapper = updateCaptor.getValue();
        assertThat(wrapper.getParamNameValuePairs().values())
            .contains("[\"9200000000000000101\",\"9200000000000000102\"]");
    }

    @Test
    void 空开放范围不追加也不写库() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", ""));

        callAppend(TENANT, 20L);

        verify(settingMapper, never()).update(any(), any());
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    void 空数组开放范围不追加也不写库() {
        // "[]" 读取侧=空集=不限（全部模型）；自动追加不能把它改写成只含新模型的名单
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[]"));

        callAppend(TENANT, 20L);

        verify(settingMapper, never()).update(any(), any());
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    void 无设置行或范围为null时直接返回不写库() {
        when(settingMapper.selectOne(any())).thenReturn(null);
        callAppend(TENANT, 20L);

        when(settingMapper.selectOne(any())).thenReturn(setting("1", null));
        callAppend(TENANT, 20L);

        verify(settingMapper, never()).update(any(), any());
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    void 已在白名单中的模型不重复追加() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[10,20]"));

        callAppend(TENANT, 20L);

        verify(settingMapper, never()).update(any(), any());
        verify(settingMapper, never()).upsert(any());
    }

    @Test
    void 存量坏JSON不覆盖也不抛出() {
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "oops"));

        assertThatCode(() -> callAppend(TENANT, 20L)).doesNotThrowAnyException();

        verify(settingMapper, never()).update(any(), any());
        verify(settingMapper, never()).upsert(any());
    }

    // ------------------------------------------------------------------ helpers

    private void stubDefaultModelValid() {
        when(aiConfigMapper.selectCount(any())).thenReturn(1L);
        when(aiConfigService.listAssistantSelectableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(usableVo(DEFAULT_ID, "MINIMAX", "M2")));
    }

    private static AssistantModelSetting setting(String allowUserSwitch, String switchScope) {
        AssistantModelSetting row = new AssistantModelSetting();
        row.setId(1L);
        row.setTenantId(TENANT);
        row.setAssistantDefaultConfigId(DEFAULT_ID);
        row.setAllowUserSwitch(allowUserSwitch);
        row.setSwitchScope(switchScope);
        return row;
    }

    private static AiConfigVo usableVo(long configId, String provider, String modelName) {
        AiConfigVo vo = new AiConfigVo();
        vo.setConfigId(configId);
        vo.setTenantId(TENANT);
        vo.setProvider(provider);
        vo.setModelName(modelName);
        vo.setUseType("CHAT");
        vo.setEnabled("1");
        vo.setApiFormat("CHAT_COMPLETIONS");
        vo.setSelectable(true);
        return vo;
    }

    private static AiConfigVo blockedVo(long configId, String provider, String modelName, String reason) {
        AiConfigVo vo = usableVo(configId, provider, modelName);
        vo.setSelectable(false);
        vo.setBlockReasonCode("CREDIT_PRICE_MISSING");
        vo.setBlockReasonText(reason);
        return vo;
    }

    private static AiConfig rawConfig(long configId, String provider, String modelName,
                                      String enabled, String useType, String apiFormat) {
        AiConfig config = new AiConfig();
        config.setConfigId(configId);
        config.setTenantId(TENANT);
        config.setProvider(provider);
        config.setModelName(modelName);
        config.setEnabled(enabled);
        config.setUseType(useType);
        config.setApiFormat(apiFormat);
        return config;
    }

    private static Method appendMethod() {
        try {
            return AssistantModelSettingService.class.getMethod("appendToExplicitScope", String.class, Long.class);
        } catch (NoSuchMethodException e) {
            fail("AssistantModelSettingService.appendToExplicitScope(String, Long) 尚未实现");
            return null;
        }
    }

    private void callAppend(String tenantId, Long configId) {
        Method method = appendMethod();
        try {
            method.invoke(service, tenantId, configId);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
