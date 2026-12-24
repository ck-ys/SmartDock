package com.smartdock.assistant.support;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.encrypt.core.EncryptorManager;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 知识库凭据独立加密件单测（WP2）：AES 往返、ENC_ 幂等、缺密钥 / 缺加密组件 fail-loud、
 * 掩码只露尾 4 位且不含完整明文。
 */
@Tag("local")
class KbCredentialCipherTest {

    private static final String KEY = "kbcredentialkey0123456789abcdef0";
    private static final String PLAIN = "sk-verysecret-token-abcd1234";

    private static KbCredentialCipher cipherWithManager(String key) {
        DefaultListableBeanFactory bf = new DefaultListableBeanFactory();
        bf.registerSingleton("encryptorManager", new EncryptorManager("com.no.such.pkg"));
        MockEnvironment env = new MockEnvironment();
        if (key != null) {
            env.setProperty("smartdock.encrypt.kb-credential-key", key);
        }
        return new KbCredentialCipher(bf.getBeanProvider(EncryptorManager.class), env);
    }

    private static KbCredentialCipher cipherWithoutManager(String key) {
        DefaultListableBeanFactory bf = new DefaultListableBeanFactory();
        MockEnvironment env = new MockEnvironment();
        if (key != null) {
            env.setProperty("smartdock.encrypt.kb-credential-key", key);
        }
        return new KbCredentialCipher(bf.getBeanProvider(EncryptorManager.class), env);
    }

    @Test
    void encryptThenDecryptRoundtripAndIdempotent() {
        KbCredentialCipher c = cipherWithManager(KEY);
        String enc = c.encrypt(PLAIN);
        assertThat(enc).startsWith("ENC_").isNotEqualTo(PLAIN);
        String encAgain = c.encrypt(enc);
        assertThat(encAgain).startsWith("ENC_");
        assertThat(c.decrypt(encAgain)).as("以 ENC_ 开头的明文密钥也必须重新加密，不能原样落库").isEqualTo(enc);
        assertThat(c.decrypt(enc)).isEqualTo(PLAIN);
        assertThat(c.decrypt(null)).isNull();
    }

    @Test
    void maskHidesSecretAndOnlyKeepsTail() {
        KbCredentialCipher c = cipherWithManager(KEY);
        String mask = c.mask(PLAIN);
        assertThat(mask).isEqualTo("sk-****1234");
        assertThat(mask).doesNotContain(PLAIN).doesNotContain("verysecret");
        assertThat(c.mask("abcdef")).isEqualTo("••••cdef");
        assertThat(c.mask("abcd")).isEqualTo("••••");
        assertThat(c.mask("")).isEmpty();
        assertThat(c.mask(null)).isEmpty();
    }

    @Test
    void failLoudWhenKeyMissing() {
        KbCredentialCipher c = cipherWithManager(null);
        assertThatThrownBy(() -> c.encrypt(PLAIN))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("SMARTDOCK_KB_CREDENTIAL_KEY");
        assertThatThrownBy(() -> c.decrypt("ENC_abc"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("SMARTDOCK_KB_CREDENTIAL_KEY");
    }

    @Test
    void failLoudWhenEncryptorMissing() {
        KbCredentialCipher c = cipherWithoutManager(KEY);
        assertThatThrownBy(() -> c.encrypt(PLAIN))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("加密组件未启用");
        assertThatThrownBy(() -> c.decrypt("ENC_abc"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("无法读取知识库凭据");
    }

    @Test
    void decryptRejectsNonEncLegacyPlaintextInsteadOfPassingThrough() {
        KbCredentialCipher c = cipherWithManager(KEY);
        assertThatThrownBy(() -> c.decrypt("sk-plaintext-in-db"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("格式非法");
    }

    @Test
    void blankEncryptPassesThrough() {
        KbCredentialCipher c = cipherWithManager(KEY);
        assertThat(c.encrypt(null)).isNull();
        assertThat(c.encrypt("")).isEmpty();
        assertThat(c.encrypt("   ")).isEqualTo("   ");
    }
}
