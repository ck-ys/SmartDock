package com.smartdock.mission.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.mission.domain.Notice;
import com.smartdock.mission.mapper.NoticeMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * 站内通知最小集: 只发给自己租户内指定用户, 只读自己的。
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
public class NoticeService {

    private final NoticeMapper noticeMapper;

    /** 发通知(业务事件内联调用; 失败不阻断由调用方 try 决定) */
    public void notify(Long userId, String noticeType, String title, String content, Long taskId) {
        notify(userId, noticeType, title, content, taskId, null);
    }

    /** 发通知（带点击跳转路由；N3 2026-10-23） */
    public void notify(Long userId, String noticeType, String title, String content, Long taskId, String refUrl) {
        Notice n = build(userId, noticeType, title, content, taskId, refUrl);
        noticeMapper.insert(n);
    }

    /**
     * 带业务幂等键的通知(批4 回修): 同 (租户, 用户, 键) 只落一条, 已存在则静默跳过。
     *
     * <p>积分/对账告警族的频次闸——键设计即告警频次(周/月/一次), 源侧无状态表,
     * 判重全靠这里的唯一索引。空键退化为普通 notify。</p>
     *
     * @return 是否真正写入(false=键已存在被跳过)
     */
    public boolean notifyIdem(Long userId, String noticeType, String title, String content,
                              Long taskId, String dedupKey) {
        return notifyIdem(userId, noticeType, title, content, taskId, dedupKey, null);
    }

    /** 带幂等键 + 跳转路由的通知（N3 2026-10-23） */
    public boolean notifyIdem(Long userId, String noticeType, String title, String content,
                              Long taskId, String dedupKey, String refUrl) {
        return notifyIdem(currentTenant(), userId, noticeType, title, content, taskId, dedupKey, refUrl);
    }

    /**
     * 显式指定租户的通知（2026-11-05 自动批）：调度/异步线程没有登录态，且租户开关关闭时
     * {@code TenantHelper.getDynamic()} 恒为 null，取不到上下文就不能靠兜底——调用方把租户传进来。
     */
    public boolean notifyIdem(String tenantId, Long userId, String noticeType, String title, String content,
                              Long taskId, String dedupKey) {
        return notifyIdem(tenantId, userId, noticeType, title, content, taskId, dedupKey, null);
    }

    public boolean notifyIdem(String tenantId, Long userId, String noticeType, String title, String content,
                              Long taskId, String dedupKey, String refUrl) {
        if (dedupKey == null || dedupKey.isBlank()) {
            notify(tenantId, userId, noticeType, title, content, taskId, refUrl);
            return true;
        }
        Notice n = build(tenantId, userId, noticeType, title, content, taskId, refUrl);
        n.setDedupKey(dedupKey.length() > 128 ? dedupKey.substring(0, 128) : dedupKey);
        return noticeMapper.insertIgnoreDedup(n) > 0;
    }

    /** 显式指定租户的普通通知 */
    public void notify(String tenantId, Long userId, String noticeType, String title, String content,
                       Long taskId, String refUrl) {
        noticeMapper.insert(build(tenantId, userId, noticeType, title, content, taskId, refUrl));
    }

    private Notice build(Long userId, String noticeType, String title, String content, Long taskId, String refUrl) {
        return build(currentTenant(), userId, noticeType, title, content, taskId, refUrl);
    }

    private Notice build(String tenantId, Long userId, String noticeType, String title, String content,
                            Long taskId, String refUrl) {
        Notice n = new Notice();
        n.setId(IdWorker.getId());
        n.setTenantId(tenantId);
        n.setUserId(userId);
        n.setNoticeType(noticeType);
        n.setTitle(title != null && title.length() > 200 ? title.substring(0, 200) : title);
        n.setContent(content != null && content.length() > 1000 ? content.substring(0, 1000) : content);
        n.setTaskId(taskId);
        n.setReadFlag("0");
        n.setArchived("0");
        n.setRefUrl(refUrl);
        n.setCreateTime(new Date());
        return n;
    }

    /** 我的通知(未读优先, 同级按时间倒序) */
    public TableDataInfo<Notice> myNotices(String readFlag, PageQuery pq, Long userId) {
        return myNotices(readFlag, null, pq, userId);
    }

    /** 我的通知（支持按消息类型在后端过滤，避免大列表客户端截断漏数） */
    public TableDataInfo<Notice> myNotices(String readFlag, String noticeType, PageQuery pq, Long userId) {
        Page<Notice> page = noticeMapper.selectPage(pq.build(), new LambdaQueryWrapper<Notice>()
            .eq(Notice::getUserId, userId)
            .eq(Notice::getArchived, "0")
            .eq(readFlag != null && !readFlag.isBlank(), Notice::getReadFlag, readFlag)
            .eq(noticeType != null && !noticeType.isBlank(), Notice::getNoticeType, noticeType)
            .orderByAsc(Notice::getReadFlag)
            .orderByDesc(Notice::getId));
        return TableDataInfo.build(page);
    }

    /** 标记已读(只能标自己的) */
    public void markRead(Long noticeId, Long userId) {
        Notice n = noticeMapper.selectById(noticeId);
        if (n == null) {
            throw new ServiceException("通知不存在");
        }
        if (!userId.equals(n.getUserId())) {
            throw new ServiceException("只能操作自己的通知");
        }
        n.setReadFlag("1");
        noticeMapper.updateById(n);
    }

    /** 未读数(助手工具/角标用) */
    public long unreadCount(Long userId) {
        return noticeMapper.selectCount(new LambdaQueryWrapper<Notice>()
            .eq(Notice::getUserId, userId)
            .eq(Notice::getArchived, "0")
            .eq(Notice::getReadFlag, "0"));
    }

    private String currentTenant() {
        // 工具线程无 Sa-Token 上下文: TenantHelper(含 dynamic)优先
        try {
            // 调度线程（自动化/导出/触达）只设了 dynamic，getTenantId() 读不到——先认 dynamic
            //（2026-11-05 自动批实测：漏这一步会让所有定时通知抛「缺少租户上下文」被吞掉）
            String dyn = org.dromara.common.tenant.helper.TenantHelper.getDynamic();
            if (dyn != null && !dyn.isBlank()) {
                return dyn;
            }
            String t = org.dromara.common.tenant.helper.TenantHelper.getTenantId();
            if (t != null && !t.isBlank()) {
                return t;
            }
        } catch (Exception ignored) {
            // 无租户上下文
        }
        String login = LoginHelper.getTenantId();
        // 批11 回修(终审 P1): LoginHelper 不抛异常只回 null——判空后 fail-fast, 不再静默默认租户
        if (login != null && !login.isBlank()) {
            return login;
        }
        return com.smartdock.profile.engine.ProfileTenantContext.require();
    }
}
