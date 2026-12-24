package org.dromara.test.assistant.kb;

import org.dromara.web.runner.KbCredentialKeyStartupRunner;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationArguments;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 知识库凭据密钥启动自检纯单测（WP2）：未配连接缺密钥只告警不阻断；
 * 有启用连接却缺密钥启动报错；kb_connection 表不存在按无连接处理、其它查询失败 fail-closed；不打印密钥。
 */
@Tag("local")
class KbCredentialKeyStartupRunnerTest {

    private static final String KB_KEY = "kbcredentialkey0123456789abcdef0";

    @Test
    void enforceAllowsMissingKeyWhenNoEnabledConnection() {
        assertDoesNotThrow(() -> KbCredentialKeyStartupRunner.enforce(false, ""));
        assertDoesNotThrow(() -> KbCredentialKeyStartupRunner.enforce(false, null));
        assertDoesNotThrow(() -> KbCredentialKeyStartupRunner.enforce(false, KB_KEY));
    }

    @Test
    void enforceRejectsMissingKeyWhenEnabledConnectionExists() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
            () -> KbCredentialKeyStartupRunner.enforce(true, ""));
        assertTrue(e.getMessage().contains("SMARTDOCK_KB_CREDENTIAL_KEY"));
        assertDoesNotThrow(() -> KbCredentialKeyStartupRunner.enforce(true, KB_KEY));
    }

    @Test
    void runTreatsMissingTableAsNoConnection() throws Exception {
        DataSource broken = mock(DataSource.class);
        when(broken.getConnection()).thenThrow(new SQLException("relation kb_connection does not exist", "42P01"));
        Environment env = new MockEnvironment();
        KbCredentialKeyStartupRunner runner = new KbCredentialKeyStartupRunner(env, broken);
        assertDoesNotThrow(() -> runner.run(mock(ApplicationArguments.class)));
    }

    @Test
    void runFailsClosedOnOtherQueryErrors() throws Exception {
        DataSource broken = mock(DataSource.class);
        when(broken.getConnection()).thenThrow(new SQLException("connection refused", "08001"));
        Environment env = new MockEnvironment();
        KbCredentialKeyStartupRunner runner = new KbCredentialKeyStartupRunner(env, broken);
        IllegalStateException e = assertThrows(IllegalStateException.class,
            () -> runner.run(mock(ApplicationArguments.class)));
        assertTrue(e.getMessage().contains("无法确认"));
    }

    @Test
    void runBlocksStartupWhenEnabledConnectionExistsAndKeyMissing() throws Exception {
        DataSource ds = enabledCountDataSource(2);
        Environment env = new MockEnvironment();
        KbCredentialKeyStartupRunner runner = new KbCredentialKeyStartupRunner(env, ds);
        assertThrows(IllegalStateException.class, () -> runner.run(mock(ApplicationArguments.class)));
    }

    @Test
    void runPassesWhenEnabledConnectionExistsAndKeyPresent() throws Exception {
        DataSource ds = enabledCountDataSource(1);
        MockEnvironment env = new MockEnvironment();
        env.setProperty("smartdock.encrypt.kb-credential-key", KB_KEY);
        KbCredentialKeyStartupRunner runner = new KbCredentialKeyStartupRunner(env, ds);
        assertDoesNotThrow(() -> runner.run(mock(ApplicationArguments.class)));
    }

    @Test
    void runPassesWhenNoEnabledConnectionAndKeyMissing() throws Exception {
        DataSource ds = enabledCountDataSource(0);
        Environment env = new MockEnvironment();
        KbCredentialKeyStartupRunner runner = new KbCredentialKeyStartupRunner(env, ds);
        assertDoesNotThrow(() -> runner.run(mock(ApplicationArguments.class)));
    }

    private static DataSource enabledCountDataSource(int count) throws Exception {
        DataSource ds = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(ds.getConnection()).thenReturn(conn);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true, false);
        when(rs.getInt(1)).thenReturn(count);
        when(rs.getObject(1)).thenReturn(count);
        when(rs.wasNull()).thenReturn(false);
        return ds;
    }
}
