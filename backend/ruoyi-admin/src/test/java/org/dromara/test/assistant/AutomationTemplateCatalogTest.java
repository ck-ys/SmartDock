package org.dromara.test.assistant;

import com.smartdock.assistant.domain.vo.AutomationTemplateVo;
import com.smartdock.assistant.service.AutomationSchedule;
import com.smartdock.assistant.service.AutomationTemplateCatalog;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Q5（2026-12-27 对齐 ZCode）：定时任务模板换成平台通用四项，不再依赖任务 demo。
 *
 * <p>钉住：四条的 key / 标题与前端 {@code agent/automation/templates.ts} 逐字一致、顺序一致；
 * 每条都能过日程校验（预填到新建页不会 400）；全部可用、无标灰原因、不挂任何业务模块；
 * 文案里不再出现「任务」 demo 的话。</p>
 */
@Tag("local")
class AutomationTemplateCatalogTest {

    @Test
    void 四个模板契约与前端一致() {
        List<AutomationTemplateVo> all = AutomationTemplateCatalog.list();

        assertEquals(List.of("weekly", "digest", "docsync", "review"),
            all.stream().map(AutomationTemplateVo::getKey).toList());
        assertEquals(List.of("写周报", "每日工作摘要", "文档同步", "每周回顾"),
            all.stream().map(AutomationTemplateVo::getTitle).toList());
        for (AutomationTemplateVo t : all) {
            assertTrue(t.isAvailable(), "模板不依赖业务模块，任何租户都可用: " + t.getKey());
            assertEquals("", t.getDisabledReason(), "可用模板不给原因: " + t.getKey());
            assertEquals(List.of(), t.getRequiredModules(), "不挂任何业务模块: " + t.getKey());
            assertTrue(!t.getPrompt().isBlank() && !t.getDesc().isBlank(), "文案齐全: " + t.getKey());
        }
    }

    @Test
    void 模板日程都能过校验_预填不会400() {
        for (AutomationTemplateCatalog.Template t : AutomationTemplateCatalog.all()) {
            AutomationSchedule.validate(t.scheduleType(), t.scheduleTime(),
                t.weekdays().isEmpty() ? null : t.weekdays().stream().map(String::valueOf)
                    .reduce((x, y) -> x + "," + y).orElse(null));
        }
    }

    @Test
    void 模板文案不再说任务demo的话() {
        for (AutomationTemplateVo t : AutomationTemplateCatalog.list()) {
            assertTrue(!t.getTitle().contains("任务") && !t.getDesc().contains("任务")
                    && !t.getPrompt().contains("任务"),
                "平台通用模板不该再提任务 demo: " + t.getKey() + " → " + t.getTitle());
            assertTrue(!t.getPrompt().contains("同步到") && !t.getPrompt().contains("发给"),
                "prompt 只承诺自动化真实具备的能力: " + t.getKey());
        }
    }
}
