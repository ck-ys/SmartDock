package com.smartdock.aibilling;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.smartdock.controller.AiUsageController;
import com.smartdock.controller.TenantWalletController;
import com.smartdock.controller.WalletPaymentOrderController;
import com.smartdock.domain.bo.AiUsageQueryBo;
import com.smartdock.domain.bo.WalletOperationBo;
import com.smartdock.domain.bo.WalletPaymentOrderAddBo;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q4-1 成本可见性 + 商业化 P0 的接口权限与 SQL 口径守卫。
 *
 * <p>单测 mock 掉了 mapper/权限服务，以下口径如果被改回去，单测本身不会发现：
 * 控制器权限串、菜单/角色授权 SQL、voucher_no 列基线/迁移同步。这里用反射与源码文本钉死。</p>
 */
@Tag("local")
class Q4CostBillingGuardTest {

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/ruoyi-modules/ruoyi-ai-billing/src/main"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath() + " 向上没看到 ruoyi-ai-billing/src/main）");
    }

    private static String read(String relative) {
        try {
            return Files.readString(repoRoot().resolve(relative), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读不到 " + relative, e);
        }
    }

    private static SaCheckPermission permissionOf(Class<?> type, String methodName, Class<?>... params)
        throws NoSuchMethodException {
        Method method = type.getMethod(methodName, params);
        SaCheckPermission anno = method.getAnnotation(SaCheckPermission.class);
        assertThat(anno).as(type.getSimpleName() + "#" + methodName + " 必须带 @SaCheckPermission").isNotNull();
        return anno;
    }

    @Test
    void 用量接口分层权限_普通成员只走概览与本人按人汇总_详情仅租户与平台() throws Exception {
        SaCheckPermission overview = permissionOf(AiUsageController.class, "overview", String.class);
        assertThat(overview.value()).containsExactlyInAnyOrder(
            "smartdock:usage:view", "smartdock:usage:tenant", "smartdock:usage:platform");
        assertThat(overview.mode()).isEqualTo(SaMode.OR);

        SaCheckPermission byOperator = permissionOf(AiUsageController.class, "byOperator",
            String.class, Long.class, String.class, String.class);
        assertThat(byOperator.value()).containsExactlyInAnyOrder(
            "smartdock:usage:view", "smartdock:usage:tenant", "smartdock:usage:platform");
        assertThat(byOperator.mode()).isEqualTo(SaMode.OR);

        for (Method m : new Method[]{
            AiUsageController.class.getMethod("list", AiUsageQueryBo.class, PageQuery.class),
            AiUsageController.class.getMethod("summary", String.class),
            AiUsageController.class.getMethod("analysis", String.class, String.class, String.class),
            AiUsageController.class.getMethod("export", jakarta.servlet.http.HttpServletResponse.class, AiUsageQueryBo.class),
            AiUsageController.class.getMethod("exportAnalysis", jakarta.servlet.http.HttpServletResponse.class,
                String.class, String.class, String.class)
        }) {
            SaCheckPermission anno = m.getAnnotation(SaCheckPermission.class);
            assertThat(anno).as("AiUsageController#" + m.getName() + " 必须带权限注解").isNotNull();
            assertThat(anno.value()).containsExactlyInAnyOrder(
                "smartdock:usage:tenant", "smartdock:usage:platform");
            assertThat(anno.mode()).as("详情接口不能用单个权限默认 AND 语义").isEqualTo(SaMode.OR);
            assertThat(anno.value()).doesNotContain("smartdock:ai-config:query");
        }
    }

    @Test
    void 支付订单接口_旧create即时入账已移除_申请确认分开授权() throws Exception {
        SaCheckPermission add = permissionOf(WalletPaymentOrderController.class, "add", WalletPaymentOrderAddBo.class);
        assertThat(add.value()).containsExactly("smartdock:payment-order:add");
        SaCheckPermission confirm = permissionOf(WalletPaymentOrderController.class, "confirm", Long.class);
        assertThat(confirm.value()).containsExactly("smartdock:payment-order:confirm");
        SaCheckPermission list = permissionOf(WalletPaymentOrderController.class, "list",
            PageQuery.class, String.class, Long.class, String.class);
        assertThat(list.value()).containsExactly("smartdock:payment-order:list");
        SaCheckPermission close = permissionOf(WalletPaymentOrderController.class, "close", Long.class);
        assertThat(close.value()).containsExactly("smartdock:payment-order:close");

        assertThat(Arrays.stream(WalletPaymentOrderController.class.getDeclaredMethods())
            .map(Method::getName)).doesNotContain("create");
        // 旧 /create 即时入账映射必须彻底消失（按注解路径检查，不看注释）
        assertThat(Arrays.stream(WalletPaymentOrderController.class.getDeclaredMethods())
            .flatMap(m -> Arrays.stream(m.getAnnotationsByType(
                org.springframework.web.bind.annotation.PostMapping.class)))
            .flatMap(p -> Arrays.stream(p.value()))
            .noneMatch(path -> "/create".equals(path) || path.endsWith("/create"))).isTrue();
        String controllerSrc = read("backend/ruoyi-modules/ruoyi-ai-billing/src/main/java/com/smartdock/controller/"
            + "WalletPaymentOrderController.java");
        // 旧控制器直接从 Controller 调 manualRecharge 入账的路径必须消失
        assertThat(controllerSrc).doesNotContain("manualRecharge");
        assertThat(controllerSrc).contains("orderService.add(bo)");
        assertThat(controllerSrc).contains("orderService.confirm(orderId)");
    }

    @Test
    void 直接充值入口仍要求原权限串_但服务层另加平台管理员守卫() throws Exception {
        SaCheckPermission recharge = permissionOf(TenantWalletController.class, "manualRecharge",
            Long.class, WalletOperationBo.class);
        assertThat(recharge.value()).containsExactly("smartdock:wallet:recharge");
        SaCheckPermission initMain = permissionOf(TenantWalletController.class, "initMain", String.class);
        assertThat(initMain.value()).containsExactly("smartdock:wallet:recharge");
        String controllerSrc = read("backend/ruoyi-modules/ruoyi-ai-billing/src/main/java/com/smartdock/controller/"
            + "TenantWalletController.java");
        assertThat(controllerSrc).contains("requirePlatformAdmin();");
        assertThat(controllerSrc).contains("permissionService.isPlatformAdmin(userId)");
    }

    @Test
    void 钱包写接口权限枚举与三接口平台管理员门卫() throws Exception {
        java.util.Map<String, String> expected = new java.util.HashMap<>();
        expected.put("list", "smartdock:wallet:list");
        expected.put("summary", "smartdock:wallet:list");
        expected.put("getInfo", "smartdock:wallet:query");
        expected.put("initMain", "smartdock:wallet:recharge");
        expected.put("manualRecharge", "smartdock:wallet:recharge");
        expected.put("manualDeduct", "smartdock:wallet:deduct");
        expected.put("updateThreshold", "smartdock:wallet:status");
        expected.put("updateStatus", "smartdock:wallet:status");
        expected.put("updateClosedBillingCallCap", "smartdock:wallet:status");
        expected.put("getClosedBillingCallCap", "smartdock:wallet:status");
        java.util.Map<String, String> actual = new java.util.HashMap<>();
        for (Method method : TenantWalletController.class.getDeclaredMethods()) {
            SaCheckPermission anno = method.getAnnotation(SaCheckPermission.class);
            if (anno == null) {
                continue;
            }
            assertThat(anno.value()).as("TenantWalletController#" + method.getName() + " 单权限串")
                .hasSize(1);
            actual.put(method.getName(), anno.value()[0]);
        }
        assertThat(actual).containsExactlyInAnyOrderEntriesOf(expected);

        String controllerSrc = read("backend/ruoyi-modules/ruoyi-ai-billing/src/main/java/com/smartdock/controller/"
            + "TenantWalletController.java");
        int guardCalls = controllerSrc.split("requirePlatformAdmin\\(\\);", -1).length - 1;
        assertThat(guardCalls)
            .as("initMain/manualRecharge/manualDeduct/updateThreshold/updateStatus 及计费关闭日调用上限读写入口都要门禁")
            .isEqualTo(7);
    }

    @Test
    void voucher_no_列基线建表与可重复迁移同步登记() {
        String schema = read("backend/script/sql/baseline/01_schema.sql");
        int tableStart = schema.indexOf("CREATE TABLE public.wallet_payment_order");
        int tableEnd = schema.indexOf(");", tableStart);
        assertThat(tableStart).isGreaterThan(0);
        String table = schema.substring(tableStart, tableEnd);
        assertThat(table).contains("voucher_no character varying(64)");

        String migration = read("backend/script/sql/migration/20261216_q4_cost_billing_p0.sql");
        assertThat(migration).contains("ADD COLUMN IF NOT EXISTS voucher_no character varying(64)");
        assertThat(migration).contains("COMMENT ON COLUMN public.wallet_payment_order.voucher_no");
    }

    @Test
    void 成本可见性与商业化P0_菜单权限行基线与迁移同步() {
        String baseline = read("backend/script/sql/baseline/02_reference.sql");
        String migration = read("backend/script/sql/migration/20261216_q4_cost_billing_p0.sql");
        for (String sql : new String[]{baseline, migration}) {
            assertThat(sql).contains("smartdock:usage:view");
            assertThat(sql).contains("smartdock:usage:tenant");
            assertThat(sql).contains("smartdock:usage:platform");
            assertThat(sql).contains("smartdock:payment-order:add");
            assertThat(sql).contains("smartdock:payment-order:confirm");
            assertThat(sql).contains("12076");
            assertThat(sql).contains("12077");
            assertThat(sql).contains("12078");
            assertThat(sql).contains("12079");
            assertThat(sql).contains("12080");
        }
        assertThat(baseline).contains("SET menu_name = '用量与成本'");
        assertThat(migration).contains("SET menu_name = '用量与成本'");
    }

    @Test
    void 角色授权_租户管理员收回9097与11941_新权限只授给正确角色() {
        String grants = read("backend/script/sql/baseline/04_role_menu.sql");
        String migration = read("backend/script/sql/migration/20261216_q4_cost_billing_p0.sql");
        for (String sql : new String[]{grants, migration}) {
            assertThat(sql).doesNotContain("FROM (VALUES (6), (9067), (9068), (11940), (11941), (9097), (9105))");
            assertThat(sql).contains("rm.menu_id IN (9097, 11941)");
            assertThat(sql).contains("r.role_id <> 1");
            assertThat(sql).contains("r.role_key <> 'platform_admin'");
            // 历史迁移授权文本（2026-12-16）：2026-12-26 菜单重排已删除 12071/12072，
            // 最终菜单态由 SysMenuStructureTest 钉住；这里只保证旧迁移回放仍自洽。
            assertThat(sql).contains("(9066), (12076), (12071), (6), (1)");
            // 本租户查看与充值申请给租户管理员/owner/平台 + admin
            assertThat(sql).contains("(12077), (12079), (9096), (12072)");
            // 跨租户查看与确认入账只给超管 / platform_admin
            assertThat(sql).contains("(12078), (12080)");
            assertThat(sql).contains("'platform_admin'");
        }
        // 基线 role 6 的初始授权块不再含 9097/11941
        assertThat(grants).contains("FROM (VALUES (6), (9067), (9068), (11940), (9105)) AS m(menu_id)");
    }

    @Test
    void 用量分析Mapper_缺价格与空operator桶SQL口径在源码里() {
        String mapper = read("backend/ruoyi-modules/ruoyi-ai-billing/src/main/java/com/smartdock/mapper/"
            + "AiUsageAnalysisMapper.java");
        assertThat(mapper).contains("\"priceMissing\":true");
        assertThat(mapper).contains("today_unknown_count");
        assertThat(mapper).contains("month_unknown_count");
        assertThat(mapper).contains("unknown_count");
        assertThat(mapper).contains("GROUP BY u.operator_id, s.nick_name");
        assertThat(mapper).contains("NULLS LAST");
        assertThat(mapper).contains("系统/未归属");
        // 不允许把空 operator 桶过滤掉
        assertThat(mapper).doesNotContain("WHERE u.operator_id IS NOT NULL");
    }
}
