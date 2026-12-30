package com.smartdock.risk.support;

import cn.hutool.core.util.StrUtil;

/**
 * 敏感词场景 CSV 的统一匹配口径：按逗号拆分后精确匹配令牌（忽略大小写与首尾空白），
 * 不做子串匹配——避免 FORM 误命中 FORMATTED 之类不存在的场景。
 */
public final class SensitiveWordScenes {

    private SensitiveWordScenes() {
    }

    public static boolean sceneHas(String storedScene, String wantedScene) {
        if (StrUtil.isBlank(storedScene) || StrUtil.isBlank(wantedScene)) {
            return false;
        }
        String wanted = wantedScene.trim();
        for (String part : storedScene.split(",")) {
            if (part.trim().equalsIgnoreCase(wanted)) {
                return true;
            }
        }
        return false;
    }
}
