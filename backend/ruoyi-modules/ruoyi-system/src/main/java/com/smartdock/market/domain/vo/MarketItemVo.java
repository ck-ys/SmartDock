package com.smartdock.market.domain.vo;

import lombok.Data;

import java.util.List;

/**
 * 市场目录条目（平台转向 B6）：字段名前后端共用（工单 §4 契约冻结），别改。
 *
 * @author smartdock
 */
@Data
public class MarketItemVo {

    private String extKey;

    /** SKILL_PACK / CONNECTOR / THEME */
    private String kind;

    private String name;

    private String summary;

    private List<String> tags;

    /** 来源里的最新版本 */
    private String version;

    private String minAppVersion;

    /** 当前应用版本 >= minAppVersion */
    private boolean compatible;

    /** 不兼容时的人话原因（兼容时为 null） */
    private String incompatibleReason;

    private boolean installed;

    /** 已装版本（未装为 null） */
    private String installedVersion;

    /** 安装态启停：已装 true=启用 / false=停用；未装为 null */
    private Boolean enabled;

    /** 已装且来源里有更新版本 */
    private boolean updateAvailable;

    private String sourceKey;

    private String sourceName;

    /** 来源已删但还装着（不能更新，只能用或卸载） */
    private Boolean sourceMissing;

    /** 兼容 + 有权限（连接器非超管 = false） */
    private boolean canInstall;

    /** 有没有这类扩展的写权限（不看兼容性；已装卡片的启停 / 更新 / 卸载按钮用） */
    private boolean canManage;

    /** 没权限时的人话提示 */
    private String permissionHint;
}
