package com.smartdock.shared.demo.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 演示模式自有调度开关（照 InviteSchedulingConfig 先例，不依赖宿主模块是否点亮 @EnableScheduling）。
 *
 * @author smartdock
 */
@Configuration
@EnableScheduling
public class DemoSchedulingConfig {
}
