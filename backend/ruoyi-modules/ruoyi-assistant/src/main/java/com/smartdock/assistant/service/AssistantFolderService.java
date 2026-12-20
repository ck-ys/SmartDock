package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.gateway.RunStatusGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.domain.vo.AssistantFolderInfoVo;
import com.smartdock.assistant.domain.vo.AssistantFolderTaskCountVo;
import com.smartdock.assistant.domain.vo.AssistantFolderTaskVo;
import com.smartdock.assistant.domain.vo.AssistantFolderVo;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 项目（文件工作区）服务（项目工作区批次，2026-12-20）：项目列表 / 信息卡 / 任务列表 /
 * 改名 / 置顶 / 归档 / 改图标，以及供会话侧复用的项目创建与归属校验。
 *
 * <p>权限串不新增（端点统一 {@code smartdock:assistant:use}），按项目号操作的公开方法一律先校
 * {@code tenantId + userId + folderId} 归属；不存在 / 异主 / 跨租户 / 已删统一 404 防探测。
 * 项目列表与「按工作区键建项目」没有项目号可校，只按 {@code tenantId + userId} 过滤 / 落库；
 * 公开静态纯函数（requireFolderId / normalizeName / normalizeIcon / isValidEmoji）只做格式校验、不碰归属。
 * 写操作只改项目自身元数据，不搬文件、不删目录。</p>
 *
 * <p>图标白名单 {@link #LUCIDE_WHITELIST} 必须与前端 {@code projectIcon.ts} 的 key 集合完全一致
 * （canonical 73 key，大小写敏感，必须含 {@code hammer}）；双端各加集合相等的同步测试。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantFolderService {

    /** Lucide 图标白名单（契约 §3.6 冻结的 canonical 73 key；与前端 projectIcon.ts 同集合） */
    public static final Set<String> LUCIDE_WHITELIST = Set.of(
        "activity", "alarm-clock", "archive", "award", "bell", "book", "book-open", "bookmark", "box",
        "briefcase", "building", "calculator", "calendar", "camera", "check", "clipboard", "clock", "cloud",
        "code", "coffee", "compass", "database", "download", "file", "file-text", "filter", "flag", "folder",
        "gift", "globe", "graduation-cap", "hammer", "heart", "home", "image", "inbox", "key", "layers",
        "lightbulb", "link", "list", "lock", "mail", "map", "message-circle", "music", "package", "palette",
        "pen", "phone", "play", "puzzle", "refresh-cw", "rocket", "search", "server", "settings", "shield",
        "shopping-cart", "sparkles", "star", "tag", "target", "terminal", "trash-2", "trending-up", "upload",
        "user", "users", "video", "wallet", "wrench", "zap"
    );

    /** 项目信息卡磁盘位置固定文案（不暴露本地绝对路径） */
    public static final String LOCATION_LABEL = "项目文件夹";

    private static final int MAX_NAME_CODE_POINTS = 60;
    private static final int MAX_ICON_LENGTH = 64;
    private static final int MAX_EMOJI_CODE_POINTS = 16;
    private static final int DEFAULT_TASK_LIMIT = 5;
    private static final int MAX_TASK_LIMIT = 100;
    private static final Pattern LUCIDE_KEY_PATTERN = Pattern.compile("^[a-z0-9-]+$");

    /** 变体选择符 VS16（FE0F） */
    private static final int VS16 = 0xFE0F;
    /** 零宽连接符 ZWJ（200D） */
    private static final int ZWJ = 0x200D;
    /** 组合用围框键帽（20E3） */
    private static final int KEYCAP_ENCLOSING = 0x20E3;
    private static final int REGIONAL_INDICATOR_START = 0x1F1E6;
    private static final int REGIONAL_INDICATOR_END = 0x1F1FF;
    private static final int SKIN_TONE_START = 0x1F3FB;
    private static final int SKIN_TONE_END = 0x1F3FF;
    /** Emoji tag 序列字符区间（E0020–E007F，含 CANCEL TAG E007F） */
    private static final int TAG_START = 0xE0020;
    private static final int TAG_END = 0xE007F;

    private final AssistantFolderMapper folderMapper;
    private final AssistantConversationMapper conversationMapper;
    private final AssistantWorkspaceScopeResolver scopeResolver;
    private final RunStatusGateway runStatusGateway;
    private final WorkspaceManager workspaceManager;

    // ------------------------------------------------------------------ 读

    /** 项目列表（置顶优先 → update_time 倒序 → id 倒序；排序由 SQL 保证，不二次排）。 */
    public List<AssistantFolderVo> listFolders(String tenantId, Long userId, boolean includeArchived) {
        List<AssistantFolder> folders = folderMapper.selectListForUser(tenantId, userId, includeArchived);
        if (folders == null || folders.isEmpty()) {
            return List.of();
        }
        List<Long> folderIds = folders.stream()
            .filter(Objects::nonNull)
            .map(AssistantFolder::getId)
            .filter(Objects::nonNull)
            .toList();
        Map<Long, Long> taskCounts = new HashMap<>();
        if (!folderIds.isEmpty()) {
            List<AssistantFolderTaskCountVo> rows = folderMapper.countTasksByFolderIds(tenantId, userId, folderIds);
            if (rows != null) {
                for (AssistantFolderTaskCountVo row : rows) {
                    if (row == null || row.getFolderId() == null) {
                        continue;
                    }
                    taskCounts.put(row.getFolderId(), row.getTaskCount() == null ? 0L : row.getTaskCount());
                }
            }
        }
        List<AssistantFolderVo> out = new ArrayList<>(folders.size());
        for (AssistantFolder folder : folders) {
            if (folder == null) {
                continue;
            }
            out.add(toFolderVo(folder, taskCounts.getOrDefault(folder.getId(), 0L)));
        }
        return out;
    }

    /**
     * 项目信息卡：文件数 / 总字节必须来自真实工作区扫描（与文件面板同口径），读取失败返回错误，
     * 绝不返回假 0。项目目录尚未创建时 {@code store.list()} 返回真实空清单。
     */
    public AssistantFolderInfoVo folderInfo(String tenantId, Long userId, Long folderId) {
        Long fid = requireFolderId(folderId);
        AssistantWorkspaceScopeResolver.WorkspaceScope scope = resolveByFolder(tenantId, userId, fid);
        AssistantFolder folder = scope.folder();
        if (folder == null) {
            throw new ServiceException("项目不存在或无权访问", 404);
        }
        int fileCount = 0;
        long totalBytes = 0L;
        try {
            WorkspaceStore store = new WorkspaceStore(
                workspaceManager.getWorkspace(), tenantId, userId, scope.workspaceKey(), null, true);
            List<WorkspaceFile> files = store.list();
            if (files != null) {
                for (WorkspaceFile file : files) {
                    if (file == null) {
                        continue;
                    }
                    fileCount++;
                    totalBytes += file.bytes();
                }
            }
        } catch (WorkspaceFileException e) {
            throw new ServiceException(e.getMessage(), e.status());
        } catch (RuntimeException e) {
            log.warn("[AssistantFolder] 读取项目文件统计失败 folderId={}: {}", fid, e.toString());
            throw new ServiceException("读取项目文件统计失败，请稍后重试", 500);
        }
        AssistantFolderInfoVo vo = new AssistantFolderInfoVo();
        vo.setId(folder.getId());
        vo.setName(folder.getName());
        vo.setIcon(folder.getIcon());
        vo.setLocationLabel(LOCATION_LABEL);
        vo.setFileCount(fileCount);
        vo.setTotalBytes(totalBytes);
        vo.setUpdatedAt(updatedAtOf(folder));
        return vo;
    }

    /**
     * 项目任务列表（含归档任务，不筛 status；不含草稿与已删）。
     * limit 默认 5、封顶 100；offset 默认 0 且不为负；排序 {@code last_message_time DESC NULLS LAST, id DESC}。
     * {@code running} 与 {@code lastRunStatus} 同源：只查一次 {@code latestRunStatusByThreads}。
     */
    public List<AssistantFolderTaskVo> listTasks(String tenantId, Long userId, Long folderId, int limit, int offset) {
        Long fid = requireFolderId(folderId);
        requireOwned(tenantId, userId, fid);
        int safeLimit = limit <= 0 ? DEFAULT_TASK_LIMIT : Math.min(limit, MAX_TASK_LIMIT);
        int safeOffset = Math.max(0, offset);
        LambdaQueryWrapper<AssistantConversation> query = new LambdaQueryWrapper<AssistantConversation>()
            .eq(AssistantConversation::getTenantId, tenantId)
            .eq(AssistantConversation::getUserId, userId)
            .eq(AssistantConversation::getDelFlag, "0")
            .eq(AssistantConversation::getIsDraft, "0")
            .eq(AssistantConversation::getFolderId, fid)
            // PG 的 DESC 默认 NULLS FIRST；新任务行 last_message_time 可能为空，必须显式 NULLS LAST
            .last("ORDER BY last_message_time DESC NULLS LAST, id DESC LIMIT " + safeLimit + " OFFSET " + safeOffset);
        List<AssistantConversation> rows = conversationMapper.selectList(query);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<String> threadIds = rows.stream()
            .filter(Objects::nonNull)
            .map(AssistantConversation::getThreadId)
            .filter(t -> t != null && !t.isBlank())
            // 查库与回填都按去首尾空格后的会话号（与 ConversationQueryService / RunStatusGatewayImpl 同口径）
            .map(String::trim)
            .distinct()
            .toList();
        Map<String, String> latest = null;
        if (!threadIds.isEmpty()) {
            latest = runStatusGateway.latestRunStatusByThreads(tenantId, userId, threadIds);
        }
        if (latest == null) {
            latest = Map.of();
        }
        List<AssistantFolderTaskVo> out = new ArrayList<>(rows.size());
        for (AssistantConversation row : rows) {
            if (row == null) {
                continue;
            }
            String threadKey = row.getThreadId() == null ? null : row.getThreadId().trim();
            String status = threadKey == null || threadKey.isEmpty() ? null : latest.get(threadKey);
            AssistantFolderTaskVo vo = new AssistantFolderTaskVo();
            vo.setId(row.getId());
            vo.setThreadId(row.getThreadId());
            vo.setTitle(row.getTitle());
            vo.setLastMessageTime(row.getLastMessageTime());
            vo.setRunning("RUNNING".equals(status));
            vo.setLastRunStatus(status);
            vo.setArchived("ARCHIVED".equals(row.getStatus()));
            vo.setFolderId(row.getFolderId());
            out.add(vo);
        }
        return out;
    }

    // ------------------------------------------------------------------ 写（只改元数据）

    /** 重命名（trim 后 1-60 码点；允许重名）；返回最新项目行（含 taskCount）。 */
    public AssistantFolderVo rename(String tenantId, Long userId, Long folderId, String name) {
        Long fid = requireFolderId(folderId);
        String normalizedName = normalizeName(name);
        requireOwned(tenantId, userId, fid);
        int updated = folderMapper.rename(tenantId, userId, fid, normalizedName);
        if (updated <= 0) {
            throw new ServiceException("项目不存在或无权访问", 404);
        }
        AssistantFolder folder = folderMapper.selectOwned(tenantId, userId, fid);
        if (folder == null) {
            throw new ServiceException("项目不存在或无权访问", 404);
        }
        return toFolderVo(folder, taskCountOf(tenantId, userId, fid));
    }

    /** 置顶 / 取消置顶（幂等；缺 pinned 报 400）。 */
    public void setPinned(String tenantId, Long userId, Long folderId, Boolean pinned) {
        if (pinned == null) {
            throw new ServiceException("缺少置顶状态", 400);
        }
        Long fid = requireFolderId(folderId);
        requireOwned(tenantId, userId, fid);
        int updated = folderMapper.updatePinned(tenantId, userId, fid, pinned ? "1" : "0");
        if (updated <= 0) {
            throw new ServiceException("项目不存在或无权访问", 404);
        }
    }

    /** 软归档 / 恢复（幂等；不物理删、不删共享文件；缺 archived 报 400）。 */
    public void setArchived(String tenantId, Long userId, Long folderId, Boolean archived) {
        if (archived == null) {
            throw new ServiceException("缺少归档状态", 400);
        }
        Long fid = requireFolderId(folderId);
        requireOwned(tenantId, userId, fid);
        int updated = folderMapper.updateArchived(tenantId, userId, fid, archived ? "1" : "0");
        if (updated <= 0) {
            throw new ServiceException("项目不存在或无权访问", 404);
        }
    }

    /** 更改图标（null / "" 恢复默认；合法值原样存库）；返回最新项目行（含最新 icon）。 */
    public AssistantFolderVo updateIcon(String tenantId, Long userId, Long folderId, String icon) {
        Long fid = requireFolderId(folderId);
        String normalizedIcon = normalizeIcon(icon);
        requireOwned(tenantId, userId, fid);
        int updated = folderMapper.updateIcon(tenantId, userId, fid, normalizedIcon);
        if (updated <= 0) {
            throw new ServiceException("项目不存在或无权访问", 404);
        }
        AssistantFolder folder = folderMapper.selectOwned(tenantId, userId, fid);
        if (folder == null) {
            throw new ServiceException("项目不存在或无权访问", 404);
        }
        return toFolderVo(folder, taskCountOf(tenantId, userId, fid));
    }

    // ------------------------------------------------------------------ 供会话侧复用

    /**
     * 按工作区键幂等确保项目存在（与首条任务同事务）：先查后插，唯一索引冲突时
     * {@code insertIgnore} 返回 0 并回查帮助胜出方；回查仍为空则 500，让外层事务回滚不留半成品。
     */
    @Transactional(rollbackFor = Exception.class)
    public AssistantFolder ensureForWorkspace(String tenantId, Long userId, String workspaceKey, String name) {
        if (workspaceKey == null || workspaceKey.isBlank() || workspaceKey.length() > 128) {
            throw new ServiceException("会话标识不正确", 400);
        }
        String normalizedName = normalizeName(name);
        AssistantFolder existing = folderMapper.selectByWorkspace(tenantId, userId, workspaceKey);
        if (existing != null) {
            return existing;
        }
        AssistantFolder folder = new AssistantFolder();
        folder.setId(IdWorker.getId());
        folder.setTenantId(tenantId);
        folder.setUserId(userId);
        folder.setName(normalizedName);
        folder.setWorkspaceKey(workspaceKey);
        folder.setIsPinned("0");
        folder.setIsArchived("0");
        folder.setIcon(null);
        folder.setDelFlag("0");
        folderMapper.insertIgnore(folder);
        AssistantFolder created = folderMapper.selectByWorkspace(tenantId, userId, workspaceKey);
        if (created == null) {
            throw new ServiceException("项目创建失败", 500);
        }
        return created;
    }

    /** 归属校验：不存在 / 异主 / 跨租户 / 已删一律 404，不泄露 id 是否存在。 */
    public AssistantFolder requireOwned(String tenantId, Long userId, Long folderId) {
        Long fid = requireFolderId(folderId);
        AssistantFolder folder = folderMapper.selectOwned(tenantId, userId, fid);
        if (folder == null) {
            throw new ServiceException("项目不存在或无权访问", 404);
        }
        return folder;
    }

    // ------------------------------------------------------------------ 公共校验纯函数

    /** 项目 id 必填且为正；不合法抛 400（不查库）。 */
    public static Long requireFolderId(Long folderId) {
        if (folderId == null || folderId <= 0) {
            throw new ServiceException("项目编号不正确", 400);
        }
        return folderId;
    }

    /** 名称 trim 后按码点计 1-60；不合法抛 400（契约文案）。允许重名。 */
    public static String normalizeName(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        int codePoints = trimmed.codePointCount(0, trimmed.length());
        if (codePoints < 1 || codePoints > MAX_NAME_CODE_POINTS) {
            throw new ServiceException("项目名称须为 1-60 个字", 400);
        }
        return trimmed;
    }

    /**
     * 图标校验与归一化（契约 §3.6 与设计 §4.5、Q14）：
     * <ul>
     *   <li>{@code null} / 精确空串 → 返回 {@code null}（恢复默认文件夹图标），不做 trim；</li>
     *   <li>{@code lucide:<name>}：总长 ≤64，key 匹配 {@code ^[a-z0-9-]+$} 且在 73 白名单内（大小写敏感），原样返回；</li>
     *   <li>emoji：码点 ≤16 且整体 ≤64 字符，支持 keycap / flag / ZWJ / 肤色 / tag 序列，原样返回不改写；</li>
     *   <li>其余（HTML / SVG / URL / 任意串 / 空白包裹 / 控制字符 / 孤立组合符）一律 400 人话错误。</li>
     * </ul>
     */
    public static String normalizeIcon(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        if (raw.startsWith("lucide:")) {
            if (raw.length() > MAX_ICON_LENGTH) {
                throw new ServiceException("图标值太长：最多 64 个字符", 400);
            }
            String key = raw.substring("lucide:".length());
            if (key.isEmpty() || !LUCIDE_KEY_PATTERN.matcher(key).matches()) {
                throw new ServiceException("图标名称格式不正确", 400);
            }
            if (!LUCIDE_WHITELIST.contains(key)) {
                throw new ServiceException("图标名称不在可选范围内", 400);
            }
            return raw;
        }
        if (raw.length() > MAX_ICON_LENGTH || raw.codePointCount(0, raw.length()) > MAX_EMOJI_CODE_POINTS) {
            throw new ServiceException("图标太长：最多 16 个字符", 400);
        }
        if (!isValidEmoji(raw)) {
            throw new ServiceException("图标格式不正确：请选择表情或内置图标", 400);
        }
        return raw;
    }

    /**
     * 单个 emoji 字符串语法校验（按 code point 解析，必须消耗整串）：
     * keycap（[0-9#*] FE0F? 20E3）、flag（两个 Regional Indicator）、
     * pictographic 元素（可有可选 FE0F / 肤色修饰（仅 modifier base）/ tag 序列），
     * 元素之间允许单个 ZWJ 连接；开头、结尾或连续的 ZWJ 与孤立组合符一律拒绝。
     */
    public static boolean isValidEmoji(String raw) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        int len = raw.length();
        int i = 0;
        boolean parsedAny = false;
        while (i < len) {
            if (parsedAny) {
                int separator = raw.codePointAt(i);
                if (separator != ZWJ) {
                    return false;
                }
                i += Character.charCount(separator);
                if (i >= len) {
                    return false; // 结尾 ZWJ
                }
            }
            int next = consumeEmojiElement(raw, i);
            if (next <= i) {
                return false;
            }
            i = next;
            parsedAny = true;
        }
        return parsedAny;
    }

    // ------------------------------------------------------------------ 私有工具

    private AssistantWorkspaceScopeResolver.WorkspaceScope resolveByFolder(String tenantId, Long userId, Long folderId) {
        try {
            return scopeResolver.resolveByFolder(tenantId, userId, folderId);
        } catch (WorkspaceFileException e) {
            // 解析器抛文件链路异常（真实状态码）；R 风格服务翻成同码人话 ServiceException
            throw new ServiceException(e.getMessage(), e.status());
        }
    }

    private long taskCountOf(String tenantId, Long userId, Long folderId) {
        List<AssistantFolderTaskCountVo> rows = folderMapper.countTasksByFolderIds(tenantId, userId, List.of(folderId));
        if (rows == null || rows.isEmpty()) {
            return 0L;
        }
        for (AssistantFolderTaskCountVo row : rows) {
            if (row != null && folderId.equals(row.getFolderId()) && row.getTaskCount() != null) {
                return row.getTaskCount();
            }
        }
        return 0L;
    }

    private static AssistantFolderVo toFolderVo(AssistantFolder folder, long taskCount) {
        AssistantFolderVo vo = new AssistantFolderVo();
        vo.setId(folder.getId());
        vo.setName(folder.getName());
        vo.setIcon(folder.getIcon());
        vo.setPinned("1".equals(folder.getIsPinned()));
        vo.setArchived("1".equals(folder.getIsArchived()));
        vo.setTaskCount(taskCount);
        vo.setUpdatedAt(updatedAtOf(folder));
        return vo;
    }

    private static Date updatedAtOf(AssistantFolder folder) {
        return folder.getUpdateTime() != null ? folder.getUpdateTime() : folder.getCreateTime();
    }

    /** 解析一个 emoji 元素；成功返回下一个开始下标，失败返回 -1。 */
    private static int consumeEmojiElement(String raw, int start) {
        int len = raw.length();
        if (start >= len) {
            return -1;
        }
        int cp = raw.codePointAt(start);
        int i = start + Character.charCount(cp);

        // 1) keycap：[0-9#*] + optional FE0F + 20E3
        if (isKeycapBase(cp)) {
            int j = i;
            if (j < len && raw.codePointAt(j) == VS16) {
                j += Character.charCount(VS16);
            }
            if (j < len && raw.codePointAt(j) == KEYCAP_ENCLOSING) {
                return j + Character.charCount(KEYCAP_ENCLOSING);
            }
            return -1;
        }

        // 2) flag：两个连续 Regional Indicator
        if (isRegionalIndicator(cp)) {
            if (i >= len) {
                return -1;
            }
            int second = raw.codePointAt(i);
            if (!isRegionalIndicator(second)) {
                return -1;
            }
            return i + Character.charCount(second);
        }

        // 3) 孤立组合符 / 修饰符 / 连接符不是元素起点（必须跟在完整元素后）
        if (cp == VS16 || cp == ZWJ || cp == KEYCAP_ENCLOSING || isSkinTone(cp)) {
            return -1;
        }

        // 4) pictographic 元素
        if (!isPictographic(cp)) {
            return -1;
        }
        int j = i;
        if (j < len && raw.codePointAt(j) == VS16) {
            j += Character.charCount(VS16);
        }
        if (Character.isEmojiModifierBase(cp) && j < len) {
            int next = raw.codePointAt(j);
            if (isSkinTone(next)) {
                j += Character.charCount(next);
            }
        }
        // 可选 tag 序列（E0020–E007F）
        while (j < len) {
            int next = raw.codePointAt(j);
            if (next < TAG_START || next > TAG_END) {
                break;
            }
            j += Character.charCount(next);
        }
        return j;
    }

    private static boolean isPictographic(int cp) {
        return Character.isExtendedPictographic(cp)
            || (Character.isEmoji(cp) && !Character.isEmojiComponent(cp));
    }

    private static boolean isKeycapBase(int cp) {
        return (cp >= '0' && cp <= '9') || cp == '#' || cp == '*';
    }

    private static boolean isRegionalIndicator(int cp) {
        return cp >= REGIONAL_INDICATOR_START && cp <= REGIONAL_INDICATOR_END;
    }

    private static boolean isSkinTone(int cp) {
        return cp >= SKIN_TONE_START && cp <= SKIN_TONE_END;
    }
}
