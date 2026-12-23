package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantExpertPackageImport;
import com.smartdock.assistant.domain.vo.ExpertPackageScanVo;
import com.smartdock.assistant.mapper.AssistantExpertPackageImportMapper;
import com.smartdock.assistant.support.ExpertPackageFinding;
import com.smartdock.assistant.support.ExpertPackageFingerprint;
import com.smartdock.assistant.support.ExpertPackageScanner;
import com.smartdock.assistant.support.ExpertPackageTestSupport;
import com.smartdock.assistant.support.ExpertPackageZipGuard;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 扫描隔离区令牌 + 扫描接口纯逻辑测试（二期之三 WP2）：一次性 / 过期 / 租户与操作人隔离 /
 * 上限清理 / 超限拒收 / 不写库且拒收不签发令牌。
 */
@Tag("local")
class ExpertPackageScanServiceTest {

    private static final String T1 = "t1";
    private static final String T2 = "t2";
    private static final Long U1 = 7L;
    private static final Long U2 = 8L;

    private ExpertPackageScanTokenStore store;
    private AssistantExpertPackageImportMapper importMapper;
    private ExpertPackageScanService service;
    private ExpertPackageScanner.Outcome validOutcome;
    private byte[] validZip;

    @BeforeEach
    void setUp() {
        store = new ExpertPackageScanTokenStore();
        importMapper = mock(AssistantExpertPackageImportMapper.class);
        when(importMapper.insertImport(any())).thenReturn(1);
        service = newScanService(store, importMapper);
        validZip = ExpertPackageTestSupport.zip(
            ExpertPackageTestSupport.validPackageFiles("scan-pack", "1.0.0"));
        validOutcome = ExpertPackageScanner.scan(validZip);
        assertThat(validOutcome.rejected()).isFalse();
    }

    private static ExpertPackageScanService newScanService(ExpertPackageScanTokenStore tokenStore,
                                                           AssistantExpertPackageImportMapper mapper) {
        try {
            return (ExpertPackageScanService) ExpertPackageScanService.class
                .getConstructor(ExpertPackageScanTokenStore.class,
                    AssistantExpertPackageImportMapper.class)
                .newInstance(tokenStore, mapper);
        } catch (NoSuchMethodException e) {
            try {
                return (ExpertPackageScanService) ExpertPackageScanService.class
                    .getConstructor(ExpertPackageScanTokenStore.class)
                    .newInstance(tokenStore);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private ExpertPackageScanVo rejectOversized(String tenantId, Long operatorId, String filename,
                                                long size, String sha) {
        try {
            Method method = ExpertPackageScanService.class.getMethod("rejectOversized",
                String.class, Long.class, String.class, long.class, String.class);
            return (ExpertPackageScanVo) method.invoke(service, tenantId, operatorId, filename,
                size, sha);
        } catch (NoSuchMethodException e) {
            try {
                Method old = ExpertPackageScanService.class.getMethod("rejectOversized",
                    String.class, long.class);
                return (ExpertPackageScanVo) old.invoke(service, filename, size);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private AssistantExpertPackageImport lastLedgerRow() {
        ArgumentCaptor<AssistantExpertPackageImport> cap =
            ArgumentCaptor.forClass(AssistantExpertPackageImport.class);
        verify(importMapper, atLeastOnce()).insertImport(cap.capture());
        List<AssistantExpertPackageImport> rows = cap.getAllValues();
        return rows.get(rows.size() - 1);
    }

    @Test
    void 令牌_一次性消费后失效且不可重放() {
        ExpertPackageScanTokenStore.Issued issued = store.issue(T1, U1, validOutcome, "a.zip", 100);
        assertThat(issued.scanToken()).isNotBlank();
        assertThat(store.sizeForTest()).isEqualTo(1);

        ExpertPackageScanTokenStore.Pending consumed =
            store.consume(issued.scanToken(), T1, U1);
        assertThat(consumed.originalFilename()).isEqualTo("a.zip");
        assertThat(consumed.outcome().packageId()).isEqualTo("scan-pack");
        assertThat(store.sizeForTest()).isZero();

        assertThatThrownBy(() -> store.consume(issued.scanToken(), T1, U1))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("已使用");
    }

    @Test
    void 令牌_过期后拒绝并移除_测试可注入时间() {
        long now = 1_000_000L;
        ExpertPackageScanTokenStore.Issued issued =
            store.issueAt(T1, U1, validOutcome, "a.zip", 100, now);
        assertThat(issued.expiresAtMillis())
            .isEqualTo(now + ExpertPackageScanTokenStore.TTL_MILLIS);
        assertThatThrownBy(() -> store.consumeAt(issued.scanToken(), T1, U1,
            issued.expiresAtMillis()))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("已过期");
        assertThat(store.sizeForTest()).isZero();
        assertThat(store.purgeExpired(now + ExpertPackageScanTokenStore.TTL_MILLIS + 1)).isZero();
    }

    @Test
    void 令牌_跨租户或跨操作人拒绝且不消费原令牌() {
        ExpertPackageScanTokenStore.Issued issued = store.issue(T1, U1, validOutcome, "a.zip", 100);

        assertThatThrownBy(() -> store.consume(issued.scanToken(), T2, U1))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不匹配");
        assertThat(store.sizeForTest()).isEqualTo(1);

        assertThatThrownBy(() -> store.consume(issued.scanToken(), T1, U2))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不匹配");
        assertThat(store.sizeForTest()).isEqualTo(1);

        assertThatThrownBy(() -> store.consume(null, T1, U1))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("缺少扫描令牌");
        assertThatThrownBy(() -> store.consume("unknown-token", T1, U1))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("无效或已使用");

        assertThat(store.consume(issued.scanToken(), T1, U1)).isNotNull();
        assertThat(store.sizeForTest()).isZero();
    }

    @Test
    void 令牌_拒收结果不能签发且超限清理旧条目() {
        ExpertPackageScanner.Outcome rejected = ExpertPackageScanner.scan(new byte[0]);
        assertThatThrownBy(() -> store.issue(T1, U1, rejected, "bad.zip", 0))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> store.issue(null, U1, validOutcome, "a.zip", 0))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> store.issue(T1, null, validOutcome, "a.zip", 0))
            .isInstanceOf(ServiceException.class);

        long base = 5_000_000L;
        ExpertPackageScanTokenStore.Issued first = null;
        for (int i = 0; i < ExpertPackageScanTokenStore.MAX_PENDING + 1; i++) {
            ExpertPackageScanTokenStore.Issued issued =
                store.issueAt(T1, U1, validOutcome, "f" + i + ".zip", 100, base + i * 1000L);
            if (i == 0) {
                first = issued;
            }
        }
        assertThat(store.sizeForTest()).isEqualTo(ExpertPackageScanTokenStore.MAX_PENDING);
        final String oldest = first.scanToken();
        assertThatThrownBy(() -> store.consumeAt(oldest, T1, U1, base + 100_000L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("无效或已使用");
    }

    @Test
    void 扫描服务_合法包返回令牌与展示字段且写SCANNED流水() {
        ExpertPackageScanVo vo = service.scan(T1, U1, validZip, "C:\\Users\\a\\测试包.ZIP", 0);
        assertThat(vo.rejected()).isFalse();
        assertThat(vo.scanToken()).isNotBlank();
        assertThat(vo.packageId()).isEqualTo("scan-pack");
        assertThat(vo.name()).isEqualTo("scan-pack 包");
        assertThat(vo.displayName()).isEqualTo("scan-pack 包");
        assertThat(vo.version()).isEqualTo("1.0.0");
        assertThat(vo.license()).isEqualTo("MIT");
        assertThat(vo.fileName()).isEqualTo("测试包.ZIP");
        assertThat(vo.sizeBytes()).isEqualTo(validZip.length);
        assertThat(vo.structureOk()).isTrue();
        assertThat(vo.cautious()).isFalse();
        assertThat(vo.expertNames()).containsExactly("审查员");
        assertThat(vo.expertCount()).isEqualTo(1);
        assertThat(vo.skillCount()).isEqualTo(2);
        assertThat(vo.scanToken()).isNotBlank();
        assertThat(vo.expiresAt()).isNotNull();
        assertThat(vo.findings()).isEmpty();
        assertThat(vo.contentHash()).hasSize(64);
        assertThat(vo.zipSha256()).hasSize(64);
        assertThat(store.sizeForTest()).isEqualTo(1);

        ExpertPackageScanTokenStore.Pending pending =
            store.consume(vo.scanToken(), T1, U1);
        assertThat(pending.outcome().packageId()).isEqualTo("scan-pack");
    }

    @Test
    void 扫描服务_拒收与超限均不签发令牌() {
        ExpertPackageScanVo rejected = service.scan(T1, U1,
            ExpertPackageTestSupport.zip(Map.of("plugin.json",
                ExpertPackageTestSupport.utf8("{bad"))),
            "bad.zip", 0);
        assertThat(rejected.rejected()).isTrue();
        assertThat(rejected.scanToken()).isNull();
        assertThat(rejected.structureOk()).isFalse();
        assertThat(rejected.findings()).isNotEmpty();
        assertThat(store.sizeForTest()).isZero();

        ExpertPackageScanVo tooLarge =
            service.scan(T1, U1, validZip, "big.zip", ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 1);
        assertThat(tooLarge.rejected()).isTrue();
        assertThat(tooLarge.scanToken()).isNull();
        assertThat(tooLarge.findings()).extracting(f -> f.code())
            .contains("ARCHIVE_TOO_LARGE");
        assertThat(tooLarge.sizeBytes()).isEqualTo(ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 1);

        ExpertPackageScanVo direct = rejectOversized(T1, U1, "big.zip",
            ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 10, "c".repeat(64));
        assertThat(direct.rejected()).isTrue();
        assertThat(direct.scanToken()).isNull();
        assertThat(direct.fileName()).isEqualTo("big.zip");
        assertThat(store.sizeForTest()).isZero();

        assertThatThrownBy(() -> service.scan(null, U1, validZip, "a.zip", 0))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service.scan(T1, null, validZip, "a.zip", 0))
            .isInstanceOf(ServiceException.class);
    }

    @Test
    void 扫描流水_通过与拒收与空与非ZIP与超限均写对应行且文件名脱敏() {
        ExpertPackageScanVo ok = service.scan(T1, U1, validZip,
            "C:\\Users\\secret\\测试包.ZIP", 0);
        assertThat(ok.rejected()).isFalse();
        AssistantExpertPackageImport scanned = lastLedgerRow();
        assertThat(scanned.getStatus()).isEqualTo("SCANNED");
        assertThat(scanned.getTenantId()).isEqualTo(T1);
        assertThat(scanned.getPackageId()).isEqualTo("scan-pack");
        assertThat(scanned.getOriginalFilename()).isEqualTo("测试包.ZIP");
        assertThat(scanned.getZipSha256()).isEqualTo(ExpertPackageFingerprint.sha256Hex(validZip));
        assertThat(scanned.getLicense()).isEqualTo("MIT");
        assertThat(scanned.getCreatedBy()).isEqualTo(U1);
        assertThat(scanned.getFindingsJson()).isEqualTo("[]");

        clearInvocations(importMapper);
        byte[] badPlugin = ExpertPackageTestSupport.zip(Map.of("plugin.json",
            ExpertPackageTestSupport.utf8("{bad")));
        ExpertPackageScanVo rejected = service.scan(T1, U1, badPlugin, "bad.zip", 0);
        assertThat(rejected.rejected()).isTrue();
        AssistantExpertPackageImport rejectedRow = lastLedgerRow();
        assertThat(rejectedRow.getStatus()).isEqualTo("REJECTED");
        assertThat(rejectedRow.getTenantId()).isEqualTo(T1);
        assertThat(rejectedRow.getPackageId()).isNull();
        assertThat(rejectedRow.getOriginalFilename()).isEqualTo("bad.zip");
        assertThat(rejectedRow.getZipSha256())
            .isEqualTo(ExpertPackageFingerprint.sha256Hex(badPlugin));
        assertThat(rejectedRow.getFindingsJson()).contains("PLUGIN_JSON_INVALID");

        clearInvocations(importMapper);
        byte[] empty = new byte[0];
        ExpertPackageScanVo emptyVo = service.scan(T1, U1, empty, "dir/empty.zip", 0);
        assertThat(emptyVo.rejected()).isTrue();
        AssistantExpertPackageImport emptyRow = lastLedgerRow();
        assertThat(emptyRow.getStatus()).isEqualTo("REJECTED");
        assertThat(emptyRow.getPackageId()).isNull();
        assertThat(emptyRow.getOriginalFilename()).isEqualTo("empty.zip");
        assertThat(emptyRow.getZipSha256())
            .isEqualTo(ExpertPackageFingerprint.sha256Hex(new byte[0]));
        assertThat(emptyRow.getFindingsJson()).contains("ZIP_INVALID");

        clearInvocations(importMapper);
        byte[] notZip = "not-a-zip".getBytes(StandardCharsets.UTF_8);
        ExpertPackageScanVo nonZip = service.scan(T1, U1, notZip,
            "C:\\Users\\secret\\not.zip", 0);
        assertThat(nonZip.rejected()).isTrue();
        AssistantExpertPackageImport nonZipRow = lastLedgerRow();
        assertThat(nonZipRow.getStatus()).isEqualTo("REJECTED");
        assertThat(nonZipRow.getOriginalFilename()).isEqualTo("not.zip");
        assertThat(nonZipRow.getZipSha256())
            .isEqualTo(ExpertPackageFingerprint.sha256Hex(notZip));
        assertThat(nonZipRow.getFindingsJson()).contains("ZIP_INVALID")
            .doesNotContain("Users", "secret");

        clearInvocations(importMapper);
        ExpertPackageScanVo tooLarge = service.scan(T1, U1, validZip, "big.zip",
            ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 1);
        assertThat(tooLarge.rejected()).isTrue();
        AssistantExpertPackageImport largeRow = lastLedgerRow();
        assertThat(largeRow.getStatus()).isEqualTo("REJECTED");
        assertThat(largeRow.getPackageId()).isNull();
        assertThat(largeRow.getOriginalFilename()).isEqualTo("big.zip");
        assertThat(largeRow.getZipSha256())
            .isEqualTo(ExpertPackageFingerprint.sha256Hex(validZip));
        assertThat(largeRow.getFindingsJson()).contains("ARCHIVE_TOO_LARGE");

        clearInvocations(importMapper);
        String sha = "d".repeat(64);
        ExpertPackageScanVo oversized = rejectOversized(T1, U1,
            "C:\\Users\\secret\\big2.zip", ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 2, sha);
        assertThat(oversized.rejected()).isTrue();
        AssistantExpertPackageImport oversizedRow = lastLedgerRow();
        assertThat(oversizedRow.getStatus()).isEqualTo("REJECTED");
        assertThat(oversizedRow.getPackageId()).isNull();
        assertThat(oversizedRow.getOriginalFilename()).isEqualTo("big2.zip");
        assertThat(oversizedRow.getZipSha256()).isEqualTo(sha);
        assertThat(oversizedRow.getFindingsJson()).contains("ARCHIVE_TOO_LARGE");
    }

    @Test
    void 扫描流水_写入失败则请求失败且不签发令牌() {
        when(importMapper.insertImport(any())).thenReturn(0);
        assertThatThrownBy(() -> service.scan(T1, U1, validZip, "a.zip", 0))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        assertThat(store.sizeForTest()).isZero();
    }

    @Test
    void 扫描服务_findings序列化与脱敏解析_文件名净化() {
        String json = ExpertPackageScanService.findingsJson(List.of(
            ExpertPackageFinding.hard("SUSPECTED_SECRET", "NOTICE", "固定文案"),
            ExpertPackageFinding.warn("SCRIPTS_NOT_EXECUTED", "scripts/a.sh", "脚本不会执行")));
        assertThat(json).contains("SUSPECTED_SECRET").doesNotContain("AKIA");
        List<Map<String, Object>> parsed = ExpertPackageScanService.parseFindingsMaps(json);
        assertThat(parsed).hasSize(2);
        assertThat(parsed.get(0)).containsEntry("code", "SUSPECTED_SECRET")
            .containsEntry("severity", "hard").containsEntry("path", "NOTICE");
        assertThat(ExpertPackageScanService.parseFindingsMaps("not-json")).isEmpty();
        assertThat(ExpertPackageScanService.parseFindingsMaps(null)).isEmpty();

        assertThat(ExpertPackageScanService.sanitizeFilename("dir/sub/../evil\u0007.zip"))
            .isEqualTo("evil.zip");
        assertThat(ExpertPackageScanService.sanitizeFilename("a".repeat(300))).hasSize(200);
        assertThat(ExpertPackageScanService.toLocal(0).getYear()).isEqualTo(1970);
    }

    private static String findingCode(ExpertPackageScanVo vo) {
        return vo.findings().isEmpty() ? "" : vo.findings().get(0).code();
    }

    @Test
    void 扫描服务_结果带压缩包统计_拒收路径三值为0且不抛空指针() {
        Map<String, byte[]> files = ExpertPackageTestSupport.validPackageFiles("scan-pack", "1.0.0");
        long expectedBytes = files.values().stream().mapToLong(b -> b.length).sum();
        ExpertPackageScanVo vo = service.scan(T1, U1, validZip, "a.zip", 0);
        assertThat(voStat(vo, "expandedBytes")).isEqualTo(expectedBytes);
        assertThat(voStat(vo, "entryCount")).isEqualTo(files.size());
        Object ratio = voStat(vo, "maxCompressionRatio");
        assertThat(ratio).isInstanceOf(Double.class);
        assertThat((Double) ratio).isGreaterThan(1.0);

        ExpertPackageScanVo rejected = service.scan(T1, U1, new byte[0], "empty.zip", 0);
        assertThat(rejected.rejected()).isTrue();
        assertThat(voStat(rejected, "expandedBytes")).isEqualTo(0L);
        assertThat(voStat(rejected, "entryCount")).isEqualTo(0);
        assertThat(voStat(rejected, "maxCompressionRatio")).isEqualTo(0.0);
    }

    private static Object voStat(Object target, String name) {
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (NoSuchMethodException e) {
            return null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
