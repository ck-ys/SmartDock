package com.smartdock.assistant.engine.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 工具面按场景裁剪的纯函数判定（运行环境与文档工具链板 R4-1，2026-12-08）。
 *
 * <p>三档场景：{@code chat}「纯聊天」（手头没有任何文件）/ {@code files}「手头有文件」/
 * {@code script}「要跑脚本」。每一档回答一个问题：这一轮<b>不给</b>哪些工具——框架已经
 * 注册、但这一轮该从 schema 清单里摘掉的名字。给谁由「全量名册 − 不给」减出来。</p>
 *
 * <p>三条铁律（附录 C.2 ① 原文）：</p>
 * <ul>
 *   <li>关键词词表只用于 {@code scriptIntent} 这一项，且只往「多给」的方向误判——漏判的
 *       后果是模型说没有这个能力，所以宁可多给；词表不扩，扩词表要改这里并同步前端镜像；</li>
 *   <li>租户开关（web_search / save_memory / convert_document / execute）在注册面已判
 *       （{@code ToolSpec.gate}），这里<b>不重复判</b>，只在 {@code why} 里带一句
 *       「租户没开，本来就不在清单里」；</li>
 *   <li>本类不读 Spring、不读盘——事实从 {@link SceneFacts} 进来，每轮由调用方重算。</li>
 * </ul>
 */
public final class ToolScenePolicy {

    private ToolScenePolicy() {
    }

    /**
     * 一轮的场景事实（由 {@code AssistantAgentFactory} 的 Supplier 每轮现算，不许建 agent 时算一次）。
     *
     * <p>与规格记录的七项之外多出 {@code sessionHasPyFile}（本会话已有 .py 文件）：
     * 规格的 script 档判据是「runtimeReady 且（本会话已有 .py 文件 或 scriptIntent）」，
     * 七项装不下这个事实，按附录 C.1「记录类」的口径如实补第八项（见交卷「与规格不一致」）。</p>
     */
    public record SceneFacts(boolean hasAttachments, int workspaceFileCount, boolean runtimeReady,
                             boolean webSearchOn, boolean memoryOn, boolean skillCatalogOn,
                             boolean scriptIntent, boolean sessionHasPyFile) {
    }

    /** 一档场景：{@code hidden} 只放「这一轮不给」的名字；{@code why} 与 hidden 一一配对（name：原因） */
    public record Scene(String key, String title, Set<String> hidden, List<String> why) {
    }

    /** scriptIntent 词表（附录 C.2 ① 点名的八个词，只许这些，不扩） */
    private static final List<String> SCRIPT_WORDS = List.of(
        "脚本", "运行", "跑一下", "执行", "命令行", "终端", "python", "自动化");

    /**
     * scriptIntent 判法（写死在纯函数里）：用户本轮话里出现词表任一词，或上一轮调过 {@code execute}。
     * 词表不扩；漏判 = 模型说没能力，宁可多给。
     */
    public static boolean scriptIntentOf(String latestUserText, boolean executedLastRound) {
        if (executedLastRound) {
            return true;
        }
        if (latestUserText == null || latestUserText.isBlank()) {
            return false;
        }
        String text = latestUserText.toLowerCase(Locale.ROOT);
        for (String word : SCRIPT_WORDS) {
            if (text.contains(word.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** 三档的档名与人话标题（管理页 / 前端镜像同款） */
    public static final String SCENE_CHAT = "chat";
    public static final String SCENE_FILES = "files";
    public static final String SCENE_SCRIPT = "script";

    /**
     * 按事实判场景并给出这一轮不给的工具名。
     * <ul>
     *   <li>script：runtimeReady 且（会话已有 .py 或 scriptIntent）→ 全给（隐藏名单空）；</li>
     *   <li>files：手头有附件或会话文件 → 文件与文档类保留，execute 仍摘（除非 scriptIntent）；</li>
     *   <li>chat：都没有 → 摘掉执行 / 文档 / 文件三类的全部十件。</li>
     * </ul>
     * runtimeReady=false 时 script 档不可达：execute 在 files / chat 档照常被摘——
     * 「不给」的表达两头都对（注册面本来没有它，摘与不摘对 schema 清单都是空操作）。
     */
    public static Scene decide(SceneFacts facts) {
        boolean hasFiles = facts.hasAttachments() || facts.workspaceFileCount() > 0;
        boolean wantsScript = facts.runtimeReady()
            && (facts.sessionHasPyFile() || facts.scriptIntent());
        if (wantsScript) {
            return new Scene(SCENE_SCRIPT, "要跑脚本", Set.of(), List.of());
        }
        if (!hasFiles) {
            return sceneChat(facts);
        }
        return sceneFiles(facts);
    }

    /** 纯聊天：摘执行 / 文档 / 文件三类十件；why 一件一句 */
    private static Scene sceneChat(SceneFacts facts) {
        Set<String> hidden = new LinkedHashSet<>();
        List<String> why = new ArrayList<>();
        for (String name : ToolRegistry.allToolNames()) {
            if (!isFileOrExecutionClass(name)) {
                continue;
            }
            hidden.add(name);
            why.add(name + "：" + chatReasonOf(name));
        }
        addTenantNotes(facts, why);
        return new Scene(SCENE_CHAT, "纯聊天", hidden, why);
    }

    /**
     * 手头有文件：文件与文档类保留，execute 恒摘——「除非 scriptIntent」由 script 档实现
     * （runtimeReady 且说了要跑脚本时根本不会落到本档）；runtimeReady=false 时 execute
     * 本来就没注册，更不许出现在清单里。
     */
    private static Scene sceneFiles(SceneFacts facts) {
        Set<String> hidden = new LinkedHashSet<>();
        List<String> why = new ArrayList<>();
        hidden.add("execute");
        why.add("execute：手头有文件先处理文件；要跑脚本请直接说「用脚本跑」");
        hidden.add("job_output");
        why.add("job_output：没有脚本在后台跑，没有任务可查；说了要用脚本跑之后自动回来");
        addTenantNotes(facts, why);
        return new Scene(SCENE_FILES, "手头有文件", hidden, why);
    }

    /** 租户开关不重复判，只在 why 里带一句「本来就不在清单里」（管理页用，不影响 hidden） */
    private static void addTenantNotes(SceneFacts facts, List<String> why) {
        if (!facts.memoryOn()) {
            why.add("save_memory：租户没开长期记忆，本来就不在清单里（注册面已判）");
        }
        if (!facts.webSearchOn()) {
            why.add("web_search：本会话停用了联网或租户没配 key，本来就不在清单里（注册面已判）");
        }
    }

    /** 纯聊天档摘某件工具的理由（一句人话，说清「怎么才会给」） */
    private static String chatReasonOf(String name) {
        return switch (name) {
            case "execute" -> "纯聊天没有脚本要跑；要跑脚本请直接说「用脚本跑」";
            case "job_output" -> "没有脚本在后台跑，没有任务可查；说了要用脚本跑之后自动回来";
            case "doc_toolbox" -> "没有文件可处理，文档工具箱用不上；传文件或让助手写文件后自动回来";
            case "convert_document" -> "没有文件可转换；传文件或让助手写文件后自动回来";
            case "read_attachment" -> "本轮没有附件可读；传了附件自动回来";
            case "write_file", "edit_file" -> "纯聊天不动会话文件夹；要写文件请直接说写什么";
            default -> "本会话文件夹还没有文件，读了也是空；有文件后自动回来";
        };
    }

    /** 这个工具属不属于「文件与文档 / 执行」两类（分类口径在 {@link ToolRegistry#sceneCategories} 单点） */
    static boolean isFileOrExecutionClass(String name) {
        Set<String> tags = ToolRegistry.sceneCategories().getOrDefault(name, Set.of());
        return tags.contains("file") || tags.contains("execute");
    }
}
