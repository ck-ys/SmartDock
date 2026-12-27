package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.model.AssistantTodoItem;
import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.domain.model.AssistantRunIssue;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.AssistantFolderService;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.ConversationMetaService;
import com.smartdock.assistant.service.ConversationResumeService.ResumeResult;
import com.smartdock.assistant.service.ConversationResumeService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import com.smartdock.assistant.service.PersonalDataCleanupService;
import com.smartdock.assistant.service.PurgeService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import com.smartdock.assistant.service.SubagentRunControl;
import io.agentscope.core.agui.event.AguiEvent;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.R;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 助手会话/消息/动作账本端点（批G G2/G3，spec §18）。
 * 独立会话页（前端 E2 承接）与断线重连恢复（X-09/E5）的数据源。
 */
@Tag(name = "助手会话", description = "会话/消息/动作账本端点：独立会话页与断线重连恢复的数据源")
@Slf4j
@RestController
@RequestMapping("/assistant")
@RequiredArgsConstructor
public class AssistantConversationController extends BaseController {
    /** G1 乙类#5：停止生成走框架 ThreadSessionManager 定向 interrupt */
    private final io.agentscope.spring.boot.agui.common.ThreadSessionManager threadSessionManager;


    private static final com.fasterxml.jackson.databind.ObjectMapper OBJECT_MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    /** 7C-2：清人（七表 + agentscope 框架表 + 补偿队列） */
    private final PurgeService purgeService;
    /** 7C-1：run 台账（问题行查询 / 失联条件收尾） */
    private final RunLedgerService runLedgerService;
    private final AssistantActionService actionService;
    /** 业务批4 Q1：@ 候选读链（批3 微核心化：mentionCandidates 显式 userId, 无 Sa-Token 依赖） */
    private final org.springframework.beans.factory.ObjectProvider<com.smartdock.mission.service.TaskService> taskServiceProvider;
    /** 080/ISSUE-R13-3 修：清人后按 thread 清悬挂缓存/步骤缓冲（控制器收口避
     *  会话服务↔RunRecorder 循环依赖；旧会话服务已在批 7C-2 删除，收口仍保留） */
    private final com.smartdock.assistant.engine.persist.AssistantRunRecorder runRecorder;
    private final AssistantRunMapper runMapper;
    /** 题12 案1：结构化反问桥——停止生成时释放该线程挂起卡（工具线程不空等 240s） */
    private final com.smartdock.assistant.engine.core.AssistantAskUserBridge askUserBridge;
    /** ②（2026-10-31）：计划卡取消立即解锁——点「取消」当场清闸的信号仓 */
    private final com.smartdock.assistant.engine.core.AssistantPlanSignal planSignal;
    /** 多实例批 2：判断这轮 run 是不是落在别的活实例上（别再盲打本机内存） */
    private final com.smartdock.assistant.engine.core.AssistantInstanceContext instanceContext;
    /** 二审回修：停止端点条件收尾 run 时退回合，口径与收割器一致 */
    private final com.smartdock.assistant.infrastructure.AssistantDailyQuota dailyQuota;
    /** 四审回修（dsflash-P2-7）：直接注入，不再 SpringUtils.getBean + 失败回落钱包 */
    private final com.smartdock.assistant.service.AssistantUserQuotaService quotaLookup;
    /** 2026-11-17 结构治理批 Q5：attach 的「能不能续、拿哪条流」下沉到 Service，SSE 生命周期留本类 */
    private final ConversationResumeService resumeService;
    /** 7B Q2 ★：会话/消息只读查询（列表 / 按 thread / 历史消息） */
    private final ConversationQueryService conversationQueryService;
    /** 7B Q2 ★：会话元数据写（归档 / 重命名 / 恢复） */
    private final ConversationMetaService conversationMetaService;
    /** Q22/03C：activeScope 头校验 + 统一租户上下文（个人/团队·公司/租户三端） */
    private final ActiveScopeResolver scopeResolver;
    /** Q20-1：管理端清除用户会话走统一清理服务并落清理报告 */
    private final PersonalDataCleanupService personalDataCleanupService;
    /** 项目工作区契约 §3.8：列表带 folderId 时先校验项目归属（404 防探测 / 400 非正） */
    private final AssistantFolderService assistantFolderService;

    /** 子智能体级联停止端口（可选 Bean）：父会话停止时取消本实例持有的子体；无 Bean 时无操作 */
    private SubagentRunControl subagentRunControl;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSubagentRunControl(SubagentRunControl subagentRunControl) {
        this.subagentRunControl = subagentRunControl;
    }

    /** 退款口径（三审回修 dspro-P2-1）：credits 订阅租户建侧 tryTurn 本就跳过，退回合须同口径
     *  跳过（同 AssistantRunRecorder#refundIfWallet）；查不到模式按钱包口径退（fail-open）。 */
    private boolean creditsMode(String tenantId, Long userId) {
        try {
            return quotaLookup.billingAwareLimits(tenantId, userId).creditsMode();
        } catch (Exception ignore) {
            return false;
        }
    }

    /**
     * B 批题5「续看」（2026-10-27 拍板 甲案）：刷新/掉线后重新挂上进行中的回答流。
     *
     * <p>机制：该 thread 最新 run 仍 RUNNING 时，订阅 {@link com.smartdock.assistant.engine.core.AssistantRunStreamHub}
     * 的 replay 汇——先重放保留窗内全部已出网事件（重建进行中回答），再续播实时流直到终局帧。
     * 帧格式与 /agui/run 完全同源（同一出网最终视图、同一 JSON 形态），前端复用同一帧分发器。</p>
     *
     * <p>回退：run 不在跑/汇已逐出（终局超 5 分钟/进程重启过）→ 返回 JSON 业务错——
     * 前端回退到既有「轮询等终态再重放历史」路径，能力不倒退。保留窗溢出（超长单轮）
     * 时首帧补 dcs-resume-truncated 提示帧（头部内容稍后从历史消息看全文）。</p>
     *
     * <p>2026-11-17 结构治理批 Q5：判定与取流下沉 {@link ConversationResumeService}；
     * SSE 生命周期（停看/超时/订阅）仍在本类，Service 无状态。</p>
     */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping(value = "/conversation/attach")
    public ResponseEntity<?> attach(@RequestParam String threadId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        Long userId = ctx.userId();
        // 子会话只读：子 thread 不能当普通会话挂续看流，按 403 拒（不伪造 200）
        SubagentReadOnlyGuard.assertNotSubagentThread(tenantId, threadId);
        ResumeResult prep = resumeService.prepare(tenantId, userId, threadId);
        if (prep instanceof ResumeResult.Failed failed) {
            return ResponseEntity.ok(R.fail(failed.message()));
        }
        return openStream((ResumeResult.Ready) prep, tenantId, userId);
    }

    /** SSE 生命周期（留在 Controller）：建 emitter、挂停看回调、订阅出网；失败按 200 + R.fail 回退 */
    private ResponseEntity<?> openStream(ResumeResult.Ready ready, String tenantId, Long userId) {
        SseEmitter emitter = new SseEmitter(0L);
        // 三审回修（dsflash-P2-4）：原子引用替代裸数组——订阅线程/容器回调线程/控制器线程
        // 三处读写需 happens-before；统一停看入口
        AtomicReference<Disposable> watch = new AtomicReference<>();
        Runnable stopWatch = () -> {
            Disposable d = watch.get();
            if (d != null) {
                d.dispose();
            }
        };
        emitter.onCompletion(stopWatch);
        emitter.onTimeout(() -> {
            stopWatch.run();
            emitter.complete();
        });
        // 深审回修：send 之外的应用层异常（序列化/容器错）也 dispose——漏挂会让观众计数
        // 不减、孤儿判定失真（viewers 永不为零，弃链兜底被废）
        emitter.onError(ex -> stopWatch.run());
        try {
            // 三审回修（dsflash-P2-4）：replay 汇订阅即同步重放≤4096 帧（逐帧 Jackson+写响应）
            // ——移出控制器线程；重放期断连时 subscribe 尚未返回、旧写法引用未就位无法自停
            Flux<AguiEvent> flux = ready.flux().subscribeOn(Schedulers.boundedElastic());
            watch.set(flux.subscribe(
                event -> sendFrame(emitter, event, stopWatch),
                err -> {
                    log.warn("[AssistantAttach] run {} 续看流异常: {}", ready.runId(), err.getMessage());
                    emitter.completeWithError(err);
                },
                emitter::complete));
        } catch (Exception e) {
            return ResponseEntity.ok(R.fail("续看通道建立失败：" + e.getMessage()));
        }
        log.info("[AssistantAttach] run {} 续看挂载 tenant={} user={}", ready.runId(), tenantId, userId);
        // 显式 text/event-stream：ResponseEntity 裸包 SseEmitter 时 Spring 会落到默认
        // application/json 头（8090 实测），前端按 content-type 分流会把真流误判成 JSON 降级
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).body(emitter);
    }

    /** 单帧出网：客户端已断开时停订阅并收口响应（汇继续留驻给下一次 attach） */
    private static void sendFrame(SseEmitter emitter, AguiEvent event, Runnable stopWatch) {
        try {
            emitter.send(SseEmitter.event().data(OBJECT_MAPPER.writeValueAsString(event)));
        } catch (Exception e) {
            // Spring sendFailed 后后续 send 静默短路不再抛，必须在此主动收
            stopWatch.run();
            emitter.complete();
        }
    }

    /** 会话列表（180 天语义=清理 job 保证；perm=use；status=ACTIVE/ARCHIVED/ALL，默认 ACTIVE；folderId 可选=项目任务过滤；Q6 增 keyword/sort；Q10 增 unread） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/conversation/list")
    public TableDataInfo<AssistantConversation> conversations(
        @RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "20") int pageSize,
        @RequestParam(required = false) String status,
        @RequestParam(value = "folderId", required = false) Long folderId,
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) String sort) {
        // D-04：pageNum 设上界，防 (safePage-1)*safeSize int 溢出成负 OFFSET（PG 语法错 500）
        int safePage = Math.min(Math.max(1, pageNum), 100_000);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        String safeStatus = clampStatus(status);
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        if (folderId != null) {
            // 项目归属 / 非正校验：不存在 / 异主 404、≤0 400（契约 §3.8 防探测）
            assistantFolderService.requireOwned(ctx.tenantId(), ctx.userId(), folderId);
        }
        List<AssistantConversation> rows = conversationQueryService.listConversations(
            ctx.tenantId(), ctx.userId(), safeSize, (safePage - 1) * safeSize, safeStatus, folderId,
            keyword, sort);
        // 业务批4 Q4：回填 running（在途轮的会话刷新后仍标"生成中"）；与 lastRunStatus 同一次查询同源
        conversationQueryService.markRunState(rows, ctx.tenantId(), ctx.userId());
        // Q10：回填未读（仅后台轮次且晚于已读时间）
        conversationQueryService.markUnread(rows, ctx.tenantId(), ctx.userId());
        TableDataInfo<AssistantConversation> data = TableDataInfo.build(rows);
        data.setTotal(conversationQueryService.countConversations(
            ctx.tenantId(), ctx.userId(), safeStatus, folderId, keyword));
        return data;
    }

    /** 按 threadId 取本人会话（自动化通知深链：不在首屏 50 条里也能打开；Q10 回填 unread） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/conversation/by-thread")
    public R<AssistantConversation> byThread(@RequestParam String threadId) {
        // 7B：归属判定下沉（不存在与异主同判 null，防探测）；本类只留响应文案
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        AssistantConversation row = conversationQueryService.conversationByThreadOwned(
            ctx.tenantId(), ctx.userId(), threadId);
        if (row == null) {
            return R.fail("会话不存在或已清理");
        }
        conversationQueryService.markUnread(List.of(row), ctx.tenantId(), ctx.userId());
        return R.ok(row);
    }

    /** status 合法值收敛（批H P1-1）：ACTIVE/ARCHIVED/ALL 之外的输入一律按 ACTIVE */
    private static String clampStatus(String status) {
        if (status == null) {
            return "ACTIVE";
        }
        return switch (status.toUpperCase()) {
            case "ARCHIVED", "ALL" -> status.toUpperCase();
            default -> "ACTIVE";
        };
    }

    /**
     * @ 引用候选任务（业务批4 Q1，2026-10-12；批3 微核心化）：输入条 @ 拉「我相关的
     * 收集中任务」前 100 条（我发布的或指派给我的），行带 relation 关系标注——
     * 前端弹层同屏标注，治「@ 只认我发布的」歧义。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/mention-tasks")
    public R<List<Map<String, String>>> mentionTasks(
        @RequestParam(required = false) String keyword) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        Long meId = ctx.userId();
        List<Map<String, String>> rows = new java.util.ArrayList<>();
        com.smartdock.mission.service.TaskService taskService = taskServiceProvider.getIfAvailable();
        if (taskService == null) {
            // 三审 dsflash P2: 业务模块缺席时助手照常应答(空候选), 对齐"零编译强依赖"口径
            return R.ok(rows);
        }
        try {
            for (com.smartdock.mission.domain.Task t : taskService.mentionCandidates(
                keyword == null ? null : keyword.trim(), 100, meId)) {
                Map<String, String> row = new java.util.LinkedHashMap<>();
                row.put("missionId", String.valueOf(t.getId()));
                row.put("missionName", t.getTitle() == null ? "" : t.getTitle());
                row.put("relation", meId.equals(t.getPublisherUserId()) ? "我发布的" : "与我相关");
                rows.add(row);
            }
        } catch (Exception e) {
            log.warn("[mention-tasks] 候选拉取失败 tenant={} kw={}: {}", tenantId, keyword, e.getMessage());
        }
        return R.ok(rows);
    }

    /** 历史消息（本人会话；管理端看原文走审批通道=P2） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/conversation/{id}/messages")
    public R<List<AssistantMessage>> messages(@PathVariable Long id,
                                                  @RequestParam(defaultValue = "50") int limit,
                                                  @RequestParam(defaultValue = "1") int pageNum,
                                                  @RequestParam(defaultValue = "false") boolean tail,
                                                  @RequestParam(required = false) Long beforeId) {
        // AU-39(1008)：limit/pageNum 夹紧同 list 端点口径——0/负数直传会让 offset 为负，
        // PG LIMIT..OFFSET 语法错 500（用户看不出原因）
        int safeLimit = Math.min(Math.max(1, limit), 100);
        // D-04：pageNum 上界同 list 端点口径，防乘法溢出成负 OFFSET
        int safePage = Math.min(Math.max(1, pageNum), 100_000);
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        // 2026-12-01 查漏板 G11：「加载更早的消息」按 id 游标向前翻（优先于 tail/分页——
        // 长会话尾部 100 条之外的历史，此前界面上没有任何入口）
        if (beforeId != null && beforeId > 0) {
            return R.ok(conversationQueryService.listMessagesBefore(ctx.tenantId(),
                ctx.userId(), id, safeLimit, beforeId));
        }
        // 批A 二审 P1：tail=true 取最新 N 条（压缩重载/长会话打开——ASC 首页会截掉最新回答）
        return R.ok(tail
            ? conversationQueryService.listMessagesTail(ctx.tenantId(), ctx.userId(), id, safeLimit)
            : conversationQueryService.listMessages(ctx.tenantId(),
                ctx.userId(), id, safeLimit, (safePage - 1) * safeLimit));
    }

    /** 本人归档会话（软通道 status=ARCHIVED）；铁律#21：DELETE→POST 保持路径（2026-10-16 批17 Q4，前端已同步） */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-归档会话", businessType = BusinessType.DELETE)
    @PostMapping("/conversation/{id}")
    public R<Void> archive(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        conversationMetaService.archiveConversation(ctx.tenantId(), ctx.userId(), id);
        return R.ok();
    }

    /**
     * 会话问题行（2026-11-11 拍板 Q1-3/Q3-2）：「这轮为什么没回答」的历史还原源——
     * 刷新/换设备后按 messageId 把原因挂回对应回合。detail 已脱敏，普通用户看
     * code 映射人话，原文是否展开由前端按角色控制。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/conversation/{id}/issues")
    public R<List<AssistantRunIssue>> issues(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(runLedgerService.listRunIssues(ctx.tenantId(), ctx.userId(), id));
    }

    /**
     * 活体：按 runId 取最新问题行（空回答卡延时拉取，同追问侧车节奏）。run 归属
     * 与当前登录不符时按「无记录」返回（不区分不存在与无权——防探测，同 thread 首绑口径）。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/run/{runId}/issue")
    public R<AssistantRunIssue> runIssue(@PathVariable String runId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        Long userId = ctx.userId();
        AssistantRun run = runMapper.selectByRunId(runId);
        if (run == null || !tenantId.equals(run.getTenantId()) || !userId.equals(run.getUserId())) {
            return R.ok(null);
        }
        return R.ok(runLedgerService.latestRunIssue(tenantId, userId, runId));
    }

    /**
     * G1 乙类#5（Q4=A 查证成立即接）：停止生成=服务端真取消。框架 interrupt(userId, threadId)
     * 定向打断在跑 run（sessionId 维度，AGUI threadId 即 sessionId），终态秒级落 INTERRUPTED
     * 而非等 60s stall 收割。注意：断连仍不打断（interrupt-on-disconnect=false 是 HITL
     * 恢复链前提，P0 T4 实证）——只有用户显式点停止才走本端点。幂等：会话不在=无事发生。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @RepeatSubmit(interval = 1000)
    @Log(title = "AI助手-停止生成", businessType = BusinessType.OTHER)
    @PostMapping("/conversation/stop")
    public R<Void> stop(@RequestParam String threadId,
                        @RequestParam(required = false) String runId) {
        // 三审回修（dsflash/dspro）：租户口径与本文件其它端点同源（TenantHelper 动态优先），
        // 原用 LoginHelper 登录快照租户，超管切租户后 getSession 恒 miss=停止静默失效
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        Long userId = ctx.userId();
        // 子会话只读：停止请回父会话（子 thread 现状会静默 R.ok，这里改 403）
        SubagentReadOnlyGuard.assertWritable(tenantId, threadId);
        String rcUserId = "t:" + tenantId + ":" + userId;
        // 三审回修（三席共识 P1）：只对该 thread 最新 run 仍在 RUNNING 时打标+打断——
        // 盲打会把标记留给一个已终局的 run（残留=同 thread 下一轮被误判 user-stop）
        java.util.List<AssistantRun> latest =
            runMapper.selectByThread(tenantId, threadId, userId, 1);
        // 2026-12-01 查漏板 G1：前端点「立即」是「先停旧轮、再发新轮」，停请求可能晚到——
        // 带了 runId 且与最新一轮对不上时直接返回：不动新轮，连 ask 桥也不清（新轮可能正等人答）。
        if (!latest.isEmpty() && stopTargetsAnotherRun(latest.get(0).getRunId(), runId)) {
            return R.ok();
        }
        // 父会话停止：级联取消本实例持有的同父会话子体（tenant+userId+thread 三重过滤，防跨用户误停）
        try {
            if (subagentRunControl != null) {
                subagentRunControl.stopChildrenByParentThread(tenantId, userId, threadId);
            }
        } catch (Exception e) {
            log.warn("[AssistantStop] 级联停止子智能体失败 thread={} run={}: {}", threadId, runId, e.toString());
        }
        boolean running = !latest.isEmpty() && "RUNNING".equals(latest.get(0).getStatus());
        if (!running) {
            askUserBridge.cancelThread(bridgeTenant(tenantId), userId, threadId);
            return R.ok();
        }
        AssistantRun run = latest.get(0);
        String owner = run.getOwnerInstance();
        boolean ownedHere = owner == null || owner.isBlank() || owner.equals(instanceContext.current());
        // 三审回修（dspro-P1-2 / dsflash-P2-2）：owner 为空是升级期旧版本实例写的行，旧进程
        // 可能还在跑。收割器对这类行刻意留 30 分钟保护（AssistantRetentionJob），停止端点
        // 不能反着来——否则滚动升级时点停止会「谎报成功」：旧实例继续出字烧钱，本机还白退额度，
        // 随后 finish 条件落空留下 run=INTERRUPTED 却有完整回答的自相矛盾态。
        if (owner == null || owner.isBlank()) {
            java.util.Date ref = run.getLastEventAt() != null ? run.getLastEventAt() : run.getCreateTime();
            if (ref != null && System.currentTimeMillis() - ref.getTime() < 30L * 60 * 1000) {
                throw new org.dromara.common.core.exception.ServiceException(
                    "这轮可能还在旧版本服务上，最多 30 分钟内会自动收尾；请稍后刷新再试", 409);
            }
        }
        // 多实例批 2：这轮在另一台活实例上——本机没有它的 AgentSession，盲打就是假成功，
        // 必须回人话让用户刷新（LB 按 X-Thread-Id 粘回去后就能真的停）
        if (!ownedHere && instanceContext.isAlive(owner)) {
            throw new org.dromara.common.core.exception.ServiceException(
                "这轮回答在另一台服务上，刷新页面后再点停止", 409);
        }
        var session = threadSessionManager.getSession(rcUserId, threadId);
        // 二审回修（glm53-P1 / dspro-P2-7 / dsflash-P2-7）：走到这里只有两种「停不了」：
        // ①owner 已死（实例下线/重启，含固定 instance.id 重启后自己名下的旧进程）；
        // ②owner 是自己但本机会话没了（进程重启/会话被清）。两种情况 run 都真的断了，
        // 正确动作是条件迁移收尾 + 退回合 + 释放挂起卡，而不是假装 interrupt 成功、
        // 也不是回 409 把 RUNNING 幽灵行留给收割器（期间同 thread 新消息会被双 RUNNING 门挡）。
        if (!ownedHere || session.isEmpty()) {
            java.util.List<AssistantRun> closed =
                runLedgerService.finalizeStalledRun(tenantId, run.getRunId());
            if (!creditsMode(tenantId, userId)) {
                for (AssistantRun row : closed) {
                    dailyQuota.refundTurn(row.getTenantId(), row.getUserId());
                }
            }
            if (!closed.isEmpty()) {
                log.info("[AssistantStop] 本机已无在跑会话，条件收尾 run thread={} run={} 已退回合",
                    threadId, run.getRunId());
            }
            askUserBridge.cancelThread(bridgeTenant(tenantId), userId, threadId);
            return R.ok();
        }
        if (session.get().getAgent() instanceof io.agentscope.core.ReActAgent agent) {
            // 先打 run 级停止标记再 interrupt——优雅收尾事件流与自然完成无异，终局分类靠标记覆写
            com.smartdock.assistant.engine.persist.AssistantRunRecorder.markUserStop(run.getRunId());
            agent.interrupt(rcUserId, threadId);
            log.info("[AssistantStop] 服务端打断在跑 run thread={} run={} user={}",
                threadId, run.getRunId(), rcUserId);
        }
        // 题12 案1：停止后挂起的结构化反问已不可能被模型用上——立即按取消收尾释放工具线程。
        // 不释放的话：卡片留在屏上、作答端点还能「成功」，但 run 已终局=答案被静默吞掉
        askUserBridge.cancelThread(bridgeTenant(tenantId), userId, threadId);
        return R.ok();
    }

    /**
     * 停止目标判定（2026-12-01 查漏板 G1）：「立即发送」先停后发的停请求可能晚到，
     * 那时最新一轮已经是用户刚发的新消息。requestedRunId 为空=旧客户端，按最新一轮处理；
     * 带了且与最新一轮对不上=晚到的停旧轮请求，不得动最新一轮。
     */
    static boolean stopTargetsAnotherRun(String latestRunId, String requestedRunId) {
        return requestedRunId != null && !requestedRunId.isBlank()
            && latestRunId != null && !requestedRunId.equals(latestRunId);
    }

    /**
     * 四审回修（dspro-P2-6）：桥接的挂起卡按 ToolIdentity.from(user) 的登录快照租户登记，
     * 而 stop 的会话/run 行按动态租户查。超管切租户时两者不一致，按动态租户 cancelThread
     * 匹配不上，工具线程要等 240s 超时才释放。桥接调用统一回登录快照租户（查不到才回落）。
     */
    private String bridgeTenant(String fallback) {
        try {
            var user = LoginHelper.getLoginUser();
            return user != null && user.getTenantId() != null && !user.getTenantId().isBlank()
                ? user.getTenantId() : fallback;
        } catch (Exception ignore) {
            return fallback;
        }
    }

    /**
     * ②（2026-10-31 拍板）：计划卡取消立即解锁。原先点「取消」只收卡，服务端清闸要等
     * 下一条消息带 planDecision=cancel——用户取消后立刻让助手做写操作会被硬拒到下一条消息
     * 才放开。本端点点「取消」当场清闸；幂等（无 pending=无事发生恒 R.ok），失败兜底链路
     * （下一条消息 planDecision）原样保留。
     *
     * <p>归属三路：他租户/不存在=no-op R.ok（不暴露会话存在性）；同租户异主=403 人话；
     * 本人=清闸。会话行查找用动态优先租户（与 stop 同口径——超管切租户后会话行落动态租户）；
     * 清闸 owner 的租户=登录快照（与 PlanTools submit 的 ToolIdentity.from 同源，超管
     * 切换态下动态 B≠快照 A，用动态值 owner 匹配不上=清不掉）。</p>
     */
    @SaCheckPermission("smartdock:assistant:use")
    @RepeatSubmit(interval = 1000)
    @Log(title = "AI助手-取消计划", businessType = BusinessType.OTHER)
    @PostMapping("/plan/cancel")
    public R<Void> cancelPlan(@RequestParam String threadId,
                              @RequestParam(required = false) String planId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        // 子会话只读：计划取消只在父会话操作
        SubagentReadOnlyGuard.assertWritable(ctx.tenantId(), threadId);
        AssistantConversation conv = conversationQueryService.conversationByThread(
            ctx.tenantId(), threadId);
        Long me = ctx.userId();
        PlanCancelAction action = planCancelAction(conv == null ? null : conv.getUserId(), me);
        if (action == PlanCancelAction.FORBIDDEN) {
            throw new org.dromara.common.core.exception.ServiceException("这个会话不是你的，不能操作", 403);
        }
        if (action == PlanCancelAction.CLEAR) {
            // 清闸租户=登录快照（owner 三元组与 submit 同源，见方法 javadoc）；
            // planId 可选：带则只清这张卡，不带则兼容旧前端按 thread 清
            planSignal.decide(threadId, LoginHelper.getLoginUser().getTenantId(), me, planId, "cancelled");
        }
        // NOOP（他租户 threadId / 不存在）与 CLEAR 都恒 R.ok——端点幂等，无 pending 也无事发生
        return R.ok();
    }

    /**
     * 计划卡状态查询（多实例批 4）：前端另一标签页/另一实例轮询用。
     * 只返回 status + planId，不泄露计划正文；非本人会话一律 none（不暴露存在性）。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/plan/state")
    public R<com.smartdock.assistant.engine.core.AssistantPlanSignal.PlanState> planState(
        @RequestParam String threadId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        AssistantConversation conv = conversationQueryService.conversationByThread(
            ctx.tenantId(), threadId);
        if (conv == null || !conv.getUserId().equals(ctx.userId())) {
            return R.ok(new com.smartdock.assistant.engine.core.AssistantPlanSignal.PlanState("none", null));
        }
        return R.ok(planSignal.state(threadId));
    }

    /** 取消计划归属决策三态（纯函数，单测锚点） */
    public enum PlanCancelAction {
        /** 会话行不存在（他租户 threadId / 未创建）——幂等 no-op，不清闸 */
        NOOP,
        /** 会话属于别人——403 拒绝 */
        FORBIDDEN,
        /** 本人会话——执行清闸 */
        CLEAR
    }

    /** 归属决策纯函数：convOwner=null→NOOP；convOwner≠me→FORBIDDEN；本人→CLEAR */
    public static PlanCancelAction planCancelAction(Long convOwner, Long me) {
        if (convOwner == null) {
            return PlanCancelAction.NOOP;
        }
        return convOwner.equals(me) ? PlanCancelAction.CLEAR : PlanCancelAction.FORBIDDEN;
    }

    /** 当前会话 TODO 清单（ZCode 对齐 Q2，批A：前端打开会话时恢复状态面板分区） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/conversation/todo")
    public R<List<AssistantTodoItem>> todo(@RequestParam String threadId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(conversationQueryService.todoOf(ctx.tenantId(), ctx.userId(), threadId));
    }

    /**
     * 本会话最新一条回答的追问建议（批5 Q7-3）：前端 done 后延时拉一次，
     * 有生成结果替换静态池；messageId 为字符串（雪花 19 位，BigNumberSerializer 序列化），
     * 空=回退静态池。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/conversation/followups")
    public R<Map<String, Object>> followups(@RequestParam String threadId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        AssistantConversation conv = conversationQueryService.conversationByThread(ctx.tenantId(), threadId);
        // 归属校验（七席审查 P2 回修）：与 todoOf 同口径显式拒异主——latestAssistant 的
        // user_id 过滤只是兜底，纵深防御不留「复用去参即越权」的口
        if (conv == null || !conv.getUserId().equals(ctx.userId())) {
            return R.ok(Map.of("messageId", "0", "followups", List.of()));
        }
        AssistantMessage msg = conversationQueryService.latestAssistant(
            ctx.tenantId(), ctx.userId(), conv.getId());
        List<String> items = List.of();
        if (msg != null && msg.getFollowupSuggestions() != null && !msg.getFollowupSuggestions().isBlank()) {
            try {
                List<String> parsed = OBJECT_MAPPER.readValue(msg.getFollowupSuggestions(),
                    new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {});
                // 判空防 Map.of NPE（审查回修：readValue 对字面量 null 返回 null）
                if (parsed != null) {
                    items = parsed;
                }
            } catch (Exception e) {
                // 脏数据回退静态池——warn 留痕（审查回修：纯静默会让「库里有但前端不显示」取证瞎眼）
                log.warn("[AssistantFollowup] 追问列 JSON 脏数据回退静态池 msg={} raw={}",
                    msg.getId(), msg.getFollowupSuggestions(), e);
            }
        }
        return R.ok(Map.of("messageId", msg == null ? "0" : String.valueOf(msg.getId()), "followups", items));
    }

    /** 本人重命名会话（批D P2-7：title，1-60 字符；铁律#21：PATCH→POST 2026-10-16 批17 回修） */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-重命名会话", businessType = BusinessType.UPDATE)
    @PostMapping("/conversation/{id}/title")
    public R<Void> rename(@PathVariable Long id, @RequestBody Map<String, String> body) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        conversationMetaService.renameConversation(ctx.tenantId(), ctx.userId(), id, body.get("title"));
        return R.ok();
    }

    /** 恢复已归档会话（批D：ARCHIVED→ACTIVE） */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "AI助手-恢复会话", businessType = BusinessType.UPDATE)
    @PostMapping("/conversation/{id}/restore")
    public R<Void> restore(@PathVariable Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        conversationMetaService.restoreConversation(ctx.tenantId(), ctx.userId(), id);
        return R.ok();
    }

    /** 动作账本进度（断线重连恢复数据源，spec §18/X-09） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/action/list")
    public R<List<AssistantAction>> actions(@RequestParam(required = false) String runId,
                                                @RequestParam(required = false) String threadId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(actionService.listForUser(ctx.tenantId(), ctx.userId(), runId, threadId));
    }

    /** 管理端清除用户会话（GDPR 式五表事务+agentscope 框架表；perm=session:manage，S-19）；铁律#21：DELETE→POST（2026-10-16 批17 Q4） */
    @SaCheckPermission("smartdock:assistant:session:manage")
    @Log(title = "AI助手-清除用户会话", businessType = BusinessType.DELETE)
    @PostMapping("/admin/session/purge")
    public R<Integer> purge(@RequestParam Long userId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        // 080 修：先取 thread 清单（purgeUser 删行后就查不到了），事务提交后按清单清内存缓存
        List<String> threads = purgeService.threadIdsOfUser(tenantId, userId);
        // Q20-1：管理端清除走统一清理服务（记录清理报告、工作区文件清除、提交后清 agentscope 会话）
        PersonalDataCleanupService.CleanupOutcome outcome =
            personalDataCleanupService.cleanupAsOutcome(tenantId, userId, ctx.userId(), null);
        // 080 修：悬挂确认卡缓存（含 argsJson）+步骤缓冲按 thread 配对清理——被清用户
        // 数据不再驻留内存至进程重启
        runRecorder.evictPendingInterrupts(threads);
        runRecorder.evictStepBuffers(threads);
        return R.ok(outcome.total());
    }
}
