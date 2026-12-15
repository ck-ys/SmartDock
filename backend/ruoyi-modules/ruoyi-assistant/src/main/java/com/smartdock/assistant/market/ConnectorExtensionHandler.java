package com.smartdock.assistant.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.McpServer;
import com.smartdock.assistant.service.McpServerConfigService;
import com.smartdock.market.domain.ExtensionKindHandler;
import com.smartdock.market.domain.SysExtension;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Component;

/**
 * 连接器扩展处理器（平台转向 B6，2026-12-14）：把清单里的外部 MCP 服务模板装成
 * 一条停用的 {@code mcp_server} 平台级行。
 *
 * <p>装 = {@link McpServerConfigService#save} 且 enabled="0"（白名单校验沿用管理台，
 * 不许绕：服务名正则 / 传输类型 / host 白名单 / 请求头加密）；装完由超管填好地址 /
 * 钥匙再启用（口径同「MCP 默认不挂载，owner 配好再用」）。清单不带请求头，请求头由
 * 管理员在「能力中心 → MCP」填（加密落库）。启停 = {@code toggle}；
 * 卸载 = {@code delete}（调用审计 mcp_server_call_log 不动——「卸载保留数据」）。
 * 同一连接器重复安装由市场服务拦截（返回已装，不建第二条服务行）。</p>
 *
 * <p>tenantId 参数收下但不用：mcp_server 是平台级表（tenant 恒 000000，进
 * tenant.excludes 之前就这个口径），装的是全平台一份配置。</p>
 *
 * @author smartdock
 */
@Component
@RequiredArgsConstructor
public class ConnectorExtensionHandler implements ExtensionKindHandler {

    /** 装完是停用行（mcp_server 口径：1=挂载进工具面，0=停用） */
    private static final String MCP_ENABLED_OFF = "0";

    /** mcp_server 口径：1=挂载进工具面（市场「启用」） */
    private static final String MCP_ENABLED_ON = "1";

    private final McpServerConfigService mcpServerConfigService;

    @Override
    public String kind() {
        return SysExtension.KIND_CONNECTOR;
    }

    @Override
    public String install(SysExtension ext, String tenantId, Long userId) {
        JsonNode payload = payload(ext);
        String serverName = text(payload, "serverName");
        if (ext.getRefIdHint() == null) {
            // 服务行是平台级（全平台一份）：别的单位装过就复用，不再新建——
            // 新建会撞 uk_mcp_server_name，报「服务名已存在」
            McpServer existing = mcpServerConfigService.findByServerName(serverName);
            if (existing != null) {
                return existing.getId() == null ? null : existing.getId().toString();
            }
        }
        McpServer row = new McpServer();
        if (ext.getRefIdHint() != null) {
            // 更新路径：市场服务把已装行的 ref_id 放进提示位，save 走编辑（不建第二条服务行）
            row.setId(ext.getRefIdHint());
        }
        row.setServerName(serverName);
        row.setDisplayName(text(payload, "displayName"));
        row.setTransportType(text(payload, "transportType"));
        row.setUrl(text(payload, "url"));
        row.setEnabled(MCP_ENABLED_OFF);
        // R1-1：清单不带请求头——钥匙由管理员到「能力中心 → MCP」填（加密落库），
        // 绝不把清单里的 headers 原样带进服务行
        // 白名单校验全在 save（服务名/传输类型/host/请求头），不绕；示例域名的模板在
        // 默认 host 白名单下会被拒——超管把域名加进 smartdock.mcp.allowed-http-hosts 再装
        mcpServerConfigService.save(row);
        return row.getId() == null ? null : row.getId().toString();
    }

    @Override
    public boolean enabledOnInstall(String refId) {
        if (refId == null || refId.isBlank()) {
            return false;
        }
        McpServer row = mcpServerConfigService.findById(Long.valueOf(refId));
        return row != null && MCP_ENABLED_ON.equals(row.getEnabled());
    }

    @Override
    public void setEnabled(SysExtension ext, String tenantId, boolean enabled) {
        Long refId = requireRefId(ext);
        // mcp_server 口径：1=挂载，0=停用；市场「启用」=挂载进工具面
        mcpServerConfigService.toggle(refId, enabled ? "1" : MCP_ENABLED_OFF);
    }

    @Override
    public void uninstall(SysExtension ext, String tenantId) {
        Long refId = requireRefId(ext);
        mcpServerConfigService.delete(refId);
    }

    private Long requireRefId(SysExtension ext) {
        if (ext.getRefIdHint() == null) {
            throw new ServiceException("「" + ext.getName() + "」没有对应的服务行（可能已被删除），请到外部服务页检查");
        }
        return ext.getRefIdHint();
    }

    private JsonNode payload(SysExtension ext) {
        try {
            return new ObjectMapper().readTree(ext.getPayload() == null ? "" : ext.getPayload());
        } catch (Exception badPayload) {
            throw new ServiceException("「" + ext.getName() + "」的连接器载荷不是合法 JSON，装不了");
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }
}
