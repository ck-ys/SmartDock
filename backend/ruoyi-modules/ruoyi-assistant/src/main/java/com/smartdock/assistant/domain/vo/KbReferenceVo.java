package com.smartdock.assistant.domain.vo;

/**
 * 检索引用条目（字段名冻结，WP3 工具结果与 WP4 来源卡消费）：
 * {@code {index, fileName, snippet, page, kbName, score}}；page 取不到为 null（不编页码），
 * snippet 已截断并做不可信包裹。
 */
public record KbReferenceVo(
    int index,
    String fileName,
    String snippet,
    Integer page,
    String kbName,
    Double score
) {
}
