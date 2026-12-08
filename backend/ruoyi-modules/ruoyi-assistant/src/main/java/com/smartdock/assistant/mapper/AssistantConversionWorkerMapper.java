package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantConversionWorker;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 转换工人心跳 Mapper（设计页 §09 / §10.2，2026-12-06）。
 *
 * <p>只 upsert / 读，不删：掉线的工人自然被「最近 60 秒」窗口筛掉，历史行留着方便排查。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantConversionWorkerMapper extends BaseMapper<AssistantConversionWorker> {

    @Insert("INSERT INTO assistant_conversion_worker (worker_id, status, current_task_id, mem_used_mb,"
        + " cpu_percent, done_today, version, message, started_at, last_heartbeat)"
        + " VALUES (#{w.workerId}, #{w.status}, #{w.currentTaskId}, #{w.memUsedMb}, #{w.cpuPercent},"
        + " #{w.doneToday}, #{w.version}, #{w.message}, #{w.startedAt}, CURRENT_TIMESTAMP)"
        + " ON CONFLICT (worker_id) DO UPDATE SET status=excluded.status,"
        + " current_task_id=excluded.current_task_id, mem_used_mb=excluded.mem_used_mb,"
        + " cpu_percent=excluded.cpu_percent, done_today=excluded.done_today,"
        + " version=excluded.version, message=excluded.message,"
        + " started_at=COALESCE(assistant_conversion_worker.started_at, excluded.started_at),"
        + " last_heartbeat=CURRENT_TIMESTAMP")
    int upsert(@Param("w") AssistantConversionWorker worker);

    @Select("SELECT * FROM assistant_conversion_worker WHERE last_heartbeat >= #{since}"
        + " ORDER BY worker_id")
    List<AssistantConversionWorker> listAlive(@Param("since") LocalDateTime since);

    @Select("SELECT count(1) FROM assistant_conversion_worker WHERE last_heartbeat >= #{since}")
    long countAlive(@Param("since") LocalDateTime since);

    /** 最近一次任何工人心跳（没有工人时为空）。 */
    @Select("SELECT max(last_heartbeat) FROM assistant_conversion_worker")
    LocalDateTime latestHeartbeat();
}
