package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantExpertPackage;
import com.smartdock.assistant.domain.model.AssistantExpertPackageVersion;
import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.ExpertPackageActionVo;
import com.smartdock.assistant.domain.vo.ExpertPackageDetailVo;
import com.smartdock.assistant.domain.vo.ExpertPackageGeneralSkillVo;
import com.smartdock.assistant.domain.vo.ExpertPackageInstalledVo;
import com.smartdock.assistant.domain.vo.ExpertPackageListVo;
import com.smartdock.assistant.domain.vo.ExpertPackageRecommendedVo;
import com.smartdock.assistant.mapper.AssistantExpertPackageMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageVersionMapper;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.support.ExpertPackageScanner;
import com.smartdock.assistant.support.ExpertPackageTestSupport;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 专家包读路径与通用技能单测（二期之三 WP2）：推荐包状态（installed / hasUpdate）、
 * 内置通用技能 16 个（停用 / 最低角色 / 展示名覆写）、已装包与详情快照 / 本地修改 /
 * 脱敏 findings、租户参数拒绝。
 */
@Tag("local")
class ExpertPackageServiceTest {

    private static final String T1 = "t1";

    private AssistantExpertPackageMapper packageMapper;
    private AssistantExpertPackageVersionMapper versionMapper;
    private AssistantSkillMapper skillMapper;
    private AssistantSubagentDefMapper defMapper;
    private ExpertPackageContentService contentService;
    private ExpertPackageService service;

    private ExpertPackageScanner.Outcome v1;
    private ExpertPackageScanner.Outcome v2;

    @BeforeEach
    void setUp() {
        packageMapper = mock(AssistantExpertPackageMapper.class);
        versionMapper = mock(AssistantExpertPackageVersionMapper.class);
        skillMapper = mock(AssistantSkillMapper.class);
        defMapper = mock(AssistantSubagentDefMapper.class);
        contentService = mock(ExpertPackageContentService.class);
        service = new ExpertPackageService(packageMapper, versionMapper, skillMapper, defMapper,
            contentService);

        Map<String, byte[]> v1Files = ExpertPackageTestSupport.validPackageFiles("demo-pack", "1.0.0");
        v1 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v1Files));
        Map<String, byte[]> v2Files = new LinkedHashMap<>(v1Files);
        v2Files.put("plugin.json", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.manifestJson("demo-pack", "2.0.0", "MIT")));
        v2Files.put("skills/demo-skill-a/SKILL.md", ExpertPackageTestSupport.utf8(
            ExpertPackageTestSupport.skillMd("demo-skill-a", "新版说明", "新版技能A")));
        v2 = ExpertPackageScanner.scan(ExpertPackageTestSupport.zip(v2Files));

        when(contentService.recommendedCatalog()).thenReturn(List.of(
            new ExpertPackageContentService.RecommendedMeta("demo-pack", "演示包",
                "演示描述", "1.0.0", "MIT", 1, 2, false),
            new ExpertPackageContentService.RecommendedMeta("other-pack", "其他包",
                "其他描述", "1.0.0", "MIT", 3, 8, false),
            new ExpertPackageContentService.RecommendedMeta("health-medical", "健康医疗",
                "审慎描述", "1.0.0", "MIT", 3, 8, true)));
        when(contentService.scanBuiltinPack("demo-pack")).thenReturn(v2);
        when(contentService.scanBuiltinPack("other-pack")).thenReturn(null);
        when(contentService.scanBuiltinPack("health-medical")).thenReturn(null);
        when(contentService.scanBuiltinPack("zip-pack")).thenReturn(null);
        when(contentService.generalSkills()).thenReturn(BuiltinSkillCatalog.generalSkills());
    }

    @Test
    void 列表_推荐包带安装与更新状态_已装包带本地修改_通用技能16个含停用覆写() {
        AssistantExpertPackage demo = packageRow("demo-pack", "1.0.0", v1.contentHash());
        demo.setManifestJson(v1.manifestJson());
        demo.setDescription("演示包描述");
        AssistantExpertPackage zipPkg = packageRow("zip-pack", "3.2.1", "hash-zip");
        zipPkg.setSourceKind("zip");
        zipPkg.setManifestJson("{\"name\":\"zip-pack\",\"version\":\"3.2.1\",\"license\":\"Apache-2.0\"}");
        when(packageMapper.selectByTenant(T1)).thenReturn(List.of(demo, zipPkg));
        AssistantExpertPackageVersion demoSnap = new AssistantExpertPackageVersion();
        demoSnap.setManifestJson(v1.manifestJson());
        demoSnap.setFilesJson(v1.filesJson());
        when(versionMapper.selectByHash(T1, "demo-pack", v1.contentHash())).thenReturn(demoSnap);
        AssistantExpertPackageVersion zipSnap = new AssistantExpertPackageVersion();
        zipSnap.setManifestJson(zipPkg.getManifestJson());
        zipSnap.setFilesJson("{\"files\":[],\"localOverrides\":[]}");
        when(versionMapper.selectByHash(T1, "zip-pack", "hash-zip")).thenReturn(zipSnap);

        AssistantSkill modified = new AssistantSkill();
        modified.setSkillId("brainstorming");
        modified.setPackageId("demo-pack");
        modified.setOriginSha256("origin");
        modified.setSha256("changed");
        modified.setDisplayName("我的头脑风暴");
        modified.setDescription("我的说明");
        modified.setMinRole("admin");
        modified.setDisabled(1);
        AssistantSkill generalOverride = new AssistantSkill();
        generalOverride.setSkillId("brainstorming");
        generalOverride.setPackageId(null);
        generalOverride.setDisplayName("自定义头脑风暴");
        generalOverride.setDescription("自定义说明");
        generalOverride.setMinRole("publisher");
        generalOverride.setDisabled(1);
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of(modified, generalOverride));

        ExpertPackageListVo list = service.list(T1);

        assertThat(list.builtinSkills().total()).isEqualTo(16);
        assertThat(list.builtinSkills().items()).hasSize(16);
        ExpertPackageGeneralSkillVo brainstorming = list.builtinSkills().items().stream()
            .filter(s -> s.skillId().equals("brainstorming")).findFirst().orElseThrow();
        assertThat(brainstorming.displayName()).isEqualTo("自定义头脑风暴");
        assertThat(brainstorming.description()).isEqualTo("自定义说明");
        assertThat(brainstorming.minRole()).isEqualTo("publisher");
        assertThat(brainstorming.enabled()).isFalse();
        assertThat(brainstorming.disabled()).isTrue();
        ExpertPackageGeneralSkillVo grill = list.builtinSkills().items().stream()
            .filter(s -> s.skillId().equals("grill-me")).findFirst().orElseThrow();
        assertThat(grill.enabled()).isTrue();
        assertThat(grill.disabled()).isFalse();

        assertThat(list.recommendedPackages()).hasSize(3);
        ExpertPackageRecommendedVo demoRec = list.recommendedPackages().get(0);
        assertThat(demoRec.packageId()).isEqualTo("demo-pack");
        assertThat(demoRec.name()).isEqualTo(v2.displayName());
        assertThat(demoRec.installed()).isTrue();
        assertThat(demoRec.installedVersion()).isEqualTo("1.0.0");
        assertThat(demoRec.currentVersion()).isEqualTo("1.0.0");
        assertThat(demoRec.version()).isEqualTo("2.0.0");
        assertThat(demoRec.hasUpdate()).isTrue();
        assertThat(demoRec.expertCount()).isEqualTo(1);
        assertThat(demoRec.skillCount()).isEqualTo(2);
        assertThat(demoRec.license()).isEqualTo("MIT");
        assertThat(demoRec.cautious()).isFalse();

        ExpertPackageRecommendedVo otherRec = list.recommendedPackages().get(1);
        assertThat(otherRec.installed()).isFalse();
        assertThat(otherRec.installedVersion()).isNull();
        assertThat(otherRec.currentVersion()).isEmpty();
        assertThat(otherRec.hasUpdate()).isFalse();
        assertThat(otherRec.expertCount()).isEqualTo(3);
        assertThat(otherRec.skillCount()).isEqualTo(8);
        assertThat(list.recommendedPackages().get(2).cautious()).isTrue();

        assertThat(list.installedPackages()).hasSize(2);
        ExpertPackageInstalledVo demoInstalled = list.installedPackages().get(0);
        assertThat(demoInstalled.packageId()).isEqualTo("demo-pack");
        assertThat(demoInstalled.name()).isEqualTo("demo-pack 显示名");
        assertThat(demoInstalled.currentVersion()).isEqualTo("1.0.0");
        assertThat(demoInstalled.latestVersion()).isEqualTo("2.0.0");
        assertThat(demoInstalled.hasUpdate()).isTrue();
        assertThat(demoInstalled.localModified()).isTrue();
        assertThat(demoInstalled.license()).isEqualTo("MIT");
        assertThat(demoInstalled.sourceKind()).isEqualTo("builtin");
        assertThat(demoInstalled.expertCount()).isEqualTo(1);
        assertThat(demoInstalled.skillCount()).isEqualTo(2);

        ExpertPackageInstalledVo zipInstalled = list.installedPackages().get(1);
        assertThat(zipInstalled.packageId()).isEqualTo("zip-pack");
        assertThat(zipInstalled.latestVersion()).isEqualTo("3.2.1");
        assertThat(zipInstalled.hasUpdate()).isFalse();
        assertThat(zipInstalled.localModified()).isFalse();
        assertThat(zipInstalled.expertCount()).isZero();
        assertThat(zipInstalled.skillCount()).isZero();
        assertThat(zipInstalled.license()).isEqualTo("Apache-2.0");
    }

    @Test
    void 详情_返回版本摘要脱敏findings本地修改与审慎状态() {
        AssistantExpertPackage pkg = packageRow("demo-pack", "1.0.0", v1.contentHash());
        pkg.setManifestJson(v1.manifestJson());
        pkg.setSourceKind("zip");
        pkg.setSourceUrl("https://example.test/demo");
        pkg.setSourceRef("zip:abc");
        pkg.setDescription("包描述");
        when(packageMapper.selectByTenantAndPackage(T1, "demo-pack")).thenReturn(pkg);

        AssistantExpertPackageVersion current = new AssistantExpertPackageVersion();
        current.setId(701L);
        current.setTenantId(T1);
        current.setPackageId("demo-pack");
        current.setVersion("1.0.0");
        current.setContentHash(v1.contentHash());
        current.setManifestJson(v1.manifestJson());
        current.setFilesJson(v1.filesJson());
        current.setScanJson(v1.scanJson());
        current.setCreatedBy(7L);
        current.setCreatedAt(LocalDateTime.of(2026, 12, 23, 10, 0));
        AssistantExpertPackageVersion older = new AssistantExpertPackageVersion();
        older.setId(702L);
        older.setPackageId("demo-pack");
        older.setVersion("0.9.0");
        older.setContentHash("older-hash");
        older.setManifestJson(v1.manifestJson());
        older.setFilesJson("{\"files\":[],\"localOverrides\":[{\"skillId\":\"x\"}]}");
        older.setScanJson("{\"findings\":[{\"code\":\"X\",\"severity\":\"hard\",\"path\":\"p\",\"message\":\"m\"},"
            + "{\"code\":\"Y\",\"severity\":\"warn\",\"path\":\"q\",\"message\":\"n\"}]}");
        older.setCreatedAt(LocalDateTime.of(2026, 12, 22, 9, 0));
        when(versionMapper.selectByPackage(T1, "demo-pack")).thenReturn(List.of(current, older));

        AssistantSkill localSkill = new AssistantSkill();
        localSkill.setSkillId("demo-skill-a");
        localSkill.setPackageId("demo-pack");
        localSkill.setOriginSha256("origin");
        localSkill.setSha256("changed");
        localSkill.setDisplayName("我的头脑风暴");
        localSkill.setDescription("本地说明");
        localSkill.setMinRole("publisher");
        localSkill.setVersion("1.0.0");
        localSkill.setDisabled(1);
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of(localSkill));

        AssistantSubagentDef shared = new AssistantSubagentDef();
        shared.setSlug("demo-pack-reviewer");
        shared.setName("reviewer");
        shared.setDescription("代码审查专家");
        shared.setPublishStatus("shared");
        shared.setPackageVersion("1.0.0");
        when(defMapper.selectPackageExperts(T1, "demo-pack")).thenReturn(List.of(shared));

        ExpertPackageDetailVo detail = service.detail(T1, "demo-pack");
        assertThat(detail.packageId()).isEqualTo("demo-pack");
        assertThat(detail.name()).isEqualTo("demo-pack 显示名");
        assertThat(detail.sourceKind()).isEqualTo("zip");
        assertThat(detail.sourceUrl()).isEqualTo("https://example.test/demo");
        assertThat(detail.sourceRef()).isEqualTo("zip:abc");
        assertThat(detail.currentVersion()).isEqualTo("1.0.0");
        assertThat(detail.contentHash()).isEqualTo(v1.contentHash());
        assertThat(detail.license()).isEqualTo("MIT");
        assertThat(detail.localModified()).isTrue();
        assertThat(detail.localModifiedSkills()).containsExactly("demo-skill-a");
        assertThat(detail.expertCount()).isEqualTo(1);
        assertThat(detail.skillCount()).isEqualTo(2);
        assertThat(detail.latestBuiltinVersion()).isEqualTo("2.0.0");
        assertThat(detail.hasUpdate()).isTrue();

        assertThat(detail.versions()).hasSize(2);
        assertThat(detail.versions().get(0).current()).isTrue();
        assertThat(detail.versions().get(0).localModified()).isFalse();
        assertThat(detail.versions().get(0).findingCount()).isZero();
        assertThat(detail.versions().get(1).current()).isFalse();
        assertThat(detail.versions().get(1).localModified()).isTrue();
        assertThat(detail.versions().get(1).findingCount()).isEqualTo(2);
        assertThat(detail.versions().get(1).hardCount()).isEqualTo(1);
        assertThat(detail.versions().get(1).warnCount()).isEqualTo(1);

        assertThat(detail.skills()).hasSize(2);
        var skill = detail.skills().stream().filter(s -> s.skillId().equals("demo-skill-a"))
            .findFirst().orElseThrow();
        assertThat(skill.displayName()).isEqualTo("我的头脑风暴");
        assertThat(skill.minRole()).isEqualTo("publisher");
        assertThat(skill.locallyModified()).isTrue();
        assertThat(skill.disabled()).isTrue();
        assertThat(skill.hasScripts()).isFalse();

        assertThat(detail.experts()).hasSize(1);
        assertThat(detail.experts().get(0).slug()).isEqualTo("demo-pack-reviewer");
        assertThat(detail.experts().get(0).publishStatus()).isEqualTo("shared");
        assertThat(detail.experts().get(0).published()).isTrue();

        assertThat(detail.findings()).isEmpty();

        // 未安装 404
        when(packageMapper.selectByTenantAndPackage(T1, "missing")).thenReturn(null);
        assertThatThrownBy(() -> service.detail(T1, "missing"))
            .isInstanceOf(ServiceException.class).hasMessageContaining("未安装");
        assertThatThrownBy(() -> service.detail(T1, " "))
            .isInstanceOf(ServiceException.class).hasMessageContaining("不能为空");
    }

    @Test
    void 详情_同名内置技能打builtin标记_普通技能为false() {
        ExpertPackageContentService realContent = new ExpertPackageContentService();
        ExpertPackageScanner.Outcome outcome = realContent.scanBuiltinPack("thinking-decision");
        when(contentService.scanBuiltinPack("thinking-decision")).thenReturn(outcome);
        AssistantExpertPackage pkg = packageRow("thinking-decision", "1.0.0", outcome.contentHash());
        pkg.setManifestJson(outcome.manifestJson());
        when(packageMapper.selectByTenantAndPackage(T1, "thinking-decision")).thenReturn(pkg);
        AssistantExpertPackageVersion current = new AssistantExpertPackageVersion();
        current.setId(703L);
        current.setTenantId(T1);
        current.setPackageId("thinking-decision");
        current.setVersion("1.0.0");
        current.setContentHash(outcome.contentHash());
        current.setManifestJson(outcome.manifestJson());
        current.setFilesJson(outcome.filesJson());
        current.setScanJson(outcome.scanJson());
        current.setCreatedBy(7L);
        current.setCreatedAt(LocalDateTime.of(2026, 12, 23, 10, 0));
        when(versionMapper.selectByPackage(T1, "thinking-decision")).thenReturn(List.of(current));
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of());
        when(defMapper.selectPackageExperts(T1, "thinking-decision")).thenReturn(List.of());

        ExpertPackageDetailVo detail = service.detail(T1, "thinking-decision");
        var builtin = detail.skills().stream()
            .filter(s -> s.skillId().equals("first-principles")).findFirst().orElseThrow();
        assertThat(builtinFlag(builtin)).isTrue();
        var normal = detail.skills().stream()
            .filter(s -> !builtinFlag(s)).findFirst().orElseThrow();
        assertThat(normal.skillId()).isNotIn("first-principles", "thinking-pre-mortem",
            "thinking-second-order", "thinking-socratic");
    }

    @Test
    void 详情_通用内置技能的租户停用与覆盖与列表同口径() {
        ExpertPackageContentService realContent = new ExpertPackageContentService();
        ExpertPackageScanner.Outcome outcome = realContent.scanBuiltinPack("thinking-decision");
        when(contentService.scanBuiltinPack("thinking-decision")).thenReturn(outcome);
        AssistantExpertPackage pkg = packageRow("thinking-decision", "1.0.0", outcome.contentHash());
        pkg.setManifestJson(outcome.manifestJson());
        when(packageMapper.selectByTenantAndPackage(T1, "thinking-decision")).thenReturn(pkg);
        AssistantExpertPackageVersion current = new AssistantExpertPackageVersion();
        current.setId(704L);
        current.setTenantId(T1);
        current.setPackageId("thinking-decision");
        current.setVersion("1.0.0");
        current.setContentHash(outcome.contentHash());
        current.setManifestJson(outcome.manifestJson());
        current.setFilesJson(outcome.filesJson());
        current.setScanJson(outcome.scanJson());
        current.setCreatedBy(7L);
        current.setCreatedAt(LocalDateTime.of(2026, 12, 23, 10, 0));
        when(versionMapper.selectByPackage(T1, "thinking-decision")).thenReturn(List.of(current));
        AssistantSkill generalOverride = new AssistantSkill();
        generalOverride.setSkillId("first-principles");
        generalOverride.setPackageId(null);
        generalOverride.setDisplayName("自定义第一性原理");
        generalOverride.setDescription("自定义说明");
        generalOverride.setMinRole("publisher");
        generalOverride.setDisabled(1);
        when(skillMapper.selectLocalByTenant(T1)).thenReturn(List.of(generalOverride));
        when(defMapper.selectPackageExperts(T1, "thinking-decision")).thenReturn(List.of());

        ExpertPackageDetailVo detail = service.detail(T1, "thinking-decision");
        var builtin = detail.skills().stream()
            .filter(s -> s.skillId().equals("first-principles")).findFirst().orElseThrow();
        assertThat(builtin.disabled()).isTrue();
        assertThat(builtin.displayName()).isEqualTo("自定义第一性原理");
        assertThat(builtin.description()).isEqualTo("自定义说明");
        assertThat(builtin.minRole()).isEqualTo("publisher");
        var normal = detail.skills().stream()
            .filter(s -> !builtinFlag(s)).findFirst().orElseThrow();
        assertThat(normal.disabled()).isFalse();
    }

    private static boolean builtinFlag(Object skill) {
        try {
            return (boolean) skill.getClass().getMethod("builtin").invoke(skill);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    @Test
    void 列表_租户参数无效拒绝() {
        assertThatThrownBy(() -> service.list(" "))
            .isInstanceOf(ServiceException.class).hasMessageContaining("租户");
    }

    private static AssistantExpertPackage packageRow(String packageId, String version, String hash) {
        AssistantExpertPackage pkg = new AssistantExpertPackage();
        pkg.setId(1000L);
        pkg.setTenantId(T1);
        pkg.setPackageId(packageId);
        pkg.setDisplayName(packageId + " 显示名");
        pkg.setCurrentVersion(version);
        pkg.setContentHash(hash);
        pkg.setSourceKind("builtin");
        pkg.setInstalledBy(7L);
        pkg.setInstalledAt(LocalDateTime.of(2026, 12, 23, 10, 0));
        pkg.setUpdateTime(LocalDateTime.of(2026, 12, 23, 11, 0));
        pkg.setManifestJson("{\"name\":\"" + packageId + "\",\"version\":\"" + version
            + "\",\"license\":\"MIT\"}");
        return pkg;
    }
}
