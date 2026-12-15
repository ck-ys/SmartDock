package com.smartdock.filesecurity.service;

import com.smartdock.domain.FileReviewConfig;
import com.smartdock.mapper.FileReviewConfigMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 新建租户时文件审核的默认配置行（平台转向主审回修，2026-12-14）。
 * 活体实测过没有这一行的后果：新租户 file_review_config 是 0 行，审查闸按「功能关闭」兜底、直接放行。
 *
 * @author smartdock
 */
@Tag("local")
class FileReviewConfigProvisionerTest {

    @Test
    void 新租户补一行默认配置_口径与迁移脚本一致() {
        FileReviewConfigMapper mapper = mock(FileReviewConfigMapper.class);
        when(mapper.selectCount(any())).thenReturn(0L);

        new FileReviewConfigProvisioner(mapper).provision("066073");

        ArgumentCaptor<FileReviewConfig> captor = ArgumentCaptor.forClass(FileReviewConfig.class);
        verify(mapper).insert(captor.capture());
        FileReviewConfig cfg = captor.getValue();
        assertThat(cfg.getTenantId()).isEqualTo("066073");
        assertThat(cfg.getEnabled()).isEqualTo("1");
        assertThat(cfg.getCategories()).isEqualTo("DOCUMENT,IMAGE");
        assertThat(cfg.getGuardMode()).isEqualTo("OBSERVE");
        assertThat(cfg.getGuardDeepScanMaxMb()).isEqualTo(50);
    }

    @Test
    void 已经有配置的租户不动它() {
        FileReviewConfigMapper mapper = mock(FileReviewConfigMapper.class);
        when(mapper.selectCount(any())).thenReturn(1L);

        new FileReviewConfigProvisioner(mapper).provision("000000");

        verify(mapper, never()).insert(any(FileReviewConfig.class));
    }

    @Test
    void 排在模块开关行之后() {
        assertThat(new FileReviewConfigProvisioner(mock(FileReviewConfigMapper.class)).order()).isGreaterThan(0);
    }
}
