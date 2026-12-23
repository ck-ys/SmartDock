package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.assistant.engine.core.DatabaseSkillRepository;
import com.smartdock.assistant.engine.core.SkillAssets;
import com.smartdock.assistant.engine.core.SkillCacheBroadcaster;
import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.support.ExpertPackageFingerprint;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.Objects;

/**
 * 技能在线层的保存用例（平台转向 B6，2026-12-14 自管理台控制器整段抽出）。
 *
 * <p>为什么抽：扩展市场的「技能包」处理器要装包内技能，必须与管理台保存走同一套
 * 防呆（标识正则 / 说明非空 ≤1024 / 正文 ≤2 万字 / 技能名 ≤64 / 最低角色取值 /
 * 对内置只升不降 / 同租户 upsert / 写后失效广播）——复制一份迟早漂移。
 * 控制器与本服务现调同一方法，对外行为一字不变（返回的 R 帧原样回传）。</p>
 *
 * <p>tenantId / userId 由调用方显式传入（管理台=当前登录态解析；市场处理器=目标租户
 * + 操作人），服务内不读登录态。</p>
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
public class AssistantSkillAdminService {

    /** 防呆③上限：正文（字）与一句话说明（字，对齐 DDL varchar(1024)）与技能名（DDL varchar(64)） */
    static final int BODY_MAX = 20_000;
    static final int DESC_MAX = 1024;
    static final int NAME_MAX = 64;

    private final AssistantSkillMapper skillMapper;

    /**
     * 保存（新增/覆写/停用一体）：写本租户行 → 即时失效＋广播。
     * 只升不降对内置校验；名称唯一（同租户）校验；长度上限校验。
     */
    public R<Void> save(String tenantId, Long userId, AssistantSkill body) {
        String skillId = body.getSkillId() == null ? null : body.getSkillId().trim();
        if (skillId == null || skillId.isBlank() || !skillId.matches("[a-z0-9][a-z0-9-]{0,63}")) {
            return R.fail("技能标识只能是英文小写/数字/中划线（≤64 位），用于目录与工具调用");
        }
        if (body.getDescription() == null || body.getDescription().isBlank()) {
            return R.fail("一句话说明不能为空——它是助手判断什么时候用这个技能的唯一依据");
        }
        if (body.getDescription().length() > DESC_MAX) {
            return R.fail("一句话说明超长（" + body.getDescription().length() + " > " + DESC_MAX
                + "）——它是每轮都进目录的文本，写太长会吃掉提示词预算");
        }
        if (body.getBody() == null || body.getBody().isBlank()) {
            return R.fail("正文不能为空");
        }
        if (body.getBody().length() > BODY_MAX) {
            return R.fail("正文超长（" + body.getBody().length() + " > " + BODY_MAX + " 字上限）");
        }
        // 三审回修（dsflash P2-7）：技能名长度——DDL varchar(64)，前端只挡 32，直调 API 须人话报错
        if (body.getDisplayName() != null && body.getDisplayName().length() > NAME_MAX) {
            return R.fail("技能名超长（" + body.getDisplayName().length() + " > " + NAME_MAX + " 字上限）");
        }
        // 三审回修（dsflash P2-7）：minRole 非法值不得静默降档为 member（fail-open）
        String rawRole = body.getMinRole();
        if (rawRole != null && !rawRole.isBlank()
            && !rawRole.matches("member|publisher|admin|0|1|2")) {
            return R.fail("谁能用只能是 member/publisher/admin（收到：" + rawRole + "）");
        }
        int minRole = DatabaseSkillRepository.minRoleOf(rawRole);
        // 题5 防呆① + 二期之三（2026-12-23）：对 classpath 全部内置技能覆写只升不降
        Integer builtinMinRole = BuiltinSkillCatalog.minRoleOf(skillId);
        if (builtinMinRole != null && minRole < builtinMinRole) {
            return R.fail("内置技能的最低角色只能升不能降（内置档 "
                + DatabaseSkillRepository.minRoleName(builtinMinRole) + " 起）");
        }
        // 二期回修 R13：16 个通用内置技能随应用升级，正文/展示名/说明只读；只允许调 minRole 与 disabled
        // 2026-12-23 活体回修：用本类自己的类加载器读内置原文——fat jar 请求线程的 TCCL 看不到 BOOT-INF/lib 里的 skills/
        // 多审回修：提交内容与「当前生效基线」一致即放行——classpath 内置原文、库内存量行（旧版通用行）、
        // 外部 config/skills 覆盖后的生效视图；三者都不匹配才拒绝，防旧库/外部覆写行只改角色也被挡。
        if (BuiltinSkillCatalog.GENERAL_SKILL_IDS.contains(skillId)
            && !matchesBuiltinBaseline(tenantId, skillId, body)) {
            return R.fail("内置通用技能随应用升级，正文只读；只能停用或调整「谁能用」");
        }
        // 同租户唯一（覆写同名内置=允许——覆写正是本表主路径；同租户撞已有在线行已被 exists 判定接走）
        AssistantSkill exists = skillMapper.selectOne(new LambdaQueryWrapper<AssistantSkill>()
            .eq(AssistantSkill::getTenantId, tenantId).eq(AssistantSkill::getSkillId, skillId));
        boolean isNew = exists == null;
        AssistantSkill row = isNew ? new AssistantSkill() : exists;
        row.setTenantId(tenantId);
        row.setSkillId(skillId);
        row.setDisplayName(body.getDisplayName());
        row.setDescription(body.getDescription());
        row.setMinRole(DatabaseSkillRepository.minRoleName(minRole));
        row.setBody(body.getBody());
        // 二期之三（2026-12-23）：保存正文更新 sha256；origin_sha256 仅专家包导入写入，手工保存不覆盖
        row.setSha256(ExpertPackageFingerprint.sha256Hex(body.getBody()));
        if (isNew) {
            row.setOriginSha256(null);
        }
        // 三审回修（dsflash P2-7）：disabled 缺省沿用原值（未传≠启用），新行默认启用
        if (body.getDisabled() != null) {
            row.setDisabled(body.getDisabled() == 1 ? 1 : 0);
        } else if (isNew) {
            row.setDisabled(0);
        }
        row.setUpdateBy(userId);
        if (isNew) {
            row.setCreateBy(userId);
            row.setCreateTime(new Date());
            skillMapper.insert(row);
        } else {
            row.setUpdateTime(new Date());
            // 三审回修（dspro P2-1）：并发删除（恢复内置）后 update 0 行=保存静默丢失，人话拒绝
            if (skillMapper.updateById(row) == 0) {
                return R.fail("这条在线版本刚被别人删除（恢复内置），请刷新列表后重试");
            }
        }
        // 题3=乙：本机即时失效＋全机广播（广播丢失 30 秒兜底）
        SkillCacheBroadcaster.publishReload(tenantId);
        return R.ok(isNew ? "已新增并生效（下一轮新会话起）" : "已保存并生效（下一轮新会话起）");
    }

    private boolean matchesBuiltinBaseline(String tenantId, String skillId, AssistantSkill body) {
        return matchesBuiltinBaseline(tenantId, skillId, body.getBody(), body.getDisplayName(),
            body.getDescription(), skillMapper);
    }

    /** 共享给其他写路径（技能库导入/安装/审批）：内容与当前生效基线一致才放行通用内置技能 */
    static boolean matchesBuiltinBaseline(String tenantId, String skillId, String body,
                                          String displayName, String description,
                                          AssistantSkillMapper mapper) {
        BuiltinSkillCatalog.BuiltinSkillMeta builtin = BuiltinSkillCatalog
            .readClasspathSkill(AssistantSkillAdminService.class.getClassLoader(), skillId).orElse(null);
        if (builtin != null && contentMatches(body, displayName, description, builtin.body(),
            builtin.displayName(), builtin.description())) {
            return true;
        }
        AssistantSkill persisted = mapper.selectOne(new LambdaQueryWrapper<AssistantSkill>()
            .eq(AssistantSkill::getTenantId, tenantId).eq(AssistantSkill::getSkillId, skillId));
        if (persisted != null && contentMatches(body, displayName, description, persisted.getBody(),
            persisted.getDisplayName(), persisted.getDescription())) {
            return true;
        }
        try {
            for (SkillAssets.LoadedSkill loaded : SkillAssets.skillsForCatalog(tenantId)) {
                if (loaded != null && skillId.equals(loaded.id())
                    && contentMatches(body, displayName, description, loaded.body(), loaded.name(),
                        loaded.description())) {
                    return true;
                }
            }
        } catch (RuntimeException ignore) {
            // 无运行期技能源（纯单测 / 源构建失败）时只看 classpath 与库内行，匹配不上即拒绝
        }
        return false;
    }

    private static boolean contentMatches(String body, String displayName, String description,
                                          String baseBody, String baseName, String baseDesc) {
        return sameText(body, baseBody)
            && sameText(displayName, baseName)
            && sameText(description, baseDesc);
    }

    private static boolean sameText(String a, String b) {
        return Objects.equals(normalizeNewlines(a), normalizeNewlines(b));
    }

    private static String normalizeNewlines(String s) {
        return s == null ? null : s.replace("\r\n", "\n").replace('\r', '\n');
    }
}
