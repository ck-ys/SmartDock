package com.smartdock.assistant.domain.gateway.kb;

/**
 * 外部知识库调用失败分类（写入 kb_call_log.error_type；401/403 不重试且明确分类 UNAUTHORIZED）。
 */
public enum KbErrorType {
    /** 401 / 403：密钥无效或没有权限；不自动重试、不静默当空结果 */
    UNAUTHORIZED,
    /** 连接 / 读取超时 */
    TIMEOUT,
    /** 429 限流 / 配额 */
    RATE_LIMITED,
    /** 5xx 服务端错误 */
    SERVER_ERROR,
    /** 网络不可达 / 连接失败 */
    NETWORK,
    /** 响应结构非法 / 超过大小上限 */
    INVALID_RESPONSE,
    /** 其它 4xx 请求错误 */
    BAD_REQUEST,
    /** 404 资源不存在 */
    NOT_FOUND,
    /** 409 冲突（如重复文件） */
    CONFLICT,
    /** 出站地址被 SSRF 校验拒绝 */
    SSRF_REJECTED,
    /** 熔断打开 */
    CIRCUIT_OPEN,
    /** 知识库类型不可用 */
    PROVIDER_UNAVAILABLE,
    /** 绑定范围超出管理员允许的知识库 */
    SCOPE_DENIED,
    /** 连接未配置或已停用 */
    CONNECTION_UNAVAILABLE,
    /** 未配置知识来源绑定 */
    NO_BINDING,
    /** 未预期异常 */
    INTERNAL_ERROR,
    UNKNOWN
}
