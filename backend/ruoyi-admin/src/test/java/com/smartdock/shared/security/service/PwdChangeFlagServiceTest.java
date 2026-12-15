package com.smartdock.shared.security.service;

import com.smartdock.shared.security.mapper.PwdChangeMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 强制改密标记的读写口（B5 §2）：每次直读库，不做会话快照——管理员刚重置完就要立刻生效。
 *
 * @author smartdock
 */
@Tag("local")
class PwdChangeFlagServiceTest {

    private final PwdChangeMapper mapper = mock(PwdChangeMapper.class);
    private final PwdChangeFlagService service = new PwdChangeFlagService(mapper);

    @Test
    void 库值为1时要求改密_其余都不要求() {
        when(mapper.selectPwdChangeRequired(7L)).thenReturn("1");
        assertTrue(service.isRequired(7L));

        when(mapper.selectPwdChangeRequired(7L)).thenReturn("0");
        assertFalse(service.isRequired(7L));

        when(mapper.selectPwdChangeRequired(7L)).thenReturn(null);
        assertFalse(service.isRequired(7L));
    }

    @Test
    void 没有用户id时不查库也不要求() {
        assertFalse(service.isRequired(null));
        verifyNoInteractions(mapper);
    }

    @Test
    void 重置密码后置一_自己改密后清零() {
        service.mark(7L);
        verify(mapper).updatePwdChangeRequired(7L, "1");

        service.clear(7L);
        verify(mapper).updatePwdChangeRequired(7L, "0");
    }
}
