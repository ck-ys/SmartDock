package com.smartdock.assistant.engine.runtime;

import java.time.Duration;
import java.util.List;

/**
 * 会边跑边回流输出的命令执行器（运行环境与工具链板 v2.3「三层时钟」，2026-12-09）。
 *
 * <p>{@link RuntimeProbe.CommandRunner} 只能等命令跑完一次性交结果——空闲 300 秒「有没有输出」
 * 根本量不到，长任务的全文也留不下来。本接口在它上面加一条边读边交的回流：每一片输出到手就
 * 交给听众（更新最后活动时间、按上限留末尾几行），等命令结束时照旧返回前 8 KB 的头部结果。</p>
 *
 * <p>生产实现是 {@link ProcessCommandRunner}；单测的脚本化替身只实现
 * {@link RuntimeProbe.CommandRunner} 也能跑——工具会退回「拿不到空闲信息」的那条路。</p>
 */
public interface StreamingCommandRunner extends RuntimeProbe.CommandRunner {

    /** 输出听着：两路分开，随便抛异常的听众不许把读流线程弄死（实现里要包住） */
    interface OutputListener {
        void stdout(String chunk);

        void stderr(String chunk);
    }

    /** 和 {@link #run(List, Duration)} 同一套等待 / 宽限 / 截断口径，只是多一路实时回流 */
    RuntimeProbe.CmdResult runStreaming(List<String> argv, Duration timeout, OutputListener listener);
}
