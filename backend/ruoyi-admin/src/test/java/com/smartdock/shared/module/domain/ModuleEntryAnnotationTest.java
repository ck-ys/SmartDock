package com.smartdock.shared.module.domain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Arrays;
import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ModuleEntry} 只是标记：守卫测试（B1 的 ModuleEntryGuardTest）靠反射在运行时读它，
 * 所以「只能标在方法上」「运行时还在」这两条不能变。
 *
 * @author smartdock
 */
@Tag("local")
class ModuleEntryAnnotationTest {

    @SuppressWarnings("unused")
    static class Sample {

        @ModuleEntry(ModuleKeys.PROFILE)
        void page() {
        }

        void plain() {
        }
    }

    @Test
    void 只能标在方法上_编译后还在() throws NoSuchMethodException {
        assertEquals(EnumSet.of(ElementType.METHOD), EnumSet.copyOf(Arrays.asList(ModuleEntry.class.getAnnotation(Target.class).value())));
        assertEquals(RetentionPolicy.RUNTIME, ModuleEntry.class.getAnnotation(Retention.class).value());
        assertTrue(ModuleEntry.class.isAnnotation());
    }

    @Test
    void 标了的读得到模块key_没标的是空() throws NoSuchMethodException {
        assertEquals(ModuleKeys.PROFILE, Sample.class.getDeclaredMethod("page").getAnnotation(ModuleEntry.class).value());
        assertNull(Sample.class.getDeclaredMethod("plain").getAnnotation(ModuleEntry.class));
    }
}
