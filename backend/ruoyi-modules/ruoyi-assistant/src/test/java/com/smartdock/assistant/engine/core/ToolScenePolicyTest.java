package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.core.ToolRegistry;
import com.smartdock.assistant.engine.core.ToolScenePolicy.Scene;
import com.smartdock.assistant.engine.core.ToolScenePolicy.SceneFacts;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具面按场景裁剪（运行环境与文档工具链板 R4-1，2026-12-08）：
 * 三档场景（纯聊天 / 手头有文件 / 要跑脚本）各自该摘掉哪些工具，纯函数逐条钉死。
 *
 * <p>口径（附录 C.2 ① 原文）：</p>
 * <ul>
 *   <li>chat「纯聊天」：摘 execute、doc_toolbox、convert_document、read_file、grep_files、
 *       glob_files、list_files、write_file、edit_file、read_attachment 十件；</li>
 *   <li>files「手头有文件」：文件与文档类保留，execute 仍摘（除非 scriptIntent）；</li>
 *   <li>script「要跑脚本」：runtimeReady 且（会话已有 .py 或 scriptIntent）→ 全给；
 *       runtimeReady=false 时 execute 本来就没注册，绝不能出现在清单里。</li>
 * </ul>
 * 租户开关（web_search / save_memory / convert_document / execute）在注册面已判，这里不重复判。
 */
@Tag("local")
class ToolScenePolicyTest {

    /** 全部工具在册的「满配事实」（管理页静态视图与 script 档用） */
    private static SceneFacts full(boolean hasAttachments, boolean scriptIntent, boolean sessionHasPy) {
        return new SceneFacts(hasAttachments, hasAttachments ? 2 : 0, true, true, true, true,
            scriptIntent, sessionHasPy);
    }

    @Test
    void chatHidesExecutionAndDocAndFileTools() {
        Scene chat = ToolScenePolicy.decide(full(false, false, false));
        assertEquals("chat", chat.key());
        assertEquals("纯聊天", chat.title());
        // 附录 C.2 ① 点名的十件 ＋ 三层时钟的 job_output（2026-12-09），一件不少
        Set<String> expect = Set.of("execute", "job_output", "doc_toolbox", "convert_document",
            "read_file", "grep_files", "glob_files", "list_files", "write_file", "edit_file", "read_attachment");
        assertEquals(expect, chat.hidden(), "纯聊天该摘的十一件要与规格逐字对上");
    }

    @Test
    void filesSceneGivesWriteToolsBackButStillHidesExecute() {
        Scene files = ToolScenePolicy.decide(full(true, false, false));
        assertEquals("files", files.key());
        assertEquals("手头有文件", files.title());
        assertFalse(files.hidden().contains("write_file"), "有文件时 write_file 要回来");
        assertFalse(files.hidden().contains("read_file"), "有文件时 read_file 要回来");
        assertFalse(files.hidden().contains("doc_toolbox"), "有文件时 doc_toolbox 要回来");
        assertTrue(files.hidden().contains("execute"), "没说要用脚本时 execute 仍摘");
        assertTrue(files.hidden().contains("job_output"), "没有后台任务时 job_output 也摘");
    }

    @Test
    void scriptIntentGivesExecuteBack() {
        Scene files = ToolScenePolicy.decide(full(true, true, false));
        assertFalse(files.hidden().contains("execute"), "用户本轮说了要用脚本：files 档 execute 回来");
        Scene chat = ToolScenePolicy.decide(full(false, true, false));
        assertEquals("script", chat.key(), "没附件但说了要跑脚本：直接进 script 档（runtimeReady 时）");
        assertTrue(chat.hidden().isEmpty(), "script 档全给");
    }

    @Test
    void sessionWithPyFileAlsoCountsAsScriptIntent() {
        Scene s = ToolScenePolicy.decide(full(true, false, true));
        assertEquals("script", s.key(), "本会话已有 .py 文件：算「要跑脚本」");
        assertTrue(s.hidden().isEmpty());
    }

    @Test
    void runtimeNotReadyNeverShowsExecute() {
        SceneFacts facts = new SceneFacts(true, 3, false, true, true, true, true, false);
        Scene scene = ToolScenePolicy.decide(facts);
        Set<String> given = givenOf(scene);
        assertFalse(given.contains("execute"), "运行环境没开：execute 本来就没注册，清单里不许出现");
        assertTrue(scene.hidden().contains("execute"), "摘掉它就是「不给」的正确表达");
    }

    @Test
    void chatGivenHasNoExecutionOrWriteClassTools() {
        Scene chat = ToolScenePolicy.decide(full(false, false, false));
        Set<String> given = givenOf(chat);
        for (String name : List.of("execute", "job_output", "doc_toolbox", "convert_document",
            "write_file", "edit_file", "list_files", "read_file", "grep_files", "glob_files", "read_attachment")) {
            assertFalse(given.contains(name), "纯聊天的 given 里不该有 " + name);
        }
    }

    /** given ∪ hidden = allToolNames（24 项，不掉工具；P2 新增 memory_read，子智能体批新增 dispatch/wait，WP3 新增 knowledge_search，专家团新增 submit_team_plan）；两边都不许冒出名册外的名字 */
    @Test
    void givenUnionHiddenCoversAllToolNamesForEveryScene() {
        Set<String> all = ToolRegistry.allToolNames();
        assertEquals(24, all.size(), "注册表 24 项是三档对账的基准");
        for (SceneFacts facts : List.of(
            full(false, false, false),
            full(true, false, false),
            full(true, true, false),
            full(true, false, true),
            full(false, true, false))) {
            Scene scene = ToolScenePolicy.decide(facts);
            assertTrue(all.containsAll(scene.hidden()), "hidden 里不许冒出名册外的工具");
            Set<String> given = givenOf(scene);
            assertTrue(all.containsAll(given), "given 里不许冒出名册外的工具");
            Set<String> union = new HashSet<>(given);
            union.addAll(scene.hidden());
            assertEquals(all, union, "三档各自的 given ∪ hidden 必须等于 24 项全量");
        }
    }

    /** why 与 hidden 一一配对，一行一句话，管理页照原话摆（前端不自己编） */
    @Test
    void whyExplainsEveryHiddenTool() {
        Scene chat = ToolScenePolicy.decide(full(false, false, false));
        assertEquals(chat.hidden().size(), chat.why().size(), "why 要与 hidden 一一配对");
        for (String line : chat.why()) {
            assertFalse(line.isBlank(), "why 逐条非空");
            assertTrue(line.contains("："), "why 要带工具名前缀（name：原因）");
        }
        for (String name : chat.hidden()) {
            assertTrue(chat.why().stream().anyMatch(w -> w.startsWith(name + "：")),
                "每个被摘的工具都要有一句 why：" + name);
        }
    }

    /** scriptIntent 词表只许规格里列的八个词，加「上一轮调过 execute」；漏判的代价是模型说没能力，所以宁可多给 */
    @Test
    void scriptIntentVocabularyIsExactlyTheSpecifiedWords() {
        for (String word : List.of("脚本", "运行", "跑一下", "执行", "命令行", "终端", "python", "自动化")) {
            assertTrue(ToolScenePolicy.scriptIntentOf("帮我" + word + "处理", false),
                "词表内的词必须命中：" + word);
        }
        assertTrue(ToolScenePolicy.scriptIntentOf("Python 脚本处理这份表", false), "python 不分大小写");
        assertFalse(ToolScenePolicy.scriptIntentOf("帮我写一首诗", false), "词表外的词不命中");
        assertFalse(ToolScenePolicy.scriptIntentOf(null, false), "空话不命中");
        assertTrue(ToolScenePolicy.scriptIntentOf("继续", true), "上一轮调过 execute 就算要跑脚本");
    }

    /** given = 全量名册 − hidden（场景只描述「这一轮不给谁」，给谁由名册减出来） */
    static Set<String> givenOf(Scene scene) {
        Set<String> given = new HashSet<>(ToolRegistry.allToolNames());
        given.removeAll(scene.hidden());
        return given;
    }
}
