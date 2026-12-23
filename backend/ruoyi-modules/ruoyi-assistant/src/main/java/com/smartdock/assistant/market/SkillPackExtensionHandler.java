package com.smartdock.assistant.market;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.engine.core.SkillCacheBroadcaster;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.service.AssistantSkillAdminService;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.market.domain.ExtensionKindHandler;
import com.smartdock.market.domain.SysExtension;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 技能包扩展处理器（平台转向 B6，2026-12-14）：把清单里的技能逐条装进本租户
 * {@code assistant_skill}（moduleKey=core）。
 *
 * <p>保存必须复用管理台那套防呆：整段走 {@link AssistantSkillAdminService#save}
 * （标识正则 / 说明非空 ≤1024 / 正文 ≤2 万字 / 内置只升不降 / 同租户 upsert / 写后
 * 失效广播），不复制校验。装 = 逐条 upsert：已有行保留原启停（更新只换内容，不改启停），
 * 新行才启用（disabled=0）；停用 = 包内 skillId 的行 disabled=1；卸载 = 删这些行。
 * 技能使用统计（assistant_skill_usage）卸载时不动——「卸载保留数据」口径。</p>
 *
 * <p>tenantId / userId 由市场服务显式传入，处理器内不读登录态。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SkillPackExtensionHandler implements ExtensionKindHandler {

    /** 装进来的技能一律挂核心（不随业务模块开关消失） */
    private static final String MODULE_KEY_CORE = "core";

    private final AssistantSkillAdminService skillAdminService;
    private final AssistantSkillMapper skillMapper;

    @Override
    public String kind() {
        return SysExtension.KIND_SKILL_PACK;
    }

    @Override
    public String install(SysExtension ext, String tenantId, Long userId) {
        for (AssistantSkill skill : readSkills(ext)) {
            // 通用内置技能随应用内置（R13 只读）：市场包沿用同名条目时跳过，不让整包装不进去
            if (isGeneralBuiltin(skill.getSkillId())) {
                log.info("技能包 {}: 跳过通用内置技能 {}", ext.getExtKey(), skill.getSkillId());
                continue;
            }
            // 更新只换内容，不改启停：已有行保留原 disabled，没有才置 0
            AssistantSkill existing = skillMapper.selectOne(new LambdaQueryWrapper<AssistantSkill>()
                .eq(AssistantSkill::getTenantId, tenantId)
                .eq(AssistantSkill::getSkillId, skill.getSkillId()));
            skill.setDisabled(existing == null || existing.getDisabled() == null ? 0 : existing.getDisabled());
            skill.setModuleKey(MODULE_KEY_CORE);
            R<Void> result = skillAdminService.save(tenantId, userId, skill);
            if (result.getCode() != 200) {
                throw new ServiceException("「" + ext.getName() + "」装不进（" + skill.getSkillId() + "）："
                    + result.getMsg());
            }
        }
        return null;
    }

    @Override
    public void setEnabled(SysExtension ext, String tenantId, boolean enabled) {
        for (String skillId : skillIds(ext)) {
            if (isGeneralBuiltin(skillId)) {
                continue;
            }
            AssistantSkill row = skillMapper.selectOne(new LambdaQueryWrapper<AssistantSkill>()
                .eq(AssistantSkill::getTenantId, tenantId)
                .eq(AssistantSkill::getSkillId, skillId));
            if (row == null) {
                // 停用期间包更新过 / 行被人手动删过：跳过缺行，不停整包
                log.warn("技能包 {}: 本租户没有 {} 的在线行，跳过启停", ext.getExtKey(), skillId);
                continue;
            }
            row.setDisabled(enabled ? 0 : 1);
            row.setUpdateTime(new Date());
            if (skillMapper.updateById(row) == 0) {
                throw new ServiceException("「" + skillId + "」刚被别人改过，请刷新后重试");
            }
        }
        SkillCacheBroadcaster.publishReload(tenantId);
    }

    @Override
    public void uninstall(SysExtension ext, String tenantId) {
        List<String> skillIds = new ArrayList<>();
        for (String skillId : skillIds(ext)) {
            if (!isGeneralBuiltin(skillId)) {
                skillIds.add(skillId);
            }
        }
        if (skillIds.isEmpty()) {
            return;
        }
        int deleted = skillMapper.delete(new LambdaQueryWrapper<AssistantSkill>()
            .eq(AssistantSkill::getTenantId, tenantId)
            .in(AssistantSkill::getSkillId, skillIds));
        if (deleted < skillIds.size()) {
            log.info("技能包 {}: 期望删 {} 行、实际删 {} 行（缺行不影响卸载）", ext.getExtKey(), skillIds.size(), deleted);
        }
        SkillCacheBroadcaster.publishReload(tenantId);
    }

    /** 载荷 → 技能实体列表（skillId/displayName/description/minRole/body；校验在 save 用例里） */
    private static boolean isGeneralBuiltin(String skillId) {
        return skillId != null && BuiltinSkillCatalog.GENERAL_SKILL_IDS.contains(skillId.trim());
    }

    private List<AssistantSkill> readSkills(SysExtension ext) {
        JsonNode skills = payload(ext).withArray("skills");
        List<AssistantSkill> out = new ArrayList<>();
        for (JsonNode skill : skills) {
            AssistantSkill row = new AssistantSkill();
            row.setSkillId(text(skill, "skillId"));
            row.setDisplayName(text(skill, "displayName"));
            row.setDescription(text(skill, "description"));
            row.setMinRole(text(skill, "minRole"));
            row.setBody(text(skill, "body"));
            out.add(row);
        }
        return out;
    }

    private List<String> skillIds(SysExtension ext) {
        List<String> ids = new ArrayList<>();
        for (JsonNode skill : payload(ext).withArray("skills")) {
            ids.add(text(skill, "skillId"));
        }
        return ids;
    }

    private JsonNode payload(SysExtension ext) {
        try {
            return new ObjectMapper().readTree(ext.getPayload() == null ? "" : ext.getPayload());
        } catch (Exception badPayload) {
            throw new ServiceException("「" + ext.getName() + "」的技能包载荷不是合法 JSON，装不了");
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }
}
