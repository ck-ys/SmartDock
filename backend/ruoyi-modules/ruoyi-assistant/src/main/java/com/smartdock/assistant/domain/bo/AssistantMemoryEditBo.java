package com.smartdock.assistant.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 记忆卡片编辑入参（P0-2，2026-12-20）。
 *
 * <p>三者语义写死：{@code null} = 这一项不动；空串 / 全空白 = 清空；传值 = 脱敏截断后保存。
 * {@code relatedIds} 只保留属于本人、当前生效、且不是这一条自己的编号，非数字项静默丢弃。
 * 正文必填且 ≤200；其余字段上限与记忆表列宽一致。</p>
 */
@Data
public class AssistantMemoryEditBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 记忆正文（必填，最多 200 字） */
    @NotBlank(message = "内容不能为空")
    @Size(max = 200, message = "内容最多 200 字")
    private String content;

    /** 标题（≤40 字） */
    @Size(max = 40, message = "标题最多 40 字")
    private String title;

    /** 摘要（≤80 字） */
    @Size(max = 80, message = "摘要最多 80 字")
    private String summary;

    /** 为什么记（≤300 字） */
    @Size(max = 300, message = "为什么记最多 300 字")
    private String why;

    /** 什么时候用（≤300 字） */
    @Size(max = 300, message = "什么时候用最多 300 字")
    private String appliesWhen;

    /** 关联的记忆编号（字符串形态，最多 20 个；非数字项由服务层丢弃） */
    @Size(max = 20, message = "关联编号最多 20 个")
    private List<String> relatedIds;
}
