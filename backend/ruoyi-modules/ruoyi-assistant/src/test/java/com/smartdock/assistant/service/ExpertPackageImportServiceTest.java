package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.ExpertPackageImportConfirmBo;
import com.smartdock.assistant.domain.bo.ExpertPackageInstallBo;
import com.smartdock.assistant.domain.bo.ExpertPackageRollbackBo;
import com.smartdock.assistant.domain.bo.ExpertPackageUpdateConfirmBo;
import com.smartdock.assistant.domain.model.AssistantExpertPackage;
import com.smartdock.assistant.domain.model.AssistantExpertPackageImport;
import com.smartdock.assistant.domain.model.AssistantExpertPackageVersion;
import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.domain.model.AssistantSkillAudit;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.ExpertPackageActionVo;
import com.smartdock.assistant.domain.vo.ExpertPackageChangeSummaryVo;
import com.smartdock.assistant.domain.vo.ExpertPackageQualityVo;
import com.smartdock.assistant.domain.vo.ExpertPackageSelfCheckVo;
import com.smartdock.assistant.domain.vo.ExpertPackageUpdatePreviewVo;
import com.smartdock.assistant.domain.vo.ExpertPackageUpdateRecordVo;
import com.smartdock.assistant.engine.core.SkillCacheBroadcaster;
import com.smartdock.assistant.mapper.AssistantExpertPackageImportMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageVersionMapper;
import com.smartdock.assistant.mapper.AssistantSkillAuditMapper;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.ExpertPackageFinding;
import com.smartdock.assistant.support.ExpertPackageFingerprint;
import com.smartdock.assistant.support.ExpertPackageProjection;
import com.smartdock.assistant.support.ExpertPackageScanner;
import com.smartdock.assistant.support.ExpertPackageTestSupport;
import com.smartdock.assistant.support.ExpertPackageZipGuard;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 专家包导入 / 安装 / 更新 / 回滚写路径单测（二期之三 WP2）：
 * 事务落库、幂等安装、变更摘要、本地修改备份、已发布专家新草稿不改 published_snapshot、
 * 脚本技能停用待审、跨租户拒绝、令牌一次性。全部 Mockito 隔离，不连数据库。
 */
@Tag("local")
class ExpertPackageImportServiceTest {

    private static final String T1 = "t1";
    private static final String T2 = "t2";
    private static final Long U1 = 7L;
    private static final Long U2 = 8L;

    private AssistantExpertPackageMapper packageMapper;
    private AssistantExpertPackageVersionMapper versionMapper;
    private AssistantExpertPackageImportMapper importMapper;
    private AssistantSkillMapper skillMapper;
    private AssistantSubagentDefMapper defMapper;
    private AssistantSkillAuditMapper auditMapper;
    private ExpertPackageContentService contentService;
    private ExpertPackageScanTokenStore tokenStore;
    private ExpertPackageImportService service;
    private MockedStatic<SkillCacheBroadcaster> cacheMock;

    @BeforeEach
    void setUp() {
        // 2026-12-23 活体回修：写技能后会调 SkillCacheBroadcaster.publishReload；纯单测无 Spring，
        // RedisUtils 静态初始化会抛 Error（既有技能写路径单测同样用 mockStatic 隔离）
        cacheMock = Mockito.mockStatic(SkillCacheBroadcaster.class);
        packageMapper = mock(AssistantExpertPackageMapper.class);
        versionMapper = mock(AssistantExpertPackageVersionMapper.class);
        importMapper = mock(AssistantExpertPackageImportMapper.class);
        skillMapper = mock(AssistantSkillMapper.class);
        defMapper = mock(AssistantSubagentDefMapper.class);
        auditMapper = mock(AssistantSkillAuditMapper.class);
        contentService = mock(ExpertPackageContentService.class);
        tokenStore = new ExpertPackageScanTokenStore();
        service = new ExpertPackageImportService(packageMapper, versionMapper, importMapper,
            skillMapper, defMapper, auditMapper, tokenStore, contentService);

        when(packageMapper.insertPackage(any())).thenReturn(1);
        when(packageMapper.updateCurrent(anyString(), anyString(), anyString(), anyString(),
            anyString(), anyString(), anyString(), anyLong(), any(), anyString())).thenReturn(1);
        when(versionMapper.insertVersion(any())).thenReturn(1);
        when(versionMapper.updateFilesJson(anyString(), anyString(), anyLong(), anyString()))
            .thenReturn(1);
        when(importMapper.insertImport(any())).thenReturn(1);
        when(skillMapper.insert(any(AssistantSkill.class))).thenReturn(1);
        when(skillMapper.updateById(any(AssistantSkill.class))).thenReturn(1);
        when(skillMapper.selectLocalByTenant(anyString())).thenReturn(List.of());
        when(defMapper.insertPackageExpert(any())).thenReturn(1);
        when(defMapper.updatePackageExpert(any(), any())).thenReturn(1);
        when(defMapper.updatePackageExpertVersion(anyString(), anyString(), anyLong(), anyString(),
            anyString(), anyLong())).thenReturn(1);
        when(defMapper.softDeletePackageExpert(anyString(), anyString(), anyLong(), anyLong()))
            .thenReturn(1);
        when(defMapper.selectPackageExperts(anyString(), anyString())).thenReturn(List.of());
        when(auditMapper.insert(any(AssistantSkillAudit.class))).thenReturn(1);
    }

    @AfterEach
    void tearDown() {
        if (cacheMock != null) {
            cacheMock.close();
        }
    }

    // ------------------------------------------------------------------
    // 导入确认
    // ------------------------------------------------------------------

    @Test
    void 确认导入_事务写快照技能专家草稿流水与审计_令牌一次性() {
        Map<String, byte[]> files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        byte[] zip = ExpertPackageTestSupport.zip(files);
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(zip);
        String token = tokenStore.issue(T1, U1, outcome, "demo.zip", zip.length).scanToken();
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);

        ExpertPackageActionVo result = service.confirmImport(T1, U1,
            new ExpertPackageImportConfirmBo(token, true, null));

        assertThat(result.status()).isEqualTo("IMPORTED");
        assertThat(result.packageId()).isEqualTo("demo-pack");
        assertThat(result.version()).isEqualTo("1.0.0");
        assertThat(result.importedSkills()).isEqualTo(2);
        assertThat(result.draftExperts()).isEqualTo(1);
        assertThat(result.pendingApprovalSkills()).isZero();
        assertThat(result.installed()).isTrue();
        assertThat(result.contentHash()).isEqualTo(outcome.contentHash());

        ArgumentCaptor<AssistantExpertPackageVersion> snapCap =
            ArgumentCaptor.forClass(AssistantExpertPackageVersion.class);
        verify(versionMapper).insertVersion(snapCap.capture());
        AssistantExpertPackageVersion snap = snapCap.getValue();
        assertThat(snap.getTenantId()).isEqualTo(T1);
        assertThat(snap.getPackageId()).isEqualTo("demo-pack");
        assertThat(snap.getContentHash()).isEqualTo(outcome.contentHash());
        assertThat(snap.getManifestJson()).contains("\"name\":\"demo-pack\"");
        assertThat(snap.getFilesJson()).contains("\"path\":\"LICENSE\"");
        assertThat(snap.getScanJson()).contains("\"rejected\":false");

        ArgumentCaptor<AssistantExpertPackage> pkgCap =
            ArgumentCaptor.forClass(AssistantExpertPackage.class);
        verify(packageMapper).insertPackage(pkgCap.capture());
        AssistantExpertPackage pkg = pkgCap.getValue();
        assertThat(pkg.getSourceKind()).isEqualTo("zip");
        assertThat(pkg.getSourceRef()).startsWith("zip:");
        assertThat(pkg.getInstalledBy()).isEqualTo(U1);
        assertThat(pkg.getCurrentVersion()).isEqualTo("1.0.0");
        assertThat(pkg.getManifestJson()).doesNotContain("secretField");

        ArgumentCaptor<AssistantSkill> skillCap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper, times(2)).insert(skillCap.capture());
        for (AssistantSkill skill : skillCap.getAllValues()) {
            assertThat(skill.getPackageId()).isEqualTo("demo-pack");
            assertThat(skill.getOriginSha256()).isNotBlank().isEqualTo(skill.getSha256());
            assertThat(skill.getDisabled()).isZero();
            assertThat(skill.getHasScripts()).isZero();
        }

        ArgumentCaptor<AssistantSubagentDef> defCap =
            ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertPackageExpert(defCap.capture());
        AssistantSubagentDef def = defCap.getValue();
        assertThat(def.getSlug()).isEqualTo("demo-pack-reviewer");
        assertThat(def.getName()).isEqualTo("审查员");
        assertThat(def.getPublishStatus()).isEqualTo("draft");
        assertThat(def.getSourceKind()).isEqualTo("package");
        assertThat(def.getBuiltin()).isEqualTo("0");
        assertThat(def.getOwnerId()).isEqualTo(U1);
        assertThat(def.getPackageId()).isEqualTo("demo-pack");
        assertThat(def.getPackageVersion()).isEqualTo("1.0.0");
        assertThat(def.getVersion()).isEqualTo(1);
        assertThat(def.getLockVersion()).isZero();
        assertThat(def.getToolsMode()).isEqualTo("all");

        ArgumentCaptor<AssistantExpertPackageImport> importCap =
            ArgumentCaptor.forClass(AssistantExpertPackageImport.class);
        verify(importMapper).insertImport(importCap.capture());
        assertThat(importCap.getValue().getStatus()).isEqualTo("IMPORTED");
        assertThat(importCap.getValue().getPackageId()).isEqualTo("demo-pack");
        assertThat(importCap.getValue().getOriginalFilename()).isEqualTo("demo.zip");
        assertThat(importCap.getValue().getZipSha256()).hasSize(64);

        ArgumentCaptor<AssistantSkillAudit> auditCap =
            ArgumentCaptor.forClass(AssistantSkillAudit.class);
        verify(auditMapper).insert(auditCap.capture());
        assertThat(auditCap.getValue().getAction()).isEqualTo("package_import");
        assertThat(auditCap.getValue().getSkillId()).isEqualTo("demo-pack");
        assertThat(auditCap.getValue().getOperatorId()).isEqualTo(U1);

        assertThat(tokenStore.sizeForTest()).isZero();
        assertThatThrownBy(() -> service.confirmImport(T1, U1,
            new ExpertPackageImportConfirmBo(token, true, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("已使用");
    }

    @Test
    void 写技能后登记技能缓存失效广播_导入更新回滚同一入口() {
        // 2026-12-23 活体回修：导入直接写 assistant_skill，没登记缓存失效 → 30 秒内技能清单/详情读旧快照（A5 红）
        Map<String, byte[]> files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        byte[] zip = ExpertPackageTestSupport.zip(files);
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(zip);
        String token = tokenStore.issue(T1, U1, outcome, "demo.zip", zip.length).scanToken();
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);

        ExpertPackageActionVo result = service.confirmImport(T1, U1,
            new ExpertPackageImportConfirmBo(token, true, null));
        assertThat(result.status()).isEqualTo("IMPORTED");
        cacheMock.verify(() -> SkillCacheBroadcaster.publishReload(T1), times(1));
    }

    @Test
    void 确认导入_带脚本技能标停用待审批_未确认与跨租户与重复包拒绝() {
        Map<String, byte[]> files = new LinkedHashMap<>(
            ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0"));
        files.put("skills/demo-skill-a/scripts/run.py", ExpertPackageTestSupport.utf8("print(1)\n"));
        byte[] zip = ExpertPackageTestSupport.zip(files);
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(zip);
        assertThat(outcome.rejected()).isFalse();
        String token = tokenStore.issue(T1, U1, outcome, "script.zip", zip.length).scanToken();

        // confirmed=false 不消费令牌
        assertThatThrownBy(() -> service.confirmImport(T1, U1,
            new ExpertPackageImportConfirmBo(token, false, null)))
            .isInstanceOf(ServiceException.class).hasMessageContaining("确认");
        assertThat(tokenStore.sizeForTest()).isEqualTo(1);

        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);

        // 跨租户 / 跨操作人：拒绝且不落库
        assertThatThrownBy(() -> service.confirmImport(T2, U1,
            new ExpertPackageImportConfirmBo(token, true, null)))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service.confirmImport(T1, U2,
            new ExpertPackageImportConfirmBo(token, true, null)))
            .isInstanceOf(ServiceException.class);
        verifyNoInteractions(packageMapper, versionMapper, importMapper, skillMapper, defMapper);

        ExpertPackageActionVo result = service.confirmImport(T1, U1,
            new ExpertPackageImportConfirmBo(token, true, null));
        assertThat(result.importedSkills()).isEqualTo(2);
        assertThat(result.pendingApprovalSkills()).isEqualTo(1);

        ArgumentCaptor<AssistantSkill> skillCap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper, times(2)).insert(skillCap.capture());
        AssistantSkill scripted = skillCap.getAllValues().stream()
            .filter(s -> s.getSkillId().equals("demo-skill-a")).findFirst().orElseThrow();
        assertThat(scripted.getHasScripts()).isEqualTo(1);
        assertThat(scripted.getDisabled()).isEqualTo(1);
        AssistantSkill plain = skillCap.getAllValues().stream()
            .filter(s -> s.getSkillId().equals("demo-skill-b")).findFirst().orElseThrow();
        assertThat(plain.getHasScripts()).isZero();
        assertThat(plain.getDisabled()).isZero();

        // 已安装包：扫描令牌消费后 409，不重复写行
        String token2 = tokenStore.issue(T1, U1, outcome, "again.zip", zip.length).scanToken();
        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", outcome.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        clearInvocations(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        assertThatThrownBy(() -> service.confirmImport(T1, U1,
            new ExpertPackageImportConfirmBo(token2, true, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("已安装");
        verifyNoInteractions(versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        verify(packageMapper, never()).insertPackage(any());
        assertThat(tokenStore.sizeForTest()).as("已安装时应先拒绝、不消费扫描令牌").isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // 内置推荐包安装
    // ------------------------------------------------------------------

    @Test
    void 内置安装_首次落库同一事务_已装同指纹幂等_新版仅提示更新() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v1Files));
        when(contentService.scanBuiltinPack("demo-pack")).thenReturn(v1);
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);

        ExpertPackageActionVo first = service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("demo-pack"));
        assertThat(first.status()).isEqualTo("IMPORTED");
        assertThat(first.installed()).isTrue();
        ArgumentCaptor<AssistantExpertPackage> pkgCap =
            ArgumentCaptor.forClass(AssistantExpertPackage.class);
        verify(packageMapper).insertPackage(pkgCap.capture());
        assertThat(pkgCap.getValue().getSourceKind()).isEqualTo("builtin");
        assertThat(pkgCap.getValue().getSourceRef()).isEqualTo("builtin:demo-pack");
        verify(versionMapper).insertVersion(any());
        verify(importMapper).insertImport(any());
        verify(auditMapper).insert(any(AssistantSkillAudit.class));
        verify(skillMapper, times(2)).insert(any(AssistantSkill.class));
        verify(defMapper).insertPackageExpert(any());

        // 同指纹重复安装：已安装最新，不重复插行
        clearInvocations(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        AssistantExpertPackage installed = installed("demo-pack", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(installed);
        ExpertPackageActionVo again = service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("demo-pack"));
        assertThat(again.status()).isEqualTo("ALREADY_INSTALLED");
        assertThat(again.alreadyLatest()).isTrue();
        assertThat(again.currentVersion()).isEqualTo("1.0.0");
        assertThat(again.version()).isEqualTo("1.0.0");
        verifyNoInteractions(versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        verify(packageMapper, never()).insertPackage(any());

        // 内置新版：只提示 UPDATE_AVAILABLE，不自动更新、不落库
        clearInvocations(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        Map<String, byte[]> v2Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "2.0.0");
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v2Files));
        when(contentService.scanBuiltinPack("demo-pack")).thenReturn(v2);
        AssistantExpertPackage old = installed("demo-pack", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(old);
        ExpertPackageActionVo updateHint = service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("demo-pack"));
        assertThat(updateHint.status()).isEqualTo("UPDATE_AVAILABLE");
        assertThat(updateHint.installed()).isTrue();
        assertThat(updateHint.alreadyLatest()).isFalse();
        assertThat(updateHint.currentVersion()).isEqualTo("1.0.0");
        verifyNoInteractions(versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        verify(packageMapper, never()).insertPackage(any());
        verify(packageMapper, never()).updateCurrent(any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any());
    }

    @Test
    void 内置安装_包不存在404_扫描不通过400_参数非法400() {
        when(contentService.scanBuiltinPack("missing")).thenReturn(null);
        assertThatThrownBy(() -> service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("missing")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不存在");
        assertThatThrownBy(() -> service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("../bad")))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo(" ")))
            .isInstanceOf(ServiceException.class);
        ExpertPackageScanner.Outcome rejected = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(Map.of("plugin.json",
                ExpertPackageTestSupport.utf8("{bad"))));
        when(contentService.scanBuiltinPack("bad-pack")).thenReturn(rejected);
        assertThatThrownBy(() -> service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("bad-pack")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("未通过结构检查");
        verifyNoInteractions(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);
    }

    @Test
    void 内置安装_思考决策包只写6行技能_同名内置技能跳过且不写行() {
        ExpertPackageContentService realContent = new ExpertPackageContentService();
        ExpertPackageScanner.Outcome outcome = realContent.scanBuiltinPack("thinking-decision");
        assertThat(outcome).isNotNull();
        assertThat(outcome.skillCount()).isEqualTo(10);
        when(contentService.scanBuiltinPack("thinking-decision")).thenReturn(outcome);
        when(packageMapper.selectByTenantAndPackage(T1, "thinking-decision")).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);

        ExpertPackageActionVo result = service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("thinking-decision"));
        assertThat(result.status()).isEqualTo("IMPORTED");
        assertThat(result.importedSkills()).isEqualTo(6);
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper, times(6)).insert(cap.capture());
        List<String> ids = cap.getAllValues().stream().map(AssistantSkill::getSkillId).toList();
        for (String builtin : List.of("first-principles", "thinking-pre-mortem",
            "thinking-second-order", "thinking-socratic")) {
            assertThat(ids).as("内置技能 %s 不应写入技能表", builtin).doesNotContain(builtin);
        }
    }

    @Test
    void 内置安装_租户有firstPrinciples停用遮罩行时仍成功且遮罩行原样不动() {
        ExpertPackageContentService realContent = new ExpertPackageContentService();
        ExpertPackageScanner.Outcome outcome = realContent.scanBuiltinPack("thinking-decision");
        when(contentService.scanBuiltinPack("thinking-decision")).thenReturn(outcome);
        when(packageMapper.selectByTenantAndPackage(T1, "thinking-decision")).thenReturn(null);
        AssistantSkill mask = new AssistantSkill();
        mask.setId(950L);
        mask.setTenantId(T1);
        mask.setSkillId("first-principles");
        mask.setPackageId(null);
        mask.setDisabled(1);
        mask.setDisplayName("已停用");
        mask.setDescription("原说明");
        mask.setBody("原正文");
        mask.setMinRole("publisher");
        mask.setModuleKey("core");
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(skillMapper.selectLocalOne(T1, "first-principles")).thenReturn(mask);
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);

        ExpertPackageActionVo result = service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("thinking-decision"));
        assertThat(result.status()).isEqualTo("IMPORTED");
        assertThat(result.importedSkills()).isEqualTo(6);
        verify(skillMapper, times(6)).insert(any(AssistantSkill.class));
        verify(skillMapper, never()).updateById(any(AssistantSkill.class));
        assertThat(mask.getPackageId()).isNull();
        assertThat(mask.getDisabled()).isEqualTo(1);
        assertThat(mask.getDisplayName()).isEqualTo("已停用");
        assertThat(mask.getBody()).isEqualTo("原正文");
    }

    @Test
    void 上传含同名内置技能的ZIP_扫描告警且导入后没有该技能行() {
        Map<String, byte[]> files = new LinkedHashMap<>(
            ExpertPackageTestSupport.validPackageFiles("upload-pack", "1.0.0"));
        files.put("skills/brainstorming/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("brainstorming", "包内说明", "包内头脑风暴")));
        byte[] zip = ExpertPackageTestSupport.zip(files);
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(zip);
        ExpertPackageFinding finding = ExpertPackageTestSupport.find(outcome.findings(),
            "BUILTIN_SKILL_KEPT");
        assertThat(finding).isNotNull();
        assertThat(finding.isWarn()).isTrue();
        assertThat(finding.path()).isEqualTo("skills/brainstorming/SKILL.md");
        assertThat(finding.message()).contains("沿用应用内置版本");
        when(packageMapper.selectByTenantAndPackage(T1, "upload-pack")).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);
        String token = tokenStore.issue(T1, U1, outcome, "upload.zip", zip.length).scanToken();
        ExpertPackageActionVo result = service.confirmImport(T1, U1,
            new ExpertPackageImportConfirmBo(token, true, null));
        assertThat(result.status()).isEqualTo("IMPORTED");
        assertThat(result.importedSkills()).isEqualTo(2);
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper, times(2)).insert(cap.capture());
        assertThat(cap.getAllValues().stream().map(AssistantSkill::getSkillId).toList())
            .doesNotContain("brainstorming");
    }

    @Test
    void 更新预览_仅同名内置技能内容变化不计入技能增删改摘要() {
        Map<String, byte[]> v1Files = new LinkedHashMap<>(
            ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0"));
        v1Files.put("skills/brainstorming/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("brainstorming", "旧说明", "旧头脑风暴")));
        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "2.0.0", "MIT")));
        v2Files.put("skills/brainstorming/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("brainstorming", "新说明", "新头脑风暴")));
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v1Files));
        byte[] v2Zip = ExpertPackageTestSupport.zip(v2Files);
        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        AssistantExpertPackageVersion oldSnapshot = snapshot("demo-pack", "1.0.0",
            v1.contentHash(), v1.manifestJson(), v1.filesJson());
        when(versionMapper.selectByHash(T1, "demo-pack", v1.contentHash())).thenReturn(oldSnapshot);
        when(defMapper.selectPackageExperts(T1, "demo-pack")).thenReturn(List.of());

        ExpertPackageUpdatePreviewVo preview = service.previewUpdate(T1, U1, "demo-pack",
            v2Zip, "v2.zip", v2Zip.length);
        assertThat(preview.rejected()).isFalse();
        assertThat(preview.license()).isEqualTo("MIT");
        assertThat(preview.summary().addedSkills()).isEmpty();
        assertThat(preview.summary().modifiedSkills()).isEmpty();
        assertThat(preview.summary().removedSkills()).isEmpty();
    }

    @Test
    void 审慎包安装_不带确认标记400不落库_带标记成功_非审慎包不需标记() {
        Map<String, byte[]> healthFiles = ExpertPackageTestSupport.validPackageFiles("health-medical", "1.0.0");
        ExpertPackageScanner.Outcome healthOutcome = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(healthFiles));
        assertThat(healthOutcome.cautious()).isTrue();
        when(contentService.scanBuiltinPack("health-medical")).thenReturn(healthOutcome);
        assertThatThrownBy(() -> service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("health-medical")))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verify(packageMapper, never()).insertPackage(any());
        verify(packageMapper, never()).updateCurrent(any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any());
        verifyNoInteractions(versionMapper, importMapper, skillMapper, defMapper, auditMapper);

        when(packageMapper.selectByTenantAndPackage(T1, "health-medical")).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);
        ExpertPackageActionVo ok = service.installBuiltin(T1, U1,
            installBo("health-medical", true));
        assertThat(ok.status()).isEqualTo("IMPORTED");
        verify(packageMapper).insertPackage(any());

        clearInvocations(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        Map<String, byte[]> normalFiles = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        ExpertPackageScanner.Outcome normalOutcome = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(normalFiles));
        assertThat(normalOutcome.cautious()).isFalse();
        when(contentService.scanBuiltinPack("demo-pack")).thenReturn(normalOutcome);
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(null);
        ExpertPackageActionVo normal = service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("demo-pack"));
        assertThat(normal.status()).isEqualTo("IMPORTED");
        verify(packageMapper).insertPackage(any());
    }

    @Test
    void 审慎包已安装_不带确认标记仍返回幂等结果不落库() {
        Map<String, byte[]> healthFiles = ExpertPackageTestSupport.validPackageFiles("health-medical", "1.0.0");
        ExpertPackageScanner.Outcome healthOutcome = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(healthFiles));
        assertThat(healthOutcome.cautious()).isTrue();
        when(contentService.scanBuiltinPack("health-medical")).thenReturn(healthOutcome);
        AssistantExpertPackage existing = installed("health-medical", "1.0.0",
            healthOutcome.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "health-medical")).thenReturn(existing);

        ExpertPackageActionVo again = service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("health-medical"));

        assertThat(again.status()).isEqualTo("ALREADY_INSTALLED");
        verify(packageMapper, never()).insertPackage(any());
        verify(packageMapper, never()).updateCurrent(any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any());
        verifyNoInteractions(versionMapper, importMapper, skillMapper, defMapper, auditMapper);
    }

    @Test
    void 导入与安装_按来源写certification_审慎包专家kb_enforced为1且目录审慎兜底() {
        // ZIP 自导入：certification=self，专家 kb_enforced=0
        Map<String, byte[]> demoFiles = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        byte[] demoZip = ExpertPackageTestSupport.zip(demoFiles);
        ExpertPackageScanner.Outcome demoOutcome = ExpertPackageScanner.scan(demoZip);
        String demoToken = tokenStore.issue(T1, U1, demoOutcome, "demo.zip", demoZip.length).scanToken();
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);
        service.confirmImport(T1, U1, new ExpertPackageImportConfirmBo(demoToken, true, null));
        ArgumentCaptor<AssistantExpertPackage> pkgCap = ArgumentCaptor.forClass(AssistantExpertPackage.class);
        verify(packageMapper).insertPackage(pkgCap.capture());
        assertThat(pkgCap.getValue().getCertification()).isEqualTo("self");
        ArgumentCaptor<AssistantSubagentDef> defCap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertPackageExpert(defCap.capture());
        assertThat(defCap.getValue().getKbEnforced()).isEqualTo("0");

        // 内置审慎包 health-medical：certification=official，专家 kb_enforced=1
        clearInvocations(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        Map<String, byte[]> healthFiles = ExpertPackageTestSupport.validPackageFiles("health-medical", "1.0.0");
        ExpertPackageScanner.Outcome healthOutcome = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(healthFiles));
        when(contentService.scanBuiltinPack("health-medical")).thenReturn(healthOutcome);
        when(packageMapper.selectByTenantAndPackage(T1, "health-medical")).thenReturn(null);
        service.installBuiltin(T1, U1, new ExpertPackageInstallBo("health-medical", true));
        ArgumentCaptor<AssistantExpertPackage> healthPkgCap =
            ArgumentCaptor.forClass(AssistantExpertPackage.class);
        verify(packageMapper).insertPackage(healthPkgCap.capture());
        assertThat(healthPkgCap.getValue().getCertification()).isEqualTo("official");
        ArgumentCaptor<AssistantSubagentDef> healthDefCap =
            ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertPackageExpert(healthDefCap.capture());
        assertThat(healthDefCap.getValue().getKbEnforced()).isEqualTo("1");

        // 目录声明审慎（即使扫描器夹具未命中常量）：仍需 cautiousConfirmed，落库 kb_enforced=1
        clearInvocations(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        Map<String, byte[]> catalogFiles = ExpertPackageTestSupport.validPackageFiles("catalog-cautious", "1.0.0");
        ExpertPackageScanner.Outcome catalogOutcome = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(catalogFiles));
        assertThat(catalogOutcome.cautious()).isFalse();
        when(contentService.scanBuiltinPack("catalog-cautious")).thenReturn(catalogOutcome);
        when(contentService.recommendedMeta("catalog-cautious")).thenReturn(
            new ExpertPackageContentService.RecommendedMeta("catalog-cautious", "目录审慎包", "描述",
                "1.0.0", "MIT", 1, 2, true, "official", "example/repo", "a".repeat(40),
                "skills/", "仅供演示", List.of("不承诺结果"), true, "2026-12-28", null));
        when(packageMapper.selectByTenantAndPackage(T1, "catalog-cautious")).thenReturn(null);
        assertThatThrownBy(() -> service.installBuiltin(T1, U1,
            new ExpertPackageInstallBo("catalog-cautious")))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verify(packageMapper, never()).insertPackage(any());
        service.installBuiltin(T1, U1, new ExpertPackageInstallBo("catalog-cautious", true));
        ArgumentCaptor<AssistantSubagentDef> catalogDefCap =
            ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertPackageExpert(catalogDefCap.capture());
        assertThat(catalogDefCap.getValue().getKbEnforced()).isEqualTo("1");
    }

    @Test
    void 更新预览_内置升级带目标质量记录_ZIP覆盖内置包被拒() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("meta-pack", "1.0.0");
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v1Files));
        Map<String, byte[]> v2Files = ExpertPackageTestSupport.validPackageFiles("meta-pack", "2.0.0");
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v2Files));
        AssistantExpertPackage existing = installed("meta-pack", "1.0.0", v1.contentHash());
        existing.setSourceKind("builtin");
        when(packageMapper.selectByTenantAndPackage(T1, "meta-pack")).thenReturn(existing);
        ExpertPackageQualityVo quality = sampleQuality();
        when(contentService.recommendedMeta("meta-pack")).thenReturn(
            new ExpertPackageContentService.RecommendedMeta("meta-pack", "元数据包", "描述",
                "2.0.0", "MIT", 1, 2, false, "official", "example/meta", "f".repeat(40),
                "skills/", "", List.of(), false, "2026-12-28", quality));
        when(contentService.scanBuiltinPack("meta-pack")).thenReturn(v2);
        when(versionMapper.selectByHash(T1, "meta-pack", v1.contentHash())).thenReturn(
            snapshot("meta-pack", "1.0.0", v1.contentHash(), v1.manifestJson(), v1.filesJson()));
        when(versionMapper.selectByHash(T1, "meta-pack", v2.contentHash())).thenReturn(null);
        when(defMapper.selectPackageExperts(T1, "meta-pack")).thenReturn(List.of());

        ExpertPackageUpdatePreviewVo builtin = service.previewUpdate(T1, U1, "meta-pack", null,
            null, 0L);

        assertThat(builtin.rejected()).isFalse();
        assertThat(builtin.newVersion()).isEqualTo("2.0.0");
        assertThat(builtin.targetQuality()).isEqualTo(quality);
        assertThat(builtin.targetQualityCheckedAt()).isEqualTo("2026-12-28");

        byte[] v2Zip = ExpertPackageTestSupport.zip(v2Files);
        assertThatThrownBy(() -> service.previewUpdate(T1, U1, "meta-pack",
            v2Zip, "v2.zip", v2Zip.length))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(400);
                assertThat(se.getMessage()).contains("内置推荐包").contains("ZIP");
            });
    }

    @Test
    void 更新确认_审慎包专家kb_enforced从0升1_内容未变也强制转草稿() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("health-medical", "1.0.0");
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v1Files));
        Map<String, byte[]> v2Files = ExpertPackageTestSupport.validPackageFiles("health-medical", "2.0.0");
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v2Files));
        assertThat(v2.cautious()).isTrue();
        AssistantExpertPackage existing = installed("health-medical", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "health-medical")).thenReturn(existing);
        when(versionMapper.selectByHash(T1, "health-medical", v1.contentHash())).thenReturn(
            snapshot("health-medical", "1.0.0", v1.contentHash(), v1.manifestJson(), v1.filesJson()));
        when(versionMapper.selectByHash(T1, "health-medical", v2.contentHash())).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        AssistantSubagentDef existingExpert = new AssistantSubagentDef();
        existingExpert.setId(601L);
        existingExpert.setSlug("health-medical-reviewer");
        existingExpert.setName("reviewer");
        existingExpert.setDescription("代码审查专家");
        existingExpert.setSystemPrompt(ExpertPackageTestSupport.expertBody(
            "reviewer", "代码审查专家", "审查员"));
        existingExpert.setPublishStatus("shared");
        existingExpert.setPackageId("health-medical");
        existingExpert.setLockVersion(5);
        existingExpert.setKbEnforced("0");
        when(defMapper.selectPackageExperts(T1, "health-medical"))
            .thenReturn(List.of(existingExpert));

        String token = tokenStore.issue(T1, U1, v2, "v2.zip", 100).scanToken();
        ExpertPackageActionVo result = service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("health-medical", token, true, null, null, true));

        assertThat(result.status()).isEqualTo("UPDATED");
        ArgumentCaptor<AssistantSubagentDef> defCap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updatePackageExpert(defCap.capture(), eq(5));
        assertThat(defCap.getValue().getKbEnforced()).isEqualTo("1");
        assertThat(defCap.getValue().getPublishStatus()).isEqualTo("draft");
        verify(defMapper, never()).updatePackageExpertVersion(anyString(), anyString(), anyLong(),
            anyString(), anyString(), anyLong());
    }

    @Test
    void 回滚_审慎包专家仍写kb_enforced为1() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("health-medical", "1.0.0");
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v1Files));
        Map<String, byte[]> v2Files = ExpertPackageTestSupport.validPackageFiles("health-medical", "2.0.0");
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v2Files));
        AssistantExpertPackage existing = installed("health-medical", "2.0.0", v2.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "health-medical")).thenReturn(existing);
        AssistantExpertPackageVersion target = snapshot("health-medical", "1.0.0", v1.contentHash(),
            v1.manifestJson(), v1.filesJson());
        target.setId(720L);
        when(versionMapper.selectByPackage(T1, "health-medical")).thenReturn(List.of(target));
        AssistantExpertPackageVersion current = snapshot("health-medical", "2.0.0", v2.contentHash(),
            v2.manifestJson(), v2.filesJson());
        current.setId(721L);
        when(versionMapper.selectByHash(T1, "health-medical", v2.contentHash())).thenReturn(current);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        AssistantSubagentDef expert = new AssistantSubagentDef();
        expert.setId(602L);
        expert.setSlug("health-medical-reviewer");
        expert.setPublishStatus("shared");
        expert.setPackageId("health-medical");
        expert.setLockVersion(2);
        expert.setKbEnforced("1");
        when(defMapper.selectPackageExperts(T1, "health-medical")).thenReturn(List.of(expert));

        ExpertPackageActionVo result = service.rollback(T1, U1,
            new ExpertPackageRollbackBo("health-medical", "1.0.0", null, null, true));

        assertThat(result.status()).isEqualTo("ROLLED_BACK");
        ArgumentCaptor<AssistantSubagentDef> defCap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updatePackageExpert(defCap.capture(), eq(2));
        assertThat(defCap.getValue().getKbEnforced()).isEqualTo("1");
        assertThat(defCap.getValue().getPublishStatus()).isEqualTo("draft");
    }

    @Test
    void 更新预览与确认_审慎包kb_enforced升1内容未变_列入已发布专家并需确认() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("health-medical", "1.0.0");
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v1Files));
        Map<String, byte[]> v2Files = ExpertPackageTestSupport.validPackageFiles("health-medical", "2.0.0");
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v2Files));
        AssistantExpertPackage existing = installed("health-medical", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "health-medical")).thenReturn(existing);
        when(versionMapper.selectByHash(T1, "health-medical", v1.contentHash())).thenReturn(
            snapshot("health-medical", "1.0.0", v1.contentHash(), v1.manifestJson(), v1.filesJson()));
        when(versionMapper.selectByHash(T1, "health-medical", v2.contentHash())).thenReturn(null);
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);
        AssistantSubagentDef existingExpert = new AssistantSubagentDef();
        existingExpert.setId(601L);
        existingExpert.setSlug("health-medical-reviewer");
        existingExpert.setName("reviewer");
        existingExpert.setDescription("代码审查专家");
        existingExpert.setSystemPrompt(ExpertPackageTestSupport.expertBody(
            "reviewer", "代码审查专家", "审查员"));
        existingExpert.setPublishStatus("shared");
        existingExpert.setPackageId("health-medical");
        existingExpert.setLockVersion(5);
        existingExpert.setKbEnforced("0");
        when(defMapper.selectPackageExperts(T1, "health-medical"))
            .thenReturn(List.of(existingExpert));

        byte[] v2Zip = ExpertPackageTestSupport.zip(v2Files);
        ExpertPackageUpdatePreviewVo preview = service.previewUpdate(T1, U1, "health-medical",
            v2Zip, "v2.zip", v2Zip.length);

        assertThat(preview.rejected()).isFalse();
        assertThat(preview.summary().publishedExperts())
            .as("kb_enforced 0→1 会把已发布专家转草稿，预览必须列为已发布专家")
            .contains("审查员");
        assertThat(preview.scanToken()).isNotBlank();
    }

    @Test
    void 确认导入已安装包_拒绝且不消费令牌() {
        Map<String, byte[]> files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(files));
        String token = tokenStore.issue(T1, U1, outcome, "again.zip", 100).scanToken();
        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", outcome.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);

        assertThatThrownBy(() -> service.confirmImport(T1, U1,
            new ExpertPackageImportConfirmBo(token, true, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("已安装");
        assertThat(tokenStore.sizeForTest()).as("拒绝已安装不应消费令牌").isEqualTo(1);
        verifyNoInteractions(versionMapper, importMapper, skillMapper, defMapper, auditMapper);
        verify(packageMapper, never()).insertPackage(any());
    }

    @Test
    void 内置安装并发写入冲突_重查已装行返回ALREADY_INSTALLED() {
        Map<String, byte[]> files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(files));
        when(contentService.scanBuiltinPack("demo-pack")).thenReturn(outcome);
        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", outcome.contentHash());
        existing.setSourceKind("builtin");
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack"))
            .thenReturn(null)
            .thenReturn(existing);
        when(packageMapper.insertPackage(any())).thenReturn(0);

        ExpertPackageActionVo result = service.installBuiltin(T1, U1, installBo("demo-pack", null));

        assertThat(result.status()).isEqualTo("ALREADY_INSTALLED");
        assertThat(result.message()).contains("已安装");
    }

    private static ExpertPackageQualityVo sampleQuality() {
        return new ExpertPackageQualityVo(10, 10, "发布前要点覆盖核对", "2026-12-28",
            List.of(new com.smartdock.assistant.domain.vo.ExpertPackageAcceptanceQuestionVo(
                "Q1", "样例验收题", List.of("要点甲", "要点乙"), true)),
            7, 7, "2026-12-28",
            List.of(new ExpertPackageSelfCheckVo("structure", "包结构符合标准", true, true, "ok")),
            List.of(new ExpertPackageUpdateRecordVo("1.0.0", "2026-12-20", "10/10", "7/7",
                List.of("初始版本"))));
    }

    private ExpertPackageInstallBo installBo(String packageId, Boolean cautiousConfirmed) {
        try {
            return ExpertPackageInstallBo.class
                .getConstructor(String.class, Boolean.class)
                .newInstance(packageId, cautiousConfirmed);
        } catch (NoSuchMethodException e) {
            return new ExpertPackageInstallBo(packageId);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private ExpertPackageUpdatePreviewVo rejectOversizedPreview(String packageId, String filename,
                                                                long size, String sha) {
        try {
            Method method = ExpertPackageImportService.class.getMethod("rejectOversizedPreview",
                String.class, Long.class, String.class, String.class, long.class, String.class);
            return (ExpertPackageUpdatePreviewVo) method.invoke(service, T1, U1, packageId,
                filename, size, sha);
        } catch (NoSuchMethodException e) {
            try {
                Method old = ExpertPackageImportService.class.getMethod("rejectOversizedPreview",
                    String.class, Long.class, String.class, String.class, long.class);
                return (ExpertPackageUpdatePreviewVo) old.invoke(service, T1, U1, packageId,
                    filename, size);
            } catch (java.lang.reflect.InvocationTargetException ex) {
                if (ex.getCause() instanceof RuntimeException re) {
                    throw re;
                }
                throw new IllegalStateException(ex.getCause());
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------
    // 更新预览 / 确认
    // ------------------------------------------------------------------

    @Test
    void 更新预览_同指纹返回最新_新版本给摘要与令牌_包名不一致拒绝() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v1Files));
        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);

        byte[] v1Zip = ExpertPackageTestSupport.zip(v1Files);
        ExpertPackageUpdatePreviewVo same = service.previewUpdate(T1, U1, "demo-pack",
            v1Zip, "v1.zip", v1Zip.length);
        assertThat(same.upToDate()).isTrue();
        assertThat(same.scanToken()).isNull();
        assertThat(same.currentVersion()).isEqualTo("1.0.0");
        assertThat(same.newVersion()).isEqualTo("1.0.0");
        assertThat(same.message()).contains("最新");
        assertThat(tokenStore.sizeForTest()).isZero();

        // 新版本：改技能 / 移除技能 / 新增技能 / 改专家；已发布专家要被摘要点名
        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "2.0.0", "MIT")));
        v2Files.put("skills/demo-skill-a/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("demo-skill-a", "更新后的说明", "头脑风暴v2")));
        v2Files.remove("skills/demo-skill-b/SKILL.md");
        v2Files.put("skills/demo-skill-c/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("demo-skill-c", "新增技能", "新增演示技能")));
        v2Files.put("agents/reviewer.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.expertMd("reviewer", "更新后的审查专家", "审查员2")));

        AssistantExpertPackageVersion oldSnapshot = snapshot("demo-pack", "1.0.0",
            v1.contentHash(), v1.manifestJson(), v1.filesJson());
        when(versionMapper.selectByHash(T1, "demo-pack", v1.contentHash()))
            .thenReturn(oldSnapshot);
        AssistantSubagentDef published = new AssistantSubagentDef();
        published.setId(501L);
        published.setSlug("demo-pack-reviewer");
        published.setPublishStatus("shared");
        published.setLockVersion(2);
        when(defMapper.selectPackageExperts(T1, "demo-pack")).thenReturn(List.of(published));
        byte[] v2Zip = ExpertPackageTestSupport.zip(v2Files);
        ExpertPackageUpdatePreviewVo preview = service.previewUpdate(T1, U1, "demo-pack",
            v2Zip, "v2.zip", v2Zip.length);
        assertThat(preview.rejected()).isFalse();
        assertThat(preview.upToDate()).isFalse();
        assertThat(preview.currentVersion()).isEqualTo("1.0.0");
        assertThat(preview.newVersion()).isEqualTo("2.0.0");
        assertThat(preview.scanToken()).isNotBlank();
        assertThat(preview.expiresAt()).isNotNull();
        ExpertPackageChangeSummaryVo summary = preview.summary();
        assertThat(summary.addedSkills()).containsExactly("demo-skill-c");
        assertThat(summary.modifiedSkills()).containsExactly("demo-skill-a");
        assertThat(summary.removedSkills()).containsExactly("demo-skill-b");
        assertThat(summary.modifiedExperts()).containsExactly("审查员2");
        assertThat(summary.addedExperts()).isEmpty();
        assertThat(summary.removedExperts()).isEmpty();
        assertThat(summary.publishedExperts()).containsExactly("审查员2");
        assertThat(tokenStore.sizeForTest()).isEqualTo(1);

        // 包名不一致拒绝（且不签发令牌）
        Map<String, byte[]> other = ExpertPackageTestSupport.validPackageFiles("other-pack", "2.0.0");
        assertThatThrownBy(() -> service.previewUpdate(T1, U1, "demo-pack",
            ExpertPackageTestSupport.zip(other), "other.zip", 0))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不一致");
        assertThat(tokenStore.sizeForTest()).isEqualTo(1);

        // 拒收样本返回 rejected，不签发令牌
        ExpertPackageUpdatePreviewVo rejected = service.previewUpdate(T1, U1, "demo-pack",
            ExpertPackageTestSupport.zip(Map.of("plugin.json",
                ExpertPackageTestSupport.utf8("{bad"))), "bad.zip", 0);
        assertThat(rejected.rejected()).isTrue();
        assertThat(rejected.scanToken()).isNull();
        assertThat(rejected.findings()).isNotEmpty();
        assertThat(tokenStore.sizeForTest()).isEqualTo(1);

        // 超限预览
        ExpertPackageUpdatePreviewVo oversized = rejectOversizedPreview("demo-pack", "big.zip",
            99_999_999L, "c".repeat(64));
        assertThat(oversized.rejected()).isTrue();
        assertThat(oversized.scanToken()).isNull();
        assertThat(tokenStore.sizeForTest()).isEqualTo(1);

        // 未安装 / 非内置包
        when(packageMapper.selectByTenantAndPackage(T1, "nope")).thenReturn(null);
        assertThatThrownBy(() -> service.previewUpdate(T1, U1, "nope", null, null, 0))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("尚未安装");
    }

    @Test
    void 更新预览拒收_写REJECTED流水_路径包标识_文件名脱敏且不泄露密钥原文() {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("plugin.json", ExpertPackageTestSupport.utf8("{bad"));
        files.put("NOTICE", ExpertPackageTestSupport.utf8("token AKIAABCDEFGHIJKLMNOP\n"));
        byte[] badZip = ExpertPackageTestSupport.zip(files);
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack"))
            .thenReturn(installed("demo-pack", "1.0.0", "h1"));

        ExpertPackageUpdatePreviewVo vo = service.previewUpdate(T1, U1, "demo-pack", badZip,
            "C:\\Users\\alice\\bad.zip", badZip.length);
        assertThat(vo.rejected()).isTrue();

        ArgumentCaptor<AssistantExpertPackageImport> cap =
            ArgumentCaptor.forClass(AssistantExpertPackageImport.class);
        verify(importMapper).insertImport(cap.capture());
        AssistantExpertPackageImport row = cap.getValue();
        assertThat(row.getStatus()).isEqualTo("REJECTED");
        assertThat(row.getTenantId()).isEqualTo(T1);
        assertThat(row.getPackageId()).isEqualTo("demo-pack");
        assertThat(row.getOriginalFilename()).isEqualTo("bad.zip");
        assertThat(row.getZipSha256()).isEqualTo(ExpertPackageFingerprint.sha256Hex(badZip));
        assertThat(row.getLicense()).isNull();
        assertThat(row.getCreatedBy()).isEqualTo(U1);
        assertThat(row.getFindingsJson()).contains("SUSPECTED_SECRET")
            .doesNotContain("AKIA", "alice", "Users");
    }

    @Test
    void 更新预览超限拒收_写REJECTED流水() {
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack"))
            .thenReturn(installed("demo-pack", "1.0.0", "h1"));
        String sha = "b".repeat(64);
        ExpertPackageUpdatePreviewVo vo = rejectOversizedPreview("demo-pack",
            "C:\\Users\\alice\\big.zip", ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 1, sha);
        assertThat(vo.rejected()).isTrue();

        ArgumentCaptor<AssistantExpertPackageImport> cap =
            ArgumentCaptor.forClass(AssistantExpertPackageImport.class);
        verify(importMapper).insertImport(cap.capture());
        AssistantExpertPackageImport row = cap.getValue();
        assertThat(row.getStatus()).isEqualTo("REJECTED");
        assertThat(row.getPackageId()).isEqualTo("demo-pack");
        assertThat(row.getOriginalFilename()).isEqualTo("big.zip");
        assertThat(row.getZipSha256()).isEqualTo(sha);
        assertThat(row.getFindingsJson()).contains("ARCHIVE_TOO_LARGE");
    }

    @Test
    void 更新预览_流水写入失败则请求失败() {
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack"))
            .thenReturn(installed("demo-pack", "1.0.0", "h1"));
        when(importMapper.insertImport(any())).thenReturn(0);
        byte[] badZip = ExpertPackageTestSupport.zip(Map.of("plugin.json",
            ExpertPackageTestSupport.utf8("{bad")));
        assertThatThrownBy(() -> service.previewUpdate(T1, U1, "demo-pack", badZip,
            "bad.zip", badZip.length))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        assertThatThrownBy(() -> rejectOversizedPreview("demo-pack", "big.zip",
            ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 1, "c".repeat(64)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    @Test
    void 更新确认_备份本地修改_写新快照_已发布专家转草稿且未变专家只刷版本() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        v1Files.put("agents/writer.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.expertMd("writer", "写作专家", "写手")));
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v1Files));

        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "2.0.0", "MIT")));
        v2Files.put("skills/demo-skill-a/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("demo-skill-a", "新说明", "新头脑风暴")));
        v2Files.put("agents/reviewer.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.expertMd("reviewer", "新版审查专家", "审查员2")));
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v2Files));

        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", v1.contentHash());
        existing.setSourceKind("zip");
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        AssistantExpertPackageVersion oldSnapshot = snapshot("demo-pack", "1.0.0",
            v1.contentHash(), v1.manifestJson(), v1.filesJson());
        when(versionMapper.selectByHash(T1, "demo-pack", v1.contentHash()))
            .thenReturn(oldSnapshot);
        when(versionMapper.selectByHash(T1, "demo-pack", v2.contentHash())).thenReturn(null);

        AssistantSkill localModified = new AssistantSkill();
        localModified.setId(900L);
        localModified.setTenantId(T1);
        localModified.setSkillId("demo-skill-a");
        localModified.setDisplayName("我的头脑风暴");
        localModified.setDescription("本地改过的说明");
        localModified.setBody("本地改写正文");
        localModified.setMinRole("publisher");
        localModified.setModuleKey("core");
        localModified.setPackageId("demo-pack");
        localModified.setOriginSha256(ExpertPackageTestSupport.verifyOrigin(v1, "demo-skill-a"));
        localModified.setSha256(ExpertPackageTestSupport.verifySha("本地改写正文"));
        AssistantSkill untouched = new AssistantSkill();
        untouched.setId(901L);
        untouched.setTenantId(T1);
        untouched.setSkillId("demo-skill-b");
        untouched.setPackageId("demo-pack");
        untouched.setOriginSha256("same");
        untouched.setSha256("same");
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of(localModified, untouched));
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);

        AssistantSubagentDef publishedReviewer = new AssistantSubagentDef();
        publishedReviewer.setId(501L);
        publishedReviewer.setSlug("demo-pack-reviewer");
        publishedReviewer.setName("reviewer");
        publishedReviewer.setDescription("旧代码审查专家");
        publishedReviewer.setSystemPrompt(ExpertPackageTestSupport.expertBody(
            "reviewer", "旧代码审查专家", "审查员"));
        publishedReviewer.setPublishStatus("shared");
        publishedReviewer.setPackageId("demo-pack");
        publishedReviewer.setLockVersion(3);
        AssistantSubagentDef publishedWriter = new AssistantSubagentDef();
        publishedWriter.setId(502L);
        publishedWriter.setSlug("demo-pack-writer");
        publishedWriter.setName("写手");
        publishedWriter.setDescription("写作专家");
        publishedWriter.setSystemPrompt(ExpertPackageTestSupport.expertBody(
            "writer", "写作专家", "写手"));
        publishedWriter.setPublishStatus("shared");
        publishedWriter.setPackageId("demo-pack");
        publishedWriter.setLockVersion(1);
        when(defMapper.selectPackageExperts(T1, "demo-pack"))
            .thenReturn(List.of(publishedReviewer, publishedWriter));
        when(defMapper.selectBySlug(eq(T1), anyString())).thenReturn(null);

        String token = tokenStore.issue(T1, U1, v2, "v2.zip", 100).scanToken();
        ExpertPackageActionVo result = service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("demo-pack", token, true, null, true, true));
        cacheMock.verify(() -> SkillCacheBroadcaster.publishReload(T1), times(1));

        assertThat(result.status()).isEqualTo("UPDATED");
        assertThat(result.version()).isEqualTo("2.0.0");
        assertThat(result.currentVersion()).isEqualTo("2.0.0");
        assertThat(result.importedSkills()).isEqualTo(2);
        assertThat(result.draftExperts()).isEqualTo(1);
        assertThat(result.summary().modifiedExperts()).contains("审查员2");
        assertThat(result.summary().localModifiedSkills()).containsExactly("demo-skill-a");

        // 备份本地修改到旧快照 files_json
        ArgumentCaptor<String> filesCaptor = ArgumentCaptor.forClass(String.class);
        verify(versionMapper).updateFilesJson(eq(T1), eq("demo-pack"), eq(oldSnapshot.getId()),
            filesCaptor.capture());
        assertThat(filesCaptor.getValue()).contains("localOverrides")
            .contains("本地改写正文").contains("我的头脑风暴");
        // 旧快照原内容仍保留（只追加 localOverrides）
        assertThat(oldSnapshot.getFilesJson()).contains("localOverrides");
        verify(versionMapper).insertVersion(any());
        verify(packageMapper).updateCurrent(eq(T1), eq("demo-pack"), eq("demo-pack 包"), eq("demo-pack 描述"),
            eq("2.0.0"), eq(v2.contentHash()), eq(v2.manifestJson()), eq(U1),
            any(LocalDateTime.class), eq(existing.getContentHash()));

        // 技能写入：本地修改被新版本覆盖，origin/sha 指向新包内容
        ArgumentCaptor<AssistantSkill> skillCap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper, times(2)).insert(skillCap.capture());
        assertThat(skillCap.getAllValues()).extracting(AssistantSkill::getOriginSha256)
            .contains(ExpertPackageTestSupport.verifyOrigin(v2, "demo-skill-a"))
            .contains(ExpertPackageTestSupport.verifyOrigin(v2, "demo-skill-b"));
        assertThat(skillCap.getAllValues()).allMatch(s -> s.getPackageVersion().equals("2.0.0"));

        // 已发布且内容变化：转草稿（保留行 id；不设置 publishedSnapshot）
        ArgumentCaptor<AssistantSubagentDef> updatedDef =
            ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updatePackageExpert(updatedDef.capture(), eq(3));
        AssistantSubagentDef reviewer = updatedDef.getValue();
        assertThat(reviewer.getId()).isEqualTo(501L);
        assertThat(reviewer.getName()).isEqualTo("审查员2");
        assertThat(reviewer.getPublishStatus()).isEqualTo("draft");
        assertThat(reviewer.getSystemPrompt()).contains("审查员2");
        assertThat(reviewer.getLockVersion()).isEqualTo(4);
        assertThat(reviewer.getPublishedSnapshot()).isNull();

        // 已发布且内容未变：仅刷新 package_version，不动草稿/快照
        verify(defMapper).updatePackageExpertVersion(T1, "demo-pack", 502L, "2.0.0", "0", U1);
        verify(defMapper, never()).updatePackageExpertVersion(T1, "demo-pack", 501L, "2.0.0", "0", U1);

        // 流水 + 审计
        ArgumentCaptor<AssistantExpertPackageImport> ledger =
            ArgumentCaptor.forClass(AssistantExpertPackageImport.class);
        verify(importMapper).insertImport(ledger.capture());
        assertThat(ledger.getValue().getStatus()).isEqualTo("IMPORTED");
        ArgumentCaptor<AssistantSkillAudit> audit = ArgumentCaptor.forClass(AssistantSkillAudit.class);
        verify(auditMapper).insert(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo("package_update");
        assertThat(audit.getValue().getVersion()).isEqualTo("2.0.0");
        assertThat(tokenStore.sizeForTest()).isZero();

        // 未确认拒绝
        String token2 = tokenStore.issue(T1, U1, v2, "v2.zip", 100).scanToken();
        assertThatThrownBy(() -> service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("demo-pack", token2, false, null, true, null)))
            .isInstanceOf(ServiceException.class).hasMessageContaining("确认");
        assertThat(tokenStore.sizeForTest()).isEqualTo(1);

        // 同指纹确认幂等
        String token3 = tokenStore.issue(T1, U1, v2, "v2.zip", 100).scanToken();
        clearInvocations(skillMapper, defMapper, versionMapper, packageMapper, importMapper, auditMapper);
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        // existing.contentHash 仍为 v1；把 existing 改到 v2 以模拟已切换
        existing.setContentHash(v2.contentHash());
        existing.setCurrentVersion("2.0.0");
        ExpertPackageActionVo upToDate = service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("demo-pack", token3, true, null, true, null));
        assertThat(upToDate.status()).isEqualTo("UP_TO_DATE");
        verifyNoInteractions(skillMapper, defMapper, versionMapper, importMapper, auditMapper);
    }

    @Test
    void 更新确认_改动已发布专家未确认知悉一律拒且不消费令牌_确认后可重试且backup为false不备份() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "2.0.0", "MIT")));
        v2Files.put("agents/reviewer.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.expertMd("reviewer", "新版审查专家", "审查员2")));
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v1Files));
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v2Files));

        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        AssistantExpertPackageVersion oldSnapshot = snapshot("demo-pack", "1.0.0",
            v1.contentHash(), v1.manifestJson(), v1.filesJson());
        when(versionMapper.selectByHash(T1, "demo-pack", v1.contentHash())).thenReturn(oldSnapshot);
        when(versionMapper.selectByHash(T1, "demo-pack", v2.contentHash())).thenReturn(null);
        AssistantSkill localModified = new AssistantSkill();
        localModified.setId(900L);
        localModified.setTenantId(T1);
        localModified.setSkillId("demo-skill-a");
        localModified.setPackageId("demo-pack");
        localModified.setOriginSha256("origin");
        localModified.setSha256("changed");
        localModified.setBody("本地改过");
        localModified.setModuleKey("core");
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of(localModified));
        AssistantSubagentDef publishedReviewer = new AssistantSubagentDef();
        publishedReviewer.setId(501L);
        publishedReviewer.setSlug("demo-pack-reviewer");
        publishedReviewer.setName("reviewer");
        publishedReviewer.setPublishStatus("shared");
        publishedReviewer.setPackageId("demo-pack");
        publishedReviewer.setLockVersion(3);
        when(defMapper.selectPackageExperts(T1, "demo-pack")).thenReturn(List.of(publishedReviewer));

        String token = tokenStore.issue(T1, U1, v2, "v2.zip", 100).scanToken();
        // false：拒绝、不写库、不消费令牌
        assertThatThrownBy(() -> service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("demo-pack", token, true, null, false, false)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThat(tokenStore.sizeForTest()).isEqualTo(1);
        verify(versionMapper, never()).updateFilesJson(anyString(), anyString(), anyLong(), anyString());
        verify(versionMapper, never()).insertVersion(any());
        verify(packageMapper, never()).updateCurrent(anyString(), anyString(), anyString(), anyString(),
            anyString(), anyString(), anyString(), anyLong(), any(), anyString());
        verify(skillMapper, never()).insert(any(AssistantSkill.class));
        verify(importMapper, never()).insertImport(any());
        verify(auditMapper, never()).insert(any(AssistantSkillAudit.class));

        // 缺省（null）：同样拒绝且令牌仍在
        assertThatThrownBy(() -> service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("demo-pack", token, true, null, false, null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThat(tokenStore.sizeForTest()).isEqualTo(1);

        // 勾上确认后可重试成功；backup=false 不写本地修改备份
        ExpertPackageActionVo result = service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("demo-pack", token, true, null, false, true));
        assertThat(result.status()).isEqualTo("UPDATED");
        assertThat(result.version()).isEqualTo("2.0.0");
        assertThat(tokenStore.sizeForTest()).isZero();
        verify(versionMapper, never()).updateFilesJson(anyString(), anyString(), anyLong(), anyString());
        verify(packageMapper).updateCurrent(eq(T1), eq("demo-pack"), eq("demo-pack 包"), eq("demo-pack 描述"),
            eq("2.0.0"), eq(v2.contentHash()), eq(v2.manifestJson()), eq(U1),
            any(LocalDateTime.class), eq(existing.getContentHash()));
    }

    @Test
    void 更新确认_backup缺省按不备份处理() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "2.0.0", "MIT")));
        v2Files.put("skills/demo-skill-a/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("demo-skill-a", "新版说明", "头脑风暴2")));
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v1Files));
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v2Files));

        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        AssistantExpertPackageVersion oldSnapshot = snapshot("demo-pack", "1.0.0",
            v1.contentHash(), v1.manifestJson(), v1.filesJson());
        when(versionMapper.selectByHash(T1, "demo-pack", v1.contentHash())).thenReturn(oldSnapshot);
        when(versionMapper.selectByHash(T1, "demo-pack", v2.contentHash())).thenReturn(null);
        AssistantSkill localModified = new AssistantSkill();
        localModified.setId(901L);
        localModified.setTenantId(T1);
        localModified.setSkillId("demo-skill-a");
        localModified.setPackageId("demo-pack");
        localModified.setOriginSha256("origin");
        localModified.setSha256("changed");
        localModified.setBody("本地改过");
        localModified.setModuleKey("core");
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of(localModified));

        String token = tokenStore.issue(T1, U1, v2, "v2.zip", 100).scanToken();
        ExpertPackageActionVo result = service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("demo-pack", token, true, null, null, true));
        assertThat(result.status()).isEqualTo("UPDATED");
        assertThat(tokenStore.sizeForTest()).isZero();
        verify(versionMapper, never()).updateFilesJson(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void 回滚到不含已移除技能的目标版本_技能行置disabled不删行_目标仍含技能不受影响() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "1.1.0", "MIT")));
        v2Files.put("skills/beta/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("beta", "已移除技能", "测试版技能")));
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v1Files));
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v2Files));

        AssistantExpertPackage existing = installed("demo-pack", "1.1.0", v2.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        AssistantExpertPackageVersion target = snapshot("demo-pack", "1.0.0",
            v1.contentHash(), v1.manifestJson(), v1.filesJson());
        target.setId(700L);
        when(versionMapper.selectByPackage(T1, "demo-pack")).thenReturn(List.of(target));
        AssistantExpertPackageVersion current = snapshot("demo-pack", "1.1.0",
            v2.contentHash(), v2.manifestJson(), v2.filesJson());
        current.setId(701L);
        when(versionMapper.selectByHash(T1, "demo-pack", v2.contentHash())).thenReturn(current);

        AssistantSkill removed = new AssistantSkill();
        removed.setId(801L);
        removed.setTenantId(T1);
        removed.setSkillId("beta");
        removed.setPackageId("demo-pack");
        removed.setDisabled(0);
        removed.setBody("beta 本地修改正文");
        removed.setOriginSha256("origin-beta");
        removed.setSha256("changed-beta");
        AssistantSkill kept = new AssistantSkill();
        kept.setId(802L);
        kept.setTenantId(T1);
        kept.setSkillId("demo-skill-b");
        kept.setPackageId("demo-pack");
        kept.setDisabled(0);
        kept.setBody("本地保留正文");
        kept.setOriginSha256("origin-grill");
        kept.setSha256("changed-grill");
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of(removed, kept));
        when(skillMapper.selectLocalOne(T1, "demo-skill-b")).thenReturn(kept);
        when(skillMapper.selectLocalOne(T1, "demo-skill-a")).thenReturn(null);
        when(skillMapper.updateById(any(AssistantSkill.class))).thenReturn(1);

        ExpertPackageActionVo result = service.rollback(T1, U1,
            new ExpertPackageRollbackBo("demo-pack", "1.0.0", null, null, true));
        assertThat(result.status()).isEqualTo("ROLLED_BACK");

        ArgumentCaptor<AssistantSkill> updated = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper, times(2)).updateById(updated.capture());
        AssistantSkill betaUpdate = updated.getAllValues().stream()
            .filter(s -> Long.valueOf(801L).equals(s.getId())).findFirst().orElseThrow();
        assertThat(betaUpdate.getDisabled()).isEqualTo(1);
        AssistantSkill keptUpdate = updated.getAllValues().stream()
            .filter(s -> Long.valueOf(802L).equals(s.getId())).findFirst().orElseThrow();
        assertThat(keptUpdate.getDisabled()).isZero();
        verify(skillMapper, never()).deleteLocal(anyString(), anyString());
    }

    @Test
    void 更新确认_新版移除的技能置disabled为1且不删行() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        v1Files.put("skills/beta/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("beta", "旧版技能", "测试版技能")));
        Map<String, byte[]> v2Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "2.0.0");
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v1Files));
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v2Files));
        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        AssistantExpertPackageVersion oldSnapshot = snapshot("demo-pack", "1.0.0",
            v1.contentHash(), v1.manifestJson(), v1.filesJson());
        when(versionMapper.selectByHash(T1, "demo-pack", v1.contentHash())).thenReturn(oldSnapshot);
        when(versionMapper.selectByHash(T1, "demo-pack", v2.contentHash())).thenReturn(null);
        AssistantSkill beta = new AssistantSkill();
        beta.setId(831L);
        beta.setTenantId(T1);
        beta.setSkillId("beta");
        beta.setPackageId("demo-pack");
        beta.setDisabled(0);
        beta.setBody("beta 正文保留");
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of(beta));
        when(skillMapper.selectLocalOne(T1, "demo-skill-b")).thenReturn(null);
        when(skillMapper.selectLocalOne(T1, "demo-skill-a")).thenReturn(null);

        String token = tokenStore.issue(T1, U1, v2, "v2.zip", 100).scanToken();
        ExpertPackageActionVo result = service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("demo-pack", token, true, null, false, null));
        assertThat(result.status()).isEqualTo("UPDATED");
        ArgumentCaptor<AssistantSkill> updated = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper).updateById(updated.capture());
        assertThat(updated.getValue().getId()).isEqualTo(831L);
        assertThat(updated.getValue().getDisabled()).isEqualTo(1);
        verify(skillMapper, never()).deleteLocal(anyString(), anyString());
    }

    @Test
    void 同步专家_投影出现重复slug防御性抛400() throws Exception {
        Method method = ExpertPackageImportService.class.getDeclaredMethod("syncExperts",
            String.class, Long.class, String.class, String.class, List.class, boolean.class,
            String.class);
        method.setAccessible(true);
        List<ExpertPackageProjection.ProjectedExpert> experts = List.of(
            new ExpertPackageProjection.ProjectedExpert("a.md", "dup-slug", "专家A", "说明", "正文", "h1"),
            new ExpertPackageProjection.ProjectedExpert("b.md", "dup-slug", "专家B", "说明", "正文", "h2"));
        try {
            method.invoke(service, T1, U1, "demo-pack", "1.0.0", experts, false, "0");
            org.junit.jupiter.api.Assertions.fail("重复 slug 应抛 400");
        } catch (java.lang.reflect.InvocationTargetException e) {
            assertThat(e.getCause()).isInstanceOf(ServiceException.class)
                .satisfies(cause -> assertThat(((ServiceException) cause).getCode()).isEqualTo(400));
        }
    }

    @Test
    void 确认标记必须显式为true_导入确认与更新确认与回滚缺省或false均400且不消费令牌() {
        Map<String, byte[]> files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(files));
        String importToken = tokenStore.issue(T1, U1, outcome, "demo.zip", 100).scanToken();
        for (ExpertPackageImportConfirmBo bo : List.of(
            new ExpertPackageImportConfirmBo(importToken, null, null),
            new ExpertPackageImportConfirmBo(importToken, false, false),
            new ExpertPackageImportConfirmBo(importToken, null, null))) {
            assertThatThrownBy(() -> service.confirmImport(T1, U1, bo))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
        assertThat(tokenStore.sizeForTest()).isEqualTo(1);
        verifyNoInteractions(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);

        String updateToken = tokenStore.issue(T1, U1, outcome, "demo.zip", 100).scanToken();
        for (ExpertPackageUpdateConfirmBo bo : List.of(
            new ExpertPackageUpdateConfirmBo("demo-pack", updateToken, null, null, true, true),
            new ExpertPackageUpdateConfirmBo("demo-pack", updateToken, false, false, true, true))) {
            assertThatThrownBy(() -> service.confirmUpdate(T1, U1, bo))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
        assertThat(tokenStore.sizeForTest()).isEqualTo(2);
        verifyNoInteractions(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);

        for (ExpertPackageRollbackBo bo : List.of(
            new ExpertPackageRollbackBo("demo-pack", "1.0.0", null, null, null),
            new ExpertPackageRollbackBo("demo-pack", "1.0.0", null, null),
            new ExpertPackageRollbackBo("demo-pack", "1.0.0", null, null, false))) {
            assertThatThrownBy(() -> service.rollback(T1, U1, bo))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
        verifyNoInteractions(packageMapper, versionMapper, importMapper, skillMapper, defMapper, auditMapper);
    }

    // ------------------------------------------------------------------
    // 回滚
    // ------------------------------------------------------------------

    @Test
    void 回滚按版本号遇多个同版本快照_409要求指定指纹或快照ID() {
        AssistantExpertPackage existing = installed("demo-pack", "2.0.0", "h-current");
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        AssistantExpertPackageVersion a = snapshot("demo-pack", "1.0.0", "h-a", "{}", "{}");
        AssistantExpertPackageVersion b = snapshot("demo-pack", "1.0.0", "h-b", "{}", "{}");
        when(versionMapper.selectByPackage(T1, "demo-pack")).thenReturn(List.of(b, a));

        assertThatThrownBy(() -> service.rollback(T1, U1,
            new ExpertPackageRollbackBo("demo-pack", "1.0.0", null, null, true)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        verify(packageMapper, never()).updateCurrent(any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any());
        verifyNoInteractions(skillMapper, defMapper, auditMapper);
    }

    @Test
    void 回滚_先备份当前快照_再恢复目标快照与本地修改_已发布专家重置草稿不删历史() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v1Files));
        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "2.0.0", "MIT")));
        v2Files.put("skills/demo-skill-a/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("demo-skill-a", "v2 说明", "头脑风暴v2")));
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(v2Files));

        AssistantExpertPackage existing = installed("demo-pack", "2.0.0", v2.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);

        String mergedV1 = ExpertPackageProjection.mergeLocalOverrides(v1.filesJson(), List.of(
            new ExpertPackageProjection.LocalOverrideInput("demo-skill-a", "本地名", "本地说明",
                "本地回滚正文", "publisher", "core")));
        AssistantExpertPackageVersion target = snapshot("demo-pack", "1.0.0", v1.contentHash(),
            v1.manifestJson(), mergedV1);
        target.setId(700L);
        when(versionMapper.selectByPackage(T1, "demo-pack")).thenReturn(List.of(target));
        AssistantExpertPackageVersion current = snapshot("demo-pack", "2.0.0", v2.contentHash(),
            v2.manifestJson(), v2.filesJson());
        current.setId(701L);
        when(versionMapper.selectByHash(T1, "demo-pack", v2.contentHash())).thenReturn(current);

        AssistantSkill localModified = new AssistantSkill();
        localModified.setId(800L);
        localModified.setTenantId(T1);
        localModified.setSkillId("demo-skill-b");
        localModified.setPackageId("demo-pack");
        localModified.setOriginSha256("origin");
        localModified.setSha256("changed");
        localModified.setBody("本地改 demo-skill-b");
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of(localModified));
        when(skillMapper.selectLocalOne(anyString(), anyString())).thenReturn(null);

        AssistantSubagentDef reviewer = new AssistantSubagentDef();
        reviewer.setId(501L);
        reviewer.setSlug("demo-pack-reviewer");
        reviewer.setPublishStatus("shared");
        reviewer.setPackageId("demo-pack");
        reviewer.setLockVersion(2);
        when(defMapper.selectPackageExperts(T1, "demo-pack")).thenReturn(List.of(reviewer));

        ExpertPackageActionVo result = service.rollback(T1, U1,
            new ExpertPackageRollbackBo("demo-pack", "1.0.0", null, null, true));
        cacheMock.verify(() -> SkillCacheBroadcaster.publishReload(T1), times(1));

        assertThat(result.status()).isEqualTo("ROLLED_BACK");
        assertThat(result.version()).isEqualTo("1.0.0");
        assertThat(result.summary().localModifiedSkills()).containsExactly("demo-skill-b");
        // 回滚摘要按未备份的当前快照算：本地修改只进 localModifiedSkills，不得让 modifiedSkills 多出 demo-skill-b
        assertThat(result.summary().modifiedSkills()).doesNotContain("demo-skill-b");
        verify(versionMapper).updateFilesJson(eq(T1), eq("demo-pack"), eq(701L), anyString());
        verify(packageMapper).updateCurrent(eq(T1), eq("demo-pack"), eq("demo-pack 包"), eq("demo-pack 描述"),
            eq("1.0.0"), eq(v1.contentHash()), eq(v1.manifestJson()), eq(U1),
            any(LocalDateTime.class), eq(existing.getContentHash()));

        // 技能恢复目标快照并应用本地修改备份
        ArgumentCaptor<AssistantSkill> skillCap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper, times(2)).insert(skillCap.capture());
        AssistantSkill restored = skillCap.getAllValues().stream()
            .filter(s -> s.getSkillId().equals("demo-skill-a")).findFirst().orElseThrow();
        assertThat(restored.getBody()).isEqualTo("本地回滚正文");
        assertThat(restored.getOriginSha256())
            .isEqualTo(ExpertPackageTestSupport.verifyOrigin(v1, "demo-skill-a"));
        assertThat(restored.getSha256()).isEqualTo(
            ExpertPackageTestSupport.verifySha("本地回滚正文"));

        // 已发布专家：回滚后一律重置草稿（即使内容相同也重审），不触碰线上快照
        ArgumentCaptor<AssistantSubagentDef> defCap =
            ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updatePackageExpert(defCap.capture(), eq(2));
        assertThat(defCap.getValue().getId()).isEqualTo(501L);
        assertThat(defCap.getValue().getPublishStatus()).isEqualTo("draft");
        assertThat(defCap.getValue().getPackageVersion()).isEqualTo("1.0.0");
        assertThat(defCap.getValue().getKbEnforced()).isEqualTo("0");
        verify(defMapper, never()).updatePackageExpertVersion(anyString(), anyString(), anyLong(),
            anyString(), anyString(), anyLong());
        verify(defMapper, never()).softDeletePackageExpert(anyString(), anyString(), anyLong(),
            anyLong());
        verify(auditMapper).insert(any(AssistantSkillAudit.class));
        ArgumentCaptor<AssistantSkillAudit> audit = ArgumentCaptor.forClass(AssistantSkillAudit.class);
        verify(auditMapper).insert(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo("package_rollback");

        // 当前已是目标版本：幂等
        clearInvocations(packageMapper, versionMapper, skillMapper, defMapper, auditMapper);
        AssistantExpertPackage atTarget = installed("demo-pack", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(atTarget);
        ExpertPackageActionVo same = service.rollback(T1, U1,
            new ExpertPackageRollbackBo("demo-pack", "1.0.0", null, null, true));
        assertThat(same.status()).isEqualTo("UP_TO_DATE");
        verify(versionMapper, never()).insertVersion(any());
        verify(versionMapper, never()).updateFilesJson(anyString(), anyString(), anyLong(), anyString());
        verifyNoInteractions(skillMapper, defMapper, auditMapper);
        verify(packageMapper, never()).updateCurrent(any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any());
    }

    // ------------------------------------------------------------------
    // 事务 / 契约
    // ------------------------------------------------------------------

    @Test
    void 写路径方法均声明事务且rollbackFor为Exception() throws Exception {
        for (String name : List.of("confirmImport", "installBuiltin", "confirmUpdate", "rollback")) {
            Method m = null;
            for (Method candidate : ExpertPackageImportService.class.getMethods()) {
                if (candidate.getName().equals(name)) {
                    m = candidate;
                    break;
                }
            }
            assertThat(m).as(name).isNotNull();
            Transactional tx = m.getAnnotation(Transactional.class);
            assertThat(tx).as("%s 必须有 @Transactional", name).isNotNull();
            assertThat(tx.rollbackFor()).contains(Exception.class);
        }
    }

    @Test
    void 确认更新_非已安装包404_令牌包名不一致400() {
        when(packageMapper.selectByTenantAndPackage(T1, "missing")).thenReturn(null);
        Map<String, byte[]> files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(
            ExpertPackageTestSupport.zip(files));
        String token = tokenStore.issue(T1, U1, outcome, "a.zip", 100).scanToken();
        when(packageMapper.selectByTenantAndPackage(T1, "other")).thenReturn(
            installed("other", "1.0.0", "h"));
        assertThatThrownBy(() -> service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("other", token, true, null, true, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不一致");
    }

    @Test
    void 更新确认_专家锁版本已被他人推进时CAS失败409且不写流水() {
        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "2.0.0", "MIT")));
        v2Files.put("agents/reviewer.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.expertMd("reviewer", "新版审查专家", "审查员2")));
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v1Files));
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v2Files));

        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", v1.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        AssistantExpertPackageVersion oldSnapshot = snapshot("demo-pack", "1.0.0",
            v1.contentHash(), v1.manifestJson(), v1.filesJson());
        when(versionMapper.selectByHash(T1, "demo-pack", v1.contentHash())).thenReturn(oldSnapshot);
        when(versionMapper.selectByHash(T1, "demo-pack", v2.contentHash())).thenReturn(null);
        AssistantSubagentDef publishedReviewer = new AssistantSubagentDef();
        publishedReviewer.setId(501L);
        publishedReviewer.setSlug("demo-pack-reviewer");
        publishedReviewer.setName("reviewer");
        publishedReviewer.setPublishStatus("shared");
        publishedReviewer.setPackageId("demo-pack");
        publishedReviewer.setLockVersion(3);
        when(defMapper.selectPackageExperts(T1, "demo-pack")).thenReturn(List.of(publishedReviewer));
        when(defMapper.updatePackageExpert(any(), any())).thenReturn(0);

        String token = tokenStore.issue(T1, U1, v2, "v2.zip", 100).scanToken();
        assertThatThrownBy(() -> service.confirmUpdate(T1, U1,
            new ExpertPackageUpdateConfirmBo("demo-pack", token, true, null, null, true)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("已被他人修改")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updatePackageExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getLockVersion()).isEqualTo(4);
        verify(importMapper, never()).insertImport(any());
        verify(auditMapper, never()).insert(any(AssistantSkillAudit.class));
    }

    @Test
    void 更新预览_专家只改展示名也计入修改摘要() {
        Map<String, byte[]> v1Files = new LinkedHashMap<>(
            ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0"));
        v1Files.put("agents/reviewer.md", ExpertPackageTestSupport.utf8(
            "---\nname: reviewer\ndescription: \"代码审查专家\"\ndisplayName: 审查员\n---\n# 相同正文\n"));
        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "2.0.0", "MIT")));
        v2Files.put("agents/reviewer.md", ExpertPackageTestSupport.utf8(
            "---\nname: reviewer\ndescription: \"代码审查专家\"\ndisplayName: 审查员2\n---\n# 相同正文\n"));
        ExpertPackageScanner.Outcome v1 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v1Files));
        ExpertPackageScanner.Outcome v2 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v2Files));
        assertThat(v1.projection().experts()).hasSize(1);
        assertThat(v2.projection().experts()).hasSize(1);
        assertThat(v1.projection().experts().get(0).systemPrompt())
            .isEqualTo(v2.projection().experts().get(0).systemPrompt());
        assertThat(v1.projection().experts().get(0).sha256())
            .isNotEqualTo(v2.projection().experts().get(0).sha256());

        ExpertPackageChangeSummaryVo summary = service.computeSummary(T1, "demo-pack",
            v1.projection(), v2.projection(), "0");
        assertThat(summary.modifiedExperts()).containsExactly("审查员2");
        assertThat(summary.addedExperts()).isEmpty();
        assertThat(summary.removedExperts()).isEmpty();
        assertThat(summary.modifiedSkills()).isEmpty();
    }

    @Test
    void 更新预览_带压缩包统计_拒收与超限为0且不抛空指针() {
        Map<String, byte[]> files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        byte[] stored = ExpertPackageTestSupport.zip(files, true);
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(stored);
        AssistantExpertPackage existing = installed("demo-pack", "1.0.0", outcome.contentHash());
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(existing);
        ExpertPackageUpdatePreviewVo preview = service.previewUpdate(T1, U1, "demo-pack",
            stored, "v1.zip", stored.length);
        assertThat(preview.upToDate()).isTrue();
        assertThat(voStat(preview, "expandedBytes")).isEqualTo(
            files.values().stream().mapToLong(b -> b.length).sum());
        assertThat(voStat(preview, "entryCount")).isEqualTo(files.size());
        assertThat(voStat(preview, "maxCompressionRatio")).isEqualTo(1.0);

        ExpertPackageUpdatePreviewVo rejected = service.previewUpdate(T1, U1, "demo-pack",
            ExpertPackageTestSupport.zip(Map.of("plugin.json",
                ExpertPackageTestSupport.utf8("{bad"))), "bad.zip", 0);
        assertThat(rejected.rejected()).isTrue();
        assertThat(voStat(rejected, "expandedBytes")).isNotNull();
        assertThat(((Number) voStat(rejected, "expandedBytes")).longValue()).isGreaterThanOrEqualTo(0L);
        assertThat(voStat(rejected, "entryCount")).isNotNull();
        assertThat(voStat(rejected, "maxCompressionRatio")).isNotNull();

        ExpertPackageUpdatePreviewVo oversized = rejectOversizedPreview("demo-pack", "big.zip",
            99_999_999L, "c".repeat(64));
        assertThat(oversized.rejected()).isTrue();
        assertThat(voStat(oversized, "expandedBytes")).isEqualTo(0L);
        assertThat(voStat(oversized, "entryCount")).isEqualTo(0);
        assertThat(voStat(oversized, "maxCompressionRatio")).isEqualTo(0.0);
    }

    private static Object voStat(Object target, String name) {
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (NoSuchMethodException e) {
            return null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private static AssistantExpertPackage installed(String packageId, String version, String hash) {
        AssistantExpertPackage pkg = new AssistantExpertPackage();
        pkg.setId(1000L);
        pkg.setTenantId(T1);
        pkg.setPackageId(packageId);
        pkg.setDisplayName(packageId + " 显示名");
        pkg.setCurrentVersion(version);
        pkg.setContentHash(hash);
        pkg.setSourceKind("zip");
        pkg.setInstalledBy(U1);
        pkg.setInstalledAt(LocalDateTime.now());
        return pkg;
    }

    private static AssistantExpertPackageVersion snapshot(String packageId, String version,
                                                           String hash, String manifestJson,
                                                           String filesJson) {
        AssistantExpertPackageVersion v = new AssistantExpertPackageVersion();
        v.setId(600L);
        v.setTenantId(T1);
        v.setPackageId(packageId);
        v.setVersion(version);
        v.setContentHash(hash);
        v.setManifestJson(manifestJson);
        v.setFilesJson(filesJson);
        v.setScanJson("{\"findings\":[]}");
        v.setCreatedBy(U1);
        v.setCreatedAt(LocalDateTime.now());
        return v;
    }
}
