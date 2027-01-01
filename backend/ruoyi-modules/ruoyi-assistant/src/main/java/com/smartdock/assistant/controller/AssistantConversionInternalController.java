package com.smartdock.assistant.controller;

import com.smartdock.assistant.engine.conversion.ConversionException;
import com.smartdock.assistant.service.AssistantConversionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 转换工人协议（Docker 转换运行时设计页 §04 / §08，2026-12-06）。
 *
 * <p><b>不是登录接口</b>：工人在 converter_net 里没有登录态，靠 {@code X-Converter-Token}
 * 自证。令牌只从环境变量 {@code SMARTDOCK_CONVERTER_TOKEN} 注入；没配置或配错时这些端点一律 401
 * （工人收到 401 就退出、退出码 3），不做「空令牌也能进」的降级。比较用常量时间的
 * {@code MessageDigest.isEqual}（在 {@link ConverterTokens} 里，和过滤器共用一份）。</p>
 *
 * <p>这里是第二道：每个方法体第一句就查令牌。但轮到方法体时 Spring 已经把参数准备好了——
 * 请求体（multipart / JSON）已经整个收完，所以真正的第一道是排在前面的 {@link ConverterTokenFilter}，
 * 它令牌不对就不碰请求体。两道都在，别删其中一道。</p>
 *
 * <p>长轮询：工人一次等 25 秒要活；后端最多等 25 秒（先查库，没活就在门铃上等 1 秒再查）。
 * 两个工人同时抢只有一件能被认领（数据库 {@code FOR UPDATE SKIP LOCKED}）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/assistant/conversion/internal")
public class AssistantConversionInternalController {

    private static final int MAX_WAIT_SECONDS = 25;

    private final AssistantConversionService service;
    private final String token;

    public AssistantConversionInternalController(AssistantConversionService service,
                                                 @Value("${SMARTDOCK_CONVERTER_TOKEN:}") String token) {
        this.service = service;
        this.token = ConverterTokens.normalize(token);
    }

    public record HeartbeatBo(String workerId, String status, Long currentTaskId, Integer memUsedMb,
                              Integer cpuPercent, Integer doneToday, String version, String message, String leaseId) {
    }

    /**
     * 领活。{@code wait=25} 表示最多长轮询 25 秒；没有活返回 {@code task:null}。
     */
    @GetMapping("/claim")
    public Map<String, Object> claim(@RequestHeader(value = "X-Converter-Token", required = false) String header,
                                     @RequestParam("workerId") String workerId,
                                     @RequestParam(value = "wait", defaultValue = "25") int wait,
                                     @RequestParam(value = "leaseAware", defaultValue = "false") boolean leaseAware) {
        requireToken(header);
        // 旧工人可以交回升级前已领的活，不能领走自己不会回传认领编号的新活。
        if (!leaseAware) {
            throw new ConversionException("LEASE", "请先升级转换工人");
        }
        if (workerId == null || workerId.isBlank()) {
            throw new ConversionException("WORKER", "缺少工人标识");
        }
        int seconds = Math.max(1, Math.min(MAX_WAIT_SECONDS, wait));
        long deadline = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            AssistantConversionService.ClaimResult task = service.claim(workerId);
            if (task != null) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("task", task);
                return body;
            }
            service.awaitPulse(Duration.ofSeconds(1));
        }
        // 没活：协议规定回 {"task":null}。Map.of 不收 null 值（会抛空指针），得用能放 null 的 Map
        Map<String, Object> idle = new LinkedHashMap<>();
        idle.put("task", null);
        return idle;
    }

    @PostMapping("/heartbeat")
    public Map<String, Object> heartbeat(@RequestHeader(value = "X-Converter-Token", required = false) String header,
                                         @RequestBody HeartbeatBo bo) {
        requireToken(header);
        service.heartbeat(bo.workerId(), bo.status(), bo.currentTaskId(), bo.memUsedMb(),
            bo.cpuPercent(), bo.doneToday(), bo.version(), bo.message(), bo.leaseId());
        return Map.of("ok", true);
    }

    /** 原文件只读流式下载（工人带自己的 workerId，只许取自己手上的那一件） */
    @GetMapping("/{id}/source")
    public void source(@RequestHeader(value = "X-Converter-Token", required = false) String header,
                       @PathVariable("id") Long id,
                       @RequestParam("workerId") String workerId,
                       @RequestParam(value = "leaseId", required = false) String leaseId,
                       jakarta.servlet.http.HttpServletResponse response) throws IOException {
        requireToken(header);
        Path file = service.sourceOf(id, AssistantConversionService.leaseOwner(workerId, leaseId));
        response.setStatus(HttpStatus.OK.value());
        response.setContentType(contentTypeOf(file.getFileName().toString()));
        response.setHeader("X-Content-Type-Options", "nosniff"); // 与会话文件下载口同一道防嗅探
        response.setContentLengthLong(Files.size(file));
        try (var in = Files.newInputStream(file)) {
            in.transferTo(response.getOutputStream());
        }
    }

    /** 交回 PDF（multipart，字段名 file）。被换主的迟到工人写不进去，不覆盖别人的结果。 */
    @PostMapping(value = "/{id}/complete", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> complete(@RequestHeader(value = "X-Converter-Token", required = false) String header,
                                        @PathVariable("id") Long id,
                                        @RequestParam("workerId") String workerId,
                                        @RequestParam(value = "leaseId", required = false) String leaseId,
                                        @RequestPart("file") MultipartFile file) throws IOException {
        requireToken(header);
        String owner = AssistantConversionService.leaseOwner(workerId, leaseId);
        long limit = service.maxResultBytes(id);
        if (file.getSize() > limit) {
            // 先看声明的大小再读内容：超限的根本不往堆里搬（multipart 上限 500 MB 比这里宽得多）。
            // 上限跟着会话文件夹走（默认 10 MB），不是写死的 200 MB——10–200 MB 的结果原来照样整个读进堆
            return completeBody(service.rejectOversized(id, owner));
        }
        return completeBody(service.complete(id, owner, file.getBytes()));
    }

    private static Map<String, Object> completeBody(AssistantConversionService.CompleteResult r) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", r.accepted());
        body.put("status", r.status());
        return body;
    }

    public record FailBo(String workerId, String code, String message, String leaseId) {
    }

    @PostMapping("/{id}/fail")
    public Map<String, Object> fail(@RequestHeader(value = "X-Converter-Token", required = false) String header,
                                    @PathVariable("id") Long id,
                                    @RequestBody FailBo bo) {
        requireToken(header);
        String owner = AssistantConversionService.leaseOwner(bo.workerId(), bo.leaseId());
        String status = service.fail(id, owner, bo.code(), bo.message());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", !status.isEmpty());
        body.put("status", status);
        return body;
    }

    @ExceptionHandler(ConversionException.class)
    public ResponseEntity<Map<String, Object>> onConversionError(ConversionException e) {
        return ResponseEntity.status("NOT_FOUND".equals(e.code()) ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST)
            .body(Map.of("ok", false, "code", e.code(), "message", e.getMessage()));
    }

    @ExceptionHandler(TokenRejected.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public Map<String, Object> onTokenRejected(TokenRejected e) {
        return Map.of("ok", false, "code", "TOKEN", "message", e.getMessage());
    }

    private void requireToken(String header) {
        String reason = ConverterTokens.rejectReason(token, header);
        if (reason != null) {
            throw new TokenRejected(reason);
        }
    }

    private static String contentTypeOf(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pptx")) {
            return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        }
        if (lower.endsWith(".ppt")) {
            return "application/vnd.ms-powerpoint";
        }
        return MediaType.APPLICATION_OCTET_STREAM_VALUE;
    }

    /** 令牌不对：401，不告诉对方「差几位」 */
    private static class TokenRejected extends RuntimeException {
        TokenRejected(String message) {
            super(message);
        }
    }
}
