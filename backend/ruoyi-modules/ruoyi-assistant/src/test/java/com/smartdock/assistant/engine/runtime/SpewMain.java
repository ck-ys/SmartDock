package com.smartdock.assistant.engine.runtime;

/**
 * 测试用的小程序：往标准输出 / 标准错误各打印指定长度的内容，打完（可选）再睡一会儿。
 * 给 {@code ProcessCommandRunnerTest} 起真子进程用（真的执行器 + 真的进程，不拿替身测另一条路）。
 * 第三个参数＝打完以后睡多少毫秒（不给＝不睡）：验「等它的线程被打断时，子进程要跟着被杀」那条用。
 * 第四个参数＝以这个退出码结束（不给＝正常结束）：W3b 的「真实退出码」那几条要一个「跑完但失败」的子进程，
 * 退出码只有 0 的话分不出「原样带回」和「压成 0 / 1」。
 * 文件名不带 Test 后缀：它不是测试，单测扫描不收它。
 */
public class SpewMain {

    public static void main(String[] args) throws InterruptedException {
        int out = args.length > 0 ? Integer.parseInt(args[0]) : 0;
        int err = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        if (out > 0) {
            System.out.print("x".repeat(out));
        }
        if (err > 0) {
            System.err.print("e".repeat(err));
        }
        if (args.length > 2) {
            Thread.sleep(Long.parseLong(args[2]));
        }
        if (args.length > 3) {
            System.exit(Integer.parseInt(args[3]));
        }
    }
}
