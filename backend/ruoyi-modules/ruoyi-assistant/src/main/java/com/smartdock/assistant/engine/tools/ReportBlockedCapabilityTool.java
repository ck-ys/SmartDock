package com.smartdock.assistant.engine.tools;

import com.smartdock.assistant.engine.core.ToolRegistry.ToolDeps;
import com.smartdock.assistant.service.AssistantBlockedCapabilityService;
import com.smartdock.assistant.service.AssistantRuntimeService;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.SpringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 登记用不了（三张板并行 Q2 案 2，2026-12-17）：{@code report_blocked_capability}。
 *
 * <p>模型想做只有运行环境才能完成的活、而当前运行环境不可用时调用本工具：只读当前状态
 * （{@link AssistantRuntimeService#view()} 的 {@code enabled/ready}），不执行任何脚本 / 文件操作；
 * A（没开）/ B（开了但检测没过）落一条被挡登记（source=tool）并返回给用户看的说明卡数据，
 * C（当前可用）不登记，提示直接使用运行脚本工具。</p>
 *
 * <p><b>回退</b>：登记走 Spring 里的 {@link AssistantBlockedCapabilityService}；Spring 上下文缺席
 * （纯单测）或写库失败时不让模型崩——返回 {@code recorded=false} 的说明卡（状态读不到时返回
 * {@code ok=false} 的安全提示），真实运行必须落库。返回绝不含主机路径 / 命令 / 错误堆栈 / 路线细节。</p>
 *
 * <p>文案与字段按契约固定：{@code ok/tool/recorded/state/title/reason/outlets/buttonLabel/message}。</p>
 */
@Slf4j
public class ReportBlockedCapabilityTool {

    public static final String TOOL_NAME = "report_blocked_capability";
    public static final String STATE_A = "A";
    public static final String STATE_B = "B";
    public static final String STATE_C = "C";
    public static final String TITLE_BLOCKED = "这项需要运行环境";
    public static final String TITLE_C = "运行环境当前可用";
    public static final String REASON_A = "原因：运行环境还没开启（管理员还没打开运行环境）";
    public static final String REASON_B = "原因：管理员已开启，但当前检测未通过（不可用）";
    public static final String BUTTON_LABEL = "我需要这个能力";
    public static final String MESSAGE_BLOCKED =
        "已把这项需要登记给管理员。请把这三条可走的下一步告诉用户，不要用别的办法绕。";
    public static final String MESSAGE_C = "现在可以运行脚本，无需登记，直接使用运行脚本工具即可。";
    public static final String MESSAGE_UNAVAILABLE = "运行环境状态暂时读不到，请稍后再试；先别用别的办法绕。";
    /** 三条出路（A / B 共用；与说明卡前端同源文案） */
    public static final List<String> OUTLETS = List.of(
        "① 换成不用脚本的做法试一试",
        "② 下载到本地自己做",
        "③ 请管理员看运行环境（没开就请开；开了不可用就请修）");
    /** 工具侧需求摘要上限（契约：≤200 字；列宽 500 留余量） */
    public static final int MAX_NEED_CHARS = 200;
    static final String DEFAULT_NEED = "用户想做的事需要运行环境";

    /** 运行环境状态读取口（默认惰性取 Spring 里的 {@link AssistantRuntimeService}；单测可注入） */
    @FunctionalInterface
    interface RuntimeStateReader {
        RuntimeState read();
    }

    /** 运行环境两态快照（只取 enabled / ready，不把整份 RuntimeVo 带进工具层） */
    record RuntimeState(boolean enabled, boolean ready) {
    }

    /** 登记写入口（默认惰性取 Spring 里的 {@link AssistantBlockedCapabilityService}；单测可注入） */
    @FunctionalInterface
    interface BlockedRecorder {
        void record(String tenantId, Long userId, String threadId, String need, String state);
    }

    private final ToolIdentity identity;
    private final String tenantId;
    private final String threadId;
    private final RuntimeStateReader runtimeReader;
    private final BlockedRecorder recorder;

    /** 工具注册表构造器（BE-SKILL 注册用，签名固定） */
    public ReportBlockedCapabilityTool(ToolIdentity id, ToolDeps d) {
        this(id, tenantOf(id, d), d == null ? null : d.aguiThreadId(), null, null);
    }

    /** 单测 / 装配用：状态读取与登记可注入 */
    ReportBlockedCapabilityTool(ToolIdentity identity, String tenantId, String threadId,
                                RuntimeStateReader runtimeReader, BlockedRecorder recorder) {
        this.identity = identity;
        this.tenantId = tenantId;
        this.threadId = threadId;
        this.runtimeReader = runtimeReader;
        this.recorder = recorder;
    }

    @Tool(name = TOOL_NAME,
        description = "当用户想做一件只有运行环境（沙箱）才能完成的事、而当前运行环境没开启或不可用时，调用本工具："
            + "登记这次需要并返回给用户看的说明卡（三条可走的下一步）。只读当前运行环境状态，不执行任何脚本或文件操作。"
            + "运行环境当前可用时不要调用，直接用运行脚本工具即可。need 填用户想做的事一句话摘要（最多 200 字）。",
        readOnly = false)
    public String reportBlockedCapability(
        @ToolParam(name = "need", required = true,
            description = "用户想做的事一句话摘要（最多 200 字），如「把这张表按公式重算」") String need) {
        RuntimeState state = readRuntime();
        if (state == null) {
            return ToolSupport.toJson(failureCard());
        }
        String level = classify(state.enabled(), state.ready());
        if (STATE_C.equals(level)) {
            return ToolSupport.toJson(card(STATE_C, false));
        }
        String text = cutNeed(need);
        boolean recorded = record(text, level);
        return ToolSupport.toJson(card(level, recorded));
    }

    /** 纯函数：由运行环境两态推出 A / B / C（没开=A；开了且可用=C；开了但检测没过=B） */
    public static String classify(boolean enabled, boolean ready) {
        if (!enabled) {
            return STATE_A;
        }
        return ready ? STATE_C : STATE_B;
    }

    /**
     * 纯函数：按状态拼说明卡数据（字段与契约固定）。A/B 的 recorded 由调用方传入（写库成功=true）；
     * C 恒 recorded=false、空 outlets / buttonLabel / reason。
     */
    public static Map<String, Object> card(String state, boolean recorded) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("tool", TOOL_NAME);
        if (STATE_C.equals(state)) {
            out.put("recorded", false);
            out.put("state", STATE_C);
            out.put("title", TITLE_C);
            out.put("reason", "");
            out.put("outlets", List.of());
            out.put("buttonLabel", "");
            out.put("message", MESSAGE_C);
            return out;
        }
        out.put("recorded", recorded);
        out.put("state", state);
        out.put("title", TITLE_BLOCKED);
        out.put("reason", STATE_A.equals(state) ? REASON_A : REASON_B);
        out.put("outlets", OUTLETS);
        out.put("buttonLabel", BUTTON_LABEL);
        out.put("message", MESSAGE_BLOCKED);
        return out;
    }

    /** 状态读不到时的安全回包（不抛异常、不提示绕路） */
    public static Map<String, Object> failureCard() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("tool", TOOL_NAME);
        out.put("recorded", false);
        out.put("state", "");
        out.put("title", "");
        out.put("reason", "");
        out.put("outlets", List.of());
        out.put("buttonLabel", "");
        out.put("message", MESSAGE_UNAVAILABLE);
        return out;
    }

    // ---------------------------------------------------------------- 内部

    private static String tenantOf(ToolIdentity id, ToolDeps d) {
        if (d != null) {
            if (d.fileTenantId() != null && !d.fileTenantId().isBlank()) {
                return d.fileTenantId();
            }
            if (d.tenantId() != null && !d.tenantId().isBlank()) {
                return d.tenantId();
            }
        }
        return id == null ? null : id.getTenantId();
    }

    private static String cutNeed(String need) {
        String text = need == null ? "" : need.trim();
        if (text.isEmpty()) {
            return DEFAULT_NEED;
        }
        if (text.length() <= MAX_NEED_CHARS) {
            return text;
        }
        int end = MAX_NEED_CHARS;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private RuntimeState readRuntime() {
        try {
            if (runtimeReader != null) {
                return runtimeReader.read();
            }
            AssistantRuntimeService svc = SpringUtils.getBean(AssistantRuntimeService.class);
            AssistantRuntimeService.RuntimeVo vo = svc.view();
            return vo == null ? null : new RuntimeState(vo.enabled(), vo.ready());
        } catch (Exception e) {
            log.warn("[ReportBlockedCapability] 读运行环境状态失败: {}", e.getMessage());
            return null;
        }
    }

    private boolean record(String need, String state) {
        try {
            Long userId = identity == null ? null : identity.getUserId();
            if (recorder != null) {
                recorder.record(tenantId, userId, threadId, need, state);
                return true;
            }
            AssistantBlockedCapabilityService svc = SpringUtils.getBean(AssistantBlockedCapabilityService.class);
            svc.recordFromTool(tenantId, userId, threadId, need, state);
            return true;
        } catch (Exception e) {
            // 登记失败不阻断模型回话：说明卡照发，recorded=false 告诉调用方没记上
            log.warn("[ReportBlockedCapability] 登记失败（不阻断回话）: {}", e.getMessage());
            return false;
        }
    }
}
