package com.smartdock.shared.module.domain.bo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.shared.module.domain.ModuleKeys;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 开关入参的校验：租户不能由请求体指定、原因必填且限长、状态与模块名限值域。
 *
 * <p>请求体里的 tenantId 能被 Jackson 绑上来（所以校验这一关不是空的），绑上来就判非法——
 * 租户只从登录上下文取。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleSwitchBoValidationTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
    private static final ObjectMapper JSON = new ObjectMapper();

    private static Set<String> messages(Object bo) {
        return VALIDATOR.validate(bo).stream().map(ConstraintViolation::getMessage).collect(Collectors.toSet());
    }

    private static ModuleSwitchBo valid() {
        ModuleSwitchBo bo = new ModuleSwitchBo();
        bo.setModuleKey(ModuleKeys.PROFILE);
        bo.setStatus("0");
        bo.setReason("团队要开始用画像");
        return bo;
    }

    private static ModulePresetBo validPreset() {
        ModulePresetBo bo = new ModulePresetBo();
        bo.setPreset("MINIMAL");
        return bo;
    }

    @Test
    void 合法入参_没有违规() {
        assertTrue(messages(valid()).isEmpty(), messages(valid()).toString());
        assertTrue(messages(validPreset()).isEmpty());
        ModuleRestoreBo restore = new ModuleRestoreBo();
        restore.setBatchId("1900000000000000001");
        assertTrue(messages(restore).isEmpty());
    }

    @Test
    void 请求体带了租户_判非法() throws Exception {
        ModuleSwitchBo bound = JSON.readValue(
            "{\"moduleKey\":\"profile\",\"status\":\"0\",\"reason\":\"x\",\"tenantId\":\"979000\"}", ModuleSwitchBo.class);
        assertEquals("979000", bound.getTenantId(), "Jackson 能把它绑上来——所以下面这条校验不是空转");
        assertTrue(messages(bound).contains("租户由登录态决定，请求体里不能带 tenantId"), messages(bound).toString());
        assertFalse(messages(valid()).contains("租户由登录态决定，请求体里不能带 tenantId"));
    }

    @Test
    void 原因_必填_二到六十四个字() {
        ModuleSwitchBo blank = valid();
        blank.setReason(" ");
        assertTrue(messages(blank).contains("请填写改动原因"), messages(blank).toString());

        ModuleSwitchBo one = valid();
        one.setReason("开");
        assertTrue(messages(one).contains("改动原因 2 到 64 个字"), messages(one).toString());

        ModuleSwitchBo tooLong = valid();
        tooLong.setReason("原".repeat(65));
        assertTrue(messages(tooLong).contains("改动原因 2 到 64 个字"), messages(tooLong).toString());

        ModuleSwitchBo edge = valid();
        edge.setReason("原".repeat(64));
        assertTrue(messages(edge).isEmpty());
    }

    @Test
    void 状态与模块名_限值域() {
        ModuleSwitchBo status = valid();
        status.setStatus("2");
        assertTrue(messages(status).contains("状态只能是 0（打开）或 1（关闭）"), messages(status).toString());

        ModuleSwitchBo core = valid();
        core.setModuleKey(ModuleKeys.CORE);
        assertTrue(messages(core).contains("未知的业务模块"), "core 不随业务模块开关，不能当开关目标：" + messages(core));

        ModuleSwitchBo none = valid();
        none.setModuleKey("profile'--");
        assertTrue(messages(none).contains("未知的业务模块"), messages(none).toString());

        ModuleSwitchBo missing = valid();
        missing.setModuleKey(null);
        missing.setStatus(null);
        assertTrue(messages(missing).contains("模块不能为空"));
        assertTrue(messages(missing).contains("状态不能为空"));
    }

    @Test
    void 组合名_只认两个() {
        for (String bad : new String[]{"", "FOO", "MINIMAL ", "close_all"}) {
            ModulePresetBo bo = validPreset();
            bo.setPreset(bad);
            assertTrue(messages(bo).contains("组合不能为空") || messages(bo).contains("未知的组合"), bad + " 该被拒");
        }
        ModulePresetBo reason = validPreset();
        reason.setReason("原".repeat(65));
        assertTrue(messages(reason).contains("原因最多 64 个字"));
    }
}
