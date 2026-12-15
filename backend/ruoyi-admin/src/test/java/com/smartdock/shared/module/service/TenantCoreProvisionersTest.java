package com.smartdock.shared.module.service;

import com.smartdock.shared.module.domain.TenantCoreProvisioner;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 建租户时的核心初始化：顺序固定、显式传租户、一个失败整个建租户回滚。
 *
 * <p>实现类用匿名类 / 静态内部类顶替，只记「谁、给哪个租户跑过」。</p>
 *
 * @author smartdock
 */
@Tag("local")
class TenantCoreProvisionersTest {

    @SuppressWarnings("unchecked")
    private final ObjectProvider<TenantCoreProvisioner> provider = mock(ObjectProvider.class);
    private final TenantCoreProvisioners runners = new TenantCoreProvisioners(provider);

    @Test
    void 按order从小到大跑_同序按类名_显式传租户() {
        List<String> trail = new ArrayList<>();
        TenantCoreProvisioner fileReview = recorder("fileReview", 300, trail);
        TenantCoreProvisioner modules = recorder("modules", 0, trail);
        when(provider.orderedStream()).thenAnswer(inv -> Stream.of(fileReview, new BLate(trail), new ALate(trail), modules));

        runners.runAll("979777");

        assertEquals(List.of("modules:979777", "ALate:979777", "BLate:979777", "fileReview:979777"), trail);
    }

    @Test
    void 一个实现类都没有_什么都不做也不报错() {
        when(provider.orderedStream()).thenReturn(Stream.of());

        assertDoesNotThrow(() -> runners.runAll("979778"));
    }

    @Test
    void 中途有实现类抛异常_原样往外传_让建租户整体回滚_后面的不再跑() {
        List<String> trail = new ArrayList<>();
        TenantCoreProvisioner modules = recorder("modules", 0, trail);
        TenantCoreProvisioner boom = new TenantCoreProvisioner() {
            @Override
            public int order() {
                return 100;
            }

            @Override
            public void provision(String tenantId) {
                throw new IllegalStateException("默认配置缺失");
            }
        };
        TenantCoreProvisioner fileReview = recorder("fileReview", 300, trail);
        when(provider.orderedStream()).thenAnswer(inv -> Stream.of(fileReview, boom, modules));

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> runners.runAll("979779"));

        assertEquals("默认配置缺失", ex.getMessage(), "不包一层、不吞掉：调用方（建租户事务）靠它回滚");
        assertEquals(List.of("modules:979779"), trail, "抛异常之后的实现类不再跑");
    }

    private static TenantCoreProvisioner recorder(String name, int order, List<String> trail) {
        return new TenantCoreProvisioner() {
            @Override
            public int order() {
                return order;
            }

            @Override
            public void provision(String tenantId) {
                trail.add(name + ":" + tenantId);
            }
        };
    }

    /** 同序的两个实现类：按类名排，ALate 在 BLate 前 */
    static final class ALate implements TenantCoreProvisioner {

        private final List<String> trail;

        ALate(List<String> trail) {
            this.trail = trail;
        }

        @Override
        public int order() {
            return 100;
        }

        @Override
        public void provision(String tenantId) {
            trail.add("ALate:" + tenantId);
        }
    }

    static final class BLate implements TenantCoreProvisioner {

        private final List<String> trail;

        BLate(List<String> trail) {
            this.trail = trail;
        }

        @Override
        public int order() {
            return 100;
        }

        @Override
        public void provision(String tenantId) {
            trail.add("BLate:" + tenantId);
        }
    }
}
