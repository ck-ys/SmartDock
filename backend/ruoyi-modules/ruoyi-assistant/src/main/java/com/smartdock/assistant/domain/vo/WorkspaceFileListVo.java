package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 会话文件清单聚合（运行环境与文档工具链板 R6-1，2026-12-08）：清单端点的回包形状。
 *
 * <p>老形状是「{@code data = 文件数组}」；目录（{@code dirs}）没有地方挂，本批把数组挪进
 * {@code files} 字段、旁边加 {@code dirs}——<b>files 里每一行的字段一个不少</b>（老前端消费的
 * 字段全部保留），前端 API 层做了两种形状的兼容映射。归属防线、路径防线都在原位不动。</p>
 */
@Data
public class WorkspaceFileListVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 会话文件（白名单内、按路径排序）——老形状的那个数组，字段一个不少 */
    private List<WorkspaceFileVo> files;

    /** 目录清单（R6-1：目录成组显示、「刚由助手新建」徽章的数据源） */
    private List<WorkspaceDirVo> dirs;
}
