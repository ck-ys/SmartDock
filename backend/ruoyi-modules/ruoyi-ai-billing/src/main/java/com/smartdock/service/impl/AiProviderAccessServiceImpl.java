package com.smartdock.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.lock.annotation.Lock4j;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiProviderAccess;
import com.smartdock.domain.bo.AiProbeBo;
import com.smartdock.domain.bo.AiProviderAccessBo;
import com.smartdock.domain.vo.AiBalanceVo;
import com.smartdock.domain.vo.AiProviderAccessVo;
import com.smartdock.domain.vo.AiProviderDeleteVo;
import com.smartdock.enums.AiProvider;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiProviderAccessMapper;
import com.smartdock.mapper.AssistantBackendDefaultMapper;
import com.smartdock.service.IAiProviderAccessService;
import com.smartdock.service.support.AiProviderProbeClient;
import com.smartdock.service.support.ProviderKeyPool;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 厂商接入层 Service 实现（批B，2026-10-09；AI 缺口批 Q8 2026-10-14 钥匙池扩展）。
 *
 * <p><b>钥匙真源（Q8 起）</b>：每租户每厂商一或多行（唯一约束已放开为普通索引）。
 * 运行时选路走 {@link ProviderKeyPool}（轮询+冷却+零余额跳过）；探测类端点固定
 * <b>主钥匙</b>=enabled 按 id 升序第一行（语义稳定可解释：配置卡余额=主钥匙余额）。</p>
 *
 * <p><b>余额口径（Q8 深度设计）</b>：余额是「钥匙（账号）」的属性，不是模型配置的——
 * 查得非算得，快照落钥匙行四列（amount/currency/checked_at/status）。不支持余额接口
 * 的厂商标 UNSUPPORTED 此后零外呼；探测失败标 FAILED <b>保留旧快照</b>（显示时带
 * 快照时间，管理员自行判断新旧）。刷新三路：手动（本类 refresh*）／定时 04:30
 * （{@link #scheduledBalanceRefresh}）／选路联动（pool 零余额跳过，不回写不造数据）。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiProviderAccessServiceImpl implements IAiProviderAccessService {

    private static final String MASKED_KEY = "****";

    /** 支持厂商侧余额查询的厂商（与 AiProviderProbeClient.balance 路由分支同口径） */
    private static final List<String> BALANCE_SUPPORTED = List.of(
        "SILICONFLOW", "OPENROUTER", "DEEPSEEK", "ZHIPU", "STEPFUN", "KIMI", "MINIMAX");

    /** 定时刷新的串行间隔（毫秒）——防厂商余额端点限流 */
    private static final long REFRESH_INTERVAL_MS = 500L;

    /** 接入表 Mapper（钥匙真源） */
    private final AiProviderAccessMapper accessMapper;
    /** 模型配置 Mapper（affectedModelCount 统计用） */
    private final AiConfigMapper aiConfigMapper;
    /** 厂商探测客户端（余额实查） */
    private final AiProviderProbeClient probeClient;
    /** 钥匙池（删除/禁用时清冷却） */
    private final ProviderKeyPool keyPool;
    /** 助手/后台默认模型槽只读（整厂删除守卫，2026-12-09 Q3-1） */
    private final AssistantBackendDefaultMapper backendDefaultMapper;
    /** Q22 / 03C #10：平台管理员统一判据（Org owner / platform_admin 也纳入） */
    private final PermissionService permissionService;

    /** 查询某租户某厂商的接入（主钥匙行；不存在返回 null，前端据此切「首次配置」形态） */
    @Override
    public AiProviderAccessVo getAccess(String tenantId, String provider) {
        if (StrUtil.isBlank(tenantId) || StrUtil.isBlank(provider)) {
            throw new ServiceException("租户编号与模型厂商不能为空");
        }
        // F9 同口径守卫：普通租户只能看自己租户的接入（防枚举他人掩码）
        ensureCanAccess(tenantId);
        List<AiProviderAccess> rows = selectRows(tenantId, provider);
        return TenantHelper.ignore(() -> toVo(primaryOf(rows)));
    }

    /** Q8 钥匙列表（掩码+启停+主钥匙标记+余额快照），按 id 升序 */
    @Override
    public List<AiProviderAccessVo> listKeys(String tenantId, String provider) {
        ensureCanAccess(tenantId);
        List<AiProviderAccess> rows = selectRows(tenantId, provider);
        Long primaryId = idOf(primaryOf(rows));
        List<AiProviderAccessVo> out = new ArrayList<>(rows.size());
        for (AiProviderAccess row : rows) {
            AiProviderAccessVo vo = toVo(row);
            vo.setPrimary(primaryId != null && primaryId.equals(row.getId()));
            out.add(vo);
        }
        return out;
    }

    /** Q3 厂商并集（2026-12-26）：当前租户全部厂商全部未删钥匙行，按 provider/id 升序，掩码出参 */
    @Override
    public List<AiProviderAccessVo> listAllKeys(String tenantId) {
        ensureCanAccess(tenantId);
        List<AiProviderAccess> rows = selectAllRows(tenantId);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Map<String, Long> firstIdByProvider = new LinkedHashMap<>();
        Map<String, Long> firstEnabledIdByProvider = new LinkedHashMap<>();
        for (AiProviderAccess row : rows) {
            if (row == null) {
                continue;
            }
            String provider = row.getProvider();
            firstIdByProvider.putIfAbsent(provider, row.getId());
            if (!"0".equals(row.getEnabled())) {
                firstEnabledIdByProvider.putIfAbsent(provider, row.getId());
            }
        }
        List<AiProviderAccessVo> out = new ArrayList<>(rows.size());
        for (AiProviderAccess row : rows) {
            if (row == null) {
                continue;
            }
            String provider = row.getProvider();
            Long primaryId = firstEnabledIdByProvider.getOrDefault(provider, firstIdByProvider.get(provider));
            AiProviderAccessVo vo = toVo(row);
            vo.setPrimary(primaryId != null && primaryId.equals(row.getId()));
            out.add(vo);
        }
        return out;
    }

    /** 新增/编辑接入（upsert）：bo.id 指定行；无 id 兼容批B 旧表单（编辑主钥匙/无行新建） */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiProviderAccessVo updateAccess(AiProviderAccessBo bo) {
        if (!AiProvider.supported(bo.getProvider())) {
            throw new ServiceException("暂不支持该模型厂商");
        }
        // Q5-A：接口格式三选一（空=不改，部分提交语义；存量行为仍由数据库默认值保证）
        if (StrUtil.isNotBlank(bo.getApiFormat())) {
            if (!com.smartdock.enums.AiApiFormat.supported(bo.getApiFormat())) {
                throw new ServiceException("不支持的接口格式，请选择 Chat Completions / Anthropic Messages / Responses");
            }
            bo.setApiFormat(com.smartdock.enums.AiApiFormat.of(bo.getApiFormat()).name());
        }
        if (StrUtil.isBlank(bo.getBaseUrl())) {
            // 批1：标准厂商空地址=按官方默认接入（选了厂商不该让人手填 URL）；自定义厂商仍须手填
            String preset = AiProvider.defaultBaseUrl(bo.getProvider());
            if (preset == null) {
                throw new ServiceException("该厂商没有预置接口地址，必须手动填写");
            }
            bo.setBaseUrl(preset);
        }
        if (StrUtil.isBlank(bo.getTenantId())) {
            throw new ServiceException("租户编号不能为空");
        }
        bo.setBaseUrl(StrUtil.removeSuffix(StrUtil.trim(bo.getBaseUrl()), "/"));
        boolean effectiveChanged = TenantHelper.ignore(() -> upsert(bo));
        AiProviderAccessVo vo;
        if (bo.getId() != null) {
            AiProviderAccess row = TenantHelper.ignore(() -> accessMapper.selectById(bo.getId()));
            vo = TenantHelper.ignore(() -> toVo(row));
        } else {
            List<AiProviderAccess> rows = selectRows(bo.getTenantId(), bo.getProvider());
            vo = TenantHelper.ignore(() -> toVo(primaryOf(rows)));
        }
        if (effectiveChanged && vo != null) {
            vo.setAffectedModelCount(TenantHelper.ignore(() ->
                Math.toIntExact(aiConfigMapper.selectCount(
                    new LambdaQueryWrapper<AiConfig>()
                        .eq(AiConfig::getTenantId, bo.getTenantId())
                        .eq(AiConfig::getProvider, bo.getProvider())))));
        }
        return vo;
    }

    /**
     * upsert 钥匙行；返回是否发生「生效要素」变更（钥匙或接口地址换任何一个都影响整厂调用量）。
     * Q8：bo.id 指定行编辑；无 id 且已有行=编辑主钥匙（批B 旧表单兼容）；无行=新建。
     */
    private boolean upsert(AiProviderAccessBo bo) {
        // 批B 三审 P0：守卫前置（首建分支也须覆盖——非超管不可给他租户建行）
        ensureCanAccess(bo.getTenantId());
        AiProviderAccess existing;
        if (bo.getId() != null) {
            existing = accessMapper.selectById(bo.getId());
            if (existing == null || !StrUtil.equals(existing.getTenantId(), bo.getTenantId())
                || !StrUtil.equals(existing.getProvider(), bo.getProvider())) {
                throw new ServiceException("钥匙行不存在或与表单厂商/租户不符，请刷新后重试");
            }
        } else {
            existing = primaryOf(selectRows(bo.getTenantId(), bo.getProvider()));
        }
        boolean realKey = StrUtil.isNotBlank(bo.getApiKey()) && !MASKED_KEY.equals(bo.getApiKey());
        if (existing == null) {
            if (!realKey) {
                throw new ServiceException("新增钥匙必须填写 API Key");
            }
            AiProviderAccess entity = MapstructUtils.convert(bo, AiProviderAccess.class);
            entity.setId(null);
            entity.setApiKey(StrUtil.trim(bo.getApiKey()));
            entity.setConsoleUrl(StrUtil.trimToNull(bo.getConsoleUrl()));
            // Q8：标签缺省自动编号「钥匙 N」（N=现有行数+1）；enabled 缺省启用
            if (StrUtil.isBlank(entity.getLabel())) {
                entity.setLabel("钥匙 " + (selectRows(bo.getTenantId(), bo.getProvider()).size() + 1));
            }
            entity.setEnabled(StrUtil.blankToDefault(bo.getEnabled(), "1"));
            accessMapper.insert(entity);
            return true;
        }
        boolean baseUrlChanged = !StrUtil.equals(existing.getBaseUrl(), bo.getBaseUrl());
        boolean formatChanged = StrUtil.isNotBlank(bo.getApiFormat())
            && !StrUtil.equals(com.smartdock.enums.AiApiFormat.of(existing.getApiFormat()).name(),
                              com.smartdock.enums.AiApiFormat.of(bo.getApiFormat()).name());
        if (formatChanged) {
            // Q5：钥匙行的格式是「该厂默认格式」，改一处要同步到沿用旧格式的模型行
            // （显式改过不同格式的模型行保持不动，避免一次厂商级操作抹掉单模型特例）
            String oldFormat = com.smartdock.enums.AiApiFormat.of(existing.getApiFormat()).name();
            String newFormat = com.smartdock.enums.AiApiFormat.of(bo.getApiFormat()).name();
            aiConfigMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<AiConfig>()
                .set(AiConfig::getApiFormat, newFormat)
                .eq(AiConfig::getTenantId, existing.getTenantId())
                .eq(AiConfig::getProvider, existing.getProvider())
                .and(w -> w.isNull(AiConfig::getApiFormat).or().eq(AiConfig::getApiFormat, oldFormat)));
        }
        AiProviderAccess patch = new AiProviderAccess();
        patch.setId(existing.getId());
        patch.setBaseUrl(bo.getBaseUrl());
        patch.setApiFormat(bo.getApiFormat());
        patch.setConsoleUrl(StrUtil.trimToNull(bo.getConsoleUrl()));
        patch.setRemark(bo.getRemark());
        patch.setLabel(StrUtil.trimToNull(bo.getLabel()));
        if (StrUtil.isNotBlank(bo.getEnabled())) {
            patch.setEnabled(bo.getEnabled());
        }
        if (realKey) {
            patch.setApiKey(StrUtil.trim(bo.getApiKey()));
        }
        accessMapper.updateById(patch);
        return realKey || baseUrlChanged || formatChanged;
    }

    /**
     * Q8 补遗（2026-10-15）：显式新增一把钥匙（「添加新钥匙」专用通路）。
     * upsert 无 id=编辑主钥匙的批B 兼容语义不动，新增语义独立成端——两侧互不干扰。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiProviderAccessVo addKey(AiProviderAccessBo bo) {
        if (!AiProvider.supported(bo.getProvider())) {
            throw new ServiceException("暂不支持该模型厂商");
        }
        // Q5-A：接口格式三选一（空=存量兼容 Chat Completions，非法值拒）
        if (StrUtil.isNotBlank(bo.getApiFormat()) && !com.smartdock.enums.AiApiFormat.supported(bo.getApiFormat())) {
            throw new ServiceException("不支持的接口格式，请选择 Chat Completions / Anthropic Messages / Responses");
        }
        bo.setApiFormat(com.smartdock.enums.AiApiFormat.of(bo.getApiFormat()).name());
        if (StrUtil.isBlank(bo.getBaseUrl())) {
            // 批1：标准厂商空地址=按官方默认接入；自定义厂商仍须手填（同 updateAccess）
            String preset = AiProvider.defaultBaseUrl(bo.getProvider());
            if (preset == null) {
                throw new ServiceException("该厂商没有预置接口地址，必须手动填写");
            }
            bo.setBaseUrl(preset);
        }
        if (StrUtil.isBlank(bo.getTenantId())) {
            throw new ServiceException("租户编号不能为空");
        }
        boolean realKey = StrUtil.isNotBlank(bo.getApiKey()) && !MASKED_KEY.equals(bo.getApiKey());
        if (!realKey) {
            throw new ServiceException("新增钥匙必须填写 API Key");
        }
        ensureCanAccess(bo.getTenantId());
        AiProviderAccess entity = MapstructUtils.convert(bo, AiProviderAccess.class);
        entity.setId(IdWorker.getId());
        entity.setApiKey(StrUtil.trim(bo.getApiKey()));
        entity.setBaseUrl(StrUtil.removeSuffix(StrUtil.trim(bo.getBaseUrl()), "/"));
        entity.setConsoleUrl(StrUtil.trimToNull(bo.getConsoleUrl()));
        if (StrUtil.isBlank(entity.getLabel())) {
            entity.setLabel("钥匙 " + (selectRows(bo.getTenantId(), bo.getProvider()).size() + 1));
        }
        entity.setEnabled(StrUtil.blankToDefault(bo.getEnabled(), "1"));
        // 新钥匙未探测：余额四列置空（UNSUPPORTED 由探测时按厂商能力落）
        entity.setBalanceStatus(null);
        accessMapper.insert(entity);
        log.info("[KeyPool] 新增钥匙 id={} tenant={} provider={} label={} operator={}",
            entity.getId(), bo.getTenantId(), bo.getProvider(), entity.getLabel(), LoginHelper.getUserId());
        return TenantHelper.ignore(() -> toVo(entity));
    }

    /** Q8 钥匙启停：不能禁用最后一把 enabled 钥匙（会切断该厂全部模型调用） */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changeKeyStatus(Long id, String enabled) {
        if (!"0".equals(enabled) && !"1".equals(enabled)) {
            throw new ServiceException("启停状态只接受 0/1");
        }
        AiProviderAccess row = requireOwnedRow(id);
        if ("0".equals(enabled)) {
            // 03C P1 #12: lock provider rows first, then re-read and re-count
            row = lockProviderAndReload(id, row);
            if (!"0".equals(row.getEnabled())) {
                guardNotLastEnabledKey(row);
            }
        }
        AiProviderAccess patch = new AiProviderAccess();
        patch.setId(id);
        patch.setEnabled(enabled);
        accessMapper.updateById(patch);
        keyPool.evict(row.getTenantId(), row.getProvider(), id);
        log.info("[KeyPool] 钥匙启停 id={} enabled={} operator={}", id, enabled, LoginHelper.getUserId());
    }

    /** Q8 删除钥匙（软删）：不能删最后一把 enabled 钥匙 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteKey(Long id) {
        AiProviderAccess row = requireOwnedRow(id);
        // 03C P1 #12: lock provider rows first, then re-read and re-count
        row = lockProviderAndReload(id, row);
        if (!"0".equals(row.getEnabled())) {
            guardNotLastEnabledKey(row);
        }
        accessMapper.deleteById(id);
        keyPool.evict(row.getTenantId(), row.getProvider(), id);
        log.info("[KeyPool] 钥匙删除 id={} tenant={} provider={} operator={}",
            id, row.getTenantId(), row.getProvider(), LoginHelper.getUserId());
    }

    /**
     * 2026-12-09 Q3-1：整厂删除（该租户该厂商的全部模型 + 全部钥匙，软删）。
     * dryRun=true 只回影响面与拦阻原因；真实删除前必须过默认模型槽守卫（409）。
     * 钥匙池同步清冷却，避免删后仍被轮询到；模型侧默认星标行删除留 warn（同 deleteByIds 口径）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiProviderDeleteVo deleteProviderAccess(String tenantId, String provider, boolean dryRun) {
        if (!AiProvider.supported(provider)) {
            throw new ServiceException("暂不支持该模型厂商");
        }
        if (StrUtil.isBlank(tenantId)) {
            throw new ServiceException("租户编号不能为空");
        }
        ensureCanAccess(tenantId);
        List<AiConfig> models = TenantHelper.ignore(() -> aiConfigMapper.selectList(
            new LambdaQueryWrapper<AiConfig>()
                .eq(AiConfig::getTenantId, tenantId)
                .eq(AiConfig::getProvider, provider)));
        List<AiProviderAccess> keys = selectRows(tenantId, provider);
        Set<Long> modelIds = models.stream().map(AiConfig::getConfigId).collect(Collectors.toSet());
        Map<Long, String> modelNames = models.stream()
            .collect(Collectors.toMap(AiConfig::getConfigId,
                m -> StrUtil.blankToDefault(m.getModelName(), "未命名模型"), (a, b) -> a));
        AssistantBackendDefaultMapper.DefaultSlots slots =
            TenantHelper.ignore(() -> backendDefaultMapper.findDefaultSlots(tenantId));
        List<String> blockers = defaultSlotBlockers(modelIds,
            slots == null ? null : slots.assistantConfigId(),
            slots == null ? null : slots.backendConfigId(), modelNames);

        AiProviderDeleteVo vo = new AiProviderDeleteVo();
        vo.setTenantId(tenantId);
        vo.setProvider(provider);
        vo.setProviderName(providerLabel(provider));
        vo.setModelCount(models.size());
        vo.setKeyCount(keys.size());
        vo.setBlocked(!blockers.isEmpty());
        vo.setBlockers(blockers);
        vo.setDryRun(dryRun);
        if (dryRun) {
            return vo;
        }
        if (!blockers.isEmpty()) {
            throw new ServiceException(String.join("；", blockers), 409);
        }
        long starRows = models.stream().filter(m -> "1".equals(m.getIsDefault())).count();
        if (starRows > 0) {
            log.warn("[ProviderDelete] 删除的模型含 {} 条默认星标行，接口默认将静默回退（操作人={}）",
                starRows, LoginHelper.getUserId());
        }
        int deletedModels = 0;
        if (!models.isEmpty()) {
            deletedModels = TenantHelper.ignore(() -> aiConfigMapper.deleteByIds(modelIds));
        }
        int deletedKeys = 0;
        if (!keys.isEmpty()) {
            deletedKeys = TenantHelper.ignore(() -> accessMapper.deleteByIds(
                keys.stream().map(AiProviderAccess::getId).toList()));
            for (AiProviderAccess key : keys) {
                keyPool.evict(tenantId, provider, key.getId());
            }
        }
        vo.setDeletedModels(deletedModels);
        vo.setDeletedKeys(deletedKeys);
        log.info("[ProviderDelete] 整厂删除完成 tenant={} provider={} models={} keys={} operator={}",
            tenantId, provider, deletedModels, deletedKeys, LoginHelper.getUserId());
        return vo;
    }

    private static String providerLabel(String provider) {
        try {
            return AiProvider.valueOf(provider).getLabel();
        } catch (IllegalArgumentException e) {
            return provider;
        }
    }

    /**
     * Q22：与 {@link com.smartdock.shared.tenant.support.TenantContext} 同口径——
     * 平台管理员（{@code isPlatformAdmin}）可跨租户，动态租户优先、登录租户回退；
     * 非平台管理员强制登录租户（忽略动态租户，防挂动态租户放大访问面）。
     */
    private void ensureCanAccess(String targetTenantId) {
        Long userId = LoginHelper.getUserId();
        boolean platformAdmin = userId != null && Boolean.TRUE.equals(permissionService.isPlatformAdmin(userId));
        String myTenantId = platformAdmin
            ? firstNonBlank(TenantHelper.getTenantId(), LoginHelper.getTenantId())
            : LoginHelper.getTenantId();
        AiConfigServiceImpl.ensureCanAccessAiConfig(myTenantId, targetTenantId, platformAdmin);
    }

    private static String firstNonBlank(String value, String fallback) {
        return StrUtil.isNotBlank(value) ? value : fallback;
    }

    /** Lock all provider key rows in this transaction, then re-read target row. */
    private AiProviderAccess lockProviderAndReload(Long id, AiProviderAccess owned) {
        TenantHelper.ignore(() -> accessMapper.lockProviderKeys(owned.getTenantId(), owned.getProvider()));
        AiProviderAccess fresh = TenantHelper.ignore(() -> accessMapper.selectById(id));
        if (fresh == null) {
            throw new ServiceException("钥匙行不存在或已删除");
        }
        return fresh;
    }

    /** Guard fails with 409 when this is the last enabled key. */
    private void guardNotLastEnabledKey(AiProviderAccess row) {
        long enabledCount = TenantHelper.ignore(() -> accessMapper.selectCount(
            new LambdaQueryWrapper<AiProviderAccess>()
                .eq(AiProviderAccess::getTenantId, row.getTenantId())
                .eq(AiProviderAccess::getProvider, row.getProvider())
                .and(w -> w.isNull(AiProviderAccess::getEnabled).or().eq(AiProviderAccess::getEnabled, "1"))));
        if (enabledCount <= 1) {
            throw new ServiceException("该厂商仅剩最后一把启用中的钥匙，不能停用/删除——请先添加新钥匙", 409);
        }
    }

    /** 行归属守卫：行必须存在且属于当前租户（或超管） */
    private AiProviderAccess requireOwnedRow(Long id) {
        AiProviderAccess row = TenantHelper.ignore(() -> accessMapper.selectById(id));
        if (row == null) {
            throw new ServiceException("钥匙行不存在或已删除");
        }
        ensureCanAccess(row.getTenantId());
        return row;
    }

    // ==================== 余额（Q8 深度设计：查得非算得，快照落钥匙行） ====================

    /** Q8 单钥匙余额刷新：实查厂商余额端点 → 快照落行 */
    @Override
    public AiProviderAccessVo refreshBalance(String tenantId, Long id) {
        AiProviderAccess row = requireOwnedRow(id);
        doRefreshBalanceSnapshot(row);
        return TenantHelper.ignore(() -> toVo(accessMapper.selectById(id)));
    }

    /** Q8 整厂批量刷新（手动「全部刷新」）：UNSUPPORTED 跳过零外呼，单把失败不断整批 */
    @Override
    public List<AiProviderAccessVo> refreshAllBalances(String tenantId, String provider) {
        ensureCanAccess(tenantId);
        List<AiProviderAccess> rows = selectRows(tenantId, provider);
        Long primaryId = idOf(primaryOf(rows));
        List<AiProviderAccessVo> out = new ArrayList<>(rows.size());
        for (AiProviderAccess row : rows) {
            if (isBalanceSupported(row.getProvider()) && !"UNSUPPORTED".equals(row.getBalanceStatus())) {
                try {
                    doRefreshBalanceSnapshot(row);
                } catch (Exception e) {
                    log.warn("[KeyPool] 批量余额刷新单把失败 id={}: {}", row.getId(), e.getMessage());
                }
            }
            AiProviderAccessVo vo = toVo(accessMapper.selectById(row.getId()));
            if (vo != null) {
                vo.setPrimary(primaryId != null && primaryId.equals(row.getId()));
            }
            out.add(vo);
        }
        return out;
    }

    /**
     * Q8 定时余额刷新（每日 04:30，与 02:30 对账/09:00 钱包/09:10 积分错峰）：
     * 全库 enabled 且非 UNSUPPORTED 钥匙串行探测（≥500ms/把防限流）。@Lock4j 跨节点互斥；
     * 快照非关键数据，重启错过不补跑（手动/次日自然新鲜）。
     */
    @Override
    @Scheduled(cron = "0 30 4 * * ?")
    @Lock4j(keys = {"'provider-balance-refresh'"})
    public void scheduledBalanceRefresh() {
        List<AiProviderAccess> rows = TenantHelper.ignore(() ->
            accessMapper.selectList(new LambdaQueryWrapper<AiProviderAccess>()
                .eq(AiProviderAccess::getEnabled, "1")));
        int ok = 0;
        int failed = 0;
        int skipped = 0;
        for (AiProviderAccess row : rows) {
            if (!isBalanceSupported(row.getProvider()) || "UNSUPPORTED".equals(row.getBalanceStatus())) {
                skipped++;
                continue;
            }
            try {
                doRefreshBalanceSnapshot(row);
                ok++;
            } catch (Exception e) {
                failed++;
                log.warn("[KeyPool] 定时余额刷新失败 id={} provider={}: {}",
                    row.getId(), row.getProvider(), e.getMessage());
            }
            try {
                Thread.sleep(REFRESH_INTERVAL_MS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (ok + failed > 0) {
            log.info("[KeyPool] 定时余额刷新完成: 成功 {} / 失败 {} / 跳过 {}", ok, failed, skipped);
        }
    }

    /** 厂商是否支持余额查询（与 ProbeClient.balance 路由分支同口径，探测前置判零外呼） */
    static boolean isBalanceSupported(String provider) {
        return provider != null && BALANCE_SUPPORTED.contains(provider.toUpperCase());
    }

    /**
     * 单钥匙余额实查+落快照。三态：OK（有数）/UNSUPPORTED（厂商不支持，此后零外呼）/
     * FAILED（本次失败，保留旧快照只挪 checked_at 与状态）。
     */
    private void doRefreshBalanceSnapshot(AiProviderAccess row) {
        AiProviderAccess patch = new AiProviderAccess();
        patch.setId(row.getId());
        patch.setBalanceCheckedAt(new Date());
        if (!isBalanceSupported(row.getProvider())) {
            patch.setBalanceStatus("UNSUPPORTED");
            TenantHelper.ignore(() -> accessMapper.updateById(patch));
            return;
        }
        try {
            AiProbeBo bo = new AiProbeBo();
            bo.setTenantId(row.getTenantId());
            bo.setProvider(row.getProvider());
            bo.setBaseUrl(row.getBaseUrl());
            bo.setApiKey(row.getApiKey());
            bo.setTimeoutSeconds(10);
            AiBalanceVo vo = probeClient.balance(bo);
            List<AiBalanceVo.BalanceInfo> balances = vo == null ? null : vo.getBalances();
            if (vo == null || !Boolean.TRUE.equals(vo.getAvailable()) || balances == null || balances.isEmpty()) {
                // 厂商支持但查不到数 → 钥匙级失败（key 无效/欠费），标 FAILED 保留旧值
                patch.setBalanceStatus("FAILED");
                TenantHelper.ignore(() -> accessMapper.updateById(patch));
                return;
            }
            AiBalanceVo.BalanceInfo first = balances.get(0);
            patch.setBalanceAmount(parseAmount(first.getTotalBalance()));
            patch.setBalanceCurrency(StrUtil.blankToDefault(first.getCurrency(), "CNY"));
            // OpenRouter 不限额 key（"不限"）amount=null：状态照 OK，选路不据此跳过
            patch.setBalanceStatus("OK");
            TenantHelper.ignore(() -> accessMapper.updateById(patch));
        } catch (Exception e) {
            patch.setBalanceStatus("FAILED");
            TenantHelper.ignore(() -> accessMapper.updateById(patch));
            throw e instanceof ServiceException se ? se : new ServiceException("余额查询失败: " + e.getMessage());
        }
    }

    /** 金额串安全转 BigDecimal（"不限"等非数值 → null=无法量化，仅展示） */
    private static BigDecimal parseAmount(String value) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ==================== 公共小件 ====================

    /**
     * 2026-12-09 Q3-1：整厂删除的默认模型槽守卫（纯函数，便于单测）。
     * 助手默认槽在前、后台任务槽在后；同一模型同时占两槽回两条（两种角色都真实存在）。
     */
    static List<String> defaultSlotBlockers(Set<Long> deletingConfigIds, Long assistantDefaultConfigId,
                                            Long backendDefaultConfigId, Map<Long, String> modelNames) {
        if (deletingConfigIds == null || deletingConfigIds.isEmpty()) {
            return List.of();
        }
        List<String> blockers = new ArrayList<>(2);
        if (isSlotInDeleting(assistantDefaultConfigId, deletingConfigIds)) {
            blockers.add(String.format(
                "「%s」是当前的助手默认模型——删除厂商后助手将无法回答，请先在 AI 助手设置里更换默认模型",
                displayName(assistantDefaultConfigId, modelNames)));
        }
        if (isSlotInDeleting(backendDefaultConfigId, deletingConfigIds)) {
            blockers.add(String.format(
                "「%s」是当前的后台任务默认模型（画像诊断、字段生成等）——请先更换默认模型后再删除厂商",
                displayName(backendDefaultConfigId, modelNames)));
        }
        return blockers;
    }

    /** 槽值 null/0=未设；>0 且落在待删模型集合里才算拦阻 */
    private static boolean isSlotInDeleting(Long slot, Set<Long> deletingConfigIds) {
        return slot != null && slot > 0 && deletingConfigIds.contains(slot);
    }

    private static String displayName(Long configId, Map<Long, String> modelNames) {
        String name = modelNames == null ? null : modelNames.get(configId);
        return StrUtil.isBlank(name) ? "未命名模型" : name;
    }

    /** 按租户+厂商取全部未删行，id 升序（首行语义=最老钥匙） */
    private List<AiProviderAccess> selectRows(String tenantId, String provider) {
        return selectRows(tenantId, provider, true);
    }

    /** 按租户取全部厂商未删行，provider/id 升序（Q3 厂商并集） */
    private List<AiProviderAccess> selectAllRows(String tenantId) {
        return selectRows(tenantId, null, false);
    }

    private List<AiProviderAccess> selectRows(String tenantId, String provider, boolean filterProvider) {
        LambdaQueryWrapper<AiProviderAccess> wrapper = new LambdaQueryWrapper<AiProviderAccess>()
            .eq(AiProviderAccess::getTenantId, tenantId)
            .eq(filterProvider, AiProviderAccess::getProvider, provider);
        if (filterProvider) {
            wrapper.orderByAsc(AiProviderAccess::getId);
        } else {
            wrapper.orderByAsc(AiProviderAccess::getProvider)
                .orderByAsc(AiProviderAccess::getId);
        }
        return TenantHelper.ignore(() -> accessMapper.selectList(wrapper));
    }

    /** 主钥匙 = enabled 按 id 升序第一行；全停用时兜底 id 最小行（探测端点仍有钥可探） */
    private static AiProviderAccess primaryOf(List<AiProviderAccess> rows) {
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        return rows.stream()
            .filter(r -> !"0".equals(r.getEnabled()))
            .findFirst()
            .orElse(rows.get(0));
    }

    private static Long idOf(AiProviderAccess row) {
        return row == null ? null : row.getId();
    }

    /** 实体转 VO（掩码 + 显示名） */
    private AiProviderAccessVo toVo(AiProviderAccess access) {
        if (access == null) {
            return null;
        }
        AiProviderAccessVo vo = MapstructUtils.convert(access, AiProviderAccessVo.class);
        vo.setApiKeyMask(AiConfigServiceImpl.maskApiKeyForDisplay(access.getApiKey()));
        if (vo.getProvider() != null) {
            try {
                vo.setProviderName(AiProvider.valueOf(vo.getProvider()).getLabel());
            } catch (IllegalArgumentException e) {
                vo.setProviderName(vo.getProvider());
            }
        }
        return vo;
    }
}
