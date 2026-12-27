package com.smartdock.assistant.engine.core;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 文档技能目录（Q8，2026-12-17：ZCode 四技能切换为 Claude 官方四技能）。
 *
 * <p>四个文档技能（docx / pdf / pptx / xlsx）来自 Anthropic 开源仓库
 * {@code github.com/anthropics/skills} 的提交
 * {@code c82f95bc9d46711013adb11f692bcd915f559ce0}（{@code skills/{docx,pdf,pptx,xlsx}}），
 * 均为 Apache-2.0，各目录自带 {@code LICENSE.txt} 随包保留；完整来源与许可见
 * {@code resources/skills/DOCUMENT-SKILLS-NOTICE.md}。Claude 官方四技能自身带 {@code scripts/}
 * 脚本（Python / Node / LibreOffice），**必须靠运行环境（沙箱）才能执行**：运行环境未就绪时
 * 四个技能一律标灰「需要运行环境」，同时保留 {@code doc_toolbox} 纯提示词降级。</p>
 *
 * <p><b>4 类离线冒烟（2026-12-18，12 上 smartdock-tools:1.0 临时容器实测）</b>：
 * docx 新建→PDF、pdf 读文字、pptx 生成、xlsx 公式重算，4/4 通过（证据
 * {@code .workshop/evidence/20261217-three-boards/q8-doc-skills-smoke.md}）。
 * 因此四类均为 {@link SmokeStatus#PASSED}：运行环境就绪时启用；某类以后实测未通过时，
 * 只需把它的状态改成 {@link SmokeStatus#FAILED} 并填写 {@code smokeReason}，
 * 列表接口会自动按「运行环境可用但冒烟未通过」标灰并带原因。</p>
 *
 * <p>与 ZCode 旧四技能对比：官方四技能没有 zcode-python / zcode_libreoffice.py 依赖，
 * 也没有 4 个桌面查看器（docx-viewer 等），原「未移植（缺宿主）」的查看器条目不再存在
 * （旧查看器记录见 git 历史）。</p>
 */
public final class DocumentSkillCatalog {

    /** 文档技能离线冒烟状态（Q8 逐类口径）。 */
    public enum SmokeStatus {
        /** 实测通过：运行环境就绪时启用 */
        PASSED,
        /** 实测未通过：运行环境就绪时同样标灰并带原因 */
        FAILED,
        /** 尚未实测：不标可用（按未通过处理） */
        UNVERIFIED;

        /** 前端/接口用的小写状态串（passed / failed / unverified） */
        public String lowerName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** 一个已切换的文档技能（sourceVersion 取源仓库提交短哈希；summary=中文一句话摘要）。 */
    public record DocSkill(String id, String displayName, String sourcePlugin,
                           String sourceVersion, String license,
                           SmokeStatus smokeStatus, String smokeReason, String summary) {
        /** 兼容旧 7 参构造（未填摘要时为空串） */
        public DocSkill(String id, String displayName, String sourcePlugin, String sourceVersion,
                        String license, SmokeStatus smokeStatus, String smokeReason) {
            this(id, displayName, sourcePlugin, sourceVersion, license, smokeStatus, smokeReason, "");
        }

        /** 冒烟是否实测通过（只有 PASSED 才算通过；UNVERIFIED 不许标可用） */
        public boolean smokePassed() {
            return smokeStatus == SmokeStatus.PASSED;
        }
    }

    /**
     * 原 Q14 的「未移植查看器（缺宿主）」条目结构（仅为兼容存量调用/历史测试保留空清单）。
     * Claude 官方四技能没有桌面查看器，{@link #UNPORTED_VIEWERS} 为空。
     */
    public record UnportedViewer(String id, String displayName, String status,
                                 String reason, String sourcePlugin) {
    }

    /** 原 Q14 查看器状态常量（保留兼容） */
    public static final String UNPORTED_STATUS = "unported";
    public static final String UNPORTED_REASON = "未移植（缺宿主）";

    /** 运行环境未就绪时四个文档技能的统一标灰原因（板文口径：「需要运行环境」） */
    public static final String RUNTIME_REQUIRED_REASON = "需要运行环境（管理员开启运行环境并检测通过后才可用）";
    /** 冒烟未通过且未填具体原因时的兜底原因 */
    public static final String SMOKE_NOT_PASSED_REASON = "未通过离线冒烟，暂不可用";

    public static final List<DocSkill> DOC_SKILLS = List.of(
        new DocSkill("docx", "文档（Word）", "document-skills", "c82f95bc", "Apache-2.0",
            SmokeStatus.PASSED, "", "读写 Word 文档（.docx），整理内容、样式与排版"),
        new DocSkill("pdf", "PDF", "document-skills", "c82f95bc", "Apache-2.0",
            SmokeStatus.PASSED, "", "读取、合并、拆分与生成 PDF，支持 OCR、填表与加水印"),
        new DocSkill("pptx", "演示文稿（PPT）", "document-skills", "c82f95bc", "Apache-2.0",
            SmokeStatus.PASSED, "", "制作和修改演示文稿（.pptx），生成幻灯片与讲稿"),
        new DocSkill("xlsx", "表格（Excel）", "document-skills", "c82f95bc", "Apache-2.0",
            SmokeStatus.PASSED, "", "读写表格（.xlsx、.csv），公式重算、图表与数据整理")
    );

    /** Claude 官方四技能无桌面查看器：保留空清单仅供存量签名兼容。 */
    public static final List<UnportedViewer> UNPORTED_VIEWERS = List.of();

    /** 文档技能可用性判定结果（列表/详情接口的 available + disabledReason 口径）。 */
    public record Availability(boolean available, String disabledReason, boolean requiresRuntime,
                               boolean smokePassed, String smokeStatus) {
    }

    private DocumentSkillCatalog() {
    }

    public static Optional<DocSkill> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return DOC_SKILLS.stream().filter(d -> d.id().equals(id)).findFirst();
    }

    public static boolean isDocSkill(String id) {
        return find(id).isPresent();
    }

    public static String displayNameOf(String id) {
        return find(id).map(DocSkill::displayName).orElse(null);
    }

    /** 文档技能的中文一句话摘要；非文档技能返回 null。 */
    public static String summaryOf(String id) {
        return find(id).map(DocSkill::summary)
            .filter(s -> s != null && !s.isBlank())
            .orElse(null);
    }

    /** 接口兜底：显式摘要非空优先，否则文档技能目录摘要，再否则空串。 */
    public static String resolveSummary(String skillId, String explicit) {
        if (explicit != null && !explicit.isBlank()) {
            return explicit.trim();
        }
        String doc = summaryOf(skillId);
        return doc == null ? "" : doc;
    }

    /**
     * 文档技能可用性（Q8，纯函数）：运行环境未就绪 → 一律标灰「需要运行环境」；运行环境就绪但
     * 该类冒烟未实测通过 → 标灰并写明原因；冒烟通过 → 可用。
     *
     * @param skillId      技能 id
     * @param runtimeReady 运行环境是否就绪（{@code AssistantRuntimeGate.ready()}）
     */
    public static Availability availability(String skillId, boolean runtimeReady) {
        DocSkill doc = find(skillId).orElse(null);
        if (doc == null) {
            // 非文档技能不归本目录管：按可用返回，调用方用 isDocSkill 分流
            return new Availability(true, "", false, false, "");
        }
        return availabilityOf(doc, runtimeReady);
    }

    /** 单条文档技能可用性（纯函数；单测可直接喂构造的 DocSkill 验证未通过/未验证分支） */
    static Availability availabilityOf(DocSkill doc, boolean runtimeReady) {
        String smokeStatus = doc.smokeStatus().lowerName();
        if (!runtimeReady) {
            return new Availability(false, RUNTIME_REQUIRED_REASON, true, doc.smokePassed(), smokeStatus);
        }
        if (!doc.smokePassed()) {
            String reason = doc.smokeReason() == null || doc.smokeReason().isBlank()
                ? SMOKE_NOT_PASSED_REASON : doc.smokeReason();
            return new Availability(false, reason, true, false, smokeStatus);
        }
        return new Availability(true, "", true, true, smokeStatus);
    }

    /** 便捷判定：该文档技能此刻是否可用（运行环境就绪且冒烟通过）。 */
    public static boolean available(String skillId, boolean runtimeReady) {
        return availability(skillId, runtimeReady).available();
    }
}
