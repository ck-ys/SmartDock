package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 确认卡「先看一遍」的入参（写文件总板 v1.2 Q1-2 / Q6-1，2026-12-06）。
 *
 * <p>字段就是 {@code doc_toolbox} 的模型入参：前端拿到待确认的工具调用参数后原样 POST 过来，
 * 由后端用<b>同一个工具</b>算一遍（只算不落盘），卡上就能显示「会另存成哪个文件、前几行长什么样、
 * 新文件有几张表几行」。口径与工具入参一一对应，不另起一套名字（避免两套参数漂移）。</p>
 */
@Data
public class WorkspaceDocPlanBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String threadId;

    /** inspect / read_text / set_column / replace_text / save_as / markdown_to_word */
    private String action;

    private String path;

    private String outLabel;

    private String sheet;

    private String column;

    private String columnOp;

    private Double factor;

    private Integer decimals;

    /** replace_map 的对照表：原内容 → 新内容 */
    private Map<String, String> mapping;

    private String newHeader;

    private String oldText;

    private String newText;

    private String markdown;

    private Integer maxChars;

    private Integer offset;

    private Boolean firstRowIsData;
}
