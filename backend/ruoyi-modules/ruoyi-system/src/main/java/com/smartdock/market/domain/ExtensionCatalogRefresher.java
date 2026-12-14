package com.smartdock.market.domain;

/**
 * 官方清单重灌口（平台转向 B6，2026-12-14）。
 *
 * <p>接口在 ruoyi-system（市场服务要调），实现在 ruoyi-admin（官方清单 JSON 的
 * classpath 资源在那里，见 {@code ruoyi-admin/src/main/resources/market/official-catalog.json}）。
 * 市场服务经 Spring {@code ObjectProvider} 拿它：「检查更新」时先重灌官方源再算「有更新」，
 * 拿不到实现（理论不可能，ruoyi-admin 一定在）就跳过重灌。</p>
 *
 * @author smartdock
 */
public interface ExtensionCatalogRefresher {

    /**
     * 重灌官方源及其扩展（按 ext_key upsert；manifest_hash 相同跳过；从不删除已有安装）。
     *
     * @return 本次真正写入的条目数（跳过时为 0）
     */
    int refreshOfficialCatalog();
}
