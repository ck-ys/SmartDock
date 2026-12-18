package org.dromara.test.assistant;

import com.smartdock.assistant.domain.vo.AutomationTemplateVo;
import com.smartdock.assistant.service.AutomationTemplateCatalog;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 平台转向 Q6-1（2026-12-15）：定时任务模板列表的模块可用性。
 *
 * <p>钉住：4 个模板都依赖任务模块（任务硬依赖画像）；默认五模块全关 → 0/4 可运行、4/4 标灰且写明依赖；
 * 开任务 + 画像 → 4/4 可运行；只开画像未开任务时原因只提任务，不误导成「含画像」。</p>
 */
@Tag("local")
class AutomationTemplateCatalogTest {

    private static final Set<String> ALL_CLOSED = Set.of(
        "profile", "billing", "risk", "mission", "file_security");
    private static final Set<String> PROFILE_MISSION_OPEN = Set.of(
        "billing", "risk", "file_security");

    @Test
    void 四个模板契约与前端一致() {
        List<AutomationTemplateVo> all = AutomationTemplateCatalog.list(Set.of());

        assertEquals(List.of("weekly", "overdue", "digest", "docsync"),
            all.stream().map(AutomationTemplateVo::getKey).toList());
        assertEquals(List.of("写周报", "查逾期", "每日摘要", "文档同步"),
            all.stream().map(AutomationTemplateVo::getTitle).toList());
        for (AutomationTemplateVo t : all) {
            assertEquals(List.of("mission"), t.getRequiredModules(), "四个模板都查任务: " + t.getKey());
            assertTrue(t.isAvailable(), "模块全开时模板可运行: " + t.getKey());
            assertEquals("", t.getDisabledReason(), "可运行模板不给原因: " + t.getKey());
        }
    }

    @Test
    void 默认全关_模板零可运行四项标灰且写明依赖() {
        List<AutomationTemplateVo> all = AutomationTemplateCatalog.list(ALL_CLOSED);

        assertEquals(4, all.size());
        assertEquals(0, all.stream().filter(AutomationTemplateVo::isAvailable).count(),
            "默认全关：0/4 可运行");
        assertEquals(4, all.stream().filter(t -> !t.isAvailable()).count(),
            "默认全关：4/4 标灰");
        for (AutomationTemplateVo t : all) {
            assertTrue(t.getDisabledReason().contains("任务"), "要写明依赖任务: " + t.getKey());
            assertTrue(t.getDisabledReason().contains("画像"),
                "任务硬依赖画像，两者都关时要说含画像: " + t.getKey());
        }
    }

    @Test
    void 开任务与画像后_四个模板全部可运行() {
        List<AutomationTemplateVo> all = AutomationTemplateCatalog.list(PROFILE_MISSION_OPEN);

        assertEquals(4, all.size());
        assertEquals(4, all.stream().filter(AutomationTemplateVo::isAvailable).count(),
            "开启任务 + 画像后 4/4 可运行");
        assertTrue(all.stream().allMatch(t -> t.getDisabledReason().isEmpty()));
    }

    @Test
    void 只开画像未开任务_原因只提任务() {
        List<AutomationTemplateVo> all = AutomationTemplateCatalog.list(
            Set.of("billing", "risk", "mission", "file_security"));

        assertTrue(all.stream().noneMatch(AutomationTemplateVo::isAvailable));
        for (AutomationTemplateVo t : all) {
            assertEquals("需开启任务模块", t.getDisabledReason(),
                "画像已经开着时不应再说含画像: " + t.getKey());
        }
    }
}
