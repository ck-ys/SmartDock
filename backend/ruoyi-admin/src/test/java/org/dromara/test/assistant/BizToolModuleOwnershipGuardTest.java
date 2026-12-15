package org.dromara.test.assistant;

import com.smartdock.assistant.spi.BizToolProvider;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 平台转向 B2（2026-12-14）：业务工具提供者的模块归属守卫。
 *
 * <p>规则：classpath 上每个 {@link BizToolProvider} 实现类都必须显式 override
 * {@code moduleKey()}，且返回值是空串（核心）或五个业务模块 key 之一。漏标/拼错会让
 * 模块闸失效——工具在模块关闭后照常注册，所以这里零容忍。</p>
 *
 * <p>扫描面＝生产类路径（test-classes 里的测试替身不算；它们不是要上线的 provider）。</p>
 */
@Tag("local")
class BizToolModuleOwnershipGuardTest {

    /** 合法归属值：核心（空串）＋五个模块 key；core 是哨兵，provider 不写 core。 */
    private static final Set<String> ALLOWED = Set.of(
        "", ModuleKeys.PROFILE, ModuleKeys.BILLING, ModuleKeys.RISK,
        ModuleKeys.MISSION, ModuleKeys.FILE_SECURITY);

    @Test
    void 每个业务工具提供者都必须声明模块归属且值域合法() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner =
            new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(BizToolProvider.class));

        Map<String, String> offenders = new LinkedHashMap<>();
        int inspected = 0;
        for (BeanDefinition bd : scanner.findCandidateComponents("com.smartdock")) {
            String desc = bd.getResourceDescription();
            if (desc != null && desc.contains("test-classes")) {
                continue;
            }
            String className = bd.getBeanClassName();
            assertNotNull(className, "BeanDefinition 缺类名");
            Class<?> clazz = Class.forName(className, false,
                BizToolModuleOwnershipGuardTest.class.getClassLoader());
            Method declared;
            try {
                declared = clazz.getDeclaredMethod("moduleKey");
            } catch (NoSuchMethodException e) {
                offenders.put(className, "未显式 override moduleKey()（走 default 空串=核心，模块闸失效）");
                continue;
            }
            if (declared.getParameterCount() != 0) {
                offenders.put(className, "moduleKey() 不允许带参数");
                continue;
            }
            String key = instantiate(clazz).moduleKey();
            inspected++;
            if (key == null || !ALLOWED.contains(key)) {
                offenders.put(className, "moduleKey() 返回非法值：" + key);
            }
        }
        assertTrue(inspected > 0, "类路径上没有扫到任何 BizToolProvider 实现，守卫扫描面失效");
        assertEquals(Map.of(), offenders, "业务工具提供者的模块归属不合法：" + offenders);
    }

    /** 构造器参数一律传 null：moduleKey() 只读字符串，生产 provider 构造器不校验入参。 */
    private static BizToolProvider instantiate(Class<?> clazz) throws Exception {
        Constructor<?>[] constructors = clazz.getDeclaredConstructors();
        assertTrue(constructors.length > 0, clazz.getName() + " 没有构造器");
        Constructor<?> ctor = constructors[0];
        ctor.setAccessible(true);
        Object[] args = new Object[ctor.getParameterCount()];
        BizToolProvider provider = (BizToolProvider) ctor.newInstance(args);
        assertNotNull(provider, clazz.getName() + " 实例化失败");
        return provider;
    }
}
