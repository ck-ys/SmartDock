package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 一份文档「长什么样」（写文件总板 v1.2 Q1-2 / Q9-1，2026-12-06）。
 *
 * <p>给附件卡片上的那行字用：「XLS 部门费用明细.xlsx · 1 张工作表 · 186 行 · 42 KB · 你上传的附件 · 原件只读」。
 * 形状由文档引擎的「看结构」算出来（与文档工具箱同一套解析），前端不自己猜。</p>
 */
@Data
public class WorkspaceDocInfoVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String path;

    /** xlsx / docx / pptx / pdf */
    private String format;

    /** Excel 的每张表（其它格式为空） */
    private List<Sheet> sheets = new ArrayList<>();

    /** Word 的段落数 */
    private int paragraphs;

    /** PPT 的页数 */
    private int slides;

    /** PDF 的页数 */
    private int pages;

    /** 算不出形状时的说明（比如整本太大：卡片就只显示文件名和大小）；正常为 null */
    private String note;

    /** 一张表的形状：表名、有内容的行数（表头那行也算）、列数、表头前 50 列的文字 */
    @Data
    public static class Sheet implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private String name;

        private int rows;

        private int cols;

        private List<String> header = new ArrayList<>();
    }
}
