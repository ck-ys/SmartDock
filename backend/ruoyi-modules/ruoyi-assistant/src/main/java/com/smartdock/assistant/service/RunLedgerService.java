package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.gateway.InstanceIdentityGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.domain.model.AssistantRunIssue;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunIssueMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.assistant.support.AssistantRunIssues;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * run 台账（批 7 · 7C-1，2026-11-20 拍板 Q1 ★ 案 1 + 批主审计修正 Q3）。
 *
 * <p><b>纯搬移</b>：16 个方法与 {@code AssistantConversationService} 原同名方法逐行一致
 * （SQL 全在 mapper 上，本类只做编排）。三处语义承重，改之前先看注释：
 * ① {@link #registerRun} 的归属校验（runId 异主 403）；
 * ② {@link #persistUserRound} 的三步同事务 + 线程发送锁顺序（先锁再插行再查在途，
 *    READ COMMITTED 下换顺序会让两个并发事务双双过门）；
 * ③ {@link #recordRunIssue} 自吞异常（问题行是锦上添花，绝不连坐终态链）。</p>
 *
 * <p><b>为什么 persistUserRound 在这里而不是 MessageWriteService</b>（批主审计 Q3 修正）：
 * 它做的是 thread 发送锁 → 首绑 → run 登记 → 在途计数 → 落 user 消息，五步里四步是台账；
 * 落在消息写服务会让「一轮的准入判定」与「一轮的三表写」分居两地，读代码的人要在两个类之间
 * 拼出并发语义。user 消息本身经 {@link MessageWriteService#appendUserMessage} 落库。</p>
 *
 * <p><b>跨线依赖</b>：归属实例 id 经 {@link InstanceIdentityGateway} 读（规则 8 禁 import legacy，
 * 实例身份整套仍在引擎侧）；PII 脱敏走新根 {@link AssistantPiiFilter}。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RunLedgerService {

    private final AssistantConversationMapper conversationMapper;
    private final AssistantMessageMapper messageMapper;
    private final AssistantRunMapper runMapper;
    private final AssistantRunIssueMapper issueMapper;
    private final AssistantPiiFilter piiFilter;
    private final InstanceIdentityGateway instanceIdentity;
    private final MessageWriteService messageWriteService;
    /** 项目工作区解析（契约 §3.9）：首句落库前校验项目归属/归档，并返回本轮工作区作用域 */
    private final AssistantWorkspaceScopeResolver scopeResolver;
    /** 项目任务补挂前磁盘空目录复核（s/<tenant>/<user>/<threadId>） */
    private final WorkspaceManager workspaceManager;

    /** 专家绑定校验（专家模式一期；必须注入——缺了这个 bean 启动就失败，免得用户选了专家却静默按普通会话跑；用 setter 而不用构造器，是为了既有单测的构造器调用不变） */
    private AssistantExpertService expertService;

    @org.springframework.beans.factory.annotation.Autowired
    void setExpertService(AssistantExpertService expertService) {
        this.expertService = expertService;
    }

    // ------------------------------------------------------------------ 首绑与登记

    /**
     * thread 归属首绑（G4 Ownership 处置链）：返回会话 id。
     * 同 thread 异主 → 403（不区分"不存在"与"无权"——防探测）。
     */
    public Long ensureConversation(String tenantId, Long userId, String threadId, String title) {
        return ensureConversation(tenantId, userId, threadId, title, null);
    }

    /**
     * 带项目归属的首绑（契约 §3.9）：folderId=null 时保持旧行为（已有项目任务仍按会话行归属走项目
     * 工作区，并同样校验项目归档）；folderId 非 null 时先校验项目归属与未归档（404/403），新会话写
     * folder_id + folder_task='1'；已有普通草稿仅当磁盘目录为空时同事务 CAS 补挂；已有正式普通会话或
     * 不同项目归属一律 409 不改挂，避免归属漂移。
     */
    public Long ensureConversation(String tenantId, Long userId, String threadId, String title, Long folderId) {
        return ensureConversation(tenantId, userId, threadId, title, folderId, null);
    }

    /**
     * 带专家绑定参数的首绑（专家模式一期收紧）：新建会话行 / 草稿转正带 expertId 须校验通过
     * （本租户 + shared + 未删 + 有发布快照），不通过抛业务异常「这位专家已不可用，请重新选择」；
     * 已有会话未绑专家却带 expertId →「请新建会话后再选择专家」；已绑不同专家 →
     * 「会话已绑定的专家不能更换，请新建会话」；expertId 为空不碰 expert_id。
     */
    public Long ensureConversation(String tenantId, Long userId, String threadId, String title,
                                   Long folderId, Long expertId) {
        return ensureConversationInternal(tenantId, userId, threadId, title, folderId, expertId, null).id();
    }

    /** 带专家团绑定的首绑（专家团第三期，计划 §7.6）：口径同 expertId，仅草稿转正可补绑 team_id。 */
    public Long ensureConversation(String tenantId, Long userId, String threadId, String title,
                                   Long folderId, Long expertId, Long teamId) {
        return ensureConversationInternal(tenantId, userId, threadId, title, folderId, expertId, teamId).id();
    }

    /** 内部共用：返回会话 id + 本轮解析出的工作区作用域（供 persistUserRound 回报给身份桥） */
    private Ensured ensureConversationInternal(String tenantId, Long userId, String threadId,
                                              String title, Long folderId, Long expertId) {
        return ensureConversationInternal(tenantId, userId, threadId, title, folderId, expertId, null);
    }

    private Ensured ensureConversationInternal(String tenantId, Long userId, String threadId,
                                              String title, Long folderId, Long expertId, Long teamId) {
        requireThreadId(threadId);
        // 任何插入前先校请求项目：不存在/异主 404、归档 403、空/非正 400
        WorkspaceScope requested = folderId == null ? null : resolveFolderScope(tenantId, userId, folderId);
        if (requested != null && requested.archived()) {
            throw new ServiceException("项目已归档（只读回放），请先恢复项目后再发消息", 403);
        }
        AssistantConversation exists = conversationMapper.selectByThread(tenantId, threadId);
        if (exists == null) {
            AssistantConversation row = new AssistantConversation();
            row.setId(IdWorker.getId());
            row.setTenantId(tenantId);
            row.setUserId(userId);
            row.setThreadId(threadId);
            row.setTitle(title);
            row.setStatus("ACTIVE");
            row.setDelFlag("0");
            row.setFolderId(requested == null ? null : requested.folderId());
            row.setFolderTask(requested == null ? "0" : "1");
            // 专家模式一期收紧：新建会话行带 expertId 校验不过直接抛业务异常（不写库、不降级普通会话）
            row.setExpertId(bindExpert(tenantId, expertId));
            row.setTeamId(teamId);
            conversationMapper.insertIgnoreThread(row);
            exists = conversationMapper.selectByThread(tenantId, threadId);
        }
        if (exists == null || userId == null || !userId.equals(exists.getUserId())) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        // 专家模式一期收紧：已有会话带 expertId 的处置（草稿转正留到转正后 CAS 补绑）
        boolean expertBindOnPromotion = false;
        if (expertId != null) {
            if (exists.getExpertId() != null) {
                if (!exists.getExpertId().equals(expertId)) {
                    throw new ServiceException("会话已绑定的专家不能更换，请新建会话", 409);
                }
            } else if ("1".equals(exists.getIsDraft())) {
                // 草稿转正路径：先校验专家可用性（不通过直接抛，不转正）
                requireAvailableExpert(tenantId, expertId);
                expertBindOnPromotion = true;
            } else {
                throw new ServiceException("请新建会话后再选择专家", 409);
            }
        }
        // 专家团第三期（计划 §7.6）：已有会话带 teamId 的处置——相同放行；不同 409；
        // 仅草稿可转正补绑；正式会话 team_id 为空而请求带 teamId → 409「该会话已绑定其他设置，请新建任务」
        boolean teamBindOnPromotion = false;
        if (teamId != null) {
            if (exists.getTeamId() != null) {
                if (!exists.getTeamId().equals(teamId)) {
                    throw new ServiceException("会话已绑定的专家团不能更换，请新建任务", 409);
                }
            } else if ("1".equals(exists.getIsDraft())) {
                teamBindOnPromotion = true;
            } else {
                throw new ServiceException("该会话已绑定其他设置，请新建任务", 409);
            }
        }
        Long existingFolderId = exists.getFolderId();
        WorkspaceScope scopeForResult;
        if (requested != null) {
            if (existingFolderId != null) {
                if (!existingFolderId.equals(requested.folderId())) {
                    throw new ServiceException("该会话已归属其他项目，不能改挂，请新建任务", 409);
                }
                scopeForResult = requested;
            } else if (!"1".equals(exists.getIsDraft())) {
                throw new ServiceException("该会话已有归属，不能改挂项目，请新建任务", 409);
            } else {
                // 普通草稿：同事务锁内确认磁盘无文件后 CAS 补挂，再照常转正
                scopeForResult = bindDraftToProject(tenantId, userId, threadId, exists, requested);
            }
        } else if (existingFolderId != null) {
            // 已有项目任务即使未带 folderId 也沿用项目工作区，并同样校验项目归档只读
            WorkspaceScope resolved = resolveFolderScope(tenantId, userId, existingFolderId);
            if (resolved.archived()) {
                throw new ServiceException("项目已归档（只读回放），请先恢复项目后再发消息", 403);
            }
            scopeForResult = resolved;
        } else {
            scopeForResult = new WorkspaceScope(threadId, threadId, null, false, null);
        }
        // Q13：首条消息发送同事务转正草稿会话（ensureConversation 被 persistUserRound 事务包住）
        if ("1".equals(exists.getIsDraft())) {
            int promoted = conversationMapper.promoteDraft(tenantId, userId, threadId, title);
            if (promoted == 0) {
                // 竞态（dsfh-data-boundary P1-10）：等待锁/转正窗口会内会话可能被并发转正或删除，
                // 不能无条件改内存态返回 id——回查确认归属与状态，删了/异主 403，状态仍异常 409。
                AssistantConversation latest = conversationMapper.selectByThread(tenantId, threadId);
                if (latest == null || !userId.equals(latest.getUserId())) {
                    throw new ServiceException("会话不存在或无权访问", 403);
                }
                if ("1".equals(latest.getIsDraft())) {
                    throw new ServiceException("会话状态已变化，请刷新后重试", 409);
                }
                exists = latest;
            }
            exists.setIsDraft("0");
            // 专家模式一期：草稿转正（首条消息）时补绑 expert_id（专家可用性已在上方校验）
            if (expertBindOnPromotion) {
                bindExpertOnPromotion(tenantId, userId, threadId, exists, expertId);
            }
            if (teamBindOnPromotion) {
                bindTeamOnPromotion(tenantId, userId, threadId, exists, teamId);
            }
        }
        // 归档会话拒写（批H P1-2）：「只读回放」后端强制——ARCHIVED 会话发消息 403，恢复后放行
        if ("ARCHIVED".equals(exists.getStatus())) {
            throw new ServiceException("会话已归档（只读回放），请先恢复会话后再发消息", 403);
        }
        return new Ensured(exists.getId(), scopeForResult);
    }

    /**
     * 会话号必填（空白一律 400）；带首尾空格或超过 128 位同样 400（契约 §3.8）——不悄悄改写、
     * 也不放行到占发送锁 / 写库时才报错。与 ConversationFolderTaskService / resolver 的「threadId 校验 → 400」同口径。
     */
    private static void requireThreadId(String threadId) {
        if (threadId == null || threadId.isBlank()) {
            throw new ServiceException("缺少会话标识", 400);
        }
        if (threadId.length() > 128 || !threadId.equals(threadId.trim())) {
            throw new ServiceException("会话标识不合法", 400);
        }
    }

    /** 项目归属解析：resolver 的 WorkspaceFileException 翻译成 R 风格 ServiceException（保留状态码与文案） */
    private WorkspaceScope resolveFolderScope(String tenantId, Long userId, Long folderId) {
        try {
            return scopeResolver.resolveByFolder(tenantId, userId, folderId);
        } catch (WorkspaceFileException e) {
            throw new ServiceException(e.getMessage(), e.status());
        }
    }

    /**
     * 普通草稿补挂项目（契约 §3.7.1 / §3.9）：与上传/首句共用会话锁，锁持有到事务提交完成再放
     * （否则提交前并发上传仍读到旧 folder_id 写进旧目录）；锁内复核磁盘目录为空再 CAS
     * {@code bindDraftFolder}（原子条件 is_draft='1' AND folder_id IS NULL）。CAS 失败回查：同项目
     * 归属则继续，其余 403/409 不改挂。
     */
    private WorkspaceScope bindDraftToProject(String tenantId, Long userId, String threadId,
                                              AssistantConversation exists, WorkspaceScope requested) {
        Long targetFolderId = requested.folderId();
        int[] affected = new int[1];
        try {
            WorkspaceStore.underSessionLockUntilCompletion(tenantId, userId, threadId, () -> {
                assertDraftDirEmpty(tenantId, userId, threadId);
                affected[0] = conversationMapper.bindDraftFolder(tenantId, userId, threadId, targetFolderId);
                return null;
            });
        } catch (IOException e) {
            throw new ServiceException("草稿状态校验失败，请稍后重试", 500);
        }
        if (affected[0] > 0) {
            exists.setFolderId(targetFolderId);
            exists.setFolderTask("1");
            return requested;
        }
        AssistantConversation latest = conversationMapper.selectByThread(tenantId, threadId);
        if (latest == null || userId == null || !userId.equals(latest.getUserId())) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        if (targetFolderId.equals(latest.getFolderId())) {
            exists.setFolderId(targetFolderId);
            exists.setFolderTask("1");
            return requested;
        }
        if (latest.getFolderId() != null) {
            throw new ServiceException("该会话已归属其他项目，不能改挂，请新建任务", 409);
        }
        throw new ServiceException("该会话已有归属，不能改挂项目，请新建任务", 409);
    }

    /** 草稿补挂前磁盘复核：s/<tenant>/<user>/<threadId> 不存在或空目录才算空；有任意 entry 或读不出来 409 */
    private void assertDraftDirEmpty(String tenantId, Long userId, String threadId) {
        Path base;
        try {
            base = workspaceManager.getWorkspace();
        } catch (RuntimeException e) {
            throw new ServiceException("草稿已有文件，请新建任务", 409);
        }
        if (base == null) {
            throw new ServiceException("草稿已有文件，请新建任务", 409);
        }
        Path dir = WorkspacePaths.sessionDir(base, tenantId, userId, threadId);
        try {
            if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                throw new ServiceException("草稿已有文件，请新建任务", 409);
            }
            try (Stream<Path> entries = Files.list(dir)) {
                if (entries.findAny().isPresent()) {
                    throw new ServiceException("草稿已有文件，请新建任务", 409);
                }
            }
        } catch (IOException e) {
            throw new ServiceException("草稿已有文件，请新建任务", 409);
        }
    }

    /** ensureConversationInternal 的返回值：会话 id + 本轮解析出的工作区作用域 */
    private record Ensured(Long id, WorkspaceScope scope) {
    }

    /** 专家绑定：校验不过直接抛业务异常（专家模式一期收紧，不再静默按普通会话继续） */
    private Long bindExpert(String tenantId, Long expertId) {
        if (expertId == null) {
            return null;
        }
        if (expertService == null) {
            log.warn("[Expert] 绑定服务缺失，拒绝专家绑定 tenant={} expertId={}", tenantId, expertId);
            throw new ServiceException("这位专家已不可用，请重新选择", 400);
        }
        return expertService.bindExpert(tenantId, expertId);
    }

    /** 草稿转正前校验专家可用性：不通过抛业务异常（不转正、不写库）。 */
    private void requireAvailableExpert(String tenantId, Long expertId) {
        bindExpert(tenantId, expertId);
    }

    /** 草稿转正时补绑专家：仅 expert_id 为空时 CAS 写入；CAS 失败回查（同专家放行 / 已被换 409） */
    private void bindExpertOnPromotion(String tenantId, Long userId, String threadId,
                                       AssistantConversation exists, Long expertId) {
        if (expertId == null || exists.getExpertId() != null) {
            return;
        }
        UpdateWrapper<AssistantConversation> uw = new UpdateWrapper<AssistantConversation>()
                .eq("tenant_id", tenantId).eq("user_id", userId).eq("thread_id", threadId)
                .eq("del_flag", "0").isNull("expert_id").set("expert_id", expertId);
        int rows = conversationMapper.update(null, uw);
        if (rows > 0) {
            exists.setExpertId(expertId);
            return;
        }
        AssistantConversation latest = conversationMapper.selectByThread(tenantId, threadId);
        if (latest != null && latest.getExpertId() != null) {
            if (!latest.getExpertId().equals(expertId)) {
                throw new ServiceException("会话已绑定的专家不能更换，请新建会话", 409);
            }
            exists.setExpertId(expertId);
            return;
        }
        throw new ServiceException("专家绑定失败，请刷新后重试", 409);
    }

    /** 草稿转正时补绑专家团：仅 team_id 为空时 CAS 写入；CAS 失败回查（同团放行 / 已被换 409） */
    private void bindTeamOnPromotion(String tenantId, Long userId, String threadId,
                                     AssistantConversation exists, Long teamId) {
        if (teamId == null) {
            return;
        }
        if (exists.getTeamId() != null) {
            if (!exists.getTeamId().equals(teamId)) {
                throw new ServiceException("会话已绑定的专家团不能更换，请新建任务", 409);
            }
            return;
        }
        UpdateWrapper<AssistantConversation> uw = new UpdateWrapper<AssistantConversation>()
                .eq("tenant_id", tenantId).eq("user_id", userId).eq("thread_id", threadId)
                .eq("del_flag", "0").isNull("team_id").set("team_id", teamId);
        int rows = conversationMapper.update(null, uw);
        if (rows > 0) {
            exists.setTeamId(teamId);
            return;
        }
        AssistantConversation latest = conversationMapper.selectByThread(tenantId, threadId);
        if (latest != null && latest.getTeamId() != null) {
            if (!latest.getTeamId().equals(teamId)) {
                throw new ServiceException("会话已绑定的专家团不能更换，请新建任务", 409);
            }
            exists.setTeamId(teamId);
            return;
        }
        throw new ServiceException("专家团绑定失败，请刷新后重试", 409);
    }

    /**
     * run 登记制（S-04①）：首现落库绑定归属；重放同 runId 异主/异租户 → 403。
     *
     * @return 本次是否新建 run 行（false=同主重放，user 消息不重复落库）
     */
    public boolean registerRun(String tenantId, Long userId, String threadId, String runId) {
        if (runId == null || runId.isBlank()) {
            return true;
        }
        AssistantRun row = new AssistantRun();
        row.setId(IdWorker.getId());
        row.setTenantId(tenantId);
        row.setUserId(userId);
        row.setThreadId(threadId);
        row.setRunId(runId);
        row.setOwnerInstance(instanceIdentity.currentInstanceId());
        int inserted = runMapper.insertIgnoreRun(row);
        AssistantRun bound = runMapper.selectByRunId(runId);
        if (bound != null && (!bound.getUserId().equals(userId) || !bound.getTenantId().equals(tenantId))) {
            throw new ServiceException("请求不合法（runId 归属校验失败）", 403);
        }
        // 二审回修（dspro-P2-1）：这里原本给重放的 RUNNING 行刷 owner，但 persistUserRound
        // 在 !freshRun 时立刻抛 409 → 事务回滚，刷了也白刷；runId 每轮新生成，正常路径不存在
        // 换主重放。删掉这次无效 UPDATE，别让维护者误以为故障转移已由这里兜住。
        return inserted > 0;
    }

    /**
     * user 侧一轮三步同事务（dspro P2-8 修）：首绑+run 登记+user 消息原子落库——
     * 各自 autocommit 会在 PG 闪断时留"空壳会话"（会话行在、消息与 run 不在）。
     * resolver 的 DataAccessException 降级捕获语义不变（异常整体回滚=零残留）。
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkspaceScope persistUserRound(String tenantId, Long userId, String threadId, String runId,
                                           String title, String content) {
        return persistUserRound(tenantId, userId, threadId, runId, title, content, null, null);
    }

    /**
     * user 侧一轮三步同事务 + 可选项目归属（契约 §3.9）：返回本轮解析出的工作区作用域
     * （项目/草稿补挂后项目 scope；普通会话为 threadId scope），供 resolver 经身份桥下传给工厂。
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkspaceScope persistUserRound(String tenantId, Long userId, String threadId, String runId,
                                           String title, String content, Long folderId) {
        return persistUserRound(tenantId, userId, threadId, runId, title, content, folderId, null);
    }

    /**
     * user 侧一轮三步同事务 + 可选项目归属 + 可选专家绑定（专家模式一期）：
     * expertId 仅在建会话行/草稿转正时校验写入，校验不过明确抛业务异常（不写库）。
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkspaceScope persistUserRound(String tenantId, Long userId, String threadId, String runId,
                                           String title, String content, Long folderId, Long expertId) {
        return persistUserRound(tenantId, userId, threadId, runId, title, content, folderId, expertId, null);
    }

    /**
     * user 侧一轮三步同事务 + 项目归属 + 专家绑定 + 专家团绑定（专家团第三期，计划 §7.6）：
     * teamId 仅在建会话行/草稿转正时写入；正式会话换团/补绑按业务异常 409（不写库）。
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkspaceScope persistUserRound(String tenantId, Long userId, String threadId, String runId,
                                           String title, String content, Long folderId, Long expertId,
                                           Long teamId) {
        // 空会话号不能往下走：否则会占一把空键发送锁、建出 thread_id='' 的空壳会话（契约 §3.8 校验约定）
        requireThreadId(threadId);
        // 题5 三审回修（dsflash-P1/glm53-P2 共识）：先取同 thread 发送串行锁再「插行+查在途」
        // ——否则 READ COMMITTED 下两个并发事务互看不见对方未提交的 RUNNING 行，双双过门
        // =双流并发写同一 AgentSession（recorder 以 threadId 为键交错+双扣费）。锁事务级自动释放
        runMapper.acquireThreadSendLock(tenantId, userId, threadId);
        Ensured ensured = ensureConversationInternal(tenantId, userId, threadId, title, folderId, expertId, teamId);
        boolean freshRun = registerRun(tenantId, userId, threadId, runId);
        // runId 重放幂等（dsflash P1-3 收尾）+ goal 加固 H1：同主重放=断线重试重发同 runId——
        // 此前只挡 user 消息双落，agent 照跑第二遍＝全额双扣费+assistant 消息可双落
        // （计费幂等键含实例段+seq，重跑即新键；消息表无 run 级唯一约束）。
        // run 表已有行=第一发确实到过后端（可能仍在跑或已被断连取消），一律拒绝重跑；
        // 框架把 resolver 异常转 RUN_ERROR 帧（javap 实证），前端按错误收口不再自动重试
        if (!freshRun) {
            throw new ServiceException("检测到重复请求（网络重连触发），已拦截以防重复扣费。"
                + "上一轮可能仍在处理，稍候刷新对话查看；若未收到回答请重新发送", 409);
        }
        // 题5 深审 P1-1 回修（dspro/glm53 共识，2026-10-28）：断连不拆链桥接上线后，框架
        // resume 闩会随 HTTP 断开提前释放（doFinally 挂在汇热流上）而原链仍在跑——此时同
        // thread 再发新消息=双流并发写同一 AgentSession（框架明确不支持态；recorder 步骤/
        // 思考缓冲也依赖同 thread 单活跃 run）。DB 真源兜底：同 (租户,用户,thread) 存在
        // 其它 RUNNING run 即 409 人话拒绝（新 run 行由 registerRun 刚插入，按 runId 排除）。
        // E-14（2026-11-06）：改成存在性查询——原「取最新 2 行再筛 RUNNING」在僵尸 RUNNING
        // 之后又跑过两轮终态时会漏检（僵尸被挤出取样窗），并发双流仍可能发生
        if (runMapper.countOtherRunning(tenantId, threadId, userId, runId) > 0) {
            throw new ServiceException("上一轮回答还在生成中，稍候再发；刷新页面即可接着看这一轮回答", 409);
        }
        if (content != null && !content.isBlank()) {
            messageWriteService.appendUserMessage(tenantId, ensured.id(), userId, content);
        }
        return ensured.scope();
    }

    // ------------------------------------------------------------------ 终态与心跳

    /** run 终态回写（enricher：COMPLETED/FAILED/INTERRUPTED）。返回实际更新行数——
     *  0 行=run 已被收割器/兜底 job 抢先终局化（迟到终态被条件丢弃），调用方 WARN 观测 */
    public int finishRun(String runId, String status, String endReason) {
        return runMapper.finish(runId, status, endReason);
    }

    public AssistantRun runByRunId(String runId) {
        return runMapper.selectByRunId(runId);
    }

    /** run 末次事件时间心跳（多实例收割判据；只续 RUNNING 行） */
    public void touchRun(String runId) {
        runMapper.touch(runId);
    }

    /** 悬挂 run 候选（retention job 每分钟调；调用方先过滤 owner 仍活着的行） */
    public List<AssistantRun> listStuckRuns(int minutes) {
        return runMapper.selectStuck(minutes);
    }

    /** 条件迁移悬挂 run（只迁 RUNNING；迁移成功的行才返回，供退回合） */
    public List<AssistantRun> finalizeStuckRun(String tenantId, String runId) {
        return runMapper.finalizeStuck(tenantId, runId);
    }

    /** 业务批10 #2：RUNNING 超时行扫描（收割器零事件二扫；调用方按 lastEventAt 差集过滤） */
    public List<AssistantRun> listRunningOlderThan(int seconds) {
        return runMapper.selectRunningOlderThan(seconds);
    }

    /** 批6-#2：失联收割——条件迁移 INTERRUPTED/'client-disconnect'，返回归属行供退回合
     *  （RETURNING 语义=与真实终态竞态时只有一方赢，防双退；m3 P1-1 回修补租户谓词——
     *  雪花 runId 全局唯一本无越权面，纵深防御与同 mapper 风格对齐） */
    public List<AssistantRun> finalizeStalledRun(String tenantId, String runId) {
        return runMapper.finalizeStalled(tenantId, runId);
    }

    /**
     * 同 thread 最新一条 RUNNING run 的 runId（2026-11-11 拍板 Q2-2 补丁：AgentScope
     * 2.1.0-BETA1 的 ReActAgent 会把模型错误吞成无终态收流——RUN_ERROR 帧对服务商故障
     * 永远不出，问题行只能改挂在计费装饰器的错误侧）。thread 发送串行保证至多一条
     * RUNNING；非 RUNNING 返回 null（调用方跳过，不叠问题行）。
     */
    public String latestRunningRunIdOfThread(String tenantId, Long userId, String threadId) {
        List<AssistantRun> runs = runMapper.selectByThread(tenantId, threadId, userId, 1);
        if (runs.isEmpty() || !"RUNNING".equals(runs.get(0).getStatus())) {
            return null;
        }
        return runs.get(0).getRunId();
    }

    // ------------------------------------------------------------------ 问题行

    /**
     * 落一条「这轮为什么没回答」问题行（2026-11-11 拍板 Q1-3/Q2-2）。终态写成功后由
     * 记录器异步调用；code 为 null 直接跳过（正常有内容的轮次）。归属按 run 登记行
     * 回查（流线程无登录上下文，与消息落库同口径）；detail 先过纯函数脱敏再按租户
     * PII 掩码。异常自吞 WARN——问题行是锦上添花，绝不连坐终态链。
     */
    public void recordRunIssue(String runId, String code, String rawDetail) {
        if (runId == null || code == null || code.isBlank()) {
            return;
        }
        try {
            AssistantRun run = runMapper.selectByRunId(runId);
            if (run == null) {
                return;
            }
            doInsertIssue(run, code, rawDetail);
        } catch (Exception e) {
            log.warn("[AssistantPersist] 问题行落库失败(不影响终态) runId={} code={}: {}", runId, code, e.getMessage());
        }
    }

    /**
     * 模型失败捕获路径专用（终审 P2-1）：只挂「此刻仍在跑」的 run。
     * 为什么不能无脑挂线程最新 RUNNING：收割器把停滞轮终局化后用户可合法重发新轮，
     * 旧轮的迟到错误（重试链可超收割窗）若此刻才落库，会把 A 轮的限流/鉴权原因
     * 错挂到正常完成的 B 轮上（幽灵问题行）。此处回查状态把错挂窗口压到一次 DB 写的毫秒级。
     * 终态路径（finishRun/finalizeBuildFailure）不走此门——那时 run 已终态，属正常落点。
     */
    public void recordRunIssueForRunningRun(String runId, String code, String rawDetail) {
        if (runId == null || code == null || code.isBlank()) {
            return;
        }
        try {
            AssistantRun run = runMapper.selectByRunId(runId);
            if (run == null || !"RUNNING".equals(run.getStatus())) {
                return;
            }
            doInsertIssue(run, code, rawDetail);
        } catch (Exception e) {
            log.warn("[AssistantPersist] 问题行落库失败(不影响主流) runId={} code={}: {}", runId, code, e.getMessage());
        }
    }

    private void doInsertIssue(AssistantRun run, String code, String rawDetail) {
        AssistantRunIssue row = new AssistantRunIssue();
        row.setId(IdWorker.getId());
        row.setTenantId(run.getTenantId());
        row.setUserId(run.getUserId());
        row.setThreadId(run.getThreadId());
        row.setRunId(run.getRunId());
        row.setCode(code);
        String detail = AssistantRunIssues.sanitizeDetail(rawDetail);
        if (detail != null) {
            detail = piiFilter.mask(detail, run.getTenantId());
        }
        row.setDetail(detail);
        AssistantConversation conv = conversationMapper.selectByThread(run.getTenantId(), run.getThreadId());
        if (conv != null) {
            row.setConversationId(conv.getId());
            row.setMessageId(messageMapper.selectLatestUserMessageId(run.getTenantId(), conv.getId(), run.getUserId()));
        }
        issueMapper.insertIssue(row);
    }

    /** 历史回放：本会话全部问题行（按落库序；前端按 messageId 挂回对应回合） */
    public List<AssistantRunIssue> listRunIssues(String tenantId, Long userId, Long conversationId) {
        return issueMapper.selectByConversation(tenantId, userId, conversationId);
    }

    /** 活体：按 runId 取最新问题行（空回答卡延时拉取；归属由控制器校验） */
    public AssistantRunIssue latestRunIssue(String tenantId, Long userId, String runId) {
        AssistantRunIssue row = issueMapper.selectLatestByRunId(runId);
        if (row == null || !tenantId.equals(row.getTenantId()) || !userId.equals(row.getUserId())) {
            return null;
        }
        return row;
    }
}
