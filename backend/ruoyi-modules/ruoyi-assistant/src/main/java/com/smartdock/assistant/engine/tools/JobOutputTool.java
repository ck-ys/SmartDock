package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.runtime.ScriptJobRegistry;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

/**
 * 按任务号查后台脚本的结果（运行环境与工具链板 v2.3「三层时钟」决定①，2026-12-09）。
 *
 * <p>板上原文：<b>前台 120 秒转后台</b>，先返任务号，人可以继续聊；之后按任务号查结果。
 * 断线（页面 / SSE 断了）不影响：任务和结果都在后端登记簿里，重新连上再查一次就行，不重跑。</p>
 *
 * <p>只读、不弹确认卡。三种回答：</p>
 * <ul>
 *   <li><b>还在跑</b>：给已跑秒数、最后活动时间；连续
 *       {@code assistant.runtime.idle-warn-seconds}（缺省 300 秒）零输出才加一句「疑似卡住」——
 *       <b>只是提示，不自动杀</b>（板上决定②）。本地路线还能看到末尾几行输出；</li>
 *   <li><b>已结束</b>：把 {@code execute} 当时该返回的那份结果原样摊平给你（退出码 / 输出 / 交回文件…）；</li>
 *   <li><b>没有这个任务</b>：任务号写错、不是本会话的任务、或后端重启过（登记簿只在内存里，板上「断线重连」不覆盖重启）。</li>
 * </ul>
 *
 * <p>{@code waitSeconds}（0–120）是「最多在这儿等一会儿」：等到了就直接给结果，省得模型连打十几次。</p>
 */
@Slf4j
public class JobOutputTool extends ToolBase {

    public static final String NAME = "job_output";

    /** 一次最多等多久（秒）：再长就该让模型先跟用户说话，而不是把工具调用挂在那里 */
    static final int MAX_WAIT_SECONDS = 120;

    static final String DESC =
        "按任务号查后台脚本的进度或结果。跑脚本（execute）超过前台等待时间（缺省 120 秒）还没结束时，"
            + "它会把命令转到后台继续跑、返回一个 jobId；用本工具传这个 jobId 就能查："
            + "还在跑时给已跑秒数、最后一次输出的时间、末尾几行输出（连续 5 分钟没有输出只提示「疑似卡住」，不会自动杀）；"
            + "跑完了给完整结果（退出码、输出、交回的文件、超长输出落在会话文件夹的文件名）。"
            + "waitSeconds 可以设 0–120：最多等这么多秒再回答，省得反复查。"
            + "任务号只在本会话有效，后端重启后查不到（返回「没有这个任务」）。";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String threadId;

    public JobOutputTool(String threadId) {
        super(builder().name(NAME).description(DESC).inputSchema(schema())
            .readOnly(true).concurrencySafe(true));
        this.threadId = threadId;
    }

    /** 入参 schema：jobId 必填；waitSeconds 可选（包内可见，单测要钉上下限） */
    static Map<String, Object> schema() {
        Map<String, Object> jobId = Map.of(
            "type", "string",
            "description", "execute 返回的任务号（12 位小写十六进制）");
        Map<String, Object> wait = Map.of(
            "type", "integer",
            "description", "最多等多少秒再回答（0–120，缺省 0＝立刻回答）",
            "minimum", 0,
            "maximum", MAX_WAIT_SECONDS);
        return Map.of(
            "type", "object",
            "properties", Map.of("jobId", jobId, "waitSeconds", wait),
            "required", List.of("jobId"));
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        Map<String, Object> input = param == null || param.getInput() == null ? Map.of() : param.getInput();
        return Mono.fromCallable(() -> ToolResultBlock.text(run(input)));
    }

    /** 包内可见：单测直接喂参数（不经过权限引擎） */
    String run(Map<String, Object> input) {
        String jobId = stringArg(input, "jobId").trim();
        ScriptJobRegistry.Job job = ScriptJobRegistry.find(jobId, threadId);
        if (job == null) {
            return missing(jobId);
        }
        int waitSeconds = waitSeconds(input);
        if (waitSeconds > 0 && job.isRunning()) {
            job.awaitDone(waitSeconds * 1000L);
        }
        long now = System.currentTimeMillis();
        ObjectNode out = MAPPER.createObjectNode();
        out.put("ok", true);
        out.put("jobId", job.jobId());
        out.put("status", job.isRunning() ? ScriptJobRegistry.STATUS_RUNNING : ScriptJobRegistry.STATUS_FINISHED);
        out.put("elapsedSeconds", job.elapsedSeconds(now));
        if (job.isRunning()) {
            describeRunning(out, job, now);
        } else {
            describeFinished(out, job);
        }
        return out.toString();
    }

    /** 还在跑：已跑多久、最后一次输出多久前、末尾几行；到 300 秒零输出才加「疑似卡住」 */
    private void describeRunning(ObjectNode out, ScriptJobRegistry.Job job, long now) {
        out.put("timeoutSeconds", job.timeoutSeconds());
        long idle = job.idleSeconds(now);
        out.put("idleSeconds", idle);
        out.put("idleWarnSeconds", RuntimeConfig.idleWarnSeconds());
        if (job.outputObserved()) {
            putText(out, "stdoutTail", job.stdoutTail());
            putText(out, "stderrTail", job.stderrTail());
        } else {
            out.put("outputNote", "这条路线看不到实时输出：只能查「还在跑 / 已结束」，"
                + "结束后才有输出；空闲提示也不可用。");
        }
        if (idle >= RuntimeConfig.idleWarnSeconds()) {
            out.put("idleNote", "已经 " + idle + " 秒没有任何输出，可能卡住了——只是提示，不会自动杀；"
                + "要停请在界面上点停止，或让它跑到限时（" + job.timeoutSeconds() + " 秒）自己结束");
        }
        out.put("message", "任务还在跑（已经 " + job.elapsedSeconds(now) + " 秒，限时 " + job.timeoutSeconds()
            + " 秒）。可以稍后再调 job_output 查（waitSeconds 最多等 " + MAX_WAIT_SECONDS + " 秒），"
            + "不要重复提交同一条命令。");
    }

    /** 已结束：把 execute 当时该返回的结果摊平（jobId / status 覆盖在顶层） */
    private void describeFinished(ObjectNode out, ScriptJobRegistry.Job job) {
        String json = job.resultJson();
        if (json != null && !json.isBlank()) {
            try {
                JsonNode result = MAPPER.readTree(json);
                if (result.isObject()) {
                    result.fields().forEachRemaining(e -> out.set(e.getKey(), e.getValue()));
                }
            } catch (Exception e) {
                log.warn("[JobOutput] 结果不是 JSON，原样带回 job={}: {}", job.jobId(), e.toString());
                out.put("rawResult", json);
            }
        }
        // 这两个字段以登记簿为准（结果里本来带着 ok，可能为 false——保留它，别覆盖成 true）
        out.put("jobId", job.jobId());
        out.put("status", ScriptJobRegistry.STATUS_FINISHED);
        out.put("elapsedSeconds", job.elapsedSeconds(System.currentTimeMillis()));
    }

    private String missing(String jobId) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("ok", false);
        out.put("errorType", "NOT_FOUND");
        out.put("jobId", jobId == null ? "" : jobId);
        out.put("message", "没有这个任务号（只认本会话、本次运行里登记过的任务；"
            + "任务号写错、或后端重启过都会查不到）。如果命令还在跑，别重复提交——"
            + "先看看当前对话里 execute 返回的任务号是不是这个。");
        return out.toString();
    }

    private int waitSeconds(Map<String, Object> input) {
        Object raw = input.get("waitSeconds");
        int v = 0;
        if (raw instanceof Number n) {
            v = n.intValue();
        } else if (raw != null && raw.toString().trim().matches("\\d{1,3}")) {
            v = Integer.parseInt(raw.toString().trim());
        }
        return Math.max(0, Math.min(MAX_WAIT_SECONDS, v));
    }

    private static void putText(ObjectNode out, String field, String text) {
        out.put(field, text == null ? "" : text);
    }

    private static String stringArg(Map<String, Object> input, String key) {
        Object v = input == null ? null : input.get(key);
        return v == null ? "" : v.toString();
    }
}
