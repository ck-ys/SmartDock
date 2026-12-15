package com.smartdock.profile.event;

import com.smartdock.analytics.engine.AnalyticsRollupTrigger;
import com.smartdock.profile.ProfileEventPublisher;
import com.smartdock.profile.engine.ProfileEngineConfigService;
import com.smartdock.profile.engine.ProfileRecalcTrigger;
import com.smartdock.profile.identity.ProfileIdentityService;
import com.smartdock.profile.monitor.SelfMonitorEvents;
import com.smartdock.profile.mapper.ProfileEventMapper;
import com.smartdock.profile.protocol.ProfileSchemaService;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 事件发布实现: schema 校验 + 身份解析 + 幂等写入 + 主体登记 upsert。
 *
 * <p>单源口径(M1): 本类是 profile_event 的唯一写入咽喉——业务喂数/CSV 补录/管理端灌数
 * 全部经 {@link ProfileEventPublisher} 汇入此处, source 在 {@link #toEntity} 统一覆盖为
 * {@link ProfileSources#UNIFIED}, 下游(schema/身份/主体/触发器)天然同源。</p>
 *
 * <p>每条事件独立事务(REQUIRES_NEW)。不用方法级 {@code @Transactional} 的原因:
 * {@link #publishBatch} 若直接调用同类 {@link #publish}, Spring 代理不生效,
 * 外层事务会把整批事件绑在一起——单条坏数据会拖垮整批。这里用 TransactionTemplate
 * 显式开新事务, 单条失败只跳该条。</p>
 *
 * <p>协议/Schema/身份表尚未迁移的旧库: schema 查询与身份解析均按“放行/降级”
 * 处理, 不阻断主事件链路。</p>
 *
 * @author smartdock
 */
@Slf4j
@Service
public class ProfileEventServiceImpl implements ProfileEventPublisher {

    private final ProfileEventMapper eventMapper;
    private final ProfileEngineConfigService configService;
    private final ProfileSchemaService schemaService;
    private final ProfileIdentityService identityService;
    private final ProfileRecalcTrigger recalcTrigger;
    private final AnalyticsRollupTrigger analyticsRollupTrigger;
    private final com.smartdock.analytics.mapper.AnalyticsVisitorFirstSeenMapper firstSeenMapper;
    private final ModuleGate moduleGate;
    private final TransactionTemplate requiresNew;

    public ProfileEventServiceImpl(ProfileEventMapper eventMapper,
                                   ProfileEngineConfigService configService,
                                   ProfileSchemaService schemaService,
                                   ProfileIdentityService identityService,
                                   ProfileRecalcTrigger recalcTrigger,
                                   AnalyticsRollupTrigger analyticsRollupTrigger,
                                   com.smartdock.analytics.mapper.AnalyticsVisitorFirstSeenMapper firstSeenMapper,
                                   ModuleGate moduleGate,
                                   PlatformTransactionManager transactionManager) {
        this.eventMapper = eventMapper;
        this.configService = configService;
        this.schemaService = schemaService;
        this.identityService = identityService;
        this.recalcTrigger = recalcTrigger;
        this.analyticsRollupTrigger = analyticsRollupTrigger;
        this.firstSeenMapper = firstSeenMapper;
        this.moduleGate = moduleGate;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public boolean publish(ProfileEventBo bo) {
        return publishWithOutcome(bo) == ProfilePublishOutcome.ACCEPTED;
    }

    @Override
    public ProfilePublishOutcome publishWithOutcome(ProfileEventBo bo) {
        return publishInternal(bo, false);
    }

    /**
     * 自监控口径(单源重构 C 片): 写账本与主体登记, 跳过分数重算触发器。
     * 三审回修(E 片): 自监控事件已进会话/汇总口径, 汇总触发器必须跟上——
     * 否则首屏 KPI 一半实时(采用度直读事件表)、一半滞后到次日(会话表), 同屏两套时间基准。
     * 登录仍然不触发分数重算(保持安静)。
     */
    @Override
    public boolean publishQuiet(ProfileEventBo bo) {
        // 自监控开关必须按调用线程的租户判定: 延迟到 afterCommit 时 dynamic 租户上下文已被清理
        String eventName = firstNonBlank(bo.getEventName(), bo.getEventType());
        if (SelfMonitorEvents.isSelfMonitor(eventName)
            && !configService.selfMonitorEnabled(currentTenant(), ProfileSources.UNIFIED)) {
            return false;
        }
        return publishInternal(bo, true) == ProfilePublishOutcome.ACCEPTED;
    }

    /**
     * 小修包件5(孤儿事件防线): 业务事务里发事件, 外层回滚会把已落账的事件变成孤儿
     * (账本是 REQUIRES_NEW, 先于外层提交)。挂到 afterCommit 再写账本, 语义=「事务成了才记账」;
     * 非事务上下文直写, 行为不变。
     *
     * <p>三席回修(dspro P1-1): 事件必须在<b>调用线程</b>定型——afterCommit 执行时
     * {@code TenantHelper.dynamic} 的租户 ThreadLocal 已被 finally 清掉, 延迟到那时解析
     * 会把事件写进操作者自己的租户(跨租户污染), 缺省发生时间也会漂移。因此租户/长度校验/
     * Schema 校验/身份解析全部提前到 {@link #prepare}, afterCommit 只做写入。</p>
     *
     * <p>返回值契约(三席回修 dspro P1-2): 非事务上下文 true=已落账、false=重复(同步判定);
     * 事务上下文 true=已受理(外层提交后写入, 重复也在提交后才判——调用方拿到的 false 只代表
     * "已判定重复"的老口径), 无效事件(缺字段/超长/Schema 不过)在调用线程同步抛错。</p>
     */
    private ProfilePublishOutcome publishInternal(ProfileEventBo bo, boolean quiet) {
        String tenant = currentTenant();
        try {
            if (!moduleGate.isEnabled(tenant, ModuleKeys.PROFILE)) {
                log.warn("[MODULE_SKIP] profile_event tenant={} module=profile uid={}", tenant, bo.getEventUid());
                return ProfilePublishOutcome.MODULE_DISABLED;
            }
        } catch (ModuleGateException e) {
            // 读不到模块状态 fail-closed：不写画像数据，但绝不阻断业务主流程
            log.warn("[MODULE_SKIP] profile_event tenant={} module=profile uid={} state unavailable",
                tenant, bo.getEventUid(), e);
            return ProfilePublishOutcome.MODULE_DISABLED;
        }
        PreparedEvent prepared = prepare(bo);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        if (quiet) {
                            writeQuiet(prepared);
                        } else {
                            write(prepared);
                        }
                    } catch (Exception e) {
                        // 三席回修(glm53 P2-3): 打全栈——只打 message 时这类静默丢事件查不到根因
                        log.error("[Profile] afterCommit publish failed uid={}", prepared.event().getEventUid(), e);
                    }
                }
            });
            return ProfilePublishOutcome.ACCEPTED;
        }
        return (quiet ? writeQuiet(prepared) : write(prepared))
            ? ProfilePublishOutcome.ACCEPTED : ProfilePublishOutcome.DUPLICATE;
    }

    private boolean write(PreparedEvent prepared) {
        ProfileEvent written = writePrepared(prepared);
        if (written == null) {
            return false;
        }
        afterWritten(written);
        return true;
    }

    private boolean writeQuiet(PreparedEvent prepared) {
        ProfileEvent written = writePrepared(prepared);
        if (written == null) {
            return false;
        }
        try {
            analyticsRollupTrigger.onEvent(written.getTenantId(), written.getSource(), written.getOccurredTime());
        } catch (Exception e) {
            // 汇总调度失败不影响事件账本(夜间兜底任务会补昨天+今天)
            log.warn("[Profile] quiet rollup schedule failed source={} err={}", written.getSource(), e.getMessage());
        }
        return true;
    }

    @Override
    public int publishBatch(List<ProfileEventBo> events) {
        if (events == null || events.isEmpty()) {
            return 0;
        }
        int written = 0;
        for (ProfileEventBo bo : events) {
            try {
                // 逐条隔离——坏数据(超长/缺字段)只跳过该条, 不拖累整批
                if (publish(bo)) {
                    written++;
                }
            } catch (Exception e) {
                log.warn("[Profile] event publish skipped uid={} : {}", bo.getEventUid(), e.getMessage());
            }
        }
        return written;
    }

    /**
     * 管理端灌数: 区分「重复」与「校验失败」, 避免把坏数据误报成幂等命中。
     *
     * <p>三席复审(dsflash P2-1): 本方法<b>同步写入</b>, 不走 afterCommit 延发——返回的
     * written/duplicated 必须是真实落库结果。因此只允许在无事务的调用方使用(现唯一入口=
     * 管理端灌数接口); 若将来在业务事务里复用它, 又会回到"外层回滚、事件已落"的孤儿形态,
     * 届时须改走 {@link #publishBatch}。</p>
     */
    @Override
    public Map<String, Object> publishBatchDetailed(List<ProfileEventBo> events) {
        int written = 0;
        int duplicated = 0;
        List<Map<String, String>> failures = new ArrayList<>();
        if (events != null) {
            for (ProfileEventBo bo : events) {
                try {
                    ProfileEvent event = writePrepared(prepare(bo));
                    if (event == null) {
                        duplicated++;
                        continue;
                    }
                    written++;
                    afterWritten(event);
                } catch (Exception e) {
                    Map<String, String> failure = new LinkedHashMap<>();
                    failure.put("eventUid", String.valueOf(bo.getEventUid()));
                    failure.put("reason", String.valueOf(e.getMessage()));
                    failures.add(failure);
                    log.warn("[Profile] event publish skipped uid={} : {}", bo.getEventUid(), e.getMessage());
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("received", events == null ? 0 : events.size());
        out.put("written", written);
        out.put("duplicated", duplicated);
        out.put("skipped", failures.size());
        out.put("failures", failures);
        return out;
    }

    /**
     * 事件定型: 租户/时间戳/长度校验/Schema 校验/身份解析——全部在调用线程完成。
     *
     * <p>批10 顺手修(双连接收敛): schema 校验与身份解析不开事件事务——
     * 身份解析自身是 REQUIRES_NEW, 嵌在事件事务里同一事件会同时占两条连接,
     * 批量导入时连接池翻倍占用。现在身份链接与事件账本是先后两个独立短事务:
     * 两步之间崩溃只丢索引不丢账本, 下一条事件会补链接。</p>
     */
    private PreparedEvent prepare(ProfileEventBo bo) {
        ProfileEvent e = toEntity(bo);

        // 已注册 schema 才校验; 未注册/旧库/解析失败一律放行
        List<String> schemaErrors = schemaService.validate(e.getTenantId(), e.getSource(), e.getEventName(),
            e.getSchemaVersion(), bo.getProps(), bo.getContext(), bo.getTraits());
        if (!schemaErrors.isEmpty()) {
            throw new IllegalArgumentException("profile event schema invalid: " + String.join("; ", schemaErrors));
        }

        // 身份解析失败不阻断事件(链接表是索引, 事件是账本); 下一条事件会再补
        // 三席复审(dsflash P2-3): resolveAndLink 自身是 REQUIRES_NEW, 这里在调用线程执行——
        // 外层业务回滚时链接表可能已落账。身份图谱按"索引"语义允许先于账本提交(下条事件复用)。
        e.setSubjectId(resolveCanonicalSubject(e, bo));
        return new PreparedEvent(e, bo);
    }

    /**
     * 幂等写账本 + 两条旁路写(主体登记/首见物化)。
     *
     * <p>批末回修(dspro P1-1): 两条旁路写必须在账本事务提交之后执行——
     * 之前它们与账本同事务且各自 catch, 一条语句失败会把 PG 事务置为 aborted,
     * COMMIT 静默变 ROLLBACK: 账本丢行而 publish 仍返回成功。</p>
     *
     * <p>三席回修(dspro P0): 旁路写移出账本事务后, 在 afterCommit 阶段会落到"已提交但
     * 仍绑在调用线程"的外层连接上(Spring 明示 afterCommit 里不带新事务的写仍参与原事务,
     * 且不会再有提交), cleanup 时连接按脏状态回滚——账本成功、主体索引与首见永久丢失。
     * {@link #runSideWrite} 在事务/afterCommit 上下文各自开独立短事务, 非事务上下文保持
     * 自动提交, 语义仍是"旁路失败只丢索引, 下一条事件会再补"。</p>
     *
     * <p>三席复审(dsflash P2-2): afterCommit 阶段外层连接被挂起但仍占池直到 cleanup,
     * 本方法是 3 个串行短事务(账本+旁路×2), 单线程峰值 2 条连接——连接池须 ≥2
     * (Hikari 默认 10, 本仓未缩小)。</p>
     */
    private ProfileEvent writePrepared(PreparedEvent prepared) {
        ProfileEvent e = prepared.event();
        ProfileEvent inserted = requiresNew.execute(status -> {
            int rows = eventMapper.insertIgnore(e);
            return rows == 0 ? null : e;
        });
        if (inserted == null) {
            return null;
        }
        runSideWrite(() -> upsertSubject(inserted, prepared.bo()));
        // E 片统一事件流口径: 首见=该用户键的首次使用(登录也是使用)——
        // 持续使用分析/首周激活都以它为分母。C 片曾按自监控跳过(防登录污染 web 访客指标),
        // 访客指标退役后该守卫反转, 存量库由重建补齐
        runSideWrite(() -> upsertFirstSeen(inserted));
        return inserted;
    }

    /** 旁路写: 事务/afterCommit 上下文必须独立短事务(原因见 writePrepared 注释), 非事务上下文直写。
     *  三席复审边界提醒: 判据是"同步是否活跃", 若未来有人在 afterCompletion(同步已清、外层连接
     *  尚未 cleanup)里调用发布, 会走直写并被回滚——发布入口只应出现在业务代码或 afterCommit。 */
    private void runSideWrite(Runnable write) {
        try {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                requiresNew.executeWithoutResult(status -> write.run());
            } else {
                write.run();
            }
        } catch (Exception ex) {
            log.warn("[Profile] side write failed (non-fatal) err={}", ex.getMessage());
        }
    }

    /** 定型后的事件与其原始入参(旁路写要用 traits/displayName 元数据)。 */
    private record PreparedEvent(ProfileEvent event, ProfileEventBo bo) {
    }

    /**
     * 批10 Q7: 访客首见物化增量维护——键口径与原全表聚合完全一致
     * (COALESCE(NULLIF(anonymous_id,''), subject_id)), LEAST 只降不升。
     * 失败不阻断事件账本, 重建侧有兜底(物化表缺行=按老访客处理, 下一条同访客事件会补)。
     */
    private void upsertFirstSeen(ProfileEvent e) {
        try {
            String visitorKey = visitorKeyOf(e.getAnonymousId(), e.getSubjectId());
            if (StringUtils.isNotBlank(visitorKey)) {
                firstSeenMapper.upsert(e.getTenantId(), e.getSource(), visitorKey, e.getOccurredTime());
            }
        } catch (Exception ex) {
            log.warn("[Profile] visitor first-seen upsert failed (non-fatal) visitor={} err={}",
                e.getSubjectId(), ex.getMessage());
        }
    }

    /**
     * 访客键口径(包内可见供单测锚定): 与 SQL 侧
     * COALESCE(NULLIF(anonymous_id, ''), subject_id) 一字不差——两侧口径漂移会让
     * 新访客判定在新旧实现间产生差异。
     */
    static String visitorKeyOf(String anonymousId, String subjectId) {
        return StringUtils.isNotBlank(anonymousId) ? anonymousId : subjectId;
    }

    /** 事务提交后再异步重算(带事件发生时间, 迟到事件会把重建窗口拉宽到所在自然日), 避免异步线程读到未提交事件。 */
    private void afterWritten(ProfileEvent written) {
        try {
            recalcTrigger.onEvent(written.getTenantId(), written.getSource(),
                written.getSubjectType(), written.getSubjectId());
            analyticsRollupTrigger.onEvent(written.getTenantId(), written.getSource(), written.getOccurredTime());
        } catch (Exception e) {
            // 自动重算/汇总调度失败不影响事件账本
            log.warn("[Profile] auto recalc schedule failed subject={} err={}",
                written.getSubjectId(), e.getMessage());
        }
    }

    private String resolveCanonicalSubject(ProfileEvent e, ProfileEventBo bo) {
        Map<String, String> identifiers = new LinkedHashMap<>();
        if (bo.getIdentifiers() != null) {
            bo.getIdentifiers().forEach((key, value) -> {
                if (StringUtils.isNotBlank(key) && StringUtils.isNotBlank(value)) {
                    identifiers.put(key, value);
                }
            });
        }
        if ("user".equals(e.getSubjectType()) && StringUtils.isNotBlank(e.getSubjectId())
            && !e.getSubjectId().equals(e.getAnonymousId())) {
            identifiers.putIfAbsent("user_id", e.getSubjectId());
        }
        if (StringUtils.isNotBlank(e.getAnonymousId())) {
            identifiers.putIfAbsent("anonymous_id", e.getAnonymousId());
        }
        try {
            return identityService.resolveAndLink(e.getTenantId(), e.getSource(), e.getSubjectType(),
                e.getSubjectId(), identifiers);
        } catch (Exception ex) {
            log.warn("[Profile] identity resolve failed (non-fatal) subject={} err={}",
                e.getSubjectId(), ex.getMessage());
            return e.getSubjectId();
        }
    }

    private ProfileEvent toEntity(ProfileEventBo bo) {
        // M1 单源口径: source 兼容保留但统一收口——无论调用方传什么都归入唯一内置源,
        // 配置(维度/规则/Schema)与数据永远只有一套; 传空/超长不再拒收(见 docs/profile-integration.md)
        String eventName = firstNonBlank(bo.getEventName(), bo.getEventType());
        String eventType = firstNonBlank(bo.getEventType(), bo.getEventName());
        if (StringUtils.isBlank(eventName)) {
            throw new IllegalArgumentException("profile event eventName/eventType is required");
        }
        if (StringUtils.isBlank(bo.getEventUid())) {
            throw new IllegalArgumentException("profile event eventUid is required (idempotency key)");
        }
        if (StringUtils.isBlank(bo.getSubjectId())) {
            throw new IllegalArgumentException("profile event subjectId is required");
        }
        // B 片三审回修: 入库前统一 normalize(去空白/缺省 user)——配置侧已按 normalize 分套,
        // 事件侧存原值会造出 " user"/"Member" 影子命名空间(配置命中但快照/复核挂在另一个键上)
        String subjectType = com.smartdock.profile.engine.SubjectTypes.normalize(bo.getSubjectType());
        String schemaVersion = StringUtils.isBlank(bo.getSchemaVersion()) ? "1-0-0" : bo.getSchemaVersion().trim();
        // 与 DDL 长度对齐——超长值在 PG 22001 之前拦下, 报可读错误
        // (subjectName 除外: 可选字段走 upsert 侧截断; source 已被单源收口不再校验)
        checkLen("eventName", eventName, 64);
        checkLen("eventType", eventType, 64);
        checkLen("eventUid", bo.getEventUid(), 128);
        checkLen("subjectType", subjectType, 32);
        checkLen("subjectId", bo.getSubjectId(), 64);
        // 纯空白归一为 null: 访客键 SQL 口径是 NULLIF(anonymous_id,'') 不认空格, 写入侧先归一防两侧分叉
        String anonymousId = bo.getAnonymousId() == null ? null : bo.getAnonymousId().trim();
        if (anonymousId != null && anonymousId.isEmpty()) {
            anonymousId = null;
        }
        checkLen("anonymousId", anonymousId, 128);
        checkLen("sessionId", bo.getSessionId(), 128);
        checkLen("schemaVersion", schemaVersion, 32);

        ProfileEvent e = new ProfileEvent();
        e.setEventId(IdWorker.getId());
        e.setTenantId(currentTenant());
        e.setSource(ProfileSources.UNIFIED);
        e.setEventType(eventType);
        e.setEventName(eventName);
        e.setEventUid(bo.getEventUid());
        e.setSubjectType(subjectType);
        e.setSubjectId(bo.getSubjectId());
        e.setAnonymousId(anonymousId);
        e.setSessionId(bo.getSessionId());
        e.setSchemaVersion(schemaVersion);
        e.setOccurredTime(bo.getOccurredTime() != null ? bo.getOccurredTime() : new Date());
        // 落库时钟统一走 JVM: create_time 若交 CURRENT_TIMESTAMP(DB 钟)会与会话重建的
        // finished_at(JVM 钟)跨钟比较, 双实例去重/积压口径在两钟有偏差的环境里失真
        e.setCreateTime(new Date());
        e.setProps(toJson(bo.getProps()));
        e.setContext(toJson(bo.getContext()));
        e.setTraits(toJson(bo.getTraits()));
        e.setIdentifiers(toJson(storedIdentifiers(bo, subjectType)));
        return e;
    }

    /**
     * 事件行里保留的标识符快照: 调用方显式传入的 + 由 subject 推导的。
     * 登录事件的 user_id 保持“登录前的原始值”, 规范化后的主体 ID 单独落在 subject_id。
     */
    private Map<String, String> storedIdentifiers(ProfileEventBo bo, String subjectType) {
        Map<String, String> ids = new LinkedHashMap<>();
        if (bo.getIdentifiers() != null) {
            bo.getIdentifiers().forEach((key, value) -> {
                if (StringUtils.isNotBlank(key) && StringUtils.isNotBlank(value)) {
                    ids.put(key, value);
                }
            });
        }
        if ("user".equals(subjectType) && StringUtils.isNotBlank(bo.getSubjectId())
            && !bo.getSubjectId().equals(bo.getAnonymousId())) {
            ids.putIfAbsent("user_id", bo.getSubjectId());
        }
        if (StringUtils.isNotBlank(bo.getAnonymousId())) {
            ids.putIfAbsent("anonymous_id", bo.getAnonymousId());
        }
        return ids;
    }

    private void upsertSubject(ProfileEvent e, ProfileEventBo bo) {
        try {
            ProfileSubject s = new ProfileSubject();
            s.setId(IdWorker.getId());
            s.setTenantId(e.getTenantId());
            s.setSource(e.getSource());
            s.setSubjectType(e.getSubjectType());
            s.setSubjectId(e.getSubjectId());
            s.setDisplayName(resolveDisplayName(bo));
            s.setFirstEventTime(e.getOccurredTime());
            s.setLastEventTime(e.getOccurredTime());
            s.setProperties(toJson(bo.getTraits()));
            eventMapper.upsertSubject(s);
        } catch (Exception ex) {
            // 主体登记失败不阻断事件(事件是账本, 登记是索引; 下一条事件会再补)
            log.warn("[Profile] subject upsert failed (non-fatal) subject={} err={}",
                e.getSubjectId(), ex.getMessage());
        }
    }

    private String resolveDisplayName(ProfileEventBo bo) {
        String displayName = bo.getSubjectName();
        if (StringUtils.isBlank(displayName) && bo.getTraits() != null) {
            Object name = bo.getTraits().get("name");
            if (name == null) {
                name = bo.getTraits().get("nickName");
            }
            if (name == null) {
                name = bo.getTraits().get("displayName");
            }
            if (name != null && StringUtils.isNotBlank(String.valueOf(name))) {
                displayName = String.valueOf(name);
            }
        }
        // 超长显示名截断而非拒件: 可选元数据不值得拖累事件本体
        return displayName != null && displayName.length() > 128
            ? displayName.substring(0, 128) : displayName;
    }

    private String toJson(Map<String, ?> map) {
        return JsonUtils.toJsonString(map == null || map.isEmpty() ? Map.of() : map);
    }

    private String firstNonBlank(String first, String second) {
        return StringUtils.isNotBlank(first) ? first : second;
    }

    private void checkLen(String field, String value, int max) {
        if (value != null && value.length() > max) {
            throw new IllegalArgumentException("profile event " + field + " exceeds max length " + max);
        }
    }

    private String currentTenant() {
        // 口径对齐租户拦截器(dynamic > static), LoginHelper 兜底
        try {
            String t = TenantHelper.getTenantId();
            if (StringUtils.isNotBlank(t)) {
                return t;
            }
        } catch (Exception ignored) {
            // 无租户上下文
        }
        String login = LoginHelper.getTenantId();
        // 批11 回修(终审 P1): LoginHelper 不抛异常只回 null——死 catch 导致静默 null
        if (login != null && !login.isBlank()) {
            return login;
        }
        return com.smartdock.profile.engine.ProfileTenantContext.require();
    }
}
