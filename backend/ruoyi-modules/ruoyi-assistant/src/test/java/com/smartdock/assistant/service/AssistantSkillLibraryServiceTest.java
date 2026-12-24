package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.domain.model.AssistantSkillAudit;
import com.smartdock.assistant.domain.model.AssistantSkillInstallRequest;
import com.smartdock.assistant.domain.model.AssistantSkillLibraryItem;
import com.smartdock.assistant.domain.model.AssistantSkillLibrarySource;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q16（2026-12-16）：成员自助安装纯提示词技能、租户隔离、脚本/MCP 包进审批、策略开关、审计字段。
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AssistantSkillLibraryServiceTest {

    private static final String T1 = "111111";
    private static final String T2 = "222222";
    private static final long MEMBER = 7001L;
    private static final long ADMIN = 1L;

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
                                                  String content, int hasScripts, int requiresMcp) {
        AssistantSkillLibraryItem it = new AssistantSkillLibraryItem();
        it.setId(100L + Math.abs(skillId.hashCode()));
        it.setTenantId(tenant);
        it.setSourceId(source);
        it.setSkillId(skillId);
        it.setDisplayName("周报生成");
        it.setDescription("按模板生成周报");
        it.setContent(content);
        it.setVersion("1.0.0");
        it.setSha256(AssistantSkillLibraryService.sha256(content));
        it.setHasScripts(hasScripts);
        it.setRequiresMcp(requiresMcp);
        it.setEnabled(1);
        return it;
    }

    private void defaultStubs() {
        when(policyMapper.selectByTenant(anyString())).thenReturn(null);
        when(sourceMapper.selectBySourceId(anyString(), anyString())).thenReturn(null);
        when(sourceMapper.selectByTenant(anyString())).thenReturn(List.of());
        when(itemMapper.selectByTenant(T2)).thenReturn(List.of());
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of());
        when(skillMapper.selectLocalByTenant(T2)).thenReturn(List.of());
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(skillMapper.insert(any(AssistantSkill.class))).thenReturn(1);
        when(auditMapper.insert(any(AssistantSkillAudit.class))).thenReturn(1);
        when(requestMapper.insert(any(AssistantSkillInstallRequest.class))).thenReturn(1);
    }

    @BeforeEach
    void setUp() {
        defaultStubs();
    }

    @Test
    void 成员安装纯提示词技能成功_默认启用并记录来源版本指纹与审计() {
        AssistantSkillLibraryItem plain = item(T1, "official", "weekly-report",
            "---\nname: weekly-report\n---\n把本周事项整理成周报。", 0, 0);
        when(itemMapper.selectByKey(T1, "official", "weekly-report")).thenReturn(plain);
        AssistantSkillLibraryVo.ActionResultVo r = service.install(T1, MEMBER, "weekly-report", "official");
        assertThat(r.status()).isEqualTo("installed");
        assertThat(r.installed()).isTrue();
        assertThat(r.enabled()).isTrue();
        assertThat(r.requestId()).isNull();
        ArgumentCaptor<AssistantSkill> skillCap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper).insert(skillCap.capture());
        AssistantSkill row = skillCap.getValue();
        assertThat(row.getTenantId()).isEqualTo(T1);
        assertThat(row.getSkillId()).isEqualTo("weekly-report");
        assertThat(row.getDisabled()).isEqualTo(0);
        assertThat(row.getMinRole()).isEqualTo("member");
        assertThat(row.getSource()).isEqualTo("official");
        assertThat(row.getVersion()).isEqualTo("1.0.0");
        assertThat(row.getSha256()).hasSize(64);
        assertThat(row.getInstalledBy()).isEqualTo(MEMBER);
        assertThat(row.getInstalledAt()).isNotNull();
        assertThat(row.getHasScripts()).isEqualTo(0);
        ArgumentCaptor<AssistantSkillAudit> auditCap = ArgumentCaptor.forClass(AssistantSkillAudit.class);
        verify(auditMapper).insert(auditCap.capture());
        AssistantSkillAudit audit = auditCap.getValue();
        assertThat(audit.getTenantId()).isEqualTo(T1);
        assertThat(audit.getSkillId()).isEqualTo("weekly-report");
        assertThat(audit.getAction()).isEqualTo("install");
        assertThat(audit.getSource()).isEqualTo("official");
        assertThat(audit.getVersion()).isEqualTo("1.0.0");
        assertThat(audit.getSha256()).isEqualTo(row.getSha256());
        assertThat(audit.getOperatorId()).isEqualTo(MEMBER);
        assertThat(audit.getCreateTime()).isNotNull();
    }

    @Test
    void 跨租户不可见_另一个租户看不到别家目录条目与已装状态() {
        AssistantSkillLibraryItem t1Item = item(T1, "official", "weekly-report", "纯提示词正文", 0, 0);
        when(itemMapper.selectByTenant(T1)).thenReturn(List.of(t1Item));
        when(itemMapper.selectByTenant(T2)).thenReturn(List.of());
        assertThat(service.listAvailable(T1)).extracting(AssistantSkillLibraryVo.AvailableVo::skillId)
            .containsExactly("weekly-report");
        assertThat(service.listAvailable(T2)).isEmpty();

        // T2 安装时按 T2 查条目，不会命中 T1 的行（t1-only-skill 不在内置兜底里，official 来源启停仍可校验）
        when(itemMapper.selectByTenant(T1)).thenReturn(List.of(
            t1Item, item(T1, "official", "t1-only-skill", "T1 专属提示词", 0, 0)));
        when(itemMapper.selectByKey(T2, "official", "t1-only-skill")).thenReturn(null);
        assertThatThrownBy(() -> service.install(T2, MEMBER, "t1-only-skill", "official"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(404);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
    }

    @Test
    void 含脚本或MCP的技能包进入管理员审批不自动启用() {
        AssistantSkillLibraryItem script = item(T1, "official", "docx", "使用 scripts/convert.py 生成文档", 0, 0);
        when(itemMapper.selectByKey(T1, "official", "docx")).thenReturn(script);
        AssistantSkillLibraryVo.ActionResultVo r = service.install(T1, MEMBER, "docx", "official");
        assertThat(r.status()).isEqualTo("pending_approval");
        assertThat(r.installed()).isFalse();
        assertThat(r.enabled()).isFalse();
        assertThat(r.requestId()).startsWith("skreq-");
        ArgumentCaptor<AssistantSkillInstallRequest> reqCap = ArgumentCaptor.forClass(AssistantSkillInstallRequest.class);
        verify(requestMapper).insert(reqCap.capture());
        AssistantSkillInstallRequest req = reqCap.getValue();
        assertThat(req.getTenantId()).isEqualTo(T1);
        assertThat(req.getSkillId()).isEqualTo("docx");
        assertThat(req.getStatus()).isEqualTo("PENDING");
        assertThat(req.getHasScripts()).isEqualTo(1);
        assertThat(req.getRequestedBy()).isEqualTo(MEMBER);
        assertThat(req.getRequestedAt()).isNotNull();
        assertThat(req.getRequestId()).isEqualTo(r.requestId());
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
        ArgumentCaptor<AssistantSkillAudit> auditCap = ArgumentCaptor.forClass(AssistantSkillAudit.class);
        verify(auditMapper).insert(auditCap.capture());
        assertThat(auditCap.getValue().getAction()).isEqualTo("install_pending");

        // MCP / 连接声明同样必须审批
        AssistantSkillLibraryItem mcp = item(T1, "official", "connector-skill", "连接外部服务 mcp server", 0, 0);
        when(itemMapper.selectByKey(T1, "official", "connector-skill")).thenReturn(mcp);
        assertThat(service.install(T1, MEMBER, "connector-skill", "official").status()).isEqualTo("pending_approval");
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
    }

    @Test
    void 管理员关闭自助安装后成员安装与列表均被挡() {
        AssistantSkillSelfInstallPolicy off = new AssistantSkillSelfInstallPolicy();
        off.setTenantId(T1);
        off.setEnabled(0);
        off.setAllowImport(1);
        when(policyMapper.selectByTenant(T1)).thenReturn(off);
        when(itemMapper.selectByKey(T1, "official", "weekly-report"))
            .thenReturn(item(T1, "official", "weekly-report", "正文", 0, 0));
        assertThat(service.listAvailable(T1)).isEmpty();
        assertThatThrownBy(() -> service.install(T1, MEMBER, "weekly-report", "official"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "weekly-report", "周报", "说明", "正文", "official"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        // Q16：停用/卸载同样是自助安装面动作，策略关闭后后端必须拒绝（不能只靠前端隐藏）
        assertThatThrownBy(() -> service.toggle(T1, MEMBER, "weekly-report", false, false))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> service.uninstall(T1, MEMBER, "weekly-report", false))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).selectLocalOne(anyString(), anyString());
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
        verify(skillMapper, never()).deleteLocal(anyString(), anyString());
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
    }

    @Test
    void 策略关闭后管理员仍可停用卸载已安装技能_不被策略反锁() {
        AssistantSkillSelfInstallPolicy off = new AssistantSkillSelfInstallPolicy();
        off.setTenantId(T1);
        off.setEnabled(0);
        when(policyMapper.selectByTenant(T1)).thenReturn(off);
        AssistantSkill adminInstalled = new AssistantSkill();
        adminInstalled.setId(5L);
        adminInstalled.setTenantId(T1);
        adminInstalled.setSkillId("weekly-report");
        adminInstalled.setSource("official");
        adminInstalled.setInstalledBy(ADMIN);
        adminInstalled.setDisabled(0);
        when(skillMapper.selectLocalOne(T1, "weekly-report")).thenReturn(adminInstalled);

        assertThat(service.toggle(T1, ADMIN, "weekly-report", false, true).enabled()).isFalse();
        assertThat(service.uninstall(T1, ADMIN, "weekly-report", true).status()).isEqualTo("uninstalled");
        verify(skillMapper).updateById(adminInstalled);
        verify(skillMapper).deleteLocal(T1, "weekly-report");
    }

    @Test
    void 外部导入正文上限与前端一致_200KB按字节校验且不放行超限() {
        String content25k = "纯提示词正文。".repeat(3_500);
        assertThat(content25k.length()).isGreaterThan(20_000).isLessThan(200 * 1024);
        AssistantSkillLibraryVo.ActionResultVo ok =
            service.importSkill(T1, MEMBER, "long-prompt", "长提示词技能", "超过旧2万字上限但未超200KB",
                content25k, "member");
        assertThat(ok.status()).isEqualTo("installed");
        verify(skillMapper, times(1)).insert(any(AssistantSkill.class));

        // 200KB 按 UTF-8 字节算（中文 3 字节/字）：7 万字中文 = 210KB，必须拒绝
        String overBytes = "中".repeat(70_000);
        assertThat(overBytes.length()).isLessThan(200 * 1024);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "over-bytes", "超限技能", "说明",
            overBytes, "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
        verify(skillMapper, times(1)).insert(any(AssistantSkill.class));

        String overBytesAscii = "x".repeat(200 * 1024 + 1);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "over-ascii", "超限技能", "说明",
            overBytesAscii, "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
    }

    @Test
    void 来源白名单拒绝不在名单里的来源() {
        AssistantSkillSelfInstallPolicy policy = new AssistantSkillSelfInstallPolicy();
        policy.setTenantId(T1);
        policy.setEnabled(1);
        policy.setAllowImport(1);
        policy.setAllowedSourceIds("official");
        when(policyMapper.selectByTenant(T1)).thenReturn(policy);
        when(sourceMapper.selectBySourceId(T1, "custom-source")).thenReturn(new AssistantSkillLibrarySource());
        assertThatThrownBy(() -> service.install(T1, MEMBER, "weekly-report", "custom-source"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        // official 在名单内可继续到 resolveItem 找不到 -> 404（证明白名单通过）
        when(itemMapper.selectByKey(T1, "official", "not-a-builtin-skill")).thenReturn(null);
        assertThatThrownBy(() -> service.install(T1, MEMBER, "not-a-builtin-skill", "official"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(404);
    }

    @Test
    void 管理员审批通过启用_驳回不建技能_可停用与卸载回滚() {
        AssistantSkillInstallRequest req = new AssistantSkillInstallRequest();
        req.setId(9L);
        req.setRequestId("skreq-1");
        req.setTenantId(T1);
        req.setSkillId("docx");
        req.setDisplayName("文档（Word）");
        req.setDescription("生成文档");
        req.setContent("脚本正文 scripts/run.py");
        req.setSourceId("official");
        req.setSource("official");
        req.setVersion("0.2.10");
        req.setSha256(AssistantSkillLibraryService.sha256(req.getContent()));
        req.setHasScripts(1);
        req.setRequiresMcp(0);
        req.setStatus("PENDING");
        when(requestMapper.selectByRequestId(T1, "skreq-1")).thenReturn(req);
        when(requestMapper.review(org.mockito.ArgumentMatchers.eq(T1), org.mockito.ArgumentMatchers.eq("skreq-1"),
            org.mockito.ArgumentMatchers.eq("APPROVED"), org.mockito.ArgumentMatchers.eq(ADMIN),
            any(java.util.Date.class), org.mockito.ArgumentMatchers.isNull())).thenReturn(1);
        AssistantSkillLibraryVo.ActionResultVo approved = service.approve(T1, ADMIN, "skreq-1", true);
        assertThat(approved.status()).isEqualTo("approved");
        assertThat(approved.installed()).isTrue();
        verify(skillMapper).insert(any(AssistantSkill.class));

        // 驳回
        AssistantSkillInstallRequest pending2 = new AssistantSkillInstallRequest();
        pending2.setRequestId("skreq-2");
        pending2.setTenantId(T1);
        pending2.setSkillId("script-skill");
        pending2.setStatus("PENDING");
        pending2.setSource("official");
        when(requestMapper.selectByRequestId(T1, "skreq-2")).thenReturn(pending2);
        when(requestMapper.review(org.mockito.ArgumentMatchers.eq(T1), org.mockito.ArgumentMatchers.eq("skreq-2"),
            org.mockito.ArgumentMatchers.eq("REJECTED"), org.mockito.ArgumentMatchers.eq(ADMIN),
            any(java.util.Date.class), anyString())).thenReturn(1);
        AssistantSkillLibraryVo.ActionResultVo rejected = service.approve(T1, ADMIN, "skreq-2", false);
        assertThat(rejected.status()).isEqualTo("rejected");
        assertThat(rejected.installed()).isFalse();

        // 启停与卸载
        AssistantSkill installed = new AssistantSkill();
        installed.setId(3L);
        installed.setTenantId(T1);
        installed.setSkillId("docx");
        installed.setSource("official");
        installed.setInstalledBy(ADMIN);
        installed.setDisabled(0);
        when(skillMapper.selectLocalOne(T1, "docx")).thenReturn(installed);
        AssistantSkillLibraryVo.ActionResultVo disabled = service.toggle(T1, MEMBER, "docx", false, false);
        assertThat(disabled.enabled()).isFalse();
        assertThat(installed.getDisabled()).isEqualTo(1);
        verify(skillMapper).updateById(installed);
        AssistantSkillLibraryVo.ActionResultVo uninstalled = service.uninstall(T1, ADMIN, "docx", true);
        assertThat(uninstalled.status()).isEqualTo("uninstalled");
        verify(skillMapper).deleteLocal(T1, "docx");
        // 审计：批准/驳回/停用/卸载每一步都留痕（来源/版本/指纹/操作人）
        ArgumentCaptor<AssistantSkillAudit> auditCap = ArgumentCaptor.forClass(AssistantSkillAudit.class);
        verify(auditMapper, times(4)).insert(auditCap.capture());
        assertThat(auditCap.getAllValues()).extracting(AssistantSkillAudit::getAction)
            .containsExactly("approve", "reject", "disable", "uninstall");
        assertThat(auditCap.getAllValues()).extracting(AssistantSkillAudit::getOperatorId)
            .containsExactly(ADMIN, ADMIN, MEMBER, ADMIN);
        assertThat(auditCap.getAllValues()).allSatisfy(a -> {
            assertThat(a.getTenantId()).isEqualTo(T1);
            assertThat(a.getCreateTime()).isNotNull();
        });
    }

    @Test
    void 外部导入纯提示词走导入策略与字段校验_脚本进审批() {
        AssistantSkillLibraryVo.ActionResultVo ok =
            service.importSkill(T1, MEMBER, "my-checklist", "检查清单", "纯提示词清单", "按步骤检查。", "member");
        assertThat(ok.status()).isEqualTo("installed");
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper).insert(cap.capture());
        assertThat(cap.getValue().getSource()).isEqualTo("member");
        assertThat(cap.getValue().getVersion()).isEqualTo("member-import");
        assertThat(cap.getValue().getSha256()).hasSize(64);

        AssistantSkillLibraryVo.ActionResultVo pending =
            service.importSkill(T1, MEMBER, "my-script", "脚本技能", "含脚本", "运行 python run.py", "member");
        assertThat(pending.status()).isEqualTo("pending_approval");
        verify(requestMapper, times(1)).insert(any(AssistantSkillInstallRequest.class));

        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "bad id", "x", "y", "z", "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "ok-id", "x", "y", "", "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
    }

    @Test
    void 策略读写字段与FE一致_关闭外部导入时拒绝导入() {
        AssistantSkillSelfInstallPolicy row = new AssistantSkillSelfInstallPolicy();
        row.setTenantId(T1);
        row.setEnabled(1);
        row.setAllowImport(1);
        row.setAllowedSourceIds("official,custom");
        when(policyMapper.selectByTenant(T1)).thenReturn(row);
        AssistantSkillLibraryVo.PolicyVo vo = service.getPolicy(T1);
        assertThat(vo.allowSelfInstall()).isTrue();
        assertThat(vo.allowedSourceIds()).containsExactly("official", "custom");
        assertThat(vo.disableExternalImport()).isFalse();

        AssistantSkillLibraryVo.PolicyVo saved = service.updatePolicy(T1, ADMIN, false, false, List.of("official"));
        assertThat(saved.allowSelfInstall()).isFalse();
        assertThat(saved.disableExternalImport()).isTrue();
        assertThat(saved.allowedSourceIds()).containsExactly("official");
        ArgumentCaptor<AssistantSkillSelfInstallPolicy> savedCap =
            ArgumentCaptor.forClass(AssistantSkillSelfInstallPolicy.class);
        verify(policyMapper).upsertPolicy(savedCap.capture());
        AssistantSkillSelfInstallPolicy persisted = savedCap.getValue();
        assertThat(persisted.getTenantId()).isEqualTo(T1);
        assertThat(persisted.getEnabled()).isZero();
        assertThat(persisted.getAllowImport()).isZero();
        assertThat(persisted.getAllowedSourceIds()).isEqualTo("official");
        assertThat(persisted.getUpdateBy()).isEqualTo(ADMIN);
        ArgumentCaptor<AssistantSkillAudit> policyAudit = ArgumentCaptor.forClass(AssistantSkillAudit.class);
        verify(auditMapper).insert(policyAudit.capture());
        assertThat(policyAudit.getValue().getAction()).isEqualTo("policy_update");
        assertThat(policyAudit.getValue().getOperatorId()).isEqualTo(ADMIN);
        assertThat(policyAudit.getValue().getDetail()).contains("enabled=false").contains("official");

        // 关闭外部导入但自助安装仍开启：importSkill 必须被 allowImport 分支 403 挡住
        AssistantSkillSelfInstallPolicy noImport = new AssistantSkillSelfInstallPolicy();
        noImport.setTenantId(T1);
        noImport.setEnabled(1);
        noImport.setAllowImport(0);
        when(policyMapper.selectByTenant(T1)).thenReturn(noImport);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "blocked-import", "禁止导入", "说明", "纯提示词正文", "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(requestMapper, never()).insert(any(AssistantSkillInstallRequest.class));
    }

    @Test
    void 策略读取异常_失败关闭返回503且不放行安装() {
        when(policyMapper.selectByTenant(T1)).thenThrow(new RuntimeException("db down"));
        assertThatThrownBy(() -> service.install(T1, MEMBER, "weekly-report", "official"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(503);
        assertThatThrownBy(() -> service.listAvailable(T1))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(503);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "x", "名字", "说明", "正文", "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(503);
        assertThatThrownBy(() -> service.toggle(T1, MEMBER, "weekly-report", false, false))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(503);
        // 卸载仅管理员可执行：普通成员在策略读取前即 403，同样不触达任何表
        assertThatThrownBy(() -> service.uninstall(T1, MEMBER, "weekly-report", false))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> service.getPolicy(T1))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(503);
        verifyNoInteractions(skillMapper, itemMapper, requestMapper, auditMapper, sourceMapper);
    }

    @Test
    void 首次保存策略也走原子upsert_不依赖select后insert() {
        when(policyMapper.selectByTenant(T1)).thenReturn(null);
        AssistantSkillLibraryVo.PolicyVo saved = service.updatePolicy(T1, ADMIN, true, false, List.of("official"));
        assertThat(saved.allowSelfInstall()).isTrue();
        assertThat(saved.disableExternalImport()).isTrue();
        verify(policyMapper).upsertPolicy(any(AssistantSkillSelfInstallPolicy.class));
        verify(policyMapper, never()).insert(any(AssistantSkillSelfInstallPolicy.class));
    }

    @Test
    void 可安装清单信封携带本租户待审批与审计_非治理权限不返回审计() {
        when(itemMapper.selectByTenant(T1)).thenReturn(List.of(
            item(T1, "official", "weekly-report", "纯提示词正文", 0, 0)));
        AssistantSkillInstallRequest req = new AssistantSkillInstallRequest();
        req.setRequestId("skreq-pending-1");
        req.setTenantId(T1);
        req.setSkillId("docx");
        req.setDisplayName("文档（Word）");
        req.setDescription("生成文档");
        req.setSource("official");
        req.setVersion("0.2.10");
        req.setSha256("abc");
        req.setHasScripts(1);
        req.setRequiresMcp(0);
        req.setRequestedBy(MEMBER);
        req.setRequestedAt(new java.util.Date());
        when(requestMapper.selectPendingByTenant(T1)).thenReturn(List.of(req));
        AssistantSkillAudit auditRow = new AssistantSkillAudit();
        auditRow.setId(88L);
        auditRow.setTenantId(T1);
        auditRow.setSkillId("weekly-report");
        auditRow.setAction("install");
        auditRow.setSource("official");
        auditRow.setVersion("1.0.0");
        auditRow.setSha256("def");
        auditRow.setOperatorId(ADMIN);
        auditRow.setCreateTime(new java.util.Date());
        when(auditMapper.selectRecentByTenant(T1)).thenReturn(List.of(auditRow));

        AssistantSkillLibraryVo.AvailableListVo full = service.listAvailableEnvelope(T1, true);
        assertThat(full.available()).extracting(AssistantSkillLibraryVo.AvailableVo::skillId)
            .containsExactly("weekly-report");
        assertThat(full.pendingRequests()).extracting(AssistantSkillLibraryVo.PendingRequestVo::requestId)
            .containsExactly("skreq-pending-1");
        assertThat(full.pendingRequests().get(0).name()).isEqualTo("文档（Word）");
        assertThat(full.pendingRequests().get(0).requestedBy()).isEqualTo(MEMBER);
        assertThat(full.pendingRequests().get(0).riskNote()).contains("审批");
        assertThat(full.audit()).hasSize(1);
        assertThat(full.audit().get(0).action()).isEqualTo("install");
        assertThat(full.audit().get(0).operator()).isEqualTo(String.valueOf(ADMIN));
        verify(auditMapper, times(1)).selectRecentByTenant(T1);

        // 成员（无治理权限）：仍能看可安装清单与待审批，但审计记录不返回（0 条）
        AssistantSkillLibraryVo.AvailableListVo memberView = service.listAvailableEnvelope(T1, false);
        assertThat(memberView.available()).hasSize(1);
        assertThat(memberView.pendingRequests()).hasSize(1);
        assertThat(memberView.audit()).isEmpty();
        verify(auditMapper, times(1)).selectRecentByTenant(T1);
    }
    @Test
    void 外部导入external不受来源白名单约束_目录来源仍按白名单拒绝() {
        AssistantSkillSelfInstallPolicy policy = new AssistantSkillSelfInstallPolicy();
        policy.setTenantId(T1);
        policy.setEnabled(1);
        policy.setAllowImport(1);
        policy.setAllowedSourceIds("official");
        when(policyMapper.selectByTenant(T1)).thenReturn(policy);

        AssistantSkillLibraryVo.ActionResultVo external = service.importSkill(T1, MEMBER,
            "external-paste", "外部粘贴", "前端固定 external 来源", "纯提示词正文", "external");
        assertThat(external.status()).isEqualTo("installed");
        assertThat(external.installed()).isTrue();

        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "bad-import", "来源", "说明", "正文", "custom-source"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "bad-import2", "来源", "说明", "正文", "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
    }

    @Test
    void 平台默认目录对非000000租户可见_本租户覆写优先且SQL显式回退000000() throws Exception {
        AssistantSkillLibraryItem global = item("000000", "official", "weekly-report", "全局正文", 0, 0);
        global.setDisplayName("平台全局周报");
        AssistantSkillLibraryItem override = item(T2, "official", "weekly-report", "T2正文", 0, 0);
        override.setDisplayName("T2 覆写周报");
        when(itemMapper.selectByTenant(T2)).thenReturn(List.of(global, override));
        AssistantSkillLibraryVo.AvailableVo only = service.listAvailable(T2).get(0);
        assertThat(only.displayName()).isEqualTo("T2 覆写周报");

        // mapper 查询口径：000000 默认行 + 本租户行，本租户优先
        String itemSql = AssistantSkillLibraryItemMapper.class
            .getMethod("selectByKey", String.class, String.class, String.class)
            .getAnnotation(org.apache.ibatis.annotations.Select.class).value()[0];
        assertThat(itemSql).contains("tenant_id = '000000'").contains("CASE WHEN tenant_id = #{tenantId} THEN 0 ELSE 1 END");
        String sourceSql = AssistantSkillLibrarySourceMapper.class
            .getMethod("selectBySourceId", String.class, String.class)
            .getAnnotation(org.apache.ibatis.annotations.Select.class).value()[0];
        assertThat(sourceSql).contains("tenant_id = '000000'").contains("CASE WHEN tenant_id = #{tenantId} THEN 0 ELSE 1 END");
    }

    @Test
    void 普通成员不能卸载管理员或他人安装的技能_管理员可卸载() {
        AssistantSkill adminInstalled = new AssistantSkill();
        adminInstalled.setId(4L);
        adminInstalled.setTenantId(T1);
        adminInstalled.setSkillId("docx");
        adminInstalled.setSource("official");
        adminInstalled.setInstalledBy(ADMIN);
        when(skillMapper.selectLocalOne(T1, "docx")).thenReturn(adminInstalled);

        assertThatThrownBy(() -> service.uninstall(T1, MEMBER, "docx", false))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).deleteLocal(T1, "docx");

        AssistantSkillLibraryVo.ActionResultVo r = service.uninstall(T1, ADMIN, "docx", true);
        assertThat(r.status()).isEqualTo("uninstalled");
        verify(skillMapper).deleteLocal(T1, "docx");
    }

    @Test
    void 普通成员不能覆盖已安装技能_管理员覆写保留更高最低角色且不降级() {
        AssistantSkill existing = new AssistantSkill();
        existing.setId(6L);
        existing.setTenantId(T1);
        existing.setSkillId("weekly-report");
        existing.setMinRole("admin");
        existing.setSource("official");
        when(skillMapper.selectLocalOne(T1, "weekly-report")).thenReturn(existing);
        when(itemMapper.selectByKey(T1, "official", "weekly-report"))
            .thenReturn(item(T1, "official", "weekly-report", "新正文", 0, 0));

        assertThatThrownBy(() -> service.install(T1, MEMBER, "weekly-report", "official"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(409);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "weekly-report", "周报", "说明", "新正文", "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(409);
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verifyNoInteractions(auditMapper);

        AssistantSkillLibraryVo.ActionResultVo r =
            service.install(T1, ADMIN, "weekly-report", "official", true);
        assertThat(r.status()).isEqualTo("installed");
        assertThat(existing.getMinRole()).isEqualTo("admin");
        assertThat(existing.getBody()).isEqualTo("新正文");
        verify(skillMapper).updateById(existing);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
    }

    @Test
    void 导入时停用或未配置的目录来源403_不落库() {
        AssistantSkillLibrarySource disabled = new AssistantSkillLibrarySource();
        disabled.setTenantId(T1);
        disabled.setSourceId("custom");
        disabled.setEnabled(0);
        when(sourceMapper.selectBySourceId(T1, "custom")).thenReturn(disabled);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "custom-import", "名字", "说明", "正文", "custom"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
        verifyNoInteractions(requestMapper);
    }

    @Test
    void 成员不能重新启用管理员停用或管理员安装或含脚本的技能_管理员可重新启用() {
        AssistantSkill adminDocx = new AssistantSkill();
        adminDocx.setId(11L);
        adminDocx.setTenantId(T1);
        adminDocx.setSkillId("docx");
        adminDocx.setSource("official");
        adminDocx.setInstalledBy(ADMIN);
        adminDocx.setHasScripts(1);
        adminDocx.setDisabled(1);
        when(skillMapper.selectLocalOne(T1, "docx")).thenReturn(adminDocx);

        assertThatThrownBy(() -> service.toggle(T1, MEMBER, "docx", true, false))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
        verifyNoInteractions(auditMapper);

        AssistantSkillLibraryVo.ActionResultVo enabledByAdmin =
            service.toggle(T1, ADMIN, "docx", true, true);
        assertThat(enabledByAdmin.enabled()).isTrue();
        assertThat(adminDocx.getDisabled()).isEqualTo(0);
        verify(skillMapper).updateById(adminDocx);
    }

    @Test
    void 成员不能重新启用管理员安装的纯提示词技能_可重新启用自己安装的纯提示词技能() {
        AssistantSkill adminPrompt = new AssistantSkill();
        adminPrompt.setId(12L);
        adminPrompt.setTenantId(T1);
        adminPrompt.setSkillId("admin-prompt");
        adminPrompt.setSource("official");
        adminPrompt.setInstalledBy(ADMIN);
        adminPrompt.setHasScripts(0);
        adminPrompt.setDisabled(1);
        when(skillMapper.selectLocalOne(T1, "admin-prompt")).thenReturn(adminPrompt);

        assertThatThrownBy(() -> service.toggle(T1, MEMBER, "admin-prompt", true, false))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));

        AssistantSkill ownPrompt = new AssistantSkill();
        ownPrompt.setId(13L);
        ownPrompt.setTenantId(T1);
        ownPrompt.setSkillId("my-prompt");
        ownPrompt.setSource("member");
        ownPrompt.setInstalledBy(MEMBER);
        ownPrompt.setUpdateBy(MEMBER);
        ownPrompt.setHasScripts(0);
        ownPrompt.setDisabled(1);
        when(skillMapper.selectLocalOne(T1, "my-prompt")).thenReturn(ownPrompt);

        AssistantSkillLibraryVo.ActionResultVo reenabled =
            service.toggle(T1, MEMBER, "my-prompt", true, false);
        assertThat(reenabled.enabled()).isTrue();
        assertThat(ownPrompt.getDisabled()).isEqualTo(0);
        verify(skillMapper).updateById(ownPrompt);
        ArgumentCaptor<AssistantSkillAudit> auditCap = ArgumentCaptor.forClass(AssistantSkillAudit.class);
        verify(auditMapper).insert(auditCap.capture());
        assertThat(auditCap.getValue().getAction()).isEqualTo("enable");
        assertThat(auditCap.getValue().getOperatorId()).isEqualTo(MEMBER);
    }

    @Test
    void 成员不能重新启用含脚本技能_即使安装人是自己() {
        AssistantSkill ownScript = new AssistantSkill();
        ownScript.setId(14L);
        ownScript.setTenantId(T1);
        ownScript.setSkillId("my-script");
        ownScript.setSource("member");
        ownScript.setInstalledBy(MEMBER);
        ownScript.setUpdateBy(MEMBER);
        ownScript.setHasScripts(1);
        ownScript.setDisabled(1);
        when(skillMapper.selectLocalOne(T1, "my-script")).thenReturn(ownScript);

        assertThatThrownBy(() -> service.toggle(T1, MEMBER, "my-script", true, false))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
    }

    @Test
    void 成员不能重新启用管理员停用的成员安装技能_更新人不是本人即拒() {
        AssistantSkill adminDisabled = new AssistantSkill();
        adminDisabled.setId(15L);
        adminDisabled.setTenantId(T1);
        adminDisabled.setSkillId("member-prompt");
        adminDisabled.setSource("member");
        adminDisabled.setInstalledBy(MEMBER);
        adminDisabled.setUpdateBy(ADMIN);
        adminDisabled.setHasScripts(0);
        adminDisabled.setDisabled(1);
        when(skillMapper.selectLocalOne(T1, "member-prompt")).thenReturn(adminDisabled);

        assertThatThrownBy(() -> service.toggle(T1, MEMBER, "member-prompt", true, false))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
    }

    @Test
    void 成员导入内置或文档技能ID被拒_管理员可覆盖导入() {
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "docx", "文档", "说明", "纯提示词正文", "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "weekly-report", "周报", "说明", "纯提示词正文", "member"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(requestMapper, never()).insert(any(AssistantSkillInstallRequest.class));

        when(skillMapper.selectLocalOne(T1, "docx")).thenReturn(null);
        AssistantSkillLibraryVo.ActionResultVo r = service.importSkill(T1, ADMIN, "docx",
            "文档技能覆盖", "管理员覆盖", "纯提示词正文", "member", true);
        assertThat(r.status()).isEqualTo("installed");
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper).insert(cap.capture());
        assertThat(cap.getValue().getSkillId()).isEqualTo("docx");
        assertThat(cap.getValue().getSource()).isEqualTo("member");
    }

    @Test
    void 管理员技能库导入通用内置技能篡改正文被拒_基线原样放行() {
        // 16 个通用内置技能随应用升级，技能库导入/审批同样只读，不能绕过管理台保存的 R13 校验
        assertThatThrownBy(() -> service.importSkill(T1, ADMIN, "brainstorming", "改名",
            "改说明", "篡改后的正文", "member", true))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));

        AssistantSkillLibraryItem existingRow = item(T1, "member", "brainstorming",
            "另一份篡改正文", 0, 0);
        when(itemMapper.selectByKey(T1, "official", "brainstorming")).thenReturn(existingRow);
        assertThatThrownBy(() -> service.install(T1, ADMIN, "brainstorming", "official", true))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));

        // 与 classpath 基线完全一致时放行（基线原文 + 展示名/说明）
        var meta = com.smartdock.assistant.support.BuiltinSkillCatalog
            .readClasspathSkill(AssistantSkillAdminService.class.getClassLoader(), "brainstorming")
            .orElseThrow();
        AssistantSkillLibraryVo.ActionResultVo ok = service.importSkill(T1, ADMIN,
            "brainstorming", meta.displayName(), meta.description(), meta.body(), "member", true);
        assertThat(ok.status()).isEqualTo("installed");
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper).insert(cap.capture());
        assertThat(cap.getValue().getSkillId()).isEqualTo("brainstorming");
    }

    @Test
    void 导入不能伪造official来源_成员与管理员均被拒() {
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "fake-official", "伪官方", "说明", "纯提示词正文", "official"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> service.importSkill(T1, ADMIN, "fake-official", "伪官方", "说明", "纯提示词正文", "official", true))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(requestMapper, never()).insert(any(AssistantSkillInstallRequest.class));
    }

    @Test
    void 合法member与external来源可导入_白名单与来源启用约束仍然生效() {
        // 默认策略（白名单空）：member 与 external 合法通过
        assertThat(service.importSkill(T1, MEMBER, "member-skill", "成员", "说明", "纯提示词正文", "member").status())
            .isEqualTo("installed");
        assertThat(service.importSkill(T1, MEMBER, "external-skill", "外部", "说明", "纯提示词正文", "external").status())
            .isEqualTo("installed");

        AssistantSkillSelfInstallPolicy policy = new AssistantSkillSelfInstallPolicy();
        policy.setTenantId(T1);
        policy.setEnabled(1);
        policy.setAllowImport(1);
        policy.setAllowedSourceIds("custom,custom-off");
        when(policyMapper.selectByTenant(T1)).thenReturn(policy);
        AssistantSkillLibrarySource custom = new AssistantSkillLibrarySource();
        custom.setTenantId(T1);
        custom.setSourceId("custom");
        custom.setEnabled(1);
        when(sourceMapper.selectBySourceId(T1, "custom")).thenReturn(custom);
        AssistantSkillLibrarySource disabled = new AssistantSkillLibrarySource();
        disabled.setTenantId(T1);
        disabled.setSourceId("custom-off");
        disabled.setEnabled(0);
        when(sourceMapper.selectBySourceId(T1, "custom-off")).thenReturn(disabled);

        assertThat(service.importSkill(T1, MEMBER, "custom-skill", "目录", "说明", "纯提示词正文", "custom").status())
            .isEqualTo("installed");
        assertThat(service.importSkill(T1, MEMBER, "external-again", "外部", "说明", "纯提示词正文", "external").status())
            .isEqualTo("installed");
        // 没有出现在白名单里的来源被拒
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "not-allowed", "禁用", "说明", "纯提示词正文", "other"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
        // 白名单内但已停用的来源也被拒
        assertThatThrownBy(() -> service.importSkill(T1, MEMBER, "off-skill", "停用", "说明", "纯提示词正文", "custom-off"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(403);
    }
}
