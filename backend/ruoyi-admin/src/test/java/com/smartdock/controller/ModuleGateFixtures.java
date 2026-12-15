package com.smartdock.controller;

import com.smartdock.shared.module.web.ModuleEndpoint;
import org.dromara.common.core.domain.R;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * 业务模块闸单测用的接口样本。
 *
 * <p>放在 {@code com.smartdock.controller} 包里，是为了复现「层优先的老包按包猜不出归属」这条规则。
 * <b>故意不加 {@code @RestController} / {@code @Component}</b>：{@code @SpringBootTest} 按 {@code com.smartdock} 扫组件时
 * 测试树也在扫描范围里，加了 stereotype 注解它就会被当成真接口注册进应用，启动自检随之失败。</p>
 *
 * @author smartdock
 */
public final class ModuleGateFixtures {

    private ModuleGateFixtures() {
    }

    /** 一个归属注解都没标：在必须显式标注的包里，它应当被判为「没标明属于哪个模块」 */
    @RequestMapping("/fixture/unannotated")
    public static class Unannotated {

        @RequestMapping
        @ResponseBody
        public R<Void> handle() {
            return R.ok();
        }
    }

    /** 类上标了计费；其中一个方法单独标成核心（和 FileReviewController 的收件箱接口同一个写法） */
    @ModuleEndpoint("billing")
    @RequestMapping("/fixture/billing")
    public static class Billing {

        @RequestMapping
        @ResponseBody
        public R<Void> handle() {
            return R.ok();
        }

        @ModuleEndpoint("core")
        @RequestMapping("/core")
        @ResponseBody
        public R<Void> coreOnly() {
            return R.ok();
        }
    }

    /** 标了不在值域里的 key：启动自检要点名报出来 */
    @ModuleEndpoint("nope")
    @RequestMapping("/fixture/bad-key")
    public static class BadKey {

        @RequestMapping
        @ResponseBody
        public R<Void> handle() {
            return R.ok();
        }
    }
}
