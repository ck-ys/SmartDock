package com.smartdock.shared.invite.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 邀请模块自有调度开关：@Scheduled 清理任务不隐性依赖宿主模块点亮 @EnableScheduling，
 * 模块独立部署时也能照常跑（Spring 对重复 @EnableScheduling 幂等，先例 ProfileSchedulingConfig）。
 *
 * @author smartdock
 */
@Configuration
@EnableScheduling
public class InviteSchedulingConfig {
}
