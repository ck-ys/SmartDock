package com.smartdock.assistant.domain.vo;

/**
 * 专家包基础自检条目（7 项固定 id：structure / licenseSource / expertsLoad / skillsCall /
 * kbBinding / docSandbox / cautiousDisclaimer）。
 */
public record ExpertPackageSelfCheckVo(
    String id,
    String label,
    boolean ok,
    boolean applicable,
    String detail
) {
}
