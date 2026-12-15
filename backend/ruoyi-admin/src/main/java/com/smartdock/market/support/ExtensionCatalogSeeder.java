package com.smartdock.market.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.market.domain.ExtensionCatalogRefresher;
import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.service.ExtensionMarketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 官方扩展清单灌种器（平台转向 B6，2026-12-14）。
 *
 * <p>启动时读 classpath 的 {@code market/official-catalog.json}，整份过
 * {@link ExtensionManifestValidator} 校验后经 {@link ExtensionMarketService#seedOfficialSource}
 * 按 ext_key 幂等灌进库（manifest_hash 相同跳过；从不删除已有安装）。@Order 排在
 * 模块闸自检（ModuleSchemaGuard，HIGHEST_PRECEDENCE）之后——先确认表都在，再灌数据。</p>
 *
 * <p>为什么在 ruoyi-admin：清单 JSON 是 ruoyi-admin 的 classpath 资源（部署包一起带出去）；
 * 灌种逻辑本体在 ruoyi-system（本类只做「读资源 + 校验 + 委托」，实现
 * {@code ExtensionCatalogRefresher} 供「检查更新」接口复用）。启动灌种失败只报错不拦启动——
 * 市场是可选增强，目录空了平台主体照常跑。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@Order(100)
@RequiredArgsConstructor
public class ExtensionCatalogSeeder implements ApplicationRunner, ExtensionCatalogRefresher {

    private static final String CATALOG_RESOURCE = "market/official-catalog.json";

    private final ExtensionMarketService marketService;

    @Override
    public void run(ApplicationArguments args) {
        try {
            int written = refreshOfficialCatalog();
            if (written > 0) {
                log.info("扩展市场：官方清单灌种完成，写入 {} 个条目", written);
            } else {
                log.info("扩展市场：官方清单未变化，跳过灌种");
            }
        } catch (Exception failure) {
            log.error("扩展市场：官方清单灌种失败，市场目录可能为空（平台主体不受影响）：{}", failure.getMessage(), failure);
        }
    }

    @Override
    public int refreshOfficialCatalog() {
        String text = readCatalog();
        JsonNode root;
        try {
            root = new ObjectMapper().readTree(text);
        } catch (Exception badJson) {
            throw new ServiceException("官方清单不是合法 JSON：" + badJson.getMessage());
        }
        String sourceName = root.path("source").path("name").asText("SmartDock 官方");
        List<SysExtension> extensions = ExtensionManifestValidator.parseManifest(text);
        return marketService.seedOfficialSource(sourceName, extensions,
            ExtensionManifestValidator.sha256Hex(text));
    }

    private static String readCatalog() {
        try {
            return new String(new ClassPathResource(CATALOG_RESOURCE).getInputStream()
                .readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception missing) {
            throw new ServiceException("找不到官方清单资源 " + CATALOG_RESOURCE + "（部署包不完整？）");
        }
    }
}
