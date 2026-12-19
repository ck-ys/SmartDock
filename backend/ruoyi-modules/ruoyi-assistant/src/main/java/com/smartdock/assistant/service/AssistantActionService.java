package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.engine.core.AssistantAutonomyHolder;
import com.smartdock.assistant.mapper.AssistantActionMapper;
import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 助手动作账本服务（批G G3，spec §8）：HITL 确认后写操作的全生命周期留痕。
 *
 * <p>幂等键 {@code assistant:{tenantId}:{runId}:{seq}}（seq=同一 run 内动作序，
 * P1 每轮最多一个 act 动作=恒 1）——唯一索引=双发防线（@RepeatSubmit 的 Reactor
 * 替代件）。REJECTED 精确追踪（resume 取消时刻）依赖 resume 载荷解析，P1 登记，
 * 由 INTERRUPTED run 状态提供未决留痕。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantActionService {

    public static final String STATUS_EXECUTING = "EXECUTING";
    public static final String STATUS_DONE = "DONE";
    public static final String STATUS_FAILED = "FAILED";
    /** G1 乙类#2（框架 #3104 事件源）：用户在确认卡点了拒绝/取消——域枚举此前悬空
     *  （javadoc 登记的 P1），现补写入方；行=拒绝时刻留痕（非执行后回写） */
    public static final String STATUS_REJECTED = "REJECTED";
    /**
     * 三批④（2026-11-01）：已撤回——业务对象已删（记忆行/草稿任务）+ revoked_by/at 留痕，
     * 行不物理删（审计仍可见「谁撤的、何时撤的」）。
     */
    public static final String STATUS_REVOKED = "REVOKED";
    /**
     * 待撤回（沙箱欠账清点板 Q1-1·14，2026-12-10）：撤回要同时改库和改盘，做不到一个事务。
     * 先把意图写成这一状态并立刻提交，再动业务对象；进程在中间被杀，巡检看得出这一行还要补做。
     */
    public static final String STATUS_REVOKING = "REVOKING";
    /** 巡检补做失败：没撤成，但也不冒充已撤回；用户可以再点一次（撤回入口接受这一状态） */
    public static final String STATUS_REVOKE_FAILED = "REVOKE_FAILED";
    /**
     * 三批④：可撤回工具白名单（完成卡只给这两类出撤回按钮）。save_memory 走
     * {@link AssistantMemoryService#remove}（本模块直删，属主谓词 SQL）；create_task
     * 走 SPI {@code BizToolProvider.revoke}（ToolProvider override，DRAFT 条件删除 CAS）。
     * <b>双处清单</b>：新增可撤工具须同时实现 provider.revoke 并登记此处（ToolProvider
     * revoke 注释与此互相锚定防漂移）。
     */
    public static final java.util.Set<String> REVOCABLE_TOOLS = java.util.Set.of("save_memory", "create_task");
    /** 三批④：回执锚点尾段形态「（记录 #id）」（markDone/withRefTail 拼接口径） */
    private static final java.util.regex.Pattern REF_TAIL =
        java.util.regex.Pattern.compile("（记录 #(\\d+)）$");
    /**
     * 写文件落账的尾段形态「（文件 路径#v版本号）」（{@code WorkspaceWriteTools.finish} 拼接口径）。
     * 写文件总板 v1.2 Q7-1：第四档「自动改文件」的收尾卡与撤回按它找回「哪个文件的第几版」。
     */
    private static final Pattern FILE_REF_TAIL = Pattern.compile("（文件 (.+)#v(\\d+)）$");
    /**
     * 收尾卡里每一项的撤回方式：kind＝restore 恢复成改之前那一版 / remove 拿掉新建的文件 / none 不能直接撤。
     * none 时 code 说明是哪种情况（superseded＝同一文件后面又改过 / no-file＝没记下文件），reason 是给人看的整句。
     */
    public record FileUndo(String kind, String code, String reason) {
        public static final FileUndo RESTORE = new FileUndo("restore", "", "");
        public static final FileUndo REMOVE = new FileUndo("remove", "", "");

        public static FileUndo none(String code, String reason) {
            return new FileUndo("none", code, reason);
        }
    }
    /** 三批③：审计 CSV 导出行数上限（照 AnalyticsService.exportSessions 口径——超限报错引导缩窗） */
    private static final int EXPORT_MAX_ROWS = 50_000;

    /**
     * Q22-1⑤：跨租户写操作留痕快照（建 agent 时取值，随动作账本行落库）。
     *
     * <p>loginTenantId=操作人登录租户；targetTenantId=被操作的目标租户；operatorName=真实操作人显示名；
     * platformAdmin=操作人是否平台管理员。target 缺省回落 login，login 缺省回落 target（空白一律当空）。</p>
     */
    public record Trace(String loginTenantId, String targetTenantId, String operatorName, boolean platformAdmin) {
        public Trace {
            loginTenantId = trimToNull(loginTenantId);
            targetTenantId = trimToNull(targetTenantId);
            operatorName = trimToNull(operatorName);
            if (targetTenantId == null) {
                targetTenantId = loginTenantId;
            }
            if (loginTenantId == null) {
                loginTenantId = targetTenantId;
            }
        }

        public static Trace of(String loginTenantId, String targetTenantId, String operatorName,
                               boolean platformAdmin) {
            return new Trace(loginTenantId, targetTenantId, operatorName, platformAdmin);
        }

        public static Trace sameTenant(String tenantId, String operatorName) {
            return new Trace(tenantId, tenantId, operatorName, false);
        }

        private static String trimToNull(String value) {
            if (value == null) {
                return null;
            }
            String trimmed = value.trim();
            return trimmed.isEmpty() ? null : trimmed;
        }
    }

    private final AssistantActionMapper actionMapper;
    private final AssistantRunMapper runMapper;
    /** 三批④：save_memory 撤回=记忆行属主删除（本模块内直达，不经 SPI） */
    private final AssistantMemoryService memoryService;
    /** 三批④：provider 工具撤回分派（按 tools() 含名找 provider，无 Spring 依赖收集） */
    private final com.smartdock.assistant.engine.core.ProviderToolRegistry providerRegistry;
    /** 写文件总板 v1.2 Q7-1：第四档自动改文件的撤回落点——把会话文件夹里的文件退回去 */
    private final WorkspaceFileService workspaceFileService;

    /**
     * 账本落行（EXECUTING 起步）返回原行与是否本次新建：
     * 幂等键已存在→读回原行（created=false，调用方按状态判定回执复述或拒绝重复触发）；
     * 异主冲突→403。
     */
    public record OpenResult(AssistantAction row, boolean created) {
    }

    /**
     * 历史/测试路径（G3ActionTest/RedteamCore8Test 等旧调用面）：不带放行方式，
     * release_mode 落空。
     */
    public OpenResult openExecution(String tenantId, Long userId, String runId, String threadId,
                                     String toolName, String argsJson, String idempotencyKey) {
        return openExecution(tenantId, userId, runId, threadId, toolName, argsJson, idempotencyKey, null);
    }

    /**
     * 三批③（2026-11-01）：带放行方式的落行——写操作审计主入口（release_mode=
     * confirm/once/auto/allow，由 AssistantActionLedgerHook 按建时快照判定后传入）。
     */
    public OpenResult openExecution(String tenantId, Long userId, String runId, String threadId,
                                     String toolName, String argsJson, String idempotencyKey,
                                     String releaseMode) {
        return openExecution(tenantId, userId, runId, threadId, toolName, argsJson, idempotencyKey,
            releaseMode, Trace.sameTenant(tenantId, null));
    }

    /**
     * Q22-1⑤：带跨租户留痕的落行。tenantId=被操作目标租户（跨租户写操作落目标租户，被操作单位
     * 管理员按本租户即可在审计页查到）；trace 带真实操作人/登录租户/平台管理员标记；旧调用方走
     * 8 参重载时自动按同租户补齐。
     */
    public OpenResult openExecution(String tenantId, Long userId, String runId, String threadId,
                                     String toolName, String argsJson, String idempotencyKey,
                                     String releaseMode, Trace trace) {
        Trace t = trace != null ? trace : Trace.sameTenant(tenantId, null);
        String targetTenant = t.targetTenantId() != null ? t.targetTenantId() : tenantId;
        String loginTenant = t.loginTenantId() != null ? t.loginTenantId() : targetTenant;
        AssistantAction row = new AssistantAction();
        row.setId(IdWorker.getId());
        row.setTenantId(targetTenant);
        row.setUserId(userId);
        row.setRunId(runId);
        row.setThreadId(threadId);
        row.setToolName(toolName);
        row.setArgsJson(argsJson);
        row.setStatus(STATUS_EXECUTING);
        row.setIdempotencyKey(idempotencyKey);
        row.setReleaseMode(releaseMode);
        row.setOperatorName(t.operatorName());
        row.setLoginTenantId(loginTenant);
        row.setTargetTenantId(targetTenant);
        row.setPlatformAdmin(t.platformAdmin() ? "1" : "0");
        int inserted = actionMapper.insertIgnoreKey(row);
        AssistantAction bound = actionMapper.selectByKey(idempotencyKey);
        if (bound != null && !bound.getUserId().equals(userId)) {
            throw new ServiceException("请求不合法（动作账本归属校验失败）", 403);
        }
        return new OpenResult(bound, inserted > 0);
    }

    /** 旧签名（纯摘要收口，无回执锚点）——既有调用面不变 */
    public void markDone(Long id, String summary) {
        markDone(id, summary, null);
    }

    /** 旧签名（纯摘要收口）——既有调用面不变 */
    public void markFailed(Long id, String summary) {
        markFailed(id, summary, null);
    }

    /**
     * 三批③：带回执锚点的收口——refId≠null 时结果摘要钉「（记录 #id）」尾段
     * （④撤回按尾段直读账本行；先拼后截会截掉尾段，见 {@link #withRefTail}）。
     */
    public void markDone(Long id, String summary, Long refId) {
        actionMapper.mark(id, STATUS_DONE, withRefTail(summary, refId));
    }

    /** 三批③：失败收口（refId 实际恒 null，签名与 markDone 对称） */
    public void markFailed(Long id, String summary, Long refId) {
        actionMapper.mark(id, STATUS_FAILED, withRefTail(summary, refId));
    }

    /**
     * 尾段顺序钉死（纯函数，列宽 500，单测锚点）：先按 500−尾段长 截正文，再拼尾段——
     * 总长恒 ≤500 且尾段完整（「（记录 #123）」整体落在结尾，可被撤回端解析）。
     */
    public static String withRefTail(String summary, Long refId) {
        String body = truncate(summary);
        if (refId == null) {
            return body;
        }
        String tail = "（记录 #" + refId + "）";
        if (body == null) {
            return tail;
        }
        int room = 500 - tail.length();
        if (room <= 0) {
            // 尾段自身超宽（雪花 id 19 位尾段 ~27 字符，实际不可达）——保尾段弃正文
            return tail;
        }
        return (body.length() > room ? body.substring(0, room) : body) + tail;
    }

    /**
     * G1 乙类#2：拒绝留痕（新行，幂等键=rej 前缀+toolCallId 防事件双发）。
     * 归属由调用方从会话反解传入（enricher 框架流线程无登录上下文）。
     */
    public void recordRejected(String tenantId, Long userId, String runId, String threadId,
                               String toolName, String toolCallId, String reason) {
        recordRejected(tenantId, userId, runId, threadId, toolName, toolCallId, reason, null);
    }

    /** Q22-1⑤：拒绝留痕同样支持跨租户留痕（trace 为空时目标租户=tenantId，查询侧回退 sys_user）。 */
    public void recordRejected(String tenantId, Long userId, String runId, String threadId,
                               String toolName, String toolCallId, String reason, Trace trace) {
        String targetTenant = trace != null && trace.targetTenantId() != null
            ? trace.targetTenantId() : tenantId;
        AssistantAction row = new AssistantAction();
        row.setId(IdWorker.getId());
        row.setTenantId(targetTenant);
        row.setUserId(userId);
        row.setRunId(runId);
        row.setThreadId(threadId);
        row.setToolName(toolName);
        row.setStatus(STATUS_REJECTED);
        row.setResultSummary(truncate(reason));
        row.setTargetTenantId(targetTenant);
        if (trace != null) {
            row.setLoginTenantId(trace.loginTenantId() != null ? trace.loginTenantId() : targetTenant);
            row.setOperatorName(trace.operatorName());
            row.setPlatformAdmin(trace.platformAdmin() ? "1" : "0");
        } else {
            row.setPlatformAdmin("0");
        }
        // 三审回修（P2）：键列宽 128，runId（客户端可控，最长 128）+toolCallId 拼接过长会
        // 插入报错被 enricher 吞成 warn=审计静默丢失——超长截断（实际 UUID 形态恒不触发）
        String key = "assistant:" + targetTenant + ":" + runId + ":rej:" + toolCallId;
        row.setIdempotencyKey(key.length() > 128 ? key.substring(0, 128) : key);
        actionMapper.insertRejected(row);
    }

    /** 按 run/thread 查账本（断线重连恢复数据源，spec §18） */
    public List<AssistantAction> listForUser(String tenantId, Long userId, String runId, String threadId) {
        return actionMapper.selectForUser(tenantId, userId, runId, threadId);
    }

    /** 按 id 精确取归属当前租户+用户的一行动作（撤回前只读守卫用；不走 LIMIT 列表） */
    public AssistantAction findOwnedAction(String tenantId, Long userId, Long actionId) {
        if (tenantId == null || tenantId.isBlank() || userId == null || actionId == null) {
            return null;
        }
        AssistantAction row = actionMapper.selectById(actionId);
        if (row == null || !tenantId.equals(row.getTenantId()) || !userId.equals(row.getUserId())) {
            return null;
        }
        return row;
    }

    /** 二站① AU-52：管理端运行记录分页（只读；argsJson 不出网——管理面只看动作与结果）
     * 2026-10-11 日常查询：keyword 模糊（动作/结果摘要/操作人）+ status + 时间范围，空串统一转 null */
    public List<com.smartdock.assistant.domain.model.AssistantActionLogVo> listLogForTenant(
        String tenantId, int limit, int offset, String keyword, String status, String beginTime, String endTime) {
        return actionMapper.selectLogPage(tenantId, limit, offset,
            blankToNull(keyword), blankToNull(status), blankToNull(beginTime), blankToNull(endTime));
    }

    /** 二站① AU-52：运行记录总数（与分页同条件口径） */
    public long countLogForTenant(String tenantId, String keyword, String status, String beginTime, String endTime) {
        return actionMapper.countForTenant(tenantId,
            blankToNull(keyword), blankToNull(status), blankToNull(beginTime), blankToNull(endTime));
    }

    /**
     * 三批③（2026-11-01）：写操作审计分页——四维筛选（成员昵称 keyword / 工具名 /
     * 放行方式 / 时间闭区间）；args_json 不出网（管理面只看动作与结果）。
     */
    public List<com.smartdock.assistant.domain.model.AssistantActionLogVo> listAuditForTenant(
        String tenantId, int limit, int offset, String keyword, String toolName,
        String releaseMode, String beginTime, String endTime) {
        return actionMapper.selectAuditPage(tenantId, limit, offset, blankToNull(keyword),
            blankToNull(toolName), blankToNull(releaseMode), blankToNull(beginTime), blankToNull(endTime));
    }

    /** 三批③：审计总数（与分页同条件口径，防筛选后 total 与行数对不上） */
    public long countAuditForTenant(String tenantId, String keyword, String toolName,
                                     String releaseMode, String beginTime, String endTime) {
        return actionMapper.countAuditForTenant(tenantId, blankToNull(keyword), blankToNull(toolName),
            blankToNull(releaseMode), blankToNull(beginTime), blankToNull(endTime));
    }

    /**
     * 三批③：审计 CSV 导出（与分页同筛选口径）：列=时间/成员/工具/放行方式/状态/结果摘要，
     * 无 args_json；BOM（Excel 兼容）+ csvCell 转义（照 AnalyticsService :1521-1540 口径）；
     * 5 万行上限，超限报错引导缩窗。
     */
    public byte[] exportAuditCsv(String tenantId, String keyword, String toolName,
                                 String releaseMode, String beginTime, String endTime) {
        List<com.smartdock.assistant.domain.model.AssistantActionLogVo> rows = actionMapper.selectAuditPage(
            tenantId, EXPORT_MAX_ROWS + 1, 0, blankToNull(keyword), blankToNull(toolName),
            blankToNull(releaseMode), blankToNull(beginTime), blankToNull(endTime));
        if (rows.size() > EXPORT_MAX_ROWS) {
            throw new ServiceException("匹配审计行 " + countAuditForTenant(tenantId, keyword, toolName,
                releaseMode, beginTime, endTime) + " 条超过导出上限 " + EXPORT_MAX_ROWS
                + "，请缩小时间范围或筛选条件后再导出");
        }
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        StringBuilder csv = new StringBuilder("\uFEFF"); // Excel 兼容 BOM
        csv.append("时间,成员,工具,放行方式,状态,结果摘要\r\n");
        for (com.smartdock.assistant.domain.model.AssistantActionLogVo r : rows) {
            String member = r.getOperatorName() != null && !r.getOperatorName().isBlank()
                ? r.getOperatorName() : (r.getUserName() == null ? "" : r.getUserName());
            if (Boolean.TRUE.equals(r.getPlatformAdmin()) && !member.isBlank()) {
                member = "平台管理员（" + member + "）";
            } else if (Boolean.TRUE.equals(r.getPlatformAdmin())) {
                member = "平台管理员";
            }
            csv.append(csvCell(r.getCreateTime() == null ? "" : fmt.format(r.getCreateTime()))).append(',')
                .append(csvCell(member)).append(',')
                .append(csvCell(r.getToolName() == null ? "" : r.getToolName())).append(',')
                .append(csvCell(com.smartdock.assistant.engine.core.AssistantReleaseMode.display(r.getReleaseMode()))).append(',')
                .append(csvCell(r.getStatus() == null ? "" : r.getStatus())).append(',')
                .append(csvCell(r.getResultSummary() == null ? "" : r.getResultSummary())).append("\r\n");
        }
        return csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** CSV 单元格转义（照 AnalyticsService.csvCell 同口径：公式注入防御 + 逗号/引号/换行包裹） */
    private static String csvCell(String value) {
        String v = value == null ? "" : value;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n")) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }

    /** 按 runId 反解归属（三审回修：G1 拒绝审计锚点——run 登记行全局唯一且首绑校验过归属；
     *  按 thread 裸查会话行在跨租户同 threadId 时会错挂租户） */
    public AssistantRun findRun(String runId) {
        return runMapper.selectByRunId(runId);
    }

    /**
     * 撤回资格判定（三批④，纯函数，单测锚点）：执行成功 + 有回执锚点 + 工具在可撤白名单。
     */
    public static boolean canRevoke(String status, Long refId, String toolName) {
        return STATUS_DONE.equals(status) && refId != null && REVOCABLE_TOOLS.contains(toolName);
    }

    /**
     * 账本 result_summary 尾段「（记录 #id）」直读 refId（纯函数，单测锚点）。
     * 尾段由 {@link #withRefTail} 钉死先截正文再拼尾段，恒完整落在结尾；无尾段/垃圾→null（不猜）。
     */
    public static Long parseRefId(String resultSummary) {
        if (resultSummary == null || resultSummary.isBlank()) {
            return null;
        }
        java.util.regex.Matcher m = REF_TAIL.matcher(resultSummary);
        try {
            return m.find() ? Long.parseLong(m.group(1)) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 完成帧数据源（三批④）：按 run_id 全局直查可撤行——不带租户条件（三类租户来源
     * 错位免疫，见 AssistantActionMapper.selectRevocableByRun 注释）；enricher 流线程直调。
     */
    public List<AssistantAction> listRevocableByRun(String runId) {
        if (runId == null || runId.isBlank()) {
            return List.of();
        }
        return actionMapper.selectRevocableByRun(runId, REVOCABLE_TOOLS);
    }

    /**
     * 第四档「自动改文件」收尾卡的数据源（写文件总板 v1.2 Q7-1）：按 run 取本轮自动改文件的行。
     * 与 {@link #listRevocableByRun} 是<b>两条查询</b>——可撤清单的 SQL 只认存记忆 / 建任务，写文件的行
     * 永远不在里面（第二轮多审 hy4fh P1-1：收尾卡原来从那条取行，所以第四档永远出不来这张卡）。
     */
    public List<AssistantAction> listFileAutoByRun(String runId) {
        if (runId == null || runId.isBlank()) {
            return List.of();
        }
        return actionMapper.selectFileAutoByRun(runId, AssistantAutonomyHolder.fileAutoTools());
    }

    /** 写文件落账行指回的「哪个文件的第几版」 */
    public record FileRef(String path, int version) {
    }

    /**
     * 从账本 result_summary 尾段「（文件 路径#vN）」读出文件与版本（纯函数，单测锚点）。
     * 没有尾段 / 垃圾 / 版本不是正数 → null（不猜）。
     */
    public static FileRef parseFileRef(String resultSummary) {
        if (resultSummary == null || resultSummary.isBlank()) {
            return null;
        }
        Matcher m = FILE_REF_TAIL.matcher(resultSummary);
        if (!m.find()) {
            return null;
        }
        try {
            int version = Integer.parseInt(m.group(2));
            return version >= 1 ? new FileRef(m.group(1), version) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 收尾卡里每一项怎么撤（纯函数，单测锚点）。行按 id 升序＝执行先后。
     *
     * <p>同一个文件只有<b>最后一次</b>改动能直接撤：更早的那次已经被后面的改动盖住，单独撤它会连后面的
     * 改动一起丢——那种标成不能直接撤，并告诉人去文件栏的「历史版本」里挑一版恢复。这次是新建的文件
     * （第 1 版）→ 拿掉；是覆盖 → 恢复成上一版。</p>
     */
    public static Map<Long, FileUndo> fileUndoPlan(List<AssistantAction> rows) {
        Map<String, Long> lastPerFile = new LinkedHashMap<>();
        for (AssistantAction r : rows) {
            FileRef f = parseFileRef(r.getResultSummary());
            if (f != null) {
                lastPerFile.merge(f.path(), r.getId(), Math::max);
            }
        }
        Map<Long, FileUndo> out = new LinkedHashMap<>();
        for (AssistantAction r : rows) {
            FileRef f = parseFileRef(r.getResultSummary());
            if (f == null) {
                out.put(r.getId(), FileUndo.none("no-file", "这一条没记下改的是哪个文件，撤不了；要退回请在文件栏的「历史版本」里挑一版恢复"));
            } else if (!lastPerFile.get(f.path()).equals(r.getId())) {
                out.put(r.getId(), FileUndo.none("superseded", "这个文件在后面又被改过，不能只撤这一条；要退回请在文件栏的「历史版本」里挑一版恢复"));
            } else {
                out.put(r.getId(), f.version() == 1 ? FileUndo.REMOVE : FileUndo.RESTORE);
            }
        }
        return out;
    }

    /** 可撤回/补做的写文件行：执行成功、待撤回或上次撤回失败；尾段能读出文件与版本 */
    private static FileRef fileRefOf(AssistantAction row) {
        String status = row.getStatus();
        boolean revocable = STATUS_DONE.equals(status) || STATUS_REVOKING.equals(status)
            || STATUS_REVOKE_FAILED.equals(status);
        if (!AssistantAutonomyHolder.isFileAutoTool(row.getToolName()) || !revocable) {
            return null;
        }
        return parseFileRef(row.getResultSummary());
    }

    /**
     * 撤回一次自动执行的操作（三批④，2026-11-01；14 号补偿重做，2026-12-10）。
     *
     * <p>租户源=controller 经 {@code ActiveScopeResolver→TenantContext} 解析出的生效租户
     * （平台管理员动态选中租户优先、登录回退；非平台强制登录租户），与 Q22-1⑤ 账本执行行
     * {@code tenant_id}（AgentFactory 建行时 fileTenantId=动态租户优先）同源；行归属不符
     * fail-closed 403（不误删）。</p>
     *
     * <p><b>为什么不再整套包事务</b>：业务动作里包含磁盘操作（文件退回），它跟数据库不可能同提交。
     * 原来的 {@code @Transactional} 只保证「库回滚」，盘上已经恢复的内容退不回去。现在改成三拍：
     * ① 先把行改成 {@link #STATUS_REVOKING} 并且这条 UPDATE 单独提交；② 再动业务对象；③ 成功才落 REVOKED。
     * 中间进程被杀，行停在 REVOKING，由 {@link #sweepPendingRevokes()} 补做；当场失败则退回 DONE，
     * 用户看到的是「没撤成」，不是「撤了一半」。</p>
     */
    public String revoke(String tenantId, Long userId, Long actionId) {
        AssistantAction row = actionMapper.selectById(actionId);
        if (row == null || !tenantId.equals(row.getTenantId()) || !userId.equals(row.getUserId())) {
            throw new ServiceException("无权撤回该操作", 403);
        }
        if (STATUS_REVOKED.equals(row.getStatus())) {
            throw new ServiceException("该操作已撤回过");
        }
        boolean retry = STATUS_REVOKING.equals(row.getStatus()) || STATUS_REVOKE_FAILED.equals(row.getStatus());
        FileRef file = fileRefOf(row);
        Long refId = parseRefId(row.getResultSummary());
        boolean revocable = file != null
            || (refId != null && REVOCABLE_TOOLS.contains(row.getToolName()) && (STATUS_DONE.equals(row.getStatus()) || retry));
        if (!revocable) {
            if (STATUS_FAILED.equals(row.getStatus()) || STATUS_REJECTED.equals(row.getStatus())) {
                throw new ServiceException("只有执行成功的操作能撤");
            }
            throw new ServiceException("该操作没有可撤回的业务对象");
        }
        // ① 先写「待撤回」：这条 UPDATE 不包事务，立刻落库。崩在下一步，巡检还能补。
        actionMapper.markRevoking(row.getId(), userId);
        String message;
        try {
            message = performRevoke(tenantId, userId, row, file, refId);
        } catch (RuntimeException e) {
            // 当场没撤成：退回 DONE（没动过就还是「能再点一次」），原样抛给人看
            actionMapper.markRevokeBack(row.getId());
            throw e;
        }
        // ③ 业务对象已经撤掉，才落「已撤回」
        actionMapper.markRevoked(row.getId(), userId);
        return message;
    }

    /** 撤回的业务动作本体（当场撤回与巡检补做共用一份，避免两条路写法分叉） */
    private String performRevoke(String tenantId, Long userId, AssistantAction row, FileRef file, Long refId) {
        if (file != null) {
            // 第四档自动改文件的撤回（写文件总板 v1.2 Q7-1）：把文件退回这次写入之前的样子。
            // 归属：账本行已核是本人的；storeFor 再核一遍这个会话确实是本人的（不是本人一律 404）。
            // 文件被后来改动过 / 已经不在了，由存储层拒绝（抛出即退回 DONE，REVOKED 不落，文件也不动）。
            // undoWrite 已改成幂等：巡检补做时「上次已经撤过」按成功算，不会因为版本号变了就误判。
            try {
                return workspaceFileService.undoAutoWrite(tenantId, userId, row.getThreadId(), file.path(), file.version());
            } catch (WorkspaceFileException e) {
                throw new ServiceException(e.getMessage(), e.status());
            }
        }
        if ("save_memory".equals(row.getToolName())) {
            // 记忆行删除：属主谓词在 SQL（删别人=0 行）；0 行=已不在（记忆页手删过）
            if (!memoryService.remove(tenantId, userId, refId)) {
                throw new ServiceException("这条记忆已经不在了（可能已在记忆页手动删除）");
            }
            return "已撤回";
        }
        com.smartdock.assistant.spi.BizToolProvider provider = findProvider(row.getToolName());
        if (provider == null) {
            throw new ServiceException("找不到该操作对应的功能模块，无法撤回");
        }
        com.smartdock.assistant.spi.BizToolCall call = new com.smartdock.assistant.spi.BizToolCall();
        call.setToolName(row.getToolName());
        call.setTenantId(tenantId);
        call.setUserId(userId);
        call.setThreadId(row.getThreadId());
        com.smartdock.assistant.spi.BizToolResult r = provider.revoke(row.getToolName(), refId, call);
        if (r == null || !r.isOk()) {
            throw new ServiceException(r == null || r.getMessage() == null ? "撤回失败，请稍后重试" : r.getMessage());
        }
        return "已撤回";
    }

    /**
     * 巡检补做「待撤回」（Q1-1·14）：每 2 分钟捞一次停在 REVOKING 超过 1 分钟的行——正常撤回是秒级的，
     * 停这么久只可能是进程在中间被杀。补做成功落 REVOKED；补不成落 REVOKE_FAILED 并写明原因，
     * 用户在页面上再点一次即可重试，不会永远停在「待撤回」。
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 120_000L)
    public void sweepPendingRevokes() {
        List<AssistantAction> rows;
        try {
            rows = actionMapper.selectRevoking(20);
        } catch (RuntimeException e) {
            log.warn("[AssistantAction] 待撤回巡检读取失败: {}", e.getMessage());
            return;
        }
        for (AssistantAction row : rows) {
            try {
                FileRef file = fileRefOf(row);
                Long refId = parseRefId(row.getResultSummary());
                if (file == null && (refId == null || !REVOCABLE_TOOLS.contains(row.getToolName()))) {
                    actionMapper.markRevokeFailed(row.getId(), "没有可撤回的业务对象（记录过期或格式不认识）");
                    continue;
                }
                performRevoke(row.getTenantId(), row.getUserId(), row, file, refId);
                actionMapper.markRevoked(row.getId(), row.getUserId());
                log.info("[AssistantAction] 待撤回已补做 id={} tool={}", row.getId(), row.getToolName());
            } catch (Exception e) {
                String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                if (reason.length() > 200) {
                    reason = reason.substring(0, 200) + "…";
                }
                actionMapper.markRevokeFailed(row.getId(), reason);
                log.warn("[AssistantAction] 待撤回补做失败 id={}: {}", row.getId(), reason);
            }
        }
    }

    /** 按 tools() 含名找 provider（撞名让位口径与注册侧一致：先到先得） */
    private com.smartdock.assistant.spi.BizToolProvider findProvider(String toolName) {
        for (com.smartdock.assistant.spi.BizToolProvider p : providerRegistry.providers()) {
            try {
                if (p.tools() != null && p.tools().stream().anyMatch(s -> s != null && toolName.equals(s.getName()))) {
                    return p;
                }
            } catch (Exception ignored) {
                // 单 provider tools() 异常不让位拖垮查找（注册侧同口径只 warn）
            }
        }
        return null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() > 500 ? s.substring(0, 500) : s;
    }
}
