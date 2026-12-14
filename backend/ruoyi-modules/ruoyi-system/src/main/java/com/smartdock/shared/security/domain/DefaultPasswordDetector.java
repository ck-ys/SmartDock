package com.smartdock.shared.security.domain;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 认出「还在用仓里出厂默认密码」的账号（B5 §2.5）。
 *
 * <p>只比对 BCrypt 哈希，不存也不比明文。四个演示账号共用同一个出厂哈希（在
 * {@code 05_demo_data.optional.sql} 里）；老库升级不删账号、也不自动停用，
 * 只在登录后软提示改密，改过密码哈希就变了、提示自然消失。</p>
 *
 * <p>哈希比较用常量时间——虽然哈希本身不是口令，但保持与令牌比较同一姿势，避免把
 * 「比对耗时」变成可观察的旁路。</p>
 *
 * @author smartdock
 */
@Component
public class DefaultPasswordDetector {

    /**
     * 出厂演示账号的 BCrypt 哈希（admin / user001~user003 共用）。
     * 只存哈希：改演示账号口令时要同步改这里，{@code DefaultPasswordDetectorTest} 会钉住两边一致。
     */
    public static final String FACTORY_PASSWORD_HASH =
        "$2a$10$8lSEujW0TtEQN4FwxZc6t.pq9D6bjHCQW/2lQrnUyHjIVny6kzS0O";

    /**
     * 这个库里的密码哈希是不是出厂默认值。
     *
     * @param storedPasswordHash sys_user.password 列的值；空 / null 一律 false
     */
    public boolean isDefault(String storedPasswordHash) {
        if (storedPasswordHash == null || storedPasswordHash.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
            FACTORY_PASSWORD_HASH.getBytes(StandardCharsets.UTF_8),
            storedPasswordHash.getBytes(StandardCharsets.UTF_8));
    }
}
