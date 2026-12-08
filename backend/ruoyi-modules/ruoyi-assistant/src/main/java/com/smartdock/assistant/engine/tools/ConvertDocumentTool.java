package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.engine.conversion.AssistantConversionHolder;
import com.smartdock.assistant.engine.conversion.ConversionException;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionDecision;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

/**
 * 文档转换 {@code convert_document}（Docker 转换运行时设计页第一期，2026-12-06）。
 *
 * <p>只负责「下单」：校验后缀 / 大小 / 会话归属，写任务单，返回任务号。转换本身由隔离工人做，
 * 结果另存为「原名-转PDF.pdf」出现在会话文件夹；助手不等转换完成，也不编百分比（设计页 §04）。</p>
 *
 * <p>确认卡在工具调用前弹（ASK）：转换会把用户文件送进容器，属于「要动手」的动作；
 * 卡上写清原文件只读、结果另存，而不是覆盖原件。</p>
 */
@Slf4j
public class ConvertDocumentTool extends ToolBase {

    public static final String NAME = "convert_document";

    static final String DESC =
        "把本会话里的 PPT / PPTX 转成 PDF（只在管理员启用「文档转换」后才有这件工具）。"
            + "只传会话文件夹里的相对路径；原文件只读，结果另存为新文件（原名-转PDF.pdf），"
            + "完成后出现在右侧「本会话文件」。转换在后台进行，这里只返回任务号 / 状态，不显示百分比；"
            + "失败会说明原因，可在文件卡点重试或下载原文件。返回 JSON：ok / taskId / status / message。";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String tenantId;
    private final Long userId;
    private final String threadId;

    public ConvertDocumentTool(String tenantId, Long userId, String threadId) {
        super(builder().name(NAME).description(DESC).inputSchema(schema()).readOnly(false).concurrencySafe(true));
        this.tenantId = tenantId;
        this.userId = userId;
        this.threadId = threadId;
    }

    private static Map<String, Object> schema() {
        Map<String, Object> path = Map.of(
            "type", "string",
            "description", "会话文件夹里的相对路径，例如 Q4-业务汇报.pptx");
        Map<String, Object> target = Map.of(
            "type", "string",
            "description", "目标格式，这一期只支持 pdf",
            "enum", List.of("pdf"));
        return Map.of(
            "type", "object",
            "properties", Map.of("path", path, "target", target),
            "required", List.of("path"));
    }

    @Override
    public Mono<PermissionDecision> checkPermissions(Map<String, Object> input, PermissionContextState context) {
        return Mono.just(PermissionDecision.ask(
            "要把这份 PPT 转成 PDF：原件只读，结果另存为新文件（在隔离容器里转，不联网）"));
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        Map<String, Object> input = param == null || param.getInput() == null ? Map.of() : param.getInput();
        return Mono.fromCallable(() -> ToolResultBlock.text(run(input)));
    }

    private String run(Map<String, Object> input) {
        ObjectNode out = MAPPER.createObjectNode();
        String path = stringArg(input, "path");
        String target = stringArg(input, "target");
        try {
            AssistantConversionHolder.SubmitOutcome r = AssistantConversionHolder.submit(
                tenantId, userId, threadId, path, target == null || target.isBlank() ? "pdf" : target);
            out.put("ok", true);
            out.put("taskId", r.taskId());
            out.put("status", r.status());
            out.put("message", r.message());
            out.put("reused", r.reused());
            out.put("sourcePath", path);
            out.put("targetFormat", "pdf");
            out.put("note", "转换在后台进行，完成后会出现在本会话文件；这里不显示百分比");
            return out.toString();
        } catch (ConversionException e) {
            out.put("ok", false);
            out.put("code", e.code());
            out.put("message", e.getMessage());
            return out.toString();
        } catch (RuntimeException e) {
            log.warn("convert_document 失败 path={}: {}", path, e.toString());
            out.put("ok", false);
            out.put("code", "ERROR");
            out.put("message", "转换没有下单成功，原件没有改动；可以稍后再试");
            return out.toString();
        }
    }

    private static String stringArg(Map<String, Object> input, String key) {
        Object v = input == null ? null : input.get(key);
        return v == null ? null : String.valueOf(v);
    }
}
