package com.smartdock.market.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.market.domain.ExtensionCatalogRefresher;
import com.smartdock.market.domain.ExtensionKindHandler;
import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.domain.SysExtensionInstall;
import com.smartdock.market.domain.SysExtensionSource;
import com.smartdock.market.domain.bo.ExtensionSourceAddBo;
import com.smartdock.market.domain.vo.MarketCatalogVo;
import com.smartdock.market.domain.vo.MarketCheckVo;
import com.smartdock.market.domain.vo.MarketDetailVo;
import com.smartdock.market.domain.vo.MarketItemVo;
import com.smartdock.market.domain.vo.MarketSourceVo;
import com.smartdock.market.mapper.MarketChangelogMapper;
import com.smartdock.market.mapper.SysExtensionInstallMapper;
import com.smartdock.market.mapper.SysExtensionMapper;
import com.smartdock.market.mapper.SysExtensionSourceMapper;
import com.smartdock.market.support.ExtensionManifestValidator;
import com.smartdock.market.support.MarketAccessChecker;
import com.smartdock.market.support.MarketVersions;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.security.SecureRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 扩展市场服务（平台转向 B6，2026-12-14）：目录 / 详情 / 安装 / 启停 / 更新 / 卸载 / 检查更新 / 来源管理。
 *
 * <p>口径（工单 B6 写死）：市场只卖技能包 / 连接器 / 主题三类扩展，业务模块永不在市场；
 * 安装按租户，连接器例外——MCP 服务是平台级配置，只有超管能装，装完是一条停用的
 * mcp_server 行；卸载保留数据（技能使用统计 / MCP 调用审计不动）；删来源保留已安装。</p>
 *
 * <p><b>租户口径</b>：所有按租户动作的 tenantId 由 controller 解析后显式传入
 * （超管动态切租户时「看谁改谁」），服务里不读登录态租户。</p>
 *
 * @author smartdock
 */
@Slf4j
@Service
public class ExtensionMarketService {

    /** 官方来源固定标识 */
    public static final String OFFICIAL_SOURCE_KEY = "official";

    private final SysExtensionSourceMapper sourceMapper;
    private final SysExtensionMapper extensionMapper;
    private final SysExtensionInstallMapper installMapper;
    private final List<ExtensionKindHandler> handlers;
    private final ObjectProvider<ExtensionCatalogRefresher> catalogRefresher;
    private final MarketAccessChecker accessChecker;
    /** 更新日志最新已发布版本（板 Q7 MKT-01：市场版本号与更新日志页同一来源） */
    private final MarketChangelogMapper marketChangelogMapper;

    /** 做兼容性判断的当前应用版本（更新日志查不到时回退 application.yml smartdock.market.app-version） */
    @Value("${smartdock.market.app-version:1.12.0}")
    private String appVersion;

    /** Spring 注入构造：显式 @Autowired——类里另有一个纯单测兼容构造，避免 Spring 构造歧义 */
    @Autowired
    public ExtensionMarketService(SysExtensionSourceMapper sourceMapper, SysExtensionMapper extensionMapper,
                                  SysExtensionInstallMapper installMapper, List<ExtensionKindHandler> handlers,
                                  ObjectProvider<ExtensionCatalogRefresher> catalogRefresher,
                                  MarketAccessChecker accessChecker, MarketChangelogMapper marketChangelogMapper) {
        this.sourceMapper = sourceMapper;
        this.extensionMapper = extensionMapper;
        this.installMapper = installMapper;
        this.handlers = handlers;
        this.catalogRefresher = catalogRefresher;
        this.accessChecker = accessChecker;
        this.marketChangelogMapper = marketChangelogMapper;
    }

    /** 兼容既有纯单测构造：不传更新日志查询器时只走配置版本兜底 */
    public ExtensionMarketService(SysExtensionSourceMapper sourceMapper, SysExtensionMapper extensionMapper,
                                  SysExtensionInstallMapper installMapper, List<ExtensionKindHandler> handlers,
                                  ObjectProvider<ExtensionCatalogRefresher> catalogRefresher,
                                  MarketAccessChecker accessChecker) {
        this(sourceMapper, extensionMapper, installMapper, handlers, catalogRefresher, accessChecker, null);
    }

    /**
     * 当前应用版本：优先读更新日志最新已发布版本（与更新日志页 latest.version 一致，如 v1.16.1），
     * 查不到（无已发布版本 / 查询失败 / 纯单测未注入）时回退配置 smartdock.market.app-version。
     */
    String resolveAppVersion() {
        if (marketChangelogMapper != null) {
            try {
                String latest = marketChangelogMapper.selectLatestPublishedVersion();
                if (latest != null && !latest.isBlank()) {
                    return latest.trim();
                }
            } catch (Exception e) {
                log.warn("扩展市场：读取更新日志最新版本失败，回退配置版本 {}：{}", appVersion, e.getMessage());
            }
        }
        return appVersion;
    }

    /** kind → 处理器；缺处理器（理论不可能）安装时报人话错 */
    private Map<String, ExtensionKindHandler> handlerByKind;

    private Map<String, ExtensionKindHandler> handlerByKind() {
        if (handlerByKind == null) {
            handlerByKind = handlers.stream()
                .collect(Collectors.toMap(ExtensionKindHandler::kind, Function.identity()));
        }
        return handlerByKind;
    }

    // ------------------------------------------------------------------
    // 读：目录 / 详情 / 来源 / 检查更新
    // ------------------------------------------------------------------

    /** 目录 + 来源 + 我的安装态；q 搜名称 / 摘要 / 标签（忽略大小写），kind 过滤三值 */
    public MarketCatalogVo catalog(String q, String kind, String tenantId, Long userId) {
        String currentVersion = resolveAppVersion();
        List<SysExtensionSource> sources = sourceMapper.selectList(null);
        Map<Long, SysExtensionSource> sourceById = sources.stream()
            .collect(Collectors.toMap(SysExtensionSource::getId, Function.identity()));
        List<SysExtension> extensions = extensionMapper.selectList(SysExtensionMapper.availableOrderById());
        // 来源卡片的条目数要含已下架：再取一次全量（目录是小清单，最多百级）
        Map<Long, Long> countBySource = countBySource(extensionMapper.selectList(null));
        Map<String, SysExtensionInstall> installed = installedByExtKey(tenantId);

        String needle = q == null ? null : q.trim().toLowerCase(Locale.ROOT);
        List<MarketItemVo> items = new ArrayList<>();
        for (SysExtension ext : extensions) {
            if (needle != null && !matches(ext, needle)) {
                continue;
            }
            if (kind != null && !kind.isBlank() && !kind.equals(ext.getKind())) {
                continue;
            }
            items.add(toItem(ext, sourceById.get(ext.getSourceId()), installed.get(ext.getExtKey()),
                userId, currentVersion));
        }
        // 目录数据已不在、但还装着的兜底渲染（v1 正常流程到不了这里：删源只删来源行）
        for (SysExtensionInstall inst : installed.values()) {
            if (extensions.stream().noneMatch(e -> e.getExtKey().equals(inst.getExtKey()))) {
                items.add(ghostItem(inst));
            }
        }

        MarketCatalogVo vo = new MarketCatalogVo();
        vo.setAppVersion(currentVersion);
        vo.setSources(sources.stream().map(s -> toSourceVo(s, countBySource)).toList());
        vo.setItems(items);
        return vo;
    }

    /** 单个扩展全量：描述 / 更新日志 / 载荷摘要 / 我能不能装 */
    public MarketDetailVo detail(String extKey, String tenantId, Long userId) {
        SysExtension ext = extensionMapper.selectOne(new LambdaQueryWrapper<SysExtension>()
            .eq(SysExtension::getExtKey, extKey));
        if (ext == null) {
            throw new ServiceException("没有这个扩展：" + extKey);
        }
        SysExtensionSource source = sourceMapper.selectById(ext.getSourceId());
        MarketDetailVo vo = new MarketDetailVo();
        copyItem(toItem(ext, source, installedByExtKey(tenantId).get(extKey), userId, resolveAppVersion()), vo);
        vo.setDescription(ext.getDescription());
        vo.setChangelog(ext.getChangelog());
        vo.setPayloadSummary(payloadSummary(ext));
        return vo;
    }

    /** 来源清单（目录页头部与来源管理共用） */
    public List<MarketSourceVo> sources() {
        Map<Long, Long> countBySource = countBySource(extensionMapper.selectList(null));
        return sourceMapper.selectList(null).stream()
            .map(s -> toSourceVo(s, countBySource)).toList();
    }

    /** 重灌官方源并重算「有更新」 */
    public MarketCheckVo check(String tenantId, Long userId) {
        ExtensionCatalogRefresher refresher = catalogRefresher.getIfAvailable();
        if (refresher == null) {
            log.warn("扩展市场：拿不到官方清单重灌口（ExtensionCatalogRefresher），跳过重灌直接算更新数");
        } else {
            refresher.refreshOfficialCatalog();
        }
        int updates = 0;
        for (SysExtensionInstall inst : installMapper.selectList(tenantWrapper(tenantId))) {
            SysExtension ext = extensionMapper.selectOne(new LambdaQueryWrapper<SysExtension>()
                .eq(SysExtension::getExtKey, inst.getExtKey()));
            if (ext != null && MarketVersions.compare(ext.getVersion(), inst.getVersion()) > 0) {
                updates++;
            }
        }
        MarketCheckVo vo = new MarketCheckVo();
        vo.setUpdates(updates);
        vo.setCheckedAt(new Date());
        return vo;
    }

    // ------------------------------------------------------------------
    // 写：安装 / 启停 / 更新 / 卸载（安装行与处理器副作用同一事务）
    // ------------------------------------------------------------------

    /**
     * 安装最新兼容版本。重复点安装不报错：技能包 / 主题按 upsert 语义重装最新；
     * 连接器已装 = 直接返回（不许建第二条 mcp_server 行）。
     */
    @Transactional(rollbackFor = Exception.class)
    public String install(String extKey, String tenantId, Long userId) {
        SysExtension ext = requireAvailableExtension(extKey);
        requireInstallPermission(ext, userId);
        SysExtensionSource source = sourceMapper.selectById(ext.getSourceId());
        if (source == null) {
            throw new ServiceException("「" + ext.getName() + "」的来源已被删除，不能安装（已装过的不受影响）");
        }
        String currentVersion = resolveAppVersion();
        if (!MarketVersions.isCompatible(currentVersion, ext.getMinAppVersion())) {
            throw new ServiceException(MarketVersions.incompatibleReason(currentVersion, ext.getMinAppVersion())
                + "，暂不能安装「" + ext.getName() + "」");
        }
        SysExtensionInstall existing = installOne(tenantId, extKey);
        if (existing != null && SysExtension.KIND_CONNECTOR.equals(ext.getKind())) {
            return "已装过，连接器不重复创建服务行";
        }
        ExtensionKindHandler kindHandler = handler(ext);
        String ref = kindHandler.install(ext, tenantId, userId);
        // 安装行初始启停由处理器给：连接器以平台服务行的启停为准（可能早被管理员启用），
        // 技能包 / 主题装完即启用
        boolean enabledOnNew = kindHandler.enabledOnInstall(ref);
        upsertInstallRow(existing, ext, tenantId, userId, ref,
            enabledOnNew ? SysExtensionInstall.ENABLED_YES : SysExtensionInstall.ENABLED_NO);
        if (SysExtension.KIND_CONNECTOR.equals(ext.getKind())) {
            // 不区分「新建 / 复用已有服务行」：只说这条服务当前是启用还是停用
            return enabledOnNew
                ? "已加入；平台里这条服务当前是启用状态"
                : "服务行当前是停用状态，配置好地址与钥匙后可在市场启用";
        }
        return existing == null ? "已安装并生效" : "已更新到 " + ext.getVersion();
    }

    /** 启用 / 停用（处理器级动作 + 安装行翻转，同一事务） */
    @Transactional(rollbackFor = Exception.class)
    public String toggle(String extKey, boolean enabled, String tenantId, Long userId) {
        SysExtensionInstall inst = requireInstall(tenantId, extKey);
        SysExtension ext = requireExtensionRow(inst);
        requireInstallPermission(ext, userId);
        ext.setRefIdHint(inst.getRefId());
        handler(ext).setEnabled(ext, tenantId, enabled);
        inst.setEnabled(enabled ? SysExtensionInstall.ENABLED_YES : SysExtensionInstall.ENABLED_NO);
        inst.setUpdateTime(new Date());
        if (installMapper.updateById(inst) == 0) {
            throw new ServiceException("安装状态刚被别人改过，请刷新后重试");
        }
        return enabled ? "已启用" : "已停用";
    }

    /**
     * 更新到来源最新版（已是最新 = 人话返回，不动处理器）。
     *
     * <p>连接器例外（R1-6）：服务行是管理员在「能力中心 → MCP」配好的平台配置，清单里的
     * 地址只是占位模板——更新只切安装行版本，绝不调处理器回写服务行（否则真实地址被
     * 占位地址盖掉、启停也被重置）。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public String update(String extKey, String tenantId, Long userId) {
        SysExtensionInstall inst = requireInstall(tenantId, extKey);
        SysExtension ext = requireExtensionRow(inst);
        requireInstallPermission(ext, userId);
        if (MarketVersions.compare(ext.getVersion(), inst.getVersion()) <= 0) {
            return "已是最新版本（" + inst.getVersion() + "）";
        }
        String currentVersion = resolveAppVersion();
        if (!MarketVersions.isCompatible(currentVersion, ext.getMinAppVersion())) {
            throw new ServiceException(MarketVersions.incompatibleReason(currentVersion, ext.getMinAppVersion())
                + "，暂不能更新「" + ext.getName() + "」");
        }
        SysExtensionSource source = sourceMapper.selectById(ext.getSourceId());
        if (source == null) {
            // 工单口径：删源保留已安装，但「不能再更新」——目录行是删源前的旧缓存，不是维护中的版本
            throw new ServiceException("「" + ext.getName() + "」的来源已被删除，不能更新（已装功能不受影响）");
        }
        if (SysExtension.KIND_CONNECTOR.equals(ext.getKind())) {
            // 只升安装行版本；ref 传 null = 引用 id 保持 inst.getRefId()，服务行一个字不动
            upsertInstallRow(inst, ext, tenantId, userId, null, null);
            return "已更新到 " + ext.getVersion() + "（已配置的地址和钥匙保持不变）";
        }
        ExtensionKindHandler kindHandler = handler(ext);
        ext.setRefIdHint(inst.getRefId());
        String ref = kindHandler.install(ext, tenantId, userId);
        upsertInstallRow(inst, ext, tenantId, userId, ref, null);
        if (SysExtensionInstall.ENABLED_NO.equals(inst.getEnabled())) {
            // 安装行是停用态：更新只换内容、不偷偷启用——包里新增的技能也按停用处理，
            // 主题不会把已删的色板行加回来（R1-8）
            kindHandler.setEnabled(ext, tenantId, false);
        }
        return "已更新到 " + ext.getVersion();
    }

    /** 卸载（保留数据）：删处理器装进来的行 + 安装行；使用统计 / 调用审计不动 */
    @Transactional(rollbackFor = Exception.class)
    public String uninstall(String extKey, String tenantId, Long userId) {
        SysExtensionInstall inst = requireInstall(tenantId, extKey);
        SysExtension ext = requireExtensionRow(inst);
        requireInstallPermission(ext, userId);
        ext.setRefIdHint(inst.getRefId());
        handler(ext).uninstall(ext, tenantId);
        if (installMapper.deleteById(inst.getId()) == 0) {
            throw new ServiceException("安装状态刚被别人改过，请刷新后重试");
        }
        return "已卸载（数据保留）";
    }

    // ------------------------------------------------------------------
    // 来源管理（超管）
    // ------------------------------------------------------------------

    /** 新增自定义源：粘贴清单 JSON，服务端不做 URL 抓取（零 SSRF 面）。清单先整体过校验再入库 */
    @Transactional(rollbackFor = Exception.class)
    public String addSource(ExtensionSourceAddBo bo, Long userId) {
        requireSourceManager(userId);
        List<SysExtension> extensions = ExtensionManifestValidator.parseManifest(bo.getManifest());
        SysExtensionSource source = new SysExtensionSource();
        source.setSourceKey(nextCustomSourceKey());
        source.setName(bo.getName());
        source.setKind(SysExtensionSource.KIND_CUSTOM);
        source.setBuiltin("0");
        source.setManifestHash(ExtensionManifestValidator.sha256Hex(bo.getManifest()));
        source.setCreateBy(userId);
        source.setCreateTime(new Date());
        source.setUpdateBy(userId);
        source.setUpdateTime(new Date());
        sourceMapper.insert(source);
        for (SysExtension ext : extensions) {
            rejectIfExtKeyTaken(ext.getExtKey(), source.getId());
            ext.setSourceId(source.getId());
            ext.setEnabled(SysExtension.ENABLED_YES);
            Date now = new Date();
            ext.setCreateTime(now);
            ext.setUpdateTime(now);
            if (extensionMapper.selectOne(new LambdaQueryWrapper<SysExtension>()
                .eq(SysExtension::getExtKey, ext.getExtKey())) == null) {
                ext.setId(IdWorker.getId());
            }
            extensionMapper.upsert(ext);
        }
        return "来源已添加（" + extensions.size() + " 个条目）";
    }

    /**
     * 删来源：官方源拒绝；自定义源删除后「保留已安装」——安装行与处理器装进租户的
     * 数据原样不动（只是不能再更新）。目录条目行保留（payload 还要给启停 / 卸载用），
     * 条目在新来源里重交同标识时自动归入新来源（见 rejectIfExtKeyTaken）。
     */
    @Transactional(rollbackFor = Exception.class)
    public String deleteSource(Long sourceId, Long userId) {
        requireSourceManager(userId);
        SysExtensionSource source = sourceMapper.selectById(sourceId);
        if (source == null) {
            throw new ServiceException("没有这个来源");
        }
        if ("1".equals(source.getBuiltin()) || SysExtensionSource.KIND_OFFICIAL.equals(source.getKind())) {
            throw new ServiceException("官方来源不能删除");
        }
        sourceMapper.deleteById(sourceId);
        return "来源已删除（已安装的扩展保留、照常可用，只是不能再更新）";
    }

    /**
     * 官方源灌种（Seeder 与「检查更新」共用）：按 ext_key upsert，manifest_hash 相同跳过；
     * 从不删除已有安装。返回真正写入的条目数。
     */
    @Transactional(rollbackFor = Exception.class)
    public int seedOfficialSource(String sourceName, List<SysExtension> extensions, String manifestHash) {
        SysExtensionSource source = sourceMapper.selectOne(new LambdaQueryWrapper<SysExtensionSource>()
            .eq(SysExtensionSource::getSourceKey, OFFICIAL_SOURCE_KEY));
        if (source != null && manifestHash.equals(source.getManifestHash())) {
            return 0;
        }
        Date now = new Date();
        if (source == null) {
            source = new SysExtensionSource();
            source.setSourceKey(OFFICIAL_SOURCE_KEY);
            source.setName(sourceName);
            source.setKind(SysExtensionSource.KIND_OFFICIAL);
            source.setBuiltin("1");
            source.setManifestHash(manifestHash);
            source.setCreateTime(now);
            source.setUpdateTime(now);
            sourceMapper.insert(source);
        } else {
            if (!"1".equals(source.getBuiltin())) {
                source.setBuiltin("1");
            }
            if (!SysExtensionSource.KIND_OFFICIAL.equals(source.getKind())) {
                source.setKind(SysExtensionSource.KIND_OFFICIAL);
            }
            source.setName(sourceName);
            source.setManifestHash(manifestHash);
            source.setUpdateTime(now);
            sourceMapper.updateById(source);
        }
        int written = 0;
        for (SysExtension ext : extensions) {
            SysExtension existing = extensionMapper.selectOne(new LambdaQueryWrapper<SysExtension>()
                .eq(SysExtension::getExtKey, ext.getExtKey()));
            if (existing != null && !existing.getSourceId().equals(source.getId())
                && sourceMapper.selectById(existing.getSourceId()) != null) {
                log.warn("扩展市场：官方条目 {} 的标识已被其它在世来源占用，跳过灌种", ext.getExtKey());
                continue;
            }
            ext.setSourceId(source.getId());
            ext.setEnabled(SysExtension.ENABLED_YES);
            ext.setCreateTime(existing == null ? now : existing.getCreateTime());
            ext.setUpdateTime(now);
            if (existing == null) {
                ext.setId(IdWorker.getId());
            }
            extensionMapper.upsert(ext);
            written++;
        }
        return written;
    }

    // ------------------------------------------------------------------
    // 私有：装配与口径
    // ------------------------------------------------------------------

    private ExtensionKindHandler handler(SysExtension ext) {
        ExtensionKindHandler h = handlerByKind().get(ext.getKind());
        if (h == null) {
            throw new ServiceException("「" + ext.getExtKey() + "」的类别没有对应处理器：" + ext.getKind());
        }
        return h;
    }

    private SysExtension requireAvailableExtension(String extKey) {
        SysExtension ext = extensionMapper.selectOne(new LambdaQueryWrapper<SysExtension>()
            .eq(SysExtension::getExtKey, extKey));
        if (ext == null) {
            throw new ServiceException("没有这个扩展：" + extKey);
        }
        if (!SysExtension.ENABLED_YES.equals(ext.getEnabled())) {
            throw new ServiceException("「" + ext.getName() + "」已下架，不能新装");
        }
        return ext;
    }

    private SysExtensionInstall requireInstall(String tenantId, String extKey) {
        SysExtensionInstall inst = installOne(tenantId, extKey);
        if (inst == null) {
            throw new ServiceException("这个扩展还没有安装，先装再用");
        }
        return inst;
    }

    /** 安装行的目录条目必须还在：删源保留条目（见 deleteSource），到不了这里基本是数据被人手动动了 */
    private SysExtension requireExtensionRow(SysExtensionInstall inst) {
        SysExtension ext = extensionMapper.selectOne(new LambdaQueryWrapper<SysExtension>()
            .eq(SysExtension::getExtKey, inst.getExtKey()));
        if (ext == null) {
            throw new ServiceException("「" + inst.getExtKey() + "」的目录数据已不存在，无法在市场里操作；已装功能不受影响");
        }
        return ext;
    }

    /** 连接器=超管 + 外部服务配置权限；技能包/主题=技能编辑权限（与工单 §4 表格一致） */
    private void requireInstallPermission(SysExtension ext, Long userId) {
        if (SysExtension.KIND_CONNECTOR.equals(ext.getKind())) {
            if (!accessChecker.isSuperAdmin(userId) || !accessChecker.hasMcpConfigPermission()) {
                throw new ServiceException("连接器由平台管理员安装（要超管 + 外部服务配置权限）");
            }
            return;
        }
        if (!accessChecker.hasSkillEditPermission()) {
            throw new ServiceException("装技能包 / 主题需要「技能编辑」权限（smartdock:assistant:skill:edit）");
        }
    }

    private void requireSourceManager(Long userId) {
        if (!accessChecker.isSuperAdmin(userId)) {
            throw new ServiceException("来源管理只有平台管理员可以操作");
        }
    }

    private void rejectIfExtKeyTaken(String extKey, Long newSourceId) {
        SysExtension existing = extensionMapper.selectOne(new LambdaQueryWrapper<SysExtension>()
            .eq(SysExtension::getExtKey, extKey));
        if (existing == null || existing.getSourceId().equals(newSourceId)) {
            return;
        }
        SysExtensionSource owner = sourceMapper.selectById(existing.getSourceId());
        if (owner != null) {
            throw new ServiceException("扩展标识 " + extKey + " 已被来源「" + owner.getName() + "」占用，换一个标识");
        }
        // 旧来源已删（孤儿条目）：允许新来源收编，upsert 会改写归属与内容
    }

    private void upsertInstallRow(SysExtensionInstall existing, SysExtension ext, String tenantId,
                                  Long userId, String ref, String enabledOnNew) {
        SysExtensionInstall row = existing == null ? new SysExtensionInstall() : existing;
        if (existing == null) {
            row.setId(IdWorker.getId());
            row.setTenantId(tenantId);
            row.setInstalledBy(userId);
            row.setInstalledAt(new Date());
            row.setEnabled(enabledOnNew == null ? SysExtensionInstall.ENABLED_YES : enabledOnNew);
        }
        row.setExtKey(ext.getExtKey());
        row.setKind(ext.getKind());
        row.setVersion(ext.getVersion());
        if (ref != null) {
            row.setRefId(Long.valueOf(ref));
        }
        row.setUpdateTime(new Date());
        installMapper.upsert(row);
    }

    private SysExtensionInstall installOne(String tenantId, String extKey) {
        return installMapper.selectOne(tenantWrapper(tenantId)
            .eq(SysExtensionInstall::getExtKey, extKey));
    }

    /** 安装表查询一律显式带租户条件（mapper 已 @InterceptorIgnore，见类注释） */
    private static LambdaQueryWrapper<SysExtensionInstall> tenantWrapper(String tenantId) {
        return new LambdaQueryWrapper<SysExtensionInstall>()
            .eq(SysExtensionInstall::getTenantId, tenantId);
    }

    private Map<String, SysExtensionInstall> installedByExtKey(String tenantId) {
        Map<String, SysExtensionInstall> out = new LinkedHashMap<>();
        for (SysExtensionInstall inst : installMapper.selectList(tenantWrapper(tenantId))) {
            out.put(inst.getExtKey(), inst);
        }
        return out;
    }

    private boolean matches(SysExtension ext, String lowerQ) {
        return contains(ext.getName(), lowerQ)
            || contains(ext.getSummary(), lowerQ)
            || contains(ext.getTags(), lowerQ);
    }

    private static boolean contains(String text, String lowerQ) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(lowerQ);
    }

    private MarketItemVo toItem(SysExtension ext, SysExtensionSource source,
                                SysExtensionInstall inst, Long userId, String currentVersion) {
        MarketItemVo vo = new MarketItemVo();
        vo.setExtKey(ext.getExtKey());
        vo.setKind(ext.getKind());
        vo.setName(ext.getName());
        vo.setSummary(ext.getSummary());
        vo.setTags(splitTags(ext.getTags()));
        vo.setVersion(ext.getVersion());
        vo.setMinAppVersion(ext.getMinAppVersion());
        vo.setCompatible(MarketVersions.isCompatible(currentVersion, ext.getMinAppVersion()));
        vo.setIncompatibleReason(MarketVersions.incompatibleReason(currentVersion, ext.getMinAppVersion()));
        boolean installed = inst != null;
        vo.setInstalled(installed);
        if (installed) {
            vo.setInstalledVersion(inst.getVersion());
            vo.setEnabled(SysExtensionInstall.ENABLED_YES.equals(inst.getEnabled()));
            // 来源已删 = 清单不再维护，没有「最新版」可更（工单口径「不能再更新」）
            vo.setUpdateAvailable(source != null
                && MarketVersions.compare(ext.getVersion(), inst.getVersion()) > 0);
        }
        vo.setSourceMissing(source == null ? Boolean.TRUE : null);
        vo.setSourceKey(source == null ? "" : source.getSourceKey());
        vo.setSourceName(source == null ? "（来源已删除）" : source.getName());
        boolean permissionOk = SysExtension.KIND_CONNECTOR.equals(ext.getKind())
            ? accessChecker.isSuperAdmin(userId) && accessChecker.hasMcpConfigPermission()
            : accessChecker.hasSkillEditPermission();
        vo.setCanManage(permissionOk);
        if (!installed && source == null) {
            // 来源已删：清单不再维护，界面别给「安装」——点了后端也会报来源已删（R1-4）
            vo.setCanInstall(false);
            vo.setPermissionHint("来源已删除，不能再安装");
        } else {
            vo.setCanInstall(vo.isCompatible() && permissionOk);
            if (!permissionOk) {
                vo.setPermissionHint(SysExtension.KIND_CONNECTOR.equals(ext.getKind())
                    ? "连接器由平台管理员安装"
                    : "需要「技能编辑」权限（smartdock:assistant:skill:edit）");
            }
        }
        return vo;
    }

    /** 目录数据不在但还装着的最小渲染（v1 正常流程到不了；只读展示，不能装/更/卸） */
    private MarketItemVo ghostItem(SysExtensionInstall inst) {
        MarketItemVo vo = new MarketItemVo();
        vo.setExtKey(inst.getExtKey());
        vo.setKind(inst.getKind());
        vo.setName(inst.getExtKey());
        vo.setSummary("（目录数据已不存在，已装功能照常可用）");
        vo.setTags(List.of());
        vo.setVersion(inst.getVersion());
        vo.setCompatible(true);
        vo.setInstalled(true);
        vo.setInstalledVersion(inst.getVersion());
        vo.setEnabled(SysExtensionInstall.ENABLED_YES.equals(inst.getEnabled()));
        vo.setUpdateAvailable(false);
        vo.setSourceMissing(Boolean.TRUE);
        vo.setSourceKey("");
        vo.setSourceName("（来源已删除）");
        vo.setCanInstall(false);
        vo.setCanManage(false);
        vo.setPermissionHint("目录数据已不存在，请在来源恢复后管理这项扩展");
        return vo;
    }

    private static void copyItem(MarketItemVo from, MarketDetailVo to) {
        to.setExtKey(from.getExtKey());
        to.setKind(from.getKind());
        to.setName(from.getName());
        to.setSummary(from.getSummary());
        to.setTags(from.getTags());
        to.setVersion(from.getVersion());
        to.setMinAppVersion(from.getMinAppVersion());
        to.setCompatible(from.isCompatible());
        to.setIncompatibleReason(from.getIncompatibleReason());
        to.setInstalled(from.isInstalled());
        to.setInstalledVersion(from.getInstalledVersion());
        to.setEnabled(from.getEnabled());
        to.setUpdateAvailable(from.isUpdateAvailable());
        to.setSourceKey(from.getSourceKey());
        to.setSourceName(from.getSourceName());
        to.setSourceMissing(from.getSourceMissing());
        to.setCanInstall(from.isCanInstall());
        to.setCanManage(from.isCanManage());
        to.setPermissionHint(from.getPermissionHint());
    }

    /** 载荷摘要：详情页只给「装了会得到什么」，不吐原始 payload；连接器地址只给主机，不给完整地址 */
    private MarketDetailVo.PayloadSummaryVo payloadSummary(SysExtension ext) {
        MarketDetailVo.PayloadSummaryVo summary = new MarketDetailVo.PayloadSummaryVo();
        if (ext.getPayload() == null || ext.getPayload().isBlank()) {
            return summary;
        }
        try {
            JsonNode payload = new ObjectMapper().readTree(ext.getPayload());
            if (SysExtension.KIND_SKILL_PACK.equals(ext.getKind())) {
                List<MarketDetailVo.SkillBriefVo> skills = new ArrayList<>();
                for (JsonNode skill : payload.withArray("skills")) {
                    MarketDetailVo.SkillBriefVo brief = new MarketDetailVo.SkillBriefVo();
                    brief.setSkillId(textOf(skill, "skillId"));
                    brief.setName(textOf(skill, "displayName"));
                    brief.setMinRole(textOf(skill, "minRole"));
                    skills.add(brief);
                }
                summary.setSkills(skills);
            } else if (SysExtension.KIND_CONNECTOR.equals(ext.getKind())) {
                summary.setTransportType(textOf(payload, "transportType"));
                summary.setUrl(hostOnly(textOf(payload, "url")));
                JsonNode readOnly = payload.get("readOnly");
                summary.setReadOnly(readOnly == null || readOnly.isNull() ? null : readOnly.asText());
            } else if (SysExtension.KIND_THEME.equals(ext.getKind())) {
                summary.setPalette(textOf(payload, "palette"));
            }
        } catch (Exception badPayload) {
            log.warn("扩展市场：条目 {} 的 payload 解析失败，摘要按空给（{}）", ext.getExtKey(), badPayload.getMessage());
        }
        return summary;
    }

    /** 地址只留「协议 + 主机（有端口带端口）」；解析不了给 null（R1-1：详情页不回显完整地址） */
    private static String hostOnly(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            java.net.URI uri = java.net.URI.create(url);
            if (uri.getHost() == null) {
                return null;
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme() + "://";
            return scheme + uri.getHost() + (uri.getPort() >= 0 ? ":" + uri.getPort() : "");
        } catch (IllegalArgumentException badUrl) {
            return null;
        }
    }

    private static String textOf(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static List<String> splitTags(String tags) {
        if (tags == null || tags.isBlank()) {
            return List.of();
        }
        return List.of(tags.split(","));
    }

    private static MarketSourceVo toSourceVo(SysExtensionSource source, Map<Long, Long> countBySource) {
        MarketSourceVo vo = new MarketSourceVo();
        vo.setId(source.getId());
        vo.setSourceKey(source.getSourceKey());
        vo.setName(source.getName());
        vo.setKind(source.getKind());
        vo.setBuiltin("1".equals(source.getBuiltin()));
        vo.setExtensionCount(countBySource.getOrDefault(source.getId(), 0L).intValue());
        vo.setUpdatedAt(source.getUpdateTime());
        return vo;
    }

    /** 来源 → 目录条目数（含已下架；来源已删的孤儿条目无处归，不计数） */
    private static Map<Long, Long> countBySource(List<SysExtension> extensions) {
        if (extensions == null) {
            return Map.of();
        }
        return extensions.stream()
            .filter(e -> e.getSourceId() != null)
            .collect(Collectors.groupingBy(SysExtension::getSourceId, Collectors.counting()));
    }

    /** 自定义源标识：custom- + 8 位随机十六进制；撞了（几乎不可能）重试 */
    private String nextCustomSourceKey() {
        SecureRandom random = new SecureRandom();
        for (int attempt = 0; attempt < 3; attempt++) {
            String candidate = "custom-" + String.format("%08x", random.nextInt(1 << 28));
            if (sourceMapper.selectOne(new LambdaQueryWrapper<SysExtensionSource>()
                .eq(SysExtensionSource::getSourceKey, candidate)) == null) {
                return candidate;
            }
        }
        throw new ServiceException("来源标识生成失败，请重试");
    }
}
