package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 知识库文档列表出参：本地台账与外部知识库文档合并后的同源列表。
 *
 * <p>{@code items} 中本地台账行 {@code origin=LOCAL / readOnly=false}（可删除 / 重试），
 * 外部知识库自有文档为只读行 {@code origin=EXTERNAL / readOnly=true / id=null}。
 * 外库不可用时保留本地行并置 {@code externalUnavailable=true}，{@code externalMessage} 给可读提示。</p>
 */
public record KbDocumentListVo(
    List<KbDocumentVo> items,
    boolean externalUnavailable,
    String externalMessage
) {
}
