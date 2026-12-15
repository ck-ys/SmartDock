package com.smartdock.market;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ExtensionMarketTransactionTest（平台转向 B6）：「安装行 + 处理器副作用同事务」的钉子。
 *
 * <p>为什么用注解断言而不用真库：安装 / 启停 / 更新 / 卸载都是「改安装行 + 调处理器改
 * 租户数据」两步，同事务意味着处理器抛异常时安装行一起回滚——不连库能钉住的、也是最易
 * 被无声退化（有人手滑删注解或改成默认回滚）的，就是这四把「完整回滚」锁。本测试在
 * 注解缺失或 rollbackFor 没写全时红（受检异常会提交半条数据，是仓里写码红线第 1 条）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionMarketTransactionTest {

    private static final List<String> WRITE_METHODS = List.of("install", "toggle", "update", "uninstall");

    @Test
    void 安装启停更新卸载四个写动作必须标完整事务回滚() throws Exception {
        Class<?> service = Class.forName("com.smartdock.market.service.ExtensionMarketService");
        for (String name : WRITE_METHODS) {
            Method method = findMethod(service, name);
            assertNotNull(method, "找不到方法 " + name);
            Transactional tx = method.getAnnotation(Transactional.class);
            assertNotNull(tx, "install/toggle/update/uninstall 都要标 @Transactional（缺了就是 "
                + name + " 的安装行与副作用两步不在同一事务）：" + name);
            assertTrue(tx.rollbackFor().length > 0 && containsExceptionClass(tx.rollbackFor()),
                name + " 的 @Transactional 必须写 rollbackFor = Exception.class（受检异常默认不回滚，"
                    + "处理器抛受检异常会提交半条数据）");
        }
    }

    @Test
    void 来源新增与删除也是写动作_必须标完整事务回滚() throws Exception {
        Class<?> service = Class.forName("com.smartdock.market.service.ExtensionMarketService");
        for (String name : List.of("addSource", "deleteSource", "seedOfficialSource")) {
            Method method = findMethod(service, name);
            assertNotNull(method, "找不到方法 " + name);
            Transactional tx = method.getAnnotation(Transactional.class);
            assertNotNull(tx, name + " 也是多步写（来源行 + 条目行），要标 @Transactional");
            assertTrue(containsExceptionClass(tx.rollbackFor()), name + " 必须写 rollbackFor = Exception.class");
        }
    }

    private static boolean containsExceptionClass(Class<?>[] rollbackFor) {
        for (Class<?> c : rollbackFor) {
            if (Exception.class.equals(c)) {
                return true;
            }
        }
        return false;
    }

    private static Method findMethod(Class<?> type, String name) {
        for (Method m : type.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                return m;
            }
        }
        return null;
    }
}
