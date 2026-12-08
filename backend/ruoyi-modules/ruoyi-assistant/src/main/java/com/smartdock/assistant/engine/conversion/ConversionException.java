package com.smartdock.assistant.engine.conversion;

/**
 * 文档转换的「人话错误」（Docker 转换运行时设计页第一期，2026-12-06）。
 *
 * <p>抛给用户看的消息必须能直接读：文件太大 / 只支持 PPT / 暂停接单 / 没有工人。
 * 工具层捕获后原样作为结果返回，不写技术栈。</p>
 */
public class ConversionException extends RuntimeException {

    /** 机器可读的原因（前端文件卡据此选按钮） */
    private final String code;

    public ConversionException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
