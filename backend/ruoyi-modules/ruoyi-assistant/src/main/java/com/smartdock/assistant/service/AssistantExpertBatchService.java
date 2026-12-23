package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.AssistantExpertBatchToggleBo;
import com.smartdock.assistant.domain.vo.AssistantExpertBatchToggleVo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 专家批量启停（专家模式一期）：逐条校验逐条执行，回 {@code { ok: string[], failed: [{id, reason}] }}。
 *
 * <p><b>为什么不整批回滚</b>：每条调用 {@link AssistantExpertWriteService#toggle} 各自一个事务
 * （本类刻意不加 {@code @Transactional}，避免一个大事务把已成功的条目随失败一起回滚）；
 * 单条业务异常/运行时异常收进 failed 继续处理下一条。跨租户 id 与不存在同一句原因
 * （服务层按不存在 404），不泄露存在性。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantExpertBatchService {

    private final AssistantExpertWriteService writeService;

    public AssistantExpertBatchToggleVo batchToggle(String tenantId, Long userId, boolean canEdit,
                                                    AssistantExpertBatchToggleBo bo) {
        if (bo == null || bo.ids() == null || bo.ids().isEmpty()) {
            throw new ServiceException("请选择要操作的专家", 400);
        }
        if (bo.enabled() == null) {
            throw new ServiceException("enabled 不能为空", 400);
        }
        List<String> ok = new ArrayList<>();
        List<AssistantExpertBatchToggleVo.Failed> failed = new ArrayList<>();
        // 重复的 id 只算一次（保序）：不去重的话第二次读到的是刚改过的行，会报「已经是这个状态」，
        // 同一个 id 既进 ok 又进 failed
        for (Long id : new LinkedHashSet<>(bo.ids())) {
            try {
                writeService.toggle(tenantId, userId, canEdit, id, bo.enabled());
                ok.add(String.valueOf(id));
            } catch (ServiceException e) {
                failed.add(new AssistantExpertBatchToggleVo.Failed(id, e.getMessage()));
            } catch (RuntimeException e) {
                log.warn("[Expert] 批量启停单条失败 tenant={} id={}: {}", tenantId, id, e.toString());
                failed.add(new AssistantExpertBatchToggleVo.Failed(id, "操作失败，请稍后重试"));
            }
        }
        return new AssistantExpertBatchToggleVo(ok, failed);
    }
}
