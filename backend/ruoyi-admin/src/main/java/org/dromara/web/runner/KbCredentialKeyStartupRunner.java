package org.dromara.web.runner;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 知识库凭据密钥启动自检（二期之二 WP2）。
 *
 * <p>口径：{@code kb_connection} 存在已启用连接时，知识库凭据密钥
 * {@code smartdock.encrypt.kb-credential-key}（环境变量 {@code SMARTDOCK_KB_CREDENTIAL_KEY}）
 * 必须已配置，否则拒绝启动；没有任何启用连接时缺密钥只告警不阻断（首次配置可由管理员保存连接时
 * 再补密钥，但保存时缺密钥会 fail-loud）；表不存在（SQLState 42P01）按「无连接」处理并告警；
 * 其它查询失败 fail-closed（无法确认是否存在启用连接时拒绝启动，避免带坏钥匙跑起来）。
 * 本类不打印密钥内容。</p>
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class KbCredentialKeyStartupRunner implements ApplicationRunner {

    private static final String COUNT_ENABLED_SQL =
        "SELECT COUNT(*) FROM kb_connection WHERE enabled = '1'";

    private final Environment environment;
    private final DataSource dataSource;

    public KbCredentialKeyStartupRunner(Environment environment, DataSource dataSource) {
        this.environment = environment;
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean hasEnabled = hasEnabledConnection();
        String key = environment.getProperty(EncryptKeyStartupRunner.KB_KEY_PROP, "");
        enforce(hasEnabled, key);
    }

    /**
     * 纯函数口径（单测直接调用）：有启用连接且密钥缺失 → 抛错；其余放行。
     */
    public static void enforce(boolean hasEnabledConnection, String kbKey) {
        boolean keyMissing = kbKey == null || kbKey.isBlank();
        if (hasEnabledConnection && keyMissing) {
            throw new IllegalStateException(
                "[密钥自检] 检测到已启用的知识库连接，但缺少知识库凭据加密密钥：环境变量 "
                    + "SMARTDOCK_KB_CREDENTIAL_KEY 或配置项 "
                    + EncryptKeyStartupRunner.KB_KEY_PROP
                    + " 为空。请在外部配置或环境变量中配置后重启（不打印密钥内容）。");
        }
        if (hasEnabledConnection) {
            log.info("[密钥自检] 已启用知识库连接，知识库凭据密钥已配置（不打印密钥内容）");
        } else if (keyMissing) {
            log.warn("[密钥自检] 未检测到已启用的知识库连接，且知识库凭据密钥未配置；"
                + "保存知识库连接前请先配置 " + EncryptKeyStartupRunner.KB_KEY_PROP);
        } else {
            log.info("[密钥自检] 知识库凭据密钥已配置（不打印密钥内容）");
        }
    }

    private boolean hasEnabledConnection() {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(COUNT_ENABLED_SQL);
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return false;
            }
            int count = rs.getInt(1);
            if (rs.wasNull()) {
                return false;
            }
            return count > 0;
        } catch (SQLException e) {
            if ("42P01".equals(e.getSQLState())) {
                log.warn("[密钥自检] kb_connection 表不存在（按无已启用连接处理）");
                return false;
            }
            throw new IllegalStateException(
                "[密钥自检] 查询 kb_connection 失败，无法确认是否存在已启用知识库连接："
                    + e.getClass().getSimpleName(), e);
        } catch (RuntimeException e) {
            throw new IllegalStateException(
                "[密钥自检] 查询 kb_connection 异常，无法确认是否存在已启用知识库连接："
                    + e.getClass().getSimpleName(), e);
        }
    }
}
