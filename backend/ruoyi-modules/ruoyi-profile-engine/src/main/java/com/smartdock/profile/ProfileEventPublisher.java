package com.smartdock.profile;

import com.smartdock.profile.event.ProfileEventBo;
import com.smartdock.profile.event.ProfilePublishOutcome;

import java.util.List;
import java.util.Map;

/**
 * 画像事件写入门面——任何业务模块依赖本接口即可喂数(唯一入口)。
 *
 * <p>语义: append-only + 幂等。同一 (tenant, source, event_uid) 重复投递返回 false, 不报错。
 * 派生属性(responseHours/qualityScore 等)由业务写入前算好放 props, 引擎不做跨事件 join。</p>
 *
 * <p>单源口径(M1): source 由引擎在写入咽喉统一收口——调用方传任意值(或不传)都会归入
 * 唯一内置源, 存量调用代码无需改动; 详见 {@link com.smartdock.profile.event.ProfileSources}。</p>
 *
 * <p>接入三条红线(违反会静默丢数/错算, 详见 docs/profile-integration.md):
 * ① eventUid 第一段带模块名(如 myapp.order:paid:No1); 同一对象同一动作会发生多次的必须四段式带序号,
 *    否则第二条被幂等键静默吞掉;
 * ② 异步/定时/MQ 线程发事件必须 TenantHelper.dynamic(租户号, ...) 包裹, 否则缺租户上下文整条被拒;
 * ③ props 数值属性必须放 JSON 数字(不是字符串), 布尔放 1/0, 否则算分取数被静默跳过。</p>
 *
 * @author smartdock
 */
public interface ProfileEventPublisher {

    /**
     * 单条发布。
     *
     * <p>返回 true 的口径(小修包件5 + 三席回修):
     * 非事务上下文 = 已落账; 事务上下文 = 已受理(校验/身份解析在调用线程完成, 账本等外层提交后写入),
     * 外层回滚则整条丢弃——「事务成了才记账」。</p>
     *
     * @return true = 新写入/已受理; false = 重复(event_uid 已存在)或自监控关闭, 幂等跳过
     */
    boolean publish(ProfileEventBo event);

    /**
     * 单条发布并区分「已受理 / 幂等重复 / 模块关闭」。
     *
     * <p>与 {@link #publish} 共用同一段发布逻辑；{@code publish} 返回 false 的两种原因在这里可分辨。
     * 模块关闭时不写任何表、不注册 afterCommit。</p>
     */
    ProfilePublishOutcome publishWithOutcome(ProfileEventBo event);

    /**
     * 静默发布(自监控口径, 单源重构 C 片): 只写事件账本与主体登记, 不触发自动重算与分析汇总——
     * 本产品自监控事件(登录/站内核心操作)由按需重算兜底, 避免高频操作逐条清评分缓存全窗重建。
     * 默认退化为 {@link #publish}(触发链照走), 由 ProfileEventServiceImpl 提供精确实现。
     */
    default boolean publishQuiet(ProfileEventBo event) {
        return publish(event);
    }

    /**
     * 批量发布(逐条幂等, 不整体事务——事件允许部分成功, 自然键保证可重放补齐)。
     *
     * <p>计数口径: 非事务上下文=新写入条数; 事务上下文=受理条数(逐条复用 {@link #publish})。
     * 需要精确区分"新写入/重复/失败"请用 {@link #publishBatchDetailed}。</p>
     *
     * @return 新写入(或已受理)条数
     */
    int publishBatch(List<ProfileEventBo> events);

    /**
     * 批量发布并区分「新写入 / 重复 / 逐条失败」——批量造数与导入类功能的对账口径来源。
     * 默认实现退化为 publishBatch(重复数不可知); ProfileEventServiceImpl 提供精确分类。
     */
    default Map<String, Object> publishBatchDetailed(List<ProfileEventBo> events) {
        return Map.of("received", events == null ? 0 : events.size(),
            "written", publishBatch(events == null ? List.of() : events),
            "duplicated", 0, "failures", List.of());
    }
}
