package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.domain.model.AssistantSkillAudit;
import com.smartdock.assistant.domain.model.AssistantSkillInstallRequest;
import com.smartdock.assistant.domain.model.AssistantSkillLibraryItem;
import com.smartdock.assistant.domain.model.AssistantSkillSelfInstallPolicy;
import com.smartdock.assistant.domain.vo.AssistantSkillLibraryVo;
import com.smartdock.assistant.mapper.AssistantSkillAuditMapper;
import com.smartdock.assistant.mapper.AssistantSkillInstallRequestMapper;
import com.smartdock.assistant.mapper.AssistantSkillLibraryItemMapper;
import com.smartdock.assistant.mapper.AssistantSkillLibrarySourceMapper;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.mapper.AssistantSkillSelfInstallPolicyMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q9（2026-12-17）：聊天安装只读查询数据源 + 现有 Q16 安装服务端闸核对。
 *
 * <p>钉住：①searchLibrary 返回结构与 installMode 三态（self_install / approval_required /
 * reject_direct）、按 id/名称/描述过滤、最多 20 条；②租户隔离（T1/T2 互不可见）；
 * ③实用 Q16 闸回归：纯提示词按自助策略可装、含脚本转待审批申请、MCP 只生成申请不直装、
 * 策略关闭返回明确人话原因；④listAvailable / AvailableVo 补齐 tenantId / tenantName。</p>
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AssistantSkillLibraryQ9Test {

    private static final String T1 = "111111";
    private static final String T2 = "222222";
    private static final long MEMBER = 7001L;

    @Mock
    private AssistantSkillMapper skillMapper;
    @Mock
    private AssistantSkillLibrarySourceMapper sourceMapper;
    @Mock
    private AssistantSkillLibraryItemMapper itemMapper;
    @Mock
    private AssistantSkillSelfInstallPolicyMapper policyMapper;
    @Mock
    private AssistantSkillInstallRequestMapper requestMapper;
    @Mock
    private AssistantSkillAuditMapper auditMapper;

    @InjectMocks
    private AssistantSkillLibraryService service;

    private static AssistantSkillLibraryItem item(String tenant, String source, String skillId,
                                                  String name, String description, String content,
                                                  int hasScripts, int requiresMcp) {
        AssistantSkillLibraryItem it = new AssistantSkillLibraryItem();
        it.setId(100L + Math.abs(skillId.hashCode()));
        it.setTenantId(tenant);
        it.setSourceId(source);
        it.setSkillId(skillId);
        it.setDisplayName(name);
        it.setDescription(description);
        it.setContent(content);
        it.setVersion("1.0.0");
        it.setSha256(AssistantSkillLibraryService.sha256(content));
        it.setHasScripts(hasScripts);
        it.setRequiresMcp(requiresMcp);
        it.setEnabled(1);
        return it;
    }

    @BeforeEach
    void setUp() {
        when(policyMapper.selectByTenant(anyString())).thenReturn(null);
        when(sourceMapper.selectBySourceId(anyString(), anyString())).thenReturn(null);
        when(sourceMapper.selectByTenant(anyString())).thenReturn(List.of());
        when(itemMapper.selectByTenant(T1)).thenReturn(List.of());
        when(itemMapper.selectByTenant(T2)).thenReturn(List.of());
        when(skillMapper.selectLocalByTenant(anyString())).thenReturn(List.of());
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(skillMapper.insert(any(AssistantSkill.class))).thenReturn(1);
        when(auditMapper.insert(any(AssistantSkillAudit.class))).thenReturn(1);
        when(requestMapper.insert(any(AssistantSkillInstallRequest.class))).thenReturn(1);
    }

    @Test
    void installMode三态判定() {
        assertThat(AssistantSkillLibraryService.installModeFor(false, false, true))
            .as("纯提示词 + 自助策略允许").isEqualTo("self_install");
        assertThat(AssistantSkillLibraryService.installModeFor(false, false, false))
            .as("纯提示词但策略不允许 → 需审批").isEqualTo("approval_required");
        assertThat(AssistantSkillLibraryService.installModeFor(true, false, true))
            .as("含脚本 / 资源 → 需审批").isEqualTo("approval_required");
        assertThat(AssistantSkillLibraryService.installModeFor(false, true, true))
            .as("MCP / 连接器 → 拒绝直装").isEqualTo("reject_direct");
        assertThat(AssistantSkillLibraryService.installModeFor(true, true, true))
            .as("MCP 优先于脚本判定").isEqualTo("reject_direct");
    }

    @Test
    void searchLibrary返回三态结构并带租户字段() {
        when(itemMapper.selectByTenant(T1)).thenReturn(List.of(
            item(T1, "official", "weekly-report", "写周报", "按三步问法成稿", "纯提示词正文", 0, 0),
            item(T1, "official", "docx", "文档（Word）", "生成 Word 文档", "使用 scripts/convert.py", 1, 0),
            item(T1, "official", "mcp-connector", "连接器", "连接外部服务 mcp server", "mcp 连接外部服务", 0, 1)));

        AssistantSkillLibraryVo.SearchSnapshotVo snap = service.searchLibrary(T1, null);
        assertThat(snap.tenantId()).isEqualTo(T1);
        assertThat(snap.tenantName()).isNotBlank();
        assertThat(snap.items()).hasSize(3);
        assertThat(snap.items()).extracting(AssistantSkillLibraryVo.SearchItemVo::skillId)
            .containsExactly("weekly-report", "docx", "mcp-connector");

        AssistantSkillLibraryVo.SearchItemVo plain = snap.items().get(0);
        assertThat(plain.name()).isEqualTo("写周报");
        assertThat(plain.description()).isEqualTo("按三步问法成稿");
        assertThat(plain.source()).isEqualTo("official");
        assertThat(plain.version()).isEqualTo("1.0.0");
        assertThat(plain.sha256()).hasSize(64);
        assertThat(plain.hasScripts()).isFalse();
        assertThat(plain.requiresMcp()).isFalse();
        assertThat(plain.needsApproval()).isFalse();
        assertThat(plain.tenantId()).isEqualTo(T1);
        assertThat(plain.tenantName()).isNotBlank();
        assertThat(plain.installMode()).isEqualTo("self_install");

        AssistantSkillLibraryVo.SearchItemVo script = snap.items().get(1);
        assertThat(script.hasScripts()).isTrue();
        assertThat(script.needsApproval()).isTrue();
        assertThat(script.installMode()).isEqualTo("approval_required");

        AssistantSkillLibraryVo.SearchItemVo mcp = snap.items().get(2);
        assertThat(mcp.requiresMcp()).isTrue();
        assertThat(mcp.needsApproval()).isTrue();
        assertThat(mcp.installMode()).isEqualTo("reject_direct");
    }

    @Test
    void searchLibrary按id名称描述过滤且最多20条() {
        java.util.List<AssistantSkillLibraryItem> many = new java.util.ArrayList<>();
        for (int i = 0; i < 25; i++) {
            many.add(item(T1, "official", "skill-" + i, "技能" + i,
                i == 3 ? "special-needle" : "普通说明", "正文", 0, 0));
        }
        when(itemMapper.selectByTenant(T1)).thenReturn(many);

        AssistantSkillLibraryVo.SearchSnapshotVo all = service.searchLibrary(T1, "");
        assertThat(all.items()).hasSize(AssistantSkillLibraryService.SEARCH_MAX_ITEMS);
        assertThat(AssistantSkillLibraryService.SEARCH_MAX_ITEMS).isEqualTo(20);

        AssistantSkillLibraryVo.SearchSnapshotVo byId = service.searchLibrary(T1, "SKILL-9");
        assertThat(byId.items()).extracting(AssistantSkillLibraryVo.SearchItemVo::skillId)
            .containsExactly("skill-9");

        AssistantSkillLibraryVo.SearchSnapshotVo byName = service.searchLibrary(T1, "技能4");
        assertThat(byName.items()).extracting(AssistantSkillLibraryVo.SearchItemVo::skillId)
            .containsExactly("skill-4");

        AssistantSkillLibraryVo.SearchSnapshotVo byDesc = service.searchLibrary(T1, "needle");
        assertThat(byDesc.items()).extracting(AssistantSkillLibraryVo.SearchItemVo::skillId)
            .containsExactly("skill-3");

        assertThat(service.searchLibrary(T1, "不存在的关键词").items()).isEmpty();
    }

    @Test
    void searchLibrary租户隔离且策略关闭时为空() {
        when(itemMapper.selectByTenant(T1)).thenReturn(List.of(
            item(T1, "official", "t1-only", "T1 技能", "T1 说明", "T1 正文", 0, 0)));
        when(itemMapper.selectByTenant(T2)).thenReturn(List.of(
            item(T2, "official", "t2-only", "T2 技能", "T2 说明", "T2 正文", 0, 0)));

        assertThat(service.searchLibrary(T1, "").items())
            .extracting(AssistantSkillLibraryVo.SearchItemVo::skillId).containsExactly("t1-only");
        AssistantSkillLibraryVo.SearchSnapshotVo t2 = service.searchLibrary(T2, "");
        assertThat(t2.tenantId()).isEqualTo(T2);
        assertThat(t2.items()).extracting(AssistantSkillLibraryVo.SearchItemVo::skillId)
            .containsExactly("t2-only");
        assertThat(t2.items()).allSatisfy(it -> assertThat(it.tenantId()).isEqualTo(T2));

        AssistantSkillSelfInstallPolicy off = new AssistantSkillSelfInstallPolicy();
        off.setTenantId(T1);
        off.setEnabled(0);
        when(policyMapper.selectByTenant(T1)).thenReturn(off);
        assertThat(service.searchLibrary(T1, "").items()).as("策略关闭不提供可装建议").isEmpty();
    }

    @Test
    void listAvailable补齐tenantId与tenantName字段() {
        when(itemMapper.selectByTenant(T1)).thenReturn(List.of(
            item(T1, "official", "docx", "文档（Word）", "生成文档", "脚本正文", 1, 0),
            item(T1, "official", "weekly-report", "写周报", "周报", "纯提示词正文", 0, 0)));

        List<AssistantSkillLibraryVo.AvailableVo> list = service.listAvailable(T1);
        assertThat(list).hasSize(2);
        AssistantSkillLibraryVo.AvailableVo docx = list.get(0);
        assertThat(docx.skillId()).isEqualTo("docx");
        assertThat(docx.version()).isEqualTo("1.0.0");
        assertThat(docx.sha256()).hasSize(64);
        assertThat(docx.hasScripts()).isTrue();
        assertThat(docx.requiresMcp()).isFalse();
        assertThat(docx.tenantId()).isEqualTo(T1);
        assertThat(docx.tenantName()).isNotBlank();
        AssistantSkillLibraryVo.AvailableVo plain = list.get(1);
        assertThat(plain.hasScripts()).isFalse();
        assertThat(plain.requiresMcp()).isFalse();
        assertThat(plain.tenantId()).isEqualTo(T1);
    }

    @Test
    void 纯提示词技能成员按自助策略可直接安装() {
        when(itemMapper.selectByKey(T1, "official", "weekly-report"))
            .thenReturn(item(T1, "official", "weekly-report", "写周报", "周报", "纯提示词正文", 0, 0));

        AssistantSkillLibraryVo.ActionResultVo r = service.install(T1, MEMBER, "weekly-report", "official");
        assertThat(r.status()).isEqualTo("installed");
        assertThat(r.installed()).isTrue();
        assertThat(r.enabled()).isTrue();
        assertThat(r.requestId()).isNull();
        verify(skillMapper).insert(any(AssistantSkill.class));
        verify(requestMapper, never()).insert(any(AssistantSkillInstallRequest.class));
    }

    @Test
    void 含脚本技能生成待审批申请不直接安装且文案说清() {
        when(itemMapper.selectByKey(T1, "official", "docx"))
            .thenReturn(item(T1, "official", "docx", "文档（Word）", "生成文档", "使用 scripts/convert.py", 1, 0));

        AssistantSkillLibraryVo.ActionResultVo r = service.install(T1, MEMBER, "docx", "official");
        assertThat(r.status()).isEqualTo("pending_approval");
        assertThat(r.installed()).isFalse();
        assertThat(r.enabled()).isFalse();
        assertThat(r.requestId()).startsWith("skreq-");
        assertThat(r.message()).contains("已生成申请").contains("平台管理员审批");
        ArgumentCaptor<AssistantSkillInstallRequest> reqCap =
            ArgumentCaptor.forClass(AssistantSkillInstallRequest.class);
        verify(requestMapper).insert(reqCap.capture());
        AssistantSkillInstallRequest req = reqCap.getValue();
        assertThat(req.getTenantId()).isEqualTo(T1);
        assertThat(req.getSkillId()).isEqualTo("docx");
        assertThat(req.getStatus()).isEqualTo("PENDING");
        assertThat(req.getHasScripts()).isEqualTo(1);
        assertThat(req.getRequiresMcp()).isEqualTo(0);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
    }

    @Test
    void MCP连接器类不在聊天直装只生成申请() {
        when(itemMapper.selectByKey(T1, "official", "mcp-connector"))
            .thenReturn(item(T1, "official", "mcp-connector", "连接器", "连接外部服务 mcp",
                "连接外部服务 mcp server command", 0, 1));

        AssistantSkillLibraryVo.ActionResultVo r = service.install(T1, MEMBER, "mcp-connector", "official");
        assertThat(r.status()).isEqualTo("pending_approval");
        assertThat(r.installed()).isFalse();
        assertThat(r.enabled()).isFalse();
        assertThat(r.message()).contains("已生成申请").contains("平台管理员审批");
        ArgumentCaptor<AssistantSkillInstallRequest> reqCap =
            ArgumentCaptor.forClass(AssistantSkillInstallRequest.class);
        verify(requestMapper).insert(reqCap.capture());
        AssistantSkillInstallRequest req = reqCap.getValue();
        assertThat(req.getRequiresMcp()).isEqualTo(1);
        assertThat(req.getHasScripts()).isEqualTo(0);
        assertThat(req.getTenantId()).isEqualTo(T1);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
    }

    @Test
    void 策略关闭时成员安装返回明确人话原因() {
        AssistantSkillSelfInstallPolicy off = new AssistantSkillSelfInstallPolicy();
        off.setTenantId(T1);
        off.setEnabled(0);
        off.setAllowImport(1);
        when(policyMapper.selectByTenant(T1)).thenReturn(off);

        assertThatThrownBy(() -> service.install(T1, MEMBER, "weekly-report", "official"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("管理员已关闭成员自助安装技能")
            .extracting("code").isEqualTo(403);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(requestMapper, never()).insert(any(AssistantSkillInstallRequest.class));
    }
}
