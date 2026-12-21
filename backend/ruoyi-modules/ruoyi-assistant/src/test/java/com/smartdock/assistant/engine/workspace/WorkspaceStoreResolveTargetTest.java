package com.smartdock.assistant.engine.workspace;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * D14 兜底：运行环境文件编码不支持用户文件名时 {@link WorkspaceStore#resolveTarget} 把 unchecked 的
 * {@code InvalidPathException} 翻成 500 人话；正常中文名照常解析。
 */
@Tag("local")
class WorkspaceStoreResolveTargetTest {

    @Test
    void 非法路径字符_翻译成500人话而不是裸InvalidPathException(@TempDir Path base) {
        assertThatThrownBy(() -> WorkspaceStore.resolveTarget(base, "bad\u0000name.txt"))
            .isInstanceOf(WorkspaceFileException.class)
            .satisfies(e -> {
                WorkspaceFileException w = (WorkspaceFileException) e;
                assertThat(w.status()).isEqualTo(500);
                assertThat(w.getMessage()).isEqualTo("当前运行环境不支持这个文件名（需要 UTF-8 文件系统编码），请联系管理员");
            });
    }

    @Test
    void 中文与空格文件名正常解析并归一化(@TempDir Path base) {
        Path resolved = WorkspaceStore.resolveTarget(base, "资料 汇总/v1.txt");
        assertThat(resolved).isEqualTo(base.resolve("资料 汇总").resolve("v1.txt").normalize());
        assertThat(Files.exists(base)).isTrue();
    }
}
