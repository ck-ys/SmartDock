package com.smartdock.assistant.service;

import com.smartdock.assistant.controller.AssistantSkillAdminController;
import com.smartdock.assistant.controller.AssistantStatusController;
import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.engine.core.DocumentSkillCatalog;
import com.smartdock.assistant.engine.core.SkillCacheBroadcaster;
import com.smartdock.assistant.engine.core.SkillAssets;
import com.smartdock.assistant.engine.persist.AssistantRunRecorder;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantModelFactory;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.query.AssistantStatusContextService;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantFollowupService;
import com.smartdock.assistant.service.AssistantSkillVisibilityService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.support.ExpertPackageFingerprint;
import com.smartdock.assistant.support.PlatformAdminResolver;
import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.service.support.AiBillingService;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.service.ConfigService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 技能在线层保存与内置技能识别（二期之三 WP2 协调补充）：
 * 保存写入 sha256、保留 origin_sha256 与包归属；全部 classpath 内置技能走「最低角色只升不降」；
 * 管理控制器内置档名识别覆盖 16 通用技能与旧 10 + 文档 4 技能。
 */
@Tag("local")
class AssistantSkillAdminServicePackageTest {

    private static final String T1 = "t1";
    private static final Long U1 = 7L;

    @TempDir
    Path tempRoot;

    @Test
    void 新建普通技能_写入sha256且不写origin与包字段() {
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminService service = new AssistantSkillAdminService(mapper);
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.insert(any(AssistantSkill.class))).thenReturn(1);
        AssistantSkill body = new AssistantSkill();
        body.setSkillId("custom-helper");
        body.setDisplayName("自定义助手");
        body.setDescription("一句话说明");
        body.setBody("正文内容 v1");
        body.setMinRole("member");

        try (MockedStatic<SkillCacheBroadcaster> ignored = Mockito.mockStatic(SkillCacheBroadcaster.class)) {
            R<Void> result = service.save(T1, U1, body);
            assertThat(result.getCode()).isEqualTo(R.SUCCESS);
            ignored.verify(() -> SkillCacheBroadcaster.publishReload(T1));
        }
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(mapper).insert(cap.capture());
        AssistantSkill row = cap.getValue();
        assertThat(row.getSha256()).isEqualTo(ExpertPackageFingerprint.sha256Hex("正文内容 v1"));
        assertThat(row.getOriginSha256()).isNull();
        assertThat(row.getPackageId()).isNull();
        assertThat(row.getPackageVersion()).isNull();
        assertThat(row.getTenantId()).isEqualTo(T1);
        assertThat(row.getMinRole()).isEqualTo("member");
        assertThat(row.getDisabled()).isZero();
    }

    @Test
    void 覆盖导入的技能_更新sha256但保留origin包归属与停用状态() {
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminService service = new AssistantSkillAdminService(mapper);
        AssistantSkill existing = new AssistantSkill();
        existing.setId(99L);
        existing.setTenantId(T1);
        existing.setSkillId("xlsx");
        existing.setDisplayName("旧名");
        existing.setDescription("旧说明");
        existing.setBody("旧正文");
        existing.setMinRole("publisher");
        existing.setDisabled(1);
        existing.setPackageId("demo-pack");
        existing.setPackageVersion("1.0.0");
        existing.setOriginSha256("origin-hash");
        existing.setSha256("old-sha");
        existing.setCreateBy(5L);
        when(mapper.selectOne(any())).thenReturn(existing);
        when(mapper.updateById(any(AssistantSkill.class))).thenReturn(1);
        AssistantSkill body = new AssistantSkill();
        body.setSkillId("xlsx");
        body.setDisplayName("新名");
        body.setDescription("新说明");
        body.setBody("本地改写正文");
        body.setMinRole("admin");

        try (MockedStatic<SkillCacheBroadcaster> ignored = Mockito.mockStatic(SkillCacheBroadcaster.class)) {
            R<Void> result = service.save(T1, U1, body);
            assertThat(result.getCode()).isEqualTo(R.SUCCESS);
        }
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(mapper).updateById(cap.capture());
        AssistantSkill row = cap.getValue();
        assertThat(row.getId()).isEqualTo(99L);
        assertThat(row.getSha256()).isEqualTo(ExpertPackageFingerprint.sha256Hex("本地改写正文"));
        assertThat(row.getSha256()).isNotEqualTo("old-sha");
        assertThat(row.getOriginSha256()).isEqualTo("origin-hash");
        assertThat(row.getPackageId()).isEqualTo("demo-pack");
        assertThat(row.getPackageVersion()).isEqualTo("1.0.0");
        assertThat(row.getDisabled()).isEqualTo(1);
        assertThat(row.getMinRole()).isEqualTo("admin");
        assertThat(ExpertPackageImportService.isLocallyModified(row)).isTrue();
    }

    @Test
    void 内置技能_仅升不降_自定义classloader抬高门槛时拒绝降档() throws Exception {
        Path skillDir = tempRoot.resolve("cp/skills/role-locked-skill");
        Files.createDirectories(skillDir);
        Files.writeString(skillDir.resolve("SKILL.md"),
            "---\nname: role-locked-skill\ndescription: 受限技能\nminRole: publisher\n---\n正文\n");
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        BuiltinSkillCatalog.clearCacheForTest();
        try (URLClassLoader cl = new URLClassLoader(new URL[] {tempRoot.resolve("cp").toUri().toURL()},
            original)) {
            Thread.currentThread().setContextClassLoader(cl);
            BuiltinSkillCatalog.clearCacheForTest();
            assertThat(BuiltinSkillCatalog.minRoleOf("role-locked-skill")).isEqualTo(1);
            assertThat(BuiltinSkillCatalog.isBuiltin("role-locked-skill")).isTrue();

            AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
            AssistantSkillAdminService service = new AssistantSkillAdminService(mapper);

            AssistantSkill downgrade = new AssistantSkill();
            downgrade.setSkillId("role-locked-skill");
            downgrade.setDescription("一句话说明");
            downgrade.setBody("正文");
            downgrade.setMinRole("member");
            R<Void> refused = service.save(T1, U1, downgrade);
            assertThat(refused.getCode()).isEqualTo(R.FAIL);
            assertThat(refused.getMsg()).contains("只能升不能降");
            verifyNoInteractions(mapper);

            // 同档 / 升档允许
            when(mapper.selectOne(any())).thenReturn(null);
            when(mapper.insert(any(AssistantSkill.class))).thenReturn(1);
            AssistantSkill allowed = new AssistantSkill();
            allowed.setSkillId("role-locked-skill");
            allowed.setDescription("一句话说明");
            allowed.setBody("正文");
            allowed.setMinRole("admin");
            try (MockedStatic<SkillCacheBroadcaster> ignored = Mockito.mockStatic(SkillCacheBroadcaster.class)) {
                R<Void> ok = service.save(T1, U1, allowed);
                assertThat(ok.getCode()).isEqualTo(R.SUCCESS);
            }
            ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
            verify(mapper).insert(cap.capture());
            assertThat(cap.getValue().getMinRole()).isEqualTo("admin");
            assertThat(cap.getValue().getSha256()).isEqualTo(ExpertPackageFingerprint.sha256Hex("正文"));

            // 非内置技能可自由选 member
            when(mapper.selectOne(any())).thenReturn(null);
            AssistantSkill free = new AssistantSkill();
            free.setSkillId("free-skill");
            free.setDescription("说明");
            free.setBody("正文");
            free.setMinRole("member");
            try (MockedStatic<SkillCacheBroadcaster> ignored = Mockito.mockStatic(SkillCacheBroadcaster.class)) {
                R<Void> ok = service.save(T1, U1, free);
                assertThat(ok.getCode()).isEqualTo(R.SUCCESS);
            }
        } finally {
            Thread.currentThread().setContextClassLoader(original);
            BuiltinSkillCatalog.clearCacheForTest();
        }
    }

    @Test
    void 管理控制器内置档名_16通用技能旧10技能与文档4技能均可识别() throws Exception {
        AssistantSkillAdminController controller = new AssistantSkillAdminController(
            mock(AssistantSkillMapper.class),
            mock(AssistantSkillUsageService.class),
            mock(AssistantSkillAdminService.class),
            mock(AssistantSkillLibraryService.class));
        Method method = AssistantSkillAdminController.class.getDeclaredMethod(
            "builtinMinRoleName", String.class);
        method.setAccessible(true);
        for (String id : BuiltinSkillCatalog.GENERAL_SKILL_IDS) {
            assertThat((String) method.invoke(controller, id)).as("通用技能 %s", id).isNotBlank();
        }
        for (var skill : com.smartdock.assistant.engine.core.SkillAssets.SKILLS) {
            assertThat((String) method.invoke(controller, skill.id())).isNotBlank();
        }
        for (var doc : com.smartdock.assistant.engine.core.DocumentSkillCatalog.DOC_SKILLS) {
            assertThat((String) method.invoke(controller, doc.id())).isNotBlank();
        }
        assertThat((String) method.invoke(controller, "unknown-skill-xyz")).isEmpty();
    }

    @Test
    void 管理列表与成员目录_每行带generalBuiltin且通用技能true其余false_停用行也有() {
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillUsageService usage = mock(AssistantSkillUsageService.class);
        AssistantSkillAdminController admin = new AssistantSkillAdminController(
            mapper, usage, mock(AssistantSkillAdminService.class),
            mock(AssistantSkillLibraryService.class));
        AssistantSkill disabledGeneral = new AssistantSkill();
        disabledGeneral.setTenantId(T1);
        disabledGeneral.setSkillId("first-principles");
        disabledGeneral.setDisplayName("第一性原理");
        disabledGeneral.setDescription("说明");
        disabledGeneral.setBody("正文");
        disabledGeneral.setMinRole("member");
        disabledGeneral.setDisabled(1);
        when(mapper.selectAllForTenant(T1)).thenReturn(List.of(disabledGeneral));
        when(usage.usageOf(T1)).thenReturn(Map.of());
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T1);
            assets.when(() -> SkillAssets.skillsForCatalog(T1)).thenReturn(List.of(
                new SkillAssets.LoadedSkill("brainstorming", "头脑风暴", "说明", 0, "正文", null, "通用技能摘要"),
                new SkillAssets.LoadedSkill("xlsx", "表格", "说明", 0, "正文"),
                new SkillAssets.LoadedSkill("create-mission", "创建任务", "说明", 0, "正文", null, "")));
            R<List<Map<String, Object>>> result = admin.list();
            Map<String, Map<String, Object>> byId = new java.util.LinkedHashMap<>();
            for (Map<String, Object> row : result.getData()) {
                byId.put((String) row.get("skillId"), row);
            }
            assertThat(byId.get("brainstorming")).containsKey("generalBuiltin");
            assertThat(byId.get("brainstorming").get("generalBuiltin")).isEqualTo(true);
            assertThat(byId.get("brainstorming").get("summary")).isEqualTo("通用技能摘要");
            assertThat(byId.get("xlsx").get("generalBuiltin")).isEqualTo(false);
            assertThat(byId.get("xlsx").get("summary")).isEqualTo(DocumentSkillCatalog.summaryOf("xlsx"));
            assertThat(byId.get("create-mission").get("generalBuiltin")).isEqualTo(false);
            assertThat(byId.get("create-mission").get("summary")).isEqualTo("");
            assertThat(byId.get("first-principles").get("generalBuiltin")).isEqualTo(true);
            assertThat(byId.get("first-principles").get("summary")).isEqualTo("");
        }

        AssistantConfigService configService = mock(AssistantConfigService.class);
        AssistantSkillVisibilityService visibility = mock(AssistantSkillVisibilityService.class);
        when(configService.effective(T1)).thenReturn(new AssistantConfigService.EffectiveConfig(
            false, true, 50, BigDecimal.ZERO, "0", 60000, 20, "0", "", Map.of(), null));
        when(visibility.visible(Mockito.anyString(), Mockito.anyInt(), Mockito.anyInt(),
            Mockito.anyMap())).thenReturn(true);
        AssistantStatusController status = new AssistantStatusController(
            configService, mock(AssistantDailyQuota.class), mock(BillingGate.class),
            mock(ConversationQueryService.class), mock(AssistantUserQuotaService.class),
            mock(AssistantSkillUsageService.class), visibility, mock(AssistantWebSearchQuota.class),
            mock(AiBillingService.class), mock(ConfigService.class), mock(AssistantRunRecorder.class),
            mock(AssistantFollowupService.class), mock(AssistantModelFactory.class),
            mock(AssistantStatusContextService.class), mock(WorkspaceManager.class),
            mock(PlatformAdminResolver.class));
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(7L);
        loginUser.setTenantId(T1);
        loginUser.setMenuPermission(Set.of());
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser);
            login.when(() -> LoginHelper.isSuperAdmin(7L)).thenReturn(false);
            assets.when(SkillAssets::catalogSkills).thenReturn(List.of(
                new SkillAssets.CatalogSkill("brainstorming", "头脑风暴", "说明", 0, "正文",
                    "core", true, "", null, "通用技能摘要"),
                new SkillAssets.CatalogSkill("xlsx", "表格", "说明", 0, "正文",
                    "core", true, ""),
                new SkillAssets.CatalogSkill("create-mission", "创建任务", "说明", 0, "正文",
                    "core", true, "", null, "")));
            R<List<Map<String, Object>>> catalog = status.skillCatalog();
            Map<String, Map<String, Object>> byId = new java.util.LinkedHashMap<>();
            for (Map<String, Object> row : catalog.getData()) {
                byId.put((String) row.get("id"), row);
            }
            assertThat(byId.get("brainstorming").get("generalBuiltin")).isEqualTo(true);
            assertThat(byId.get("brainstorming").get("summary")).isEqualTo("通用技能摘要");
            assertThat(byId.get("xlsx").get("generalBuiltin")).isEqualTo(false);
            assertThat(byId.get("xlsx").get("summary")).isEqualTo(DocumentSkillCatalog.summaryOf("xlsx"));
            assertThat(byId.get("create-mission").get("generalBuiltin")).isEqualTo(false);
            assertThat(byId.get("create-mission").get("summary")).isEqualTo("");
        }
    }

    @Test
    void 内置通用技能_改正文或展示名或说明拒绝且不落库_只改角色与停用允许() {
        BuiltinSkillCatalog.BuiltinSkillMeta meta = BuiltinSkillCatalog
            .readClasspathSkill(null, "brainstorming").orElseThrow();
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminService service = new AssistantSkillAdminService(mapper);

        try (MockedStatic<SkillCacheBroadcaster> ignored = Mockito.mockStatic(SkillCacheBroadcaster.class)) {
            AssistantSkill badBody = new AssistantSkill();
            badBody.setSkillId("brainstorming");
            badBody.setDisplayName(meta.displayName());
            badBody.setDescription(meta.description());
            badBody.setBody(meta.body() + "\n被改写了");
            badBody.setMinRole("member");
            R<Void> refusedBody = service.save(T1, U1, badBody);
            assertThat(refusedBody.getCode()).isEqualTo(R.FAIL);
            assertThat(refusedBody.getMsg()).isEqualTo("内置通用技能随应用升级，正文只读；只能停用或调整「谁能用」");

            AssistantSkill badName = new AssistantSkill();
            badName.setSkillId("brainstorming");
            badName.setDisplayName("改过的名字");
            badName.setDescription(meta.description());
            badName.setBody(meta.body());
            badName.setMinRole("member");
            assertThat(service.save(T1, U1, badName).getCode()).isEqualTo(R.FAIL);

            AssistantSkill badDesc = new AssistantSkill();
            badDesc.setSkillId("brainstorming");
            badDesc.setDisplayName(meta.displayName());
            badDesc.setDescription("改过的说明");
            badDesc.setBody(meta.body());
            badDesc.setMinRole("member");
            assertThat(service.save(T1, U1, badDesc).getCode()).isEqualTo(R.FAIL);
            // 回修后拒绝前会查库内存量行 / 生效视图做基线对照，但绝不写库
            verify(mapper, never()).insert(any(AssistantSkill.class));
            verify(mapper, never()).updateById(any(AssistantSkill.class));

            // 只调 minRole / disabled：内容与内置一致，允许落库
            when(mapper.selectOne(any())).thenReturn(null);
            when(mapper.insert(any(AssistantSkill.class))).thenReturn(1);
            AssistantSkill allowed = new AssistantSkill();
            allowed.setSkillId("brainstorming");
            allowed.setDisplayName(meta.displayName());
            allowed.setDescription(meta.description());
            allowed.setBody(meta.body().replace("\n", "\r\n"));
            allowed.setMinRole("publisher");
            allowed.setDisabled(1);
            R<Void> ok = service.save(T1, U1, allowed);
            assertThat(ok.getCode()).isEqualTo(R.SUCCESS);
        }
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(mapper).insert(cap.capture());
        assertThat(cap.getValue().getSkillId()).isEqualTo("brainstorming");
        assertThat(cap.getValue().getMinRole()).isEqualTo("publisher");
        assertThat(cap.getValue().getDisabled()).isEqualTo(1);
        assertThat(cap.getValue().getBody()).isEqualTo(meta.body().replace("\n", "\r\n"));
    }

    @Test
    void 通用内置技能只调角色_线程类加载器看不见资源时仍允许() {
        // 2026-12-23 活体抓出的回归：fat jar 里请求线程的 TCCL 看不到 BOOT-INF/lib 里的 skills/，
        // 只读校验若按 TCCL 读内置原文会永远判定「改了正文」。这里把 TCCL 换成看不见资源的平台类加载器复现。
        BuiltinSkillCatalog.BuiltinSkillMeta meta = BuiltinSkillCatalog
            .readClasspathSkill(AssistantSkillAdminService.class.getClassLoader(), "brainstorming").orElseThrow();
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminService service = new AssistantSkillAdminService(mapper);
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.insert(any(AssistantSkill.class))).thenReturn(1);
        AssistantSkill allowed = new AssistantSkill();
        allowed.setSkillId("brainstorming");
        allowed.setDisplayName(meta.displayName());
        allowed.setDescription(meta.description());
        allowed.setBody(meta.body());
        allowed.setMinRole("publisher");
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(ClassLoader.getPlatformClassLoader());
            try (MockedStatic<SkillCacheBroadcaster> ignored = Mockito.mockStatic(SkillCacheBroadcaster.class)) {
                R<Void> ok = service.save(T1, U1, allowed);
                assertThat(ok.getCode()).isEqualTo(R.SUCCESS);
            }
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

    @Test
    void 非通用内置技能xlsx_正文与展示名仍允许改写() {
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminService service = new AssistantSkillAdminService(mapper);
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.insert(any(AssistantSkill.class))).thenReturn(1);
        AssistantSkill body = new AssistantSkill();
        body.setSkillId("xlsx");
        body.setDisplayName("我的表格助手");
        body.setDescription("自定义表格说明");
        body.setBody("改写后的 xlsx 正文");
        body.setMinRole("member");
        try (MockedStatic<SkillCacheBroadcaster> ignored = Mockito.mockStatic(SkillCacheBroadcaster.class)) {
            R<Void> result = service.save(T1, U1, body);
            assertThat(result.getCode()).isEqualTo(R.SUCCESS);
        }
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(mapper).insert(cap.capture());
        assertThat(cap.getValue().getBody()).isEqualTo("改写后的 xlsx 正文");
        assertThat(cap.getValue().getDisplayName()).isEqualTo("我的表格助手");
    }

    @Test
    void 库服务_reservedSkillId对16通用技能与旧内置技能返回真() {
        AssistantSkillLibraryService svc = new AssistantSkillLibraryService(
            mock(AssistantSkillMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantSkillLibrarySourceMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantSkillLibraryItemMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantSkillSelfInstallPolicyMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantSkillInstallRequestMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantSkillAuditMapper.class));
        for (String id : BuiltinSkillCatalog.GENERAL_SKILL_IDS) {
            assertThat(svc.reservedSkillId(T1, id)).as("通用技能 %s", id).isTrue();
        }
        assertThat(svc.reservedSkillId(T1, "create-mission")).isTrue();
        assertThat(svc.reservedSkillId(T1, "docx")).isTrue();
        assertThat(svc.reservedSkillId(T1, "not-builtin-xyz")).isFalse();
    }

    @Test
    void 技能清单版本_brainstorming在两端口均取内置版本1点0点0() {
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillUsageService usage = mock(AssistantSkillUsageService.class);
        AssistantSkillAdminController admin = new AssistantSkillAdminController(
            mapper, usage, mock(AssistantSkillAdminService.class),
            mock(AssistantSkillLibraryService.class));
        when(mapper.selectAllForTenant(T1)).thenReturn(List.of());
        when(usage.usageOf(T1)).thenReturn(Map.of());
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T1);
            assets.when(() -> SkillAssets.skillsForCatalog(T1)).thenReturn(List.of(
                new SkillAssets.LoadedSkill("brainstorming", "头脑风暴", "说明", 0, "正文")));
            Map<String, Object> row = admin.list().getData().stream()
                .filter(r -> "brainstorming".equals(r.get("skillId"))).findFirst().orElseThrow();
            assertThat(row).containsKey("version");
            assertThat(row.get("version")).isEqualTo("1.0.0");
        }

        AssistantConfigService configService = mock(AssistantConfigService.class);
        AssistantSkillVisibilityService visibility = mock(AssistantSkillVisibilityService.class);
        when(configService.effective(T1)).thenReturn(new AssistantConfigService.EffectiveConfig(
            false, true, 50, BigDecimal.ZERO, "0", 60000, 20, "0", "", Map.of(), null));
        when(visibility.visible(Mockito.anyString(), Mockito.anyInt(), Mockito.anyInt(),
            Mockito.anyMap())).thenReturn(true);
        AssistantStatusController status = newStatusController(configService, visibility);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(7L);
        loginUser.setTenantId(T1);
        loginUser.setMenuPermission(Set.of());
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser);
            assets.when(SkillAssets::catalogSkills).thenReturn(List.of(
                new SkillAssets.CatalogSkill("brainstorming", "头脑风暴", "说明", 0, "正文",
                    "core", true, "")));
            Map<String, Object> row = status.skillCatalog().getData().stream()
                .filter(r -> "brainstorming".equals(r.get("id"))).findFirst().orElseThrow();
            assertThat(row).containsKey("version");
            assertThat(row.get("version")).isEqualTo("1.0.0");
        }
    }

    @Test
    void 技能清单版本_在线新增且没写版本时两端口均为null且带version键() {
        AssistantSkill online = new AssistantSkill();
        online.setTenantId(T1);
        online.setSkillId("custom-versionless");
        online.setDisplayName("自定义技能");
        online.setDescription("说明");
        online.setBody("正文");
        online.setMinRole("member");
        online.setDisabled(0);
        online.setVersion(null);
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillUsageService usage = mock(AssistantSkillUsageService.class);
        AssistantSkillAdminController admin = new AssistantSkillAdminController(
            mapper, usage, mock(AssistantSkillAdminService.class),
            mock(AssistantSkillLibraryService.class));
        when(mapper.selectAllForTenant(T1)).thenReturn(List.of(online));
        when(usage.usageOf(T1)).thenReturn(Map.of());
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T1);
            assets.when(() -> SkillAssets.skillsForCatalog(T1)).thenReturn(List.of(
                new SkillAssets.LoadedSkill("custom-versionless", "自定义技能", "说明", 0, "正文")));
            Map<String, Object> row = admin.list().getData().stream()
                .filter(r -> "custom-versionless".equals(r.get("skillId"))).findFirst().orElseThrow();
            assertThat(row).containsKey("version");
            assertThat(row.get("version")).isNull();
        }

        AssistantConfigService configService = mock(AssistantConfigService.class);
        AssistantSkillVisibilityService visibility = mock(AssistantSkillVisibilityService.class);
        when(configService.effective(T1)).thenReturn(new AssistantConfigService.EffectiveConfig(
            false, true, 50, BigDecimal.ZERO, "0", 60000, 20, "0", "", Map.of(), null));
        when(visibility.visible(Mockito.anyString(), Mockito.anyInt(), Mockito.anyInt(),
            Mockito.anyMap())).thenReturn(true);
        AssistantStatusController status = newStatusController(configService, visibility);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(7L);
        loginUser.setTenantId(T1);
        loginUser.setMenuPermission(Set.of());
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser);
            assets.when(SkillAssets::catalogSkills).thenReturn(List.of(
                new SkillAssets.CatalogSkill("custom-versionless", "自定义技能", "说明", 0, "正文",
                    "core", true, "")));
            Map<String, Object> row = status.skillCatalog().getData().stream()
                .filter(r -> "custom-versionless".equals(r.get("id"))).findFirst().orElseThrow();
            assertThat(row).containsKey("version");
            assertThat(row.get("version")).isNull();
        }
    }

    @Test
    void 技能清单版本_在线行写了版本时以在线行为准_两端口一致() {
        AssistantSkill online = new AssistantSkill();
        online.setTenantId(T1);
        online.setSkillId("brainstorming");
        online.setDisplayName("头脑风暴");
        online.setDescription("说明");
        online.setBody("正文");
        online.setMinRole("member");
        online.setDisabled(0);
        online.setVersion("2.3.4");
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillUsageService usage = mock(AssistantSkillUsageService.class);
        AssistantSkillAdminController admin = new AssistantSkillAdminController(
            mapper, usage, mock(AssistantSkillAdminService.class),
            mock(AssistantSkillLibraryService.class));
        when(mapper.selectAllForTenant(T1)).thenReturn(List.of(online));
        when(usage.usageOf(T1)).thenReturn(Map.of());
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T1);
            assets.when(() -> SkillAssets.skillsForCatalog(T1)).thenReturn(List.of(
                new SkillAssets.LoadedSkill("brainstorming", "头脑风暴", "说明", 0, "正文")));
            Map<String, Object> row = admin.list().getData().stream()
                .filter(r -> "brainstorming".equals(r.get("skillId"))).findFirst().orElseThrow();
            assertThat(row.get("version")).isEqualTo("2.3.4");
        }

        AssistantConfigService configService = mock(AssistantConfigService.class);
        AssistantSkillVisibilityService visibility = mock(AssistantSkillVisibilityService.class);
        when(configService.effective(T1)).thenReturn(new AssistantConfigService.EffectiveConfig(
            false, true, 50, BigDecimal.ZERO, "0", 60000, 20, "0", "", Map.of(), null));
        when(visibility.visible(Mockito.anyString(), Mockito.anyInt(), Mockito.anyInt(),
            Mockito.anyMap())).thenReturn(true);
        AssistantStatusController status = newStatusController(configService, visibility);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(7L);
        loginUser.setTenantId(T1);
        loginUser.setMenuPermission(Set.of());
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser);
            assets.when(SkillAssets::catalogSkills).thenReturn(List.of(
                catalogSkillWithVersion("brainstorming", "2.3.4")));
            Map<String, Object> row = status.skillCatalog().getData().stream()
                .filter(r -> "brainstorming".equals(r.get("id"))).findFirst().orElseThrow();
            assertThat(row.get("version")).isEqualTo("2.3.4");
        }
    }

    @Test
    void 技能清单版本_停用行也按在线版本与内置版本兜底() {
        AssistantSkill disabled = new AssistantSkill();
        disabled.setTenantId(T1);
        disabled.setSkillId("brainstorming");
        disabled.setDisplayName("头脑风暴");
        disabled.setDescription("说明");
        disabled.setBody("正文");
        disabled.setMinRole("member");
        disabled.setDisabled(1);
        disabled.setVersion("4.5.6");
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillUsageService usage = mock(AssistantSkillUsageService.class);
        AssistantSkillAdminController admin = new AssistantSkillAdminController(
            mapper, usage, mock(AssistantSkillAdminService.class),
            mock(AssistantSkillLibraryService.class));
        when(mapper.selectAllForTenant(T1)).thenReturn(List.of(disabled));
        when(usage.usageOf(T1)).thenReturn(Map.of());
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T1);
            assets.when(() -> SkillAssets.skillsForCatalog(T1)).thenReturn(List.of());
            Map<String, Object> row = admin.list().getData().stream()
                .filter(r -> "brainstorming".equals(r.get("skillId"))).findFirst().orElseThrow();
            assertThat(row.get("version")).isEqualTo("4.5.6");
        }
    }

    @Test
    void 在线版本_数据库行版本进入技能元数据并被技能源视图沿用() throws Exception {
        AssistantSkill row = new AssistantSkill();
        row.setTenantId(T1);
        row.setSkillId("online-versioned");
        row.setDescription("说明");
        row.setBody("正文");
        row.setMinRole("member");
        row.setVersion("3.2.1");
        java.lang.reflect.Method toSkill = com.smartdock.assistant.engine.core.DatabaseSkillRepository.class
            .getDeclaredMethod("toSkill", AssistantSkill.class);
        toSkill.setAccessible(true);
        io.agentscope.core.skill.AgentSkill skill =
            (io.agentscope.core.skill.AgentSkill) toSkill.invoke(null, row);
        assertThat(skill.getMetadata().get("version")).isEqualTo("3.2.1");

        com.smartdock.assistant.engine.core.AssistantSkillSource.invalidateAll();
        try {
            java.lang.reflect.Method prime = com.smartdock.assistant.engine.core.DatabaseSkillRepository.class
                .getDeclaredMethod("primeForTest", String.class, List.class);
            prime.setAccessible(true);
            prime.invoke(null, T1, List.of(skill));
            var view = com.smartdock.assistant.engine.core.AssistantSkillSource.allForCatalog(T1)
                .stream().filter(v -> "online-versioned".equals(v.id())).findFirst().orElseThrow();
            assertThat(noArg(view, "version")).isEqualTo("3.2.1");
        } finally {
            com.smartdock.assistant.engine.core.AssistantSkillSource.invalidateAll();
        }
    }

    @Test
    void 内置通用技能_库内存量旧正文与展示字段一致时只改角色放行() {
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminService service = new AssistantSkillAdminService(mapper);
        AssistantSkill persisted = new AssistantSkill();
        persisted.setId(55L);
        persisted.setTenantId(T1);
        persisted.setSkillId("brainstorming");
        persisted.setDisplayName("旧展示名");
        persisted.setDescription("旧说明");
        persisted.setBody("旧正文");
        persisted.setMinRole("member");
        when(mapper.selectOne(any())).thenReturn(persisted);
        when(mapper.updateById(any(AssistantSkill.class))).thenReturn(1);

        AssistantSkill body = new AssistantSkill();
        body.setSkillId("brainstorming");
        body.setDisplayName("旧展示名");
        body.setDescription("旧说明");
        body.setBody("旧正文");
        body.setMinRole("publisher");
        try (MockedStatic<SkillCacheBroadcaster> ignored = Mockito.mockStatic(SkillCacheBroadcaster.class)) {
            assertThat(service.save(T1, U1, body).getCode()).isEqualTo(R.SUCCESS);
        }
        ArgumentCaptor<AssistantSkill> cap = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(mapper).updateById(cap.capture());
        assertThat(cap.getValue().getMinRole()).isEqualTo("publisher");
    }

    @Test
    void 内置通用技能_外部配置目录覆盖后的生效视图匹配也放行() {
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminService service = new AssistantSkillAdminService(mapper);
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.insert(any(AssistantSkill.class))).thenReturn(1);
        AssistantSkill body = new AssistantSkill();
        body.setSkillId("brainstorming");
        body.setDisplayName("外部名字");
        body.setDescription("外部说明");
        body.setBody("外部覆盖正文");
        body.setMinRole("member");
        try (MockedStatic<SkillCacheBroadcaster> ignored = Mockito.mockStatic(SkillCacheBroadcaster.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            assets.when(() -> SkillAssets.skillsForCatalog(T1)).thenReturn(List.of(
                new SkillAssets.LoadedSkill("brainstorming", "外部名字", "外部说明", 0, "外部覆盖正文")));
            assertThat(service.save(T1, U1, body).getCode()).isEqualTo(R.SUCCESS);
        }
        verify(mapper).insert(any(AssistantSkill.class));
    }

    private static AssistantStatusController newStatusController(
        AssistantConfigService configService, AssistantSkillVisibilityService visibility) {
        return new AssistantStatusController(
            configService, mock(AssistantDailyQuota.class), mock(BillingGate.class),
            mock(ConversationQueryService.class), mock(AssistantUserQuotaService.class),
            mock(AssistantSkillUsageService.class), visibility, mock(AssistantWebSearchQuota.class),
            mock(AiBillingService.class), mock(ConfigService.class), mock(AssistantRunRecorder.class),
            mock(AssistantFollowupService.class), mock(AssistantModelFactory.class),
            mock(AssistantStatusContextService.class), mock(WorkspaceManager.class),
            mock(PlatformAdminResolver.class));
    }

    private static SkillAssets.CatalogSkill catalogSkillWithVersion(String id, String version) {
        try {
            java.lang.reflect.Constructor<?> ctor = SkillAssets.CatalogSkill.class
                .getDeclaredConstructor(String.class, String.class, String.class, int.class,
                    String.class, String.class, boolean.class, String.class, String.class);
            return (SkillAssets.CatalogSkill) ctor.newInstance(id, "名称", "说明", 0, "正文",
                "core", true, "", version);
        } catch (NoSuchMethodException e) {
            // 撤回修复后回到旧 8 参记录：没有 version 组件，按无版本构造让断言自然失败
            return new SkillAssets.CatalogSkill(id, "名称", "说明", 0, "正文", "core", true, "");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object noArg(Object target, String methodName) {
        try {
            java.lang.reflect.Method m = target.getClass().getMethod(methodName);
            return m.invoke(target);
        } catch (NoSuchMethodException e) {
            return null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
