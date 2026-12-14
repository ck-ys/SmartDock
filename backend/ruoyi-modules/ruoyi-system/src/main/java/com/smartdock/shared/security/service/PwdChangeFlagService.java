package com.smartdock.shared.security.service;

import com.smartdock.shared.security.domain.PwdChangeFlags;
import com.smartdock.shared.security.mapper.PwdChangeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 强制改密标记的读写口（B5 §2）：拦截器按请求直读，改密两扇门在成功后置一 / 清零。
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
public class PwdChangeFlagService {

    private final PwdChangeMapper pwdChangeMapper;

    /**
     * 这个账号现在要不要求先改密码。没有用户 id（未登录）一律不要求。
     * 读不出来（用户已删）按不要求处理——真正的登录校验在前面，不会放一个不存在的用户进来。
     */
    public boolean isRequired(Long userId) {
        if (userId == null) {
            return false;
        }
        return PwdChangeFlags.isRequired(pwdChangeMapper.selectPwdChangeRequired(userId));
    }

    /** 管理员重置密码后：下次登录必须先改密 */
    public int mark(Long userId) {
        return pwdChangeMapper.updatePwdChangeRequired(userId, PwdChangeFlags.REQUIRED);
    }

    /** 自己改密成功后：清掉强制改密标记 */
    public int clear(Long userId) {
        return pwdChangeMapper.updatePwdChangeRequired(userId, PwdChangeFlags.NOT_REQUIRED);
    }
}
