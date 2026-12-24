package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.AssistantExpertTeamBo;
import com.smartdock.assistant.domain.model.AssistantExpertTeam;
import com.smartdock.assistant.domain.model.AssistantExpertTeamMember;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamExpertOptionsVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamListVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMemberMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.KbConnectionMapper;
import com.smartdock.service.IAiConfigService;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 专家团管理校验与可用性（计划 §6.1 / §7.2 / §9.1-1）：
 * 名称/简介边界、重名 409、成员 1–4、主理人兼成员、成员停用/未共享/已删/跨租户；
 * 列表 available/warnings 实时判定；可选专家按管理员/成员口径裁剪。
 */
@Tag("local")
class ExpertTeamValidationTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private AssistantExpertTeamMapper teamMapper;
    private AssistantExpertTeamMemberMapper memberMapper;
    private AssistantSubagentDefMapper defMapper;
    private AssistantExpertTeamService service;

    private final Map<Long, AssistantSubagentDef> defs = new LinkedHashMap<>();
    private final AtomicReference<AssistantExpertTeam> insertedTeam = new AtomicReference<>();
    private final AtomicReference<List<AssistantExpertTeamMember>> insertedMembers = new AtomicReference<>(List.of());

    @BeforeEach
    void setUp() {
        teamMapper = mock(AssistantExpertTeamMapper.class);
        memberMapper = mock(AssistantExpertTeamMemberMapper.class);
        defMapper = mock(AssistantSubagentDefMapper.class);
        service = new AssistantExpertTeamService(teamMapper, memberMapper, defMapper,
            mock(AssistantConversationMapper.class), mock(IAiConfigService.class), mock(KbConnectionMapper.class));

        when(defMapper.selectByTenantAndIds(eq(TENANT), any(Collection.class)))
            .thenAnswer(inv -> {
                Collection<?> ids = inv.getArgument(1);
                List<AssistantSubagentDef> out = new ArrayList<>();
                for (Object id : ids) {
                    AssistantSubagentDef d = defs.get(((Number) id).longValue());
                    if (d != null) {
                        out.add(d);
                    }
                }
                return out;
            });
        when(teamMapper.insertOne(any(AssistantExpertTeam.class))).thenAnswer(inv -> {
            insertedTeam.set(inv.getArgument(0));
            return 1;
        });
        when(memberMapper.insertBatch(any())).thenAnswer(inv -> {
            Object arg = inv.getArgument(0);
            @SuppressWarnings("unchecked")
            List<AssistantExpertTeamMember> rows = (List<AssistantExpertTeamMember>) arg;
            insertedMembers.set(new ArrayList<>(rows));
            return rows.size();
        });
        when(teamMapper.selectByIdTenant(eq(TENANT), anyLong())).thenAnswer(inv -> insertedTeam.get());
        when(memberMapper.listByTeam(eq(TENANT), anyLong())).thenAnswer(inv -> insertedMembers.get());
        when(teamMapper.selectByNameTenant(eq(TENANT), anyString())).thenReturn(null);
    }

    private AssistantSubagentDef def(long id, String name, String status, String enabled, String delFlag) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(id);
        d.setTenantId(TENANT);
        d.setSlug("slug-" + id);
        d.setName(name);
        d.setColor("#2f5fd0");
        d.setDescription("说明-" + name);
        d.setCategory("办公效率");
        d.setPublishStatus(status);
        d.setEnabled(enabled);
        d.setDelFlag(delFlag);
        d.setToolsMode("all");
        d.setAllowedTools("[]");
        d.setPublishedSnapshot("{\"slug\":\"slug-" + id + "\"}");
        d.setSnapshotSha256("hash-" + id);
        d.setVersion(1);
        defs.put(id, d);
        return d;
    }

    private AssistantExpertTeamBo bo(String name, String desc, Long lead, List<Long> members) {
        return new AssistantExpertTeamBo(name, desc, lead, members);
    }

    private AssistantExpertTeam existingTeam(long id, String name, long lead) {
        AssistantExpertTeam t = new AssistantExpertTeam();
        t.setId(id);
        t.setTenantId(TENANT);
        t.setName(name);
        t.setLeadExpertId(lead);
        t.setSort(0);
        t.setDelFlag("0");
        return t;
    }

    // ------------------------------------------------------------------ 管理校验

    @Test
    void 没有编辑权_直接403不写库() {
        def(1L, "主理人", "shared", "1", "0");
        def(2L, "成员甲", "shared", "1", "0");
        assertThatThrownBy(() -> service.create(TENANT, USER, false, bo("团", null, 1L, List.of(2L))))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(403);
                assertThat(e.getMessage()).isEqualTo("没有管理专家团的权限");
            });
        verify(teamMapper, never()).insertOne(any());
    }

    @Test
    void 名称空或超长_400() {
        def(1L, "主理人", "shared", "1", "0");
        def(2L, "成员甲", "shared", "1", "0");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("   ", null, 1L, List.of(2L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("请填写专家团名称")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团".repeat(41), null, 1L, List.of(2L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("专家团名称最多 40 个字");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", "简".repeat(161), 1L, List.of(2L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("简介最多 160 个字");
        verify(teamMapper, never()).insertOne(any());
    }

    @Test
    void 同租户重名_409() {
        def(1L, "主理人", "shared", "1", "0");
        def(2L, "成员甲", "shared", "1", "0");
        when(teamMapper.selectByNameTenant(TENANT, "重名团")).thenReturn(existingTeam(99L, "重名团", 1L));
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo(" 重名团 ", null, 1L, List.of(2L))))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(409);
                assertThat(e.getMessage()).isEqualTo("已有同名的专家团，请换一个名字");
            });
        verify(teamMapper, never()).insertOne(any());
    }

    @Test
    void 成员数量边界_0位与5位都拒绝() {
        def(1L, "主理人", "shared", "1", "0");
        for (long i = 2; i <= 6; i++) {
            def(i, "成员" + i, "shared", "1", "0");
        }
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 1L, List.of())))
            .isInstanceOf(ServiceException.class)
            .hasMessage("至少选择 1 位成员");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 1L, List.of(2L, 3L, 4L, 5L, 6L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("成员最多 4 位");
        verify(teamMapper, never()).insertOne(any());
    }

    @Test
    void 主理人兼成员_400() {
        def(1L, "主理人", "shared", "1", "0");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 1L, List.of(1L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("主理人不能再作为成员");
    }

    @Test
    void 成员停用未共享已删跨租户_逐一点名拒绝() {
        def(1L, "主理人", "shared", "1", "0");
        def(2L, "停用成员", "shared", "0", "0");
        def(3L, "未共享成员", "draft", "1", "0");
        def(4L, "已删成员", "shared", "1", "1");

        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 1L, List.of(2L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("成员「停用成员」已停用，不能加入专家团");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 1L, List.of(3L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("成员「未共享成员」未共享，不能加入专家团");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 1L, List.of(4L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("成员「已删成员」已删除，不能加入专家团");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 1L, List.of(999L))))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不存在或已删除");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 99L, List.of(1L))))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("主理人")
            .hasMessageContaining("不存在或已删除");
        verify(teamMapper, never()).insertOne(any());
    }

    @Test
    void 主理人停用或未共享_拒绝() {
        def(1L, "停用主理人", "shared", "0", "0");
        def(2L, "成员甲", "shared", "1", "0");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 1L, List.of(2L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("主理人「停用主理人」已停用，不能设为专家团主理人");
        def(3L, "草稿主理人", "draft", "1", "0");
        assertThatThrownBy(() -> service.create(TENANT, USER, true, bo("团", null, 3L, List.of(2L))))
            .isInstanceOf(ServiceException.class)
            .hasMessage("主理人「草稿主理人」未共享，不能设为专家团主理人");
    }

    @Test
    void 合法1到4位成员_重复成员自动去重_正常写入() {
        def(1L, "主理人", "shared", "1", "0");
        def(2L, "成员甲", "shared", "1", "0");
        def(3L, "成员乙", "shared", "1", "0");
        def(4L, "成员丙", "shared", "1", "0");

        AssistantExpertTeamVo one = service.create(TENANT, USER, true, bo(" 小团 ", " 简介 ", 1L, List.of(2L, 2L)));
        assertThat(one.name()).isEqualTo("小团");
        assertThat(one.description()).isEqualTo("简介");
        assertThat(one.leadExpertId()).isEqualTo(1L);
        assertThat(one.members()).hasSize(1);
        assertThat(one.memberCount()).isEqualTo(1);
        assertThat(one.available()).isTrue();

        AssistantExpertTeamVo four = service.create(TENANT, USER, true, bo("大团", null, 1L, List.of(2L, 3L, 4L)));
        assertThat(four.members()).hasSize(3);
        assertThat(four.memberCount()).isEqualTo(3);
        assertThat(four.available()).isTrue();
        verify(memberMapper, org.mockito.Mockito.times(2)).insertBatch(any());
    }

    // ------------------------------------------------------------------ 列表可用性 / warnings

    @Test
    void 列表实时判定可用性与warnings_成员停用或已删或主理人停用() {
        AssistantSubagentDef lead = def(1L, "主理人", "shared", "1", "0");
        AssistantSubagentDef ok = def(2L, "正常成员", "shared", "1", "0");
        AssistantSubagentDef disabled = def(3L, "停用成员", "shared", "0", "0");
        AssistantSubagentDef deleted = def(4L, "已删成员", "shared", "1", "1");
        AssistantExpertTeam t = existingTeam(100L, "一团", 1L);
        when(teamMapper.listByTenant(TENANT, null)).thenReturn(List.of(t));
        when(memberMapper.listByTeams(eq(TENANT), any())).thenReturn(List.of(
            member(100L, 2L, 0), member(100L, 3L, 1), member(100L, 4L, 2)));

        AssistantExpertTeamListVo list = service.list(TENANT, true, null);

        assertThat(list.items()).hasSize(1);
        assertThat(list.total()).isEqualTo(1);
        assertThat(list.canEdit()).isTrue();
        AssistantExpertTeamVo vo = list.items().get(0);
        assertThat(vo.available()).isFalse();
        assertThat(vo.lead().available()).isTrue();
        assertThat(vo.lead().name()).isEqualTo("主理人");
        assertThat(vo.members()).extracting(m -> m.name()).containsExactly("正常成员", "停用成员", "已删成员");
        assertThat(vo.members().get(0).available()).isTrue();
        assertThat(vo.members().get(1).available()).isFalse();
        assertThat(vo.members().get(1).unavailableReason()).isEqualTo("已停用");
        assertThat(vo.members().get(2).available()).isFalse();
        assertThat(vo.members().get(2).unavailableReason()).isEqualTo("已删除");
        assertThat(vo.warnings()).anyMatch(w -> w.equals("成员「停用成员」已停用，开团前请替换或重新启用"));
        assertThat(vo.warnings()).anyMatch(w -> w.equals("成员「已删成员」已删除，开团前请替换"));

        lead.setEnabled("0");
        AssistantExpertTeamVo leadOff = service.list(TENANT, false, null).items().get(0);
        assertThat(leadOff.available()).isFalse();
        assertThat(leadOff.warnings()).anyMatch(w -> w.equals("主理人「主理人」已停用，开团前请更换主理人"));
        assertThat(ok.getEnabled()).isEqualTo("1");
    }

    @Test
    void 可选专家_共享且启用才可选_管理员额外看到停用项() {
        def(1L, "可用专家", "shared", "1", "0");
        def(2L, "停用专家", "shared", "0", "0");
        def(3L, "草稿专家", "draft", "1", "0");
        def(4L, "非专家定义", null, "1", "0");
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(defs.get(1L), defs.get(2L), defs.get(3L), defs.get(4L)));

        AssistantExpertTeamExpertOptionsVo memberView = service.availableExperts(TENANT, false);
        assertThat(memberView.canEdit()).isFalse();
        assertThat(memberView.experts()).extracting(o -> o.name()).containsExactly("可用专家");
        assertThat(memberView.experts().get(0).available()).isTrue();
        assertThat(memberView.experts().get(0).enabled()).isTrue();

        AssistantExpertTeamExpertOptionsVo adminView = service.availableExperts(TENANT, true);
        assertThat(adminView.canEdit()).isTrue();
        assertThat(adminView.experts()).extracting(o -> o.name()).containsExactly("可用专家", "停用专家", "草稿专家");
        assertThat(adminView.experts().get(1).enabled()).isFalse();
        assertThat(adminView.experts().get(1).available()).isFalse();
        assertThat(adminView.experts().get(1).unavailableReason()).isEqualTo("已停用");
        assertThat(adminView.experts().get(2).available()).isFalse();
        assertThat(adminView.experts().get(2).unavailableReason()).isEqualTo("未共享");
    }

    private static AssistantExpertTeamMember member(long teamId, long expertId, int sort) {
        AssistantExpertTeamMember m = new AssistantExpertTeamMember();
        m.setId(1000L + expertId);
        m.setTenantId(TENANT);
        m.setTeamId(teamId);
        m.setExpertId(expertId);
        m.setSort(sort);
        return m;
    }
}
