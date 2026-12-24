package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.AssistantExpertTeamBo;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantExpertTeam;
import com.smartdock.assistant.domain.model.AssistantExpertTeamMember;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamExpertOptionVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamExpertOptionsVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamListVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamMemberVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMemberMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.KbConnectionMapper;
import com.smartdock.assistant.support.KbBindingCodec;
import com.smartdock.domain.AiConfig;
import com.smartdock.service.IAiConfigService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 专家团管理 + 可用性判定 + 会话绑定（第三期，计划 §6.1 / §7.2）。
 *
 * <p>可用性实时判定（不设启停开关）：专家行软删→已删除；enabled!='1'→已停用；
 * publish_status!='shared' 或发布快照为空→未共享。列表/开团/确认/绑定共用同一口径。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantExpertTeamService {

    public static final int MAX_NAME_LENGTH = 40;
    public static final int MAX_DESCRIPTION_LENGTH = 160;
    public static final int MIN_MEMBERS = 1;
    public static final int MAX_MEMBERS = 4;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssistantExpertTeamMapper teamMapper;
    private final AssistantExpertTeamMemberMapper memberMapper;
    private final AssistantSubagentDefMapper defMapper;
    private final AssistantConversationMapper conversationMapper;
    private final IAiConfigService aiConfigService;
    private final KbConnectionMapper kbConnectionMapper;

    /** 团上下文（供主理人装配注入提示词与注册 submit_team_plan；计划 §7.5） */
    public record TeamContext(
        Long teamId,
        String teamName,
        Long leadExpertId,
        String leadName,
        List<TeamMember> members,
        boolean available,
        String unavailableReason
    ) {
    }

    public record TeamMember(Long expertId, String name, String color, String icon, String category, String description) {
    }

    // ------------------------------------------------------------------ 查询

    public AssistantExpertTeamListVo list(String tenantId, boolean canEdit, String q) {
        String keyword = q == null || q.isBlank() ? null : q.trim();
        List<AssistantExpertTeam> teams = teamMapper.listByTenant(tenantId, keyword);
        if (teams == null || teams.isEmpty()) {
            return new AssistantExpertTeamListVo(List.of(), 0, canEdit);
        }
        List<Long> teamIds = new ArrayList<>();
        for (AssistantExpertTeam t : teams) {
            teamIds.add(t.getId());
        }
        List<AssistantExpertTeamMember> allMembers = memberMapper.listByTeams(tenantId, teamIds);
        Map<Long, List<AssistantExpertTeamMember>> membersByTeam = new LinkedHashMap<>();
        for (AssistantExpertTeamMember m : allMembers == null ? List.<AssistantExpertTeamMember>of() : allMembers) {
            membersByTeam.computeIfAbsent(m.getTeamId(), k -> new ArrayList<>()).add(m);
        }
        Set<Long> expertIds = new LinkedHashSet<>();
        for (AssistantExpertTeam t : teams) {
            if (t.getLeadExpertId() != null) {
                expertIds.add(t.getLeadExpertId());
            }
        }
        for (AssistantExpertTeamMember m : allMembers == null ? List.<AssistantExpertTeamMember>of() : allMembers) {
            if (m.getExpertId() != null) {
                expertIds.add(m.getExpertId());
            }
        }
        Map<Long, AssistantSubagentDef> defMap = loadDefs(tenantId, expertIds);
        List<AssistantExpertTeamVo> items = new ArrayList<>();
        for (AssistantExpertTeam t : teams) {
            items.add(buildTeamVo(tenantId, t, membersByTeam.getOrDefault(t.getId(), List.of()), defMap));
        }
        return new AssistantExpertTeamListVo(items, items.size(), canEdit);
    }

    public AssistantExpertTeamExpertOptionsVo availableExperts(String tenantId, boolean canEdit) {
        List<AssistantSubagentDef> all = defMapper.selectByTenant(tenantId);
        List<AssistantExpertTeamExpertOptionVo> out = new ArrayList<>();
        for (AssistantSubagentDef d : all == null ? List.<AssistantSubagentDef>of() : all) {
            if (!isExpertDef(d)) {
                continue;
            }
            String reason = unavailableReason(d);
            if (reason != null && !canEdit) {
                continue;
            }
            out.add(new AssistantExpertTeamExpertOptionVo(
                d.getId(), d.getName(), d.getColor(), d.getIcon(), d.getCategory(), d.getDescription(),
                d.getPublishStatus(), "1".equals(d.getEnabled()), reason == null, reason, d.getVersion(),
                resolveModelName(tenantId, d.getModelConfigId()), d.getToolsMode(),
                toolsCount(d), resolveKbName(tenantId, d.getKbBinding())));
        }
        return new AssistantExpertTeamExpertOptionsVo(out, canEdit);
    }

    // ------------------------------------------------------------------ 写操作

    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertTeamVo create(String tenantId, Long userId, boolean canEdit, AssistantExpertTeamBo bo) {
        requireCanEdit(canEdit);
        Validated v = validate(tenantId, null, bo);
        AssistantExpertTeam team = new AssistantExpertTeam();
        team.setId(IdWorker.getId());
        team.setTenantId(tenantId);
        team.setName(v.name);
        team.setDescription(v.description);
        team.setLeadExpertId(v.leadExpertId);
        team.setSort(0);
        team.setCreateBy(userId);
        team.setUpdateBy(userId);
        try {
            teamMapper.insertOne(team);
        } catch (DuplicateKeyException e) {
            throw new ServiceException("已有同名的专家团，请换一个名字", 409);
        }
        insertMembers(tenantId, team.getId(), v.memberIds);
        return buildTeamVo(tenantId, team, memberRows(tenantId, team.getId(), v.memberIds), v.defMap);
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertTeamVo update(String tenantId, Long userId, boolean canEdit, Long id,
                                        AssistantExpertTeamBo bo) {
        requireCanEdit(canEdit);
        AssistantExpertTeam existing = teamMapper.selectByIdTenant(tenantId, id);
        if (existing == null) {
            throw new ServiceException("专家团不存在或已删除", 404);
        }
        Validated v = validate(tenantId, id, bo);
        existing.setName(v.name);
        existing.setDescription(v.description);
        existing.setLeadExpertId(v.leadExpertId);
        existing.setUpdateBy(userId);
        try {
            teamMapper.updateOne(existing);
        } catch (DuplicateKeyException e) {
            throw new ServiceException("已有同名的专家团，请换一个名字", 409);
        }
        memberMapper.deleteByTeam(tenantId, id);
        insertMembers(tenantId, id, v.memberIds);
        return buildTeamVo(tenantId, existing, memberRows(tenantId, id, v.memberIds), v.defMap);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String tenantId, Long userId, boolean canEdit, Long id) {
        requireCanEdit(canEdit);
        AssistantExpertTeam existing = teamMapper.selectByIdTenant(tenantId, id);
        if (existing == null) {
            throw new ServiceException("专家团不存在或已删除", 404);
        }
        teamMapper.softDelete(tenantId, id, userId);
        memberMapper.deleteByTeam(tenantId, id);
    }

    // ------------------------------------------------------------------ 绑定 / 上下文

    /** 校验团可用并返回主理人专家 id（线程首条绑定用，计划 §7.6）。 */
    public Long bindTeam(String tenantId, Long teamId) {
        if (teamId == null) {
            return null;
        }
        String problem = availabilityProblem(tenantId, teamId);
        if (problem != null) {
            throw new ServiceException("该专家团暂不可用：" + problem + "，请联系管理员", 400);
        }
        AssistantExpertTeam team = teamMapper.selectByIdTenant(tenantId, teamId);
        return team == null ? null : team.getLeadExpertId();
    }

    /** 团可用性：null=可用；否则返回第一条原因（已删除/已停用/未共享/不存在）。 */
    public String availabilityProblem(String tenantId, Long teamId) {
        if (teamId == null) {
            return "专家团不存在或已删除";
        }
        AssistantExpertTeam team = teamMapper.selectByIdTenant(tenantId, teamId);
        if (team == null) {
            return "专家团不存在或已删除";
        }
        List<AssistantExpertTeamMember> members = memberMapper.listByTeam(tenantId, teamId);
        if (members == null || members.isEmpty()) {
            return "专家团没有成员";
        }
        Set<Long> ids = new LinkedHashSet<>();
        ids.add(team.getLeadExpertId());
        for (AssistantExpertTeamMember m : members) {
            ids.add(m.getExpertId());
        }
        Map<Long, AssistantSubagentDef> defMap = loadDefs(tenantId, ids);
        return computeProblem(team, members, defMap);
    }

    /** 线程绑定团时的上下文（供工厂注入提示词与注册工具；无绑定返回 null）。 */
    public TeamContext resolveTeamContext(String tenantId, String threadId) {
        if (tenantId == null || threadId == null || threadId.isBlank()) {
            return null;
        }
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, threadId);
        if (conv == null || conv.getTeamId() == null) {
            return null;
        }
        AssistantExpertTeam team = teamMapper.selectByIdTenant(tenantId, conv.getTeamId());
        if (team == null) {
            return new TeamContext(conv.getTeamId(), null, null, null, List.of(), false, "专家团不存在或已删除");
        }
        List<AssistantExpertTeamMember> memberRows = memberMapper.listByTeam(tenantId, team.getId());
        Set<Long> ids = new LinkedHashSet<>();
        ids.add(team.getLeadExpertId());
        for (AssistantExpertTeamMember m : memberRows == null ? List.<AssistantExpertTeamMember>of() : memberRows) {
            ids.add(m.getExpertId());
        }
        Map<Long, AssistantSubagentDef> defMap = loadDefs(tenantId, ids);
        AssistantSubagentDef lead = defMap.get(team.getLeadExpertId());
        String leadName = lead == null ? "未知专家" : lead.getName();
        List<TeamMember> members = new ArrayList<>();
        for (AssistantExpertTeamMember m : memberRows == null ? List.<AssistantExpertTeamMember>of() : memberRows) {
            AssistantSubagentDef d = defMap.get(m.getExpertId());
            members.add(new TeamMember(m.getExpertId(),
                d == null ? "未知专家" : d.getName(),
                d == null ? null : d.getColor(),
                d == null ? null : d.getIcon(),
                d == null ? null : d.getCategory(),
                d == null ? null : d.getDescription()));
        }
        String problem = computeProblem(team, memberRows == null ? List.of() : memberRows, defMap);
        return new TeamContext(team.getId(), team.getName(), team.getLeadExpertId(), leadName,
            members, problem == null, problem);
    }

    // ------------------------------------------------------------------ 校验与组装

    private record Validated(String name, String description, Long leadExpertId, List<Long> memberIds,
                             Map<Long, AssistantSubagentDef> defMap) {
    }

    private void requireCanEdit(boolean canEdit) {
        if (!canEdit) {
            throw new ServiceException("没有管理专家团的权限", 403);
        }
    }

    private Validated validate(String tenantId, Long selfId, AssistantExpertTeamBo bo) {
        if (bo == null) {
            throw new ServiceException("请填写专家团名称", 400);
        }
        String name = bo.name() == null ? "" : bo.name().trim();
        if (name.isEmpty()) {
            throw new ServiceException("请填写专家团名称", 400);
        }
        if (name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            throw new ServiceException("专家团名称最多 40 个字", 400);
        }
        String desc = bo.description() == null ? null : bo.description().trim();
        if (desc != null && desc.isEmpty()) {
            desc = null;
        }
        if (desc != null && desc.codePointCount(0, desc.length()) > MAX_DESCRIPTION_LENGTH) {
            throw new ServiceException("简介最多 160 个字", 400);
        }
        if (bo.leadExpertId() == null) {
            throw new ServiceException("请选择主理人", 400);
        }
        LinkedHashSet<Long> dedup = new LinkedHashSet<>();
        if (bo.memberExpertIds() != null) {
            for (Long id : bo.memberExpertIds()) {
                if (id != null) {
                    dedup.add(id);
                }
            }
        }
        if (dedup.isEmpty()) {
            throw new ServiceException("至少选择 1 位成员", 400);
        }
        if (dedup.size() > MAX_MEMBERS) {
            throw new ServiceException("成员最多 4 位", 400);
        }
        if (dedup.contains(bo.leadExpertId())) {
            throw new ServiceException("主理人不能再作为成员", 400);
        }
        AssistantExpertTeam sameName = teamMapper.selectByNameTenant(tenantId, name);
        if (sameName != null && !sameName.getId().equals(selfId)) {
            throw new ServiceException("已有同名的专家团，请换一个名字", 409);
        }
        Set<Long> ids = new LinkedHashSet<>();
        ids.add(bo.leadExpertId());
        ids.addAll(dedup);
        Map<Long, AssistantSubagentDef> defMap = loadDefs(tenantId, ids);

        AssistantSubagentDef lead = defMap.get(bo.leadExpertId());
        if (lead == null) {
            throw new ServiceException("主理人不存在或已删除", 400);
        }
        if ("1".equals(lead.getDelFlag())) {
            throw new ServiceException("主理人「" + lead.getName() + "」已删除，不能设为专家团主理人", 400);
        }
        if (!"1".equals(lead.getEnabled())) {
            throw new ServiceException("主理人「" + lead.getName() + "」已停用，不能设为专家团主理人", 400);
        }
        if (!isShared(lead)) {
            throw new ServiceException("主理人「" + lead.getName() + "」未共享，不能设为专家团主理人", 400);
        }
        for (Long memberId : dedup) {
            AssistantSubagentDef m = defMap.get(memberId);
            if (m == null) {
                throw new ServiceException("成员不存在或已删除", 400);
            }
            if ("1".equals(m.getDelFlag())) {
                throw new ServiceException("成员「" + m.getName() + "」已删除，不能加入专家团", 400);
            }
            if (!"1".equals(m.getEnabled())) {
                throw new ServiceException("成员「" + m.getName() + "」已停用，不能加入专家团", 400);
            }
            if (!isShared(m)) {
                throw new ServiceException("成员「" + m.getName() + "」未共享，不能加入专家团", 400);
            }
        }
        return new Validated(name, desc, bo.leadExpertId(), new ArrayList<>(dedup), defMap);
    }

    private void insertMembers(String tenantId, Long teamId, List<Long> memberIds) {
        List<AssistantExpertTeamMember> rows = new ArrayList<>();
        int sort = 0;
        for (Long expertId : memberIds) {
            AssistantExpertTeamMember m = new AssistantExpertTeamMember();
            m.setId(IdWorker.getId());
            m.setTenantId(tenantId);
            m.setTeamId(teamId);
            m.setExpertId(expertId);
            m.setSort(sort++);
            rows.add(m);
        }
        if (!rows.isEmpty()) {
            memberMapper.insertBatch(rows);
        }
    }

    private List<AssistantExpertTeamMember> memberRows(String tenantId, Long teamId, List<Long> memberIds) {
        List<AssistantExpertTeamMember> rows = new ArrayList<>();
        int sort = 0;
        for (Long expertId : memberIds) {
            AssistantExpertTeamMember m = new AssistantExpertTeamMember();
            m.setTenantId(tenantId);
            m.setTeamId(teamId);
            m.setExpertId(expertId);
            m.setSort(sort++);
            rows.add(m);
        }
        return rows;
    }

    private Map<Long, AssistantSubagentDef> loadDefs(String tenantId, Collection<Long> ids) {
        Map<Long, AssistantSubagentDef> map = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return map;
        }
        List<AssistantSubagentDef> defs = defMapper.selectByTenantAndIds(tenantId, ids);
        for (AssistantSubagentDef d : defs == null ? List.<AssistantSubagentDef>of() : defs) {
            map.put(d.getId(), d);
        }
        return map;
    }

    private boolean isExpertDef(AssistantSubagentDef d) {
        return d != null && d.getPublishStatus() != null && !d.getPublishStatus().isBlank();
    }

    private static boolean isShared(AssistantSubagentDef d) {
        return "shared".equalsIgnoreCase(d.getPublishStatus())
            && d.getPublishedSnapshot() != null && !d.getPublishedSnapshot().isBlank();
    }

    /** 不可用原因：已删除 / 已停用 / 未共享；可用返回 null。 */
    private String unavailableReason(AssistantSubagentDef d) {
        if (d == null) {
            return "已删除";
        }
        if ("1".equals(d.getDelFlag())) {
            return "已删除";
        }
        if (!"1".equals(d.getEnabled())) {
            return "已停用";
        }
        if (!isShared(d)) {
            return "未共享";
        }
        return null;
    }

    private String computeProblem(AssistantExpertTeam team, List<AssistantExpertTeamMember> members,
                                  Map<Long, AssistantSubagentDef> defMap) {
        AssistantSubagentDef lead = defMap.get(team.getLeadExpertId());
        if (lead == null) {
            return "主理人不存在或已删除";
        }
        String leadReason = unavailableReason(lead);
        if (leadReason != null) {
            return "主理人「" + lead.getName() + "」" + leadReason;
        }
        for (AssistantExpertTeamMember m : members) {
            AssistantSubagentDef d = defMap.get(m.getExpertId());
            if (d == null) {
                return "成员不存在或已删除";
            }
            String reason = unavailableReason(d);
            if (reason != null) {
                return "成员「" + d.getName() + "」" + reason;
            }
        }
        return null;
    }

    private AssistantExpertTeamVo buildTeamVo(String tenantId, AssistantExpertTeam team,
                                              List<AssistantExpertTeamMember> memberRows,
                                              Map<Long, AssistantSubagentDef> defMap) {
        List<AssistantExpertTeamMemberVo> members = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean allAvailable = true;
        for (AssistantExpertTeamMember row : memberRows) {
            AssistantSubagentDef d = defMap.get(row.getExpertId());
            AssistantExpertTeamMemberVo vo = toMemberVo(tenantId, row.getExpertId(), row.getSort(), d);
            members.add(vo);
            if (!vo.available()) {
                allAvailable = false;
                warnings.add("成员「" + vo.name() + "」" + vo.unavailableReason()
                    + ("已停用".equals(vo.unavailableReason()) ? "，开团前请替换或重新启用" : "，开团前请替换"));
            }
        }
        AssistantSubagentDef leadDef = defMap.get(team.getLeadExpertId());
        AssistantExpertTeamMemberVo lead = toMemberVo(tenantId, team.getLeadExpertId(), null, leadDef);
        if (!lead.available()) {
            allAvailable = false;
            warnings.add(0, "主理人「" + lead.name() + "」" + lead.unavailableReason() + "，开团前请更换主理人");
        }
        if (members.isEmpty()) {
            allAvailable = false;
        }
        return new AssistantExpertTeamVo(team.getId(), team.getName(), team.getDescription(),
            team.getLeadExpertId(), lead, members, members.size(),
            team.getSort() == null ? 0 : team.getSort(), allAvailable, warnings,
            team.getCreateTime(), team.getUpdateTime());
    }

    private AssistantExpertTeamMemberVo toMemberVo(String tenantId, Long expertId, Integer sort,
                                                    AssistantSubagentDef d) {
        if (d == null) {
            return new AssistantExpertTeamMemberVo(expertId, "未知专家", null, null, null, null,
                sort, false, "已删除", null, null, null, null);
        }
        String reason = unavailableReason(d);
        return new AssistantExpertTeamMemberVo(expertId, d.getName(), d.getColor(), d.getIcon(),
            d.getCategory(), d.getDescription(), sort, reason == null, reason,
            resolveModelName(tenantId, d.getModelConfigId()), d.getToolsMode(),
            toolsCount(d), resolveKbName(tenantId, d.getKbBinding()));
    }

    private String resolveModelName(String tenantId, Long modelConfigId) {
        if (modelConfigId == null || aiConfigService == null) {
            return null;
        }
        try {
            AiConfig cfg = aiConfigService.resolveConfigById(tenantId, modelConfigId);
            return cfg == null ? null : cfg.getModelName();
        } catch (RuntimeException e) {
            log.debug("[ExpertTeam] 解析专家模型名失败 configId={}: {}", modelConfigId, e.toString());
            return null;
        }
    }

    private Integer toolsCount(AssistantSubagentDef d) {
        if (!"custom".equalsIgnoreCase(d.getToolsMode())) {
            return null;
        }
        String raw = d.getAllowedTools();
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            JsonNode node = JSON.readTree(raw);
            return node != null && node.isArray() ? node.size() : 0;
        } catch (Exception e) {
            return null;
        }
    }

    private String resolveKbName(String tenantId, String kbBindingJson) {
        if (kbBindingJson == null || kbBindingJson.isBlank() || kbConnectionMapper == null) {
            return null;
        }
        try {
            KbBinding binding = KbBindingCodec.parse(kbBindingJson);
            if (binding == null || !binding.enabled() || binding.connectionId() == null) {
                return null;
            }
            KbConnection conn = kbConnectionMapper.selectByIdTenant(tenantId, binding.connectionId());
            if (conn == null) {
                return null;
            }
            String configJson = conn.getConfigJson();
            if (configJson != null && !configJson.isBlank()) {
                JsonNode node = JSON.readTree(configJson);
                JsonNode names = node == null ? null : node.get("kbNames");
                if (names != null && names.isArray() && !names.isEmpty()) {
                    List<String> out = new ArrayList<>();
                    for (JsonNode n : names) {
                        if (n != null && n.isTextual() && !n.asText().isBlank()) {
                            out.add(n.asText());
                        }
                    }
                    if (!out.isEmpty()) {
                        return String.join("、", out);
                    }
                }
            }
            return conn.getDisplayName();
        } catch (Exception e) {
            return null;
        }
    }
}
