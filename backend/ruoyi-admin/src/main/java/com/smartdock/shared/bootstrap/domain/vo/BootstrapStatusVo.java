package com.smartdock.shared.bootstrap.domain.vo;

/**
 * 首启状态（B5 §3）。
 *
 * @param needed     系统里还没有任何启用、未删除的超管账号 → true = 需要首启建 owner
 * @param configured 初始化口令（smartdock.bootstrap.token / SMARTDOCK_BOOTSTRAP_TOKEN）已设置且长度 ≥ 16
 * @author smartdock
 */
public record BootstrapStatusVo(boolean needed, boolean configured) {
}
