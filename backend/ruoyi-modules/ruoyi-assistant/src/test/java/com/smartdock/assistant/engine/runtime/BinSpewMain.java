package com.smartdock.assistant.engine.runtime;

/**
 * 测试用：往标准输出打一串「非 UTF-8」的原始字节（板 v2.3，2026-12-09）。
 *
 * <p>0x80 是 UTF-8 的孤立续字节，按 UTF-8 解码必然变成替换字符（U+FFFD）——执行器应该认出来、
 * 交给模型一句「这是二进制」，而不是把一堆乱码塞回会话。第二个参数给 {@code nul} 时改打 NUL 字节
 * （NUL 本身是合法 UTF-8，只能靠「出现 NUL」这条规则识别）。</p>
 */
public final class BinSpewMain {

    public static void main(String[] args) throws Exception {
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 2000;
        boolean nul = args.length > 1 && "nul".equals(args[1]);
        byte[] bytes = new byte[n];
        for (int i = 0; i < n; i++) {
            bytes[i] = nul ? (byte) 0x00 : (byte) 0x80;
        }
        System.out.write(bytes);
        System.out.flush();
    }

    private BinSpewMain() {
    }
}
