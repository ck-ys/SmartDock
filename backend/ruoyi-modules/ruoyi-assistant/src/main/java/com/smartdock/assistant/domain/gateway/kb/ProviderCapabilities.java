package com.smartdock.assistant.domain.gateway.kb;

/**
 * 知识库适配器能力清单（冻结契约，第二家接入不改上层）。
 *
 * <p>{@code available=false} 表示该家尚未适配：界面灰显「即将支持」，后端拒绝保存连接。
 * 能力清单由后端返回并强制校验——provider 不支持上传 / 删除时，后端直接拒绝，不靠前端隐藏。</p>
 */
public record ProviderCapabilities(
    boolean available,
    boolean search,
    boolean upload,
    boolean delete,
    boolean autoSync,
    boolean write
) {
}
