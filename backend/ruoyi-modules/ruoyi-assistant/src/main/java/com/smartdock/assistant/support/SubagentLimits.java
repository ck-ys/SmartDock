package com.smartdock.assistant.support;

/**
 * 子智能体 + 联网搜索的代码常量（执行计划 §0 补充裁决 / §3.5，2026-12-19）。
 *
 * <p>并发/超时/限额一律用代码常量，不新增列；原样对齐计划口径，运行器与接口服务共用同一份。</p>
 */
public final class SubagentLimits {

    /** 每个父会话最多同时运行（running/blocked）的子体数，第 4 个进 waiting 排队 */
    public static final int MAX_CONCURRENT_PER_PARENT = 3;
    /** 单子体超时秒数：到点置 failed，原因「超时」 */
    public static final int TIMEOUT_SECONDS = 600;
    /** 目录 ended 分页默认 20、后端封顶 100 */
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;
    /** 事件增量单次最多 500 条 */
    public static final int MAX_EVENTS_LIMIT = 500;
    public static final int DEFAULT_EVENTS_LIMIT = 500;
    /** 联网搜索限额：每回合 8 / 每会话 40 / 同问题缓存 10 分钟 */
    public static final int WEB_SEARCH_PER_TURN = 8;
    public static final int WEB_SEARCH_PER_SESSION = 40;
    public static final int WEB_SEARCH_CACHE_MINUTES = 10;
    /** 子体运行/事件/搜索账本保留 90 天 */
    public static final int RETENTION_DAYS = 90;
    /** 校验上限：提示词 ≤8000 字、显示名 1-40 字、slug 1-48 字 */
    public static final int SYSTEM_PROMPT_MAX_LEN = 8000;
    public static final int NAME_MAX_LEN = 40;
    public static final int SLUG_MAX_LEN = 48;
    public static final int DESCRIPTION_MAX_LEN = 1024;
    public static final int COLOR_MAX_LEN = 16;
    /** 子智能体默认颜色（蓝） */
    public static final String DEFAULT_COLOR = "#2f5fd0";
    /** 平台默认：派活总在后台（DB 列默认 '1'） */
    public static final String DEFAULT_ALWAYS_BACKGROUND = "1";

    private SubagentLimits() {
    }
}
