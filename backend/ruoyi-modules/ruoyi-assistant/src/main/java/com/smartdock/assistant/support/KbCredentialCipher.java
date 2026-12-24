package com.smartdock.assistant.support;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.encrypt.core.EncryptContext;
import org.dromara.common.core.constant.Constants;
import org.dromara.common.encrypt.core.EncryptorManager;
import org.dromara.common.encrypt.core.IEncryptor;
import org.dromara.common.encrypt.enumd.AlgorithmType;
import org.dromara.common.encrypt.enumd.EncodeType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 知识库凭据独立加解密（WP2，参照 {@link McpHeaderCipher} 的显式加解密口径）。
 *
 * <p>为什么独立成件：知识库凭据走独立密钥 {@code SMARTDOCK_KB_CREDENTIAL_KEY}
 * （{@code smartdock.encrypt.kb-credential-key}），不与 AI 配置 / MCP 请求头两把旧密钥复用；
 * 不挂 {@code @EncryptField} 以免污染 MyBatis 加解密拦截器。保存显式加密、调用前显式解密，
 * 任何非空明文都重新加密（即使以 {@code ENC_} 开头），读取时非 {@code ENC_} 前缀一律按格式非法拒绝。缺密钥 / 缺加密组件一律 fail-loud，绝不退化成明文落库或把密文当密钥用；
 * 不打印明文密钥。</p>
 */
@Slf4j
@Component
public class KbCredentialCipher {

    /** 与 EncryptKeyStartupRunner.KB_KEY_PROP 同一配置键（本模块不依赖 admin 模块） */
    public static final String KEY_PROP = "smartdock.encrypt.kb-credential-key";
    public static final String ENV_NAME = "SMARTDOCK_KB_CREDENTIAL_KEY";

    private final ObjectProvider<EncryptorManager> encryptorManagerProvider;
    private final Environment environment;

    public KbCredentialCipher(ObjectProvider<EncryptorManager> encryptorManagerProvider,
                              Environment environment) {
        this.encryptorManagerProvider = encryptorManagerProvider;
        this.environment = environment;
    }

    /** 明文 → ENC_ 密文；空直通（调用方已校验必填），非空一律加密（以 ENC_ 开头的明文也不直通） */
    public String encrypt(String plain) {
        if (plain == null || plain.isBlank()) {
            return plain;
        }
        EncryptorManager manager = encryptorManagerProvider.getIfAvailable();
        if (manager == null) {
            throw new ServiceException("加密组件未启用（mybatis-encryptor.enable），无法保存知识库凭据");
        }
        EncryptContext ctx = credentialContext();
        // 不用 manager.encrypt：它对 ENC_ 开头的值直接短路返回，会把明文当密文落库；这里显式调底层加密器
        IEncryptor encryptor = manager.registAndGetEncryptor(ctx);
        return Constants.ENCRYPT_HEADER + encryptor.encrypt(plain, ctx.getEncode());
    }

    /** ENC_ 密文 → 明文；null / 空白原样返回；非 ENC_ 前缀按格式非法拒绝（绝不把明文当密钥用） */
    public String decrypt(String stored) {
        if (stored == null || stored.isBlank()) {
            return stored;
        }
        if (!stored.startsWith("ENC_")) {
            throw new ServiceException("知识库凭据格式非法（缺少 ENC_ 前缀）");
        }
        EncryptorManager manager = encryptorManagerProvider.getIfAvailable();
        if (manager == null) {
            throw new ServiceException("加密组件未启用（mybatis-encryptor.enable），无法读取知识库凭据");
        }
        return manager.decrypt(stored, credentialContext());
    }

    /**
     * 掩码（唯一出接口的凭据形态）：{@code sk-****abcd} 或 {@code ••••1234}；短密钥直接全遮。
     * 绝不返回完整明文。
     */
    public String mask(String plain) {
        if (plain == null || plain.isBlank()) {
            return "";
        }
        String trimmed = plain.trim();
        if (trimmed.length() <= 4) {
            return "••••";
        }
        String tail = trimmed.substring(trimmed.length() - 4);
        if (trimmed.startsWith("sk-") && trimmed.length() > 7) {
            return "sk-****" + tail;
        }
        return "••••" + tail;
    }

    private EncryptContext credentialContext() {
        String key = environment.getProperty(KEY_PROP, "");
        if (key == null || key.isBlank()) {
            // 启动自检已挡（有连接时）；这里是防御性兜底（禁止空密钥加密 / 解密）
            throw new ServiceException("知识库凭据加密密钥未配置（" + ENV_NAME + "）");
        }
        EncryptContext ctx = new EncryptContext();
        ctx.setAlgorithm(AlgorithmType.AES);
        ctx.setPassword(key);
        ctx.setEncode(EncodeType.BASE64);
        return ctx;
    }
}
